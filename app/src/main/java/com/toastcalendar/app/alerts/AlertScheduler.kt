package com.toastcalendar.app.alerts

import com.toastcalendar.app.localization.AppLanguage
import com.toastcalendar.app.localization.uiText

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.util.Base64
import java.security.MessageDigest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.toastcalendar.app.MainActivity
import com.toastcalendar.app.R
import com.toastcalendar.app.data.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A single OS wake-up dispatches all due reminders, then advances repeating schedules. */
@SuppressLint("ApplySharedPref") // IO-thread commits keep the queue durable before a receiver exits.
object AlertScheduler {
    const val ACTION_WAKE = "com.toastcalendar.app.ALERT_WAKE"
    const val CHANNEL_ID = "order_reminders"
    const val EXTRA_ORDER_ID = "alert_order_id"
    private const val PREFS = "alerts_state"
    /** NotificationManager enqueues asynchronously before activeNotifications observes the post. */
    private const val POST_VISIBILITY_GRACE_MILLIS = 5_000L
    private val lock = Any()

    fun ensureChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, uiText(R.string.loc_main_activity_2801f5fb, "订单提醒"), NotificationManager.IMPORTANCE_HIGH).apply {
                description = uiText(R.string.loc_alert_scheduler_aca96cc6, "截止日期与结束时间的提醒")
            }
        )
    }

    fun notificationsAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        return context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun exactAlarmsAllowed(context: Context): Boolean = Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun scheduledPlans(context: Context): List<PlannedAlert> = synchronized(lock) {
        parsePlans(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).ledger(context, "plans", "[]"))
    }

    fun duePlans(context: Context, nowMillis: Long = System.currentTimeMillis()): List<PlannedAlert> =
        scheduledPlans(context).filter { it.triggerAtEpochMillis <= nowMillis }

    fun hasScheduleState(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("plans")

    /** Reboot/clock changes rebuild future reminders, without replaying time spent powered off. */
    fun discardExpiredPlans(context: Context) = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val future = scheduledPlans(context).filter { it.triggerAtEpochMillis > System.currentTimeMillis() }
        prefs.edit().putLedger(context, "plans", plansJson(future).toString()).commit()
    }

    /** Never throws into a committed repository transaction if system access changes. */
    fun reconcile(context: Context, tasks: List<ToastTask>, force: Boolean = false) = synchronized(lock) {
        try {
            ensureChannel(context)
            val now = System.currentTimeMillis()
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            // A resume/save may win the race with OS dispatch. Deliver already-armed, still
            // valid due items before replacing the queue with strictly future candidates.
            deliverDue(context, duePlans(context, now), tasks, now)
            val next = if (notificationsAllowed(context)) {
                val upcoming = upcomingAlerts(tasks, Instant.ofEpochMilli(now), ZoneId.systemDefault())
                if (context.toastSpace.isPrivate) upcoming.map { it.copy(title = "") } else upcoming
            } else emptyList()
            val oldWake = prefs.getLong("wake", 0)
            val wake = next.firstOrNull()?.triggerAtEpochMillis ?: 0
            val exact = exactAlarmsAllowed(context)
            val manager = context.getSystemService(AlarmManager::class.java)
            val intent = wakeIntent(context)
            if (force || wake != oldWake || exact != prefs.getBoolean("exact", false)) {
                manager.cancel(intent)
                if (wake > now) {
                    if (exact) {
                        try { manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, intent) }
                        catch (_: SecurityException) { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, intent) }
                    } else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, intent)
                }
            }
            val posted = JSONObject(prefs.ledger(context, "posted", "{}"))
            val fired = JSONObject(prefs.ledger(context, "fired", "{}"))
            val visibleTags = context.getSystemService(NotificationManager::class.java).activeNotifications.mapNotNull { it.tag }.toSet()
            posted.keys().asSequence().toList().forEach { tag ->
                val plan = parsePlan(posted.getJSONObject(tag))
                if (!isCurrent(plan, tasks) || !notificationsAllowed(context)) {
                    context.getSystemService(NotificationManager::class.java).cancel(tag, 1)
                    posted.remove(tag)
                } else if (tag !in visibleTags) {
                    val sentAt = fired.optLong(firingToken(plan), 0L)
                    val justPosted = sentAt in (now - POST_VISIBILITY_GRACE_MILLIS)..now
                    // A missing fresh post is still in flight, not necessarily dismissed.
                    // Older absent tags only need ledger cleanup; do not cancel an async post.
                    if (!justPosted) posted.remove(tag)
                }
            }
            prefs.edit().putLedger(context, "plans", plansJson(next).toString()).putLong("wake", wake)
                .putBoolean("exact", exact).putLedger(context, "posted", posted.toString()).remove("error").commit()
        } catch (failure: Exception) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("error", failure.message ?: uiText(R.string.loc_alert_scheduler_e0576a37, "提醒暂未设置成功")).apply()
        }
    }

    /** Uses the captured due plan: rebuilding a future-only plan first would skip this event. */
    fun deliverDue(context: Context, candidates: List<PlannedAlert>, tasks: List<ToastTask>, nowMillis: Long = System.currentTimeMillis()) = synchronized(lock) {
        ensureChannel(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fired = JSONObject(prefs.ledger(context, "fired", "{}"))
        val posted = JSONObject(prefs.ledger(context, "posted", "{}"))
        fired.keys().asSequence().toList().forEach { if (fired.optLong(it) < nowMillis - 7L * 86_400_000) fired.remove(it) }
        for (candidate in candidates) {
            val token = firingToken(candidate)
            if (candidate.triggerAtEpochMillis > nowMillis || fired.has(token) || !isCurrent(candidate, tasks)) continue
            if (!notificationsAllowed(context)) continue
            val task = resolveOccurrence(tasks, candidate.taskId) ?: continue
            val private = context.toastSpace.isPrivate
            val plan = candidate.copy(title = if (private) "" else task.title)
            val routeId = if (private) privateNotificationId(task.id) else task.id
            val open = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
                .setData(Uri.Builder().scheme("toast-calendar").authority(if (private) "private-order" else "order").appendPath(routeId).build())
                .putExtra(EXTRA_ORDER_ID, task.id)
                .putExtra(EXTRA_PRIVATE_SPACE, private)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val contentIntent = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val event = Instant.ofEpochMilli(plan.eventAtEpochMillis).atZone(ZoneId.systemDefault())
            val text = if (private) uiText(R.string.loc_alert_scheduler_49920d8e, "验证身份后查看订单") else (if (plan.anchor == AlertAnchor.END) uiText(R.string.loc_alert_scheduler_a0bb9f49, "结束时间") else uiText(R.string.loc_alert_scheduler_864048b3, "截止时间")) + " · " + event.format(DateTimeFormatter.ofPattern(uiText(R.string.loc_alert_scheduler_29b8a027, "M月d日 HH:mm"), AppLanguage.locale()))
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_toast_notification).setContentTitle(if (private) uiText(R.string.loc_alert_scheduler_3e624635, "私密订单提醒") else task.title).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(contentIntent).setAutoCancel(true).setWhen(plan.eventAtEpochMillis).setShowWhen(!private)
                .setCategory(NotificationCompat.CATEGORY_REMINDER).setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
            val tag = if (private) "private-order:$routeId:${plan.anchor.name}" else "order:${task.id}:${plan.anchor.name}"
            // New lead times replace the prior notification for the same event, while sounding again.
            try { context.getSystemService(NotificationManager::class.java).notify(tag, 1, notification) }
            catch (_: SecurityException) { continue }
            posted.put(tag, planJson(plan))
            fired.put(token, nowMillis)
        }
        prefs.edit().putLedger(context, "fired", fired.toString()).putLedger(context, "posted", posted.toString()).commit()
    }

    private fun isCurrent(plan: PlannedAlert, tasks: List<ToastTask>): Boolean {
        val task = resolveOccurrence(tasks, plan.taskId) ?: return false
        if (task.status == TaskStatus.DONE || task.repeatCancelled) return false
        val settings = task.alertSettings ?: return false
        if (settings.alerts.none { it.minutesBefore == plan.minutesBefore && resolvedAlertAnchor(task, it.anchor) == plan.anchor }) return false
        val event = alertEventTime(task, plan.anchor, settings.dateOnlyMinute, ZoneId.systemDefault())?.toInstant() ?: return false
        return runCatching {
            event.toEpochMilli() == plan.eventAtEpochMillis && Math.subtractExact(event.toEpochMilli(), Math.multiplyExact(plan.minutesBefore, 60_000L)) == plan.triggerAtEpochMillis
        }.getOrDefault(false)
    }

    private fun wakeIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(context, 0,
        Intent(context, AlertReceiver::class.java).setAction(ACTION_WAKE)
            .setData(Uri.parse(if (context.toastSpace.isPrivate) "toast-calendar://private-alerts/wake" else "toast-calendar://alerts/wake"))
            .putExtra(EXTRA_PRIVATE_SPACE, context.toastSpace.isPrivate),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun privateNotificationId(id: String): String =
        Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8)),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun SharedPreferences.ledger(context: Context, key: String, default: String): String {
        val stored = getString(key, null) ?: return default
        if (!context.toastSpace.isPrivate) return stored
        val plain = PrivateEncryption.open(PrivateKeys.dataKey(context), "alerts:$key", Base64.decode(stored, Base64.NO_WRAP))
        return try { plain.toString(Charsets.UTF_8) } finally { plain.fill(0) }
    }

    private fun SharedPreferences.Editor.putLedger(context: Context, key: String, value: String): SharedPreferences.Editor {
        if (!context.toastSpace.isPrivate) return putString(key, value)
        val plain = value.toByteArray(Charsets.UTF_8)
        val sealed = try { PrivateEncryption.seal(PrivateKeys.dataKey(context), "alerts:$key", plain) } finally { plain.fill(0) }
        return putString(key, Base64.encodeToString(sealed, Base64.NO_WRAP))
    }

    private fun firingToken(plan: PlannedAlert) = "${plan.key}|${plan.eventAtEpochMillis}|${plan.triggerAtEpochMillis}"

    private fun planJson(plan: PlannedAlert) = JSONObject().apply {
        put("taskId", plan.taskId); put("anchor", plan.anchor.name); put("minutesBefore", plan.minutesBefore)
        put("eventAt", plan.eventAtEpochMillis); put("triggerAt", plan.triggerAtEpochMillis); put("title", plan.title)
    }
    private fun parsePlan(json: JSONObject) = PlannedAlert(json.getString("taskId"), AlertAnchor.valueOf(json.getString("anchor")),
        json.getLong("minutesBefore"), json.getLong("eventAt"), json.getLong("triggerAt"), json.getString("title"))
    private fun plansJson(plans: List<PlannedAlert>) = JSONArray().apply { plans.forEach { put(planJson(it)) } }
    private fun parsePlans(value: String): List<PlannedAlert> = runCatching {
        JSONArray(value).let { array -> (0 until array.length()).map { parsePlan(array.getJSONObject(it)) } }
    }.getOrDefault(emptyList())
}
