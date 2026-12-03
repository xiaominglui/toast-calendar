package com.toastcalendar.app.alerts

import com.toastcalendar.app.localization.uiText

import android.Manifest
import com.toastcalendar.app.data.ToastSpace
import com.toastcalendar.app.data.EXTRA_PRIVATE_SPACE
import com.toastcalendar.app.data.toastSpace
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.toastcalendar.app.MainActivity
import com.toastcalendar.app.R
import com.toastcalendar.app.data.DailyReviewOccurrence
import com.toastcalendar.app.data.DailyReviewSettings
import com.toastcalendar.app.data.nextDailyReview
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One independent, local-time review alarm. No order or order-notification state is read. */
@SuppressLint("ApplySharedPref") // Save and arm on the caller's IO thread before its receiver finishes.
object DailyReviewScheduler {
    const val PREFS = "daily_review"
    const val STATE = "daily_review_state"
    const val ACTION_WAKE = "com.toastcalendar.app.DAILY_REVIEW_WAKE"
    const val ACTION_OPEN_REVIEW = "com.toastcalendar.app.DAILY_REVIEW_OPEN"
    const val EXTRA_OPEN_REVIEW = "open_daily_review"
    const val NOTIFICATION_TAG = "toast-calendar:daily-review"
    const val NOTIFICATION_ID = 1300
    private const val CHANNEL_PREFIX = "daily_review_"
    private val lock = Any()
    private data class ArmedReview(val wake: Long, val date: LocalDate?, val zone: String?, val minute: Int, val sound: String?)

    fun load(context: Context): DailyReviewSettings {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val enabled = runCatching { preferences.getBoolean("enabled", true) }.getOrDefault(true)
        val minute = runCatching { preferences.getInt("minute", 20 * 60) }.getOrDefault(20 * 60)
            .takeIf { it in 0..1439 } ?: (20 * 60)
        val selected = runCatching { preferences.getString("sound_uri", null) }.getOrNull()
            ?.takeIf { it.isNotBlank() }
        // A deleted/custom device sound must actually use the default channel: changing
        // setSound on its old channel cannot replace Android's immutable saved behavior.
        val sound = selected?.takeIf { isSoundReadable(context, Uri.parse(it)) }
        return DailyReviewSettings(enabled, minute, sound)
    }

    /** The previous alarm is replaced only after all three selected values are durable. */
    fun save(context: Context, settings: DailyReviewSettings): Boolean = synchronized(lock) {
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", settings.enabled).putInt("minute", settings.minuteOfDay)
        if (settings.soundUri == null) editor.remove("sound_uri") else editor.putString("sound_uri", settings.soundUri)
        if (!runCatching { editor.commit() }.getOrDefault(false)) return@synchronized false
        reconcile(context, force = true)
        true
    }

    /** Reuse each explicit sound's channel; Android owns any subsequent channel overrides. */
    fun channelId(settings: DailyReviewSettings, space: ToastSpace = ToastSpace.ORDINARY): String {
        val prefix = if (space.isPrivate) "private_$CHANNEL_PREFIX" else CHANNEL_PREFIX
        val sound = settings.soundUri ?: return prefix + "default"
        val digest = MessageDigest.getInstance("SHA-256").digest(sound.toByteArray(Charsets.UTF_8))
        return prefix + digest.take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun ensureChannel(context: Context, settings: DailyReviewSettings = load(context)) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val sound = resolvedSound(context, settings.soundUri)
        manager.createNotificationChannel(
            NotificationChannel(channelId(settings, context.toastSpace), if (context.toastSpace.isPrivate) uiText(R.string.loc_daily_review_scheduler_0774b7d5, "私密空间每日回顾") else uiText(R.string.loc_main_activity_6bea36fc, "每日回顾"), NotificationManager.IMPORTANCE_HIGH).apply {
                description = uiText(R.string.loc_daily_review_scheduler_c860dd3a, "查看今天的任务，规划明天")
                setSound(sound, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            },
        )
    }

    /** Report the channel's real sound, including changes made in Android's own settings. */
    fun soundTitle(context: Context, settings: DailyReviewSettings = load(context)): String {
        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(channelId(settings, context.toastSpace))
        val actual = if (channel == null) resolvedSound(context, settings.soundUri) else channel.sound
        if (actual == null) return uiText(R.string.loc_daily_review_scheduler_413ddb01, "静音（系统设置）")
        val saved = runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("sound_uri", null) }.getOrNull()
        val selected = settings.soundUri ?: saved
        val unavailable = selected != null && !isSoundReadable(context, Uri.parse(selected))
        if (RingtoneManager.isDefault(actual)) return if (unavailable) uiText(R.string.loc_daily_review_scheduler_4be8d61a, "默认（原提示音不可用）") else uiText(R.string.loc_daily_review_scheduler_c8d09cf9, "默认")
        return runCatching { RingtoneManager.getRingtone(context, actual)?.getTitle(context) }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: if (unavailable) uiText(R.string.loc_daily_review_scheduler_4be8d61a, "默认（原提示音不可用）") else uiText(R.string.loc_daily_review_scheduler_cb316e20, "所选提示音")
    }

    fun channelAllowed(context: Context, settings: DailyReviewSettings = load(context)): Boolean =
        context.getSystemService(NotificationManager::class.java).getNotificationChannel(channelId(settings, context.toastSpace))
            ?.importance != NotificationManager.IMPORTANCE_NONE

    /** Future calendar occurrence even when Android access is currently missing. */
    fun nextOccurrence(context: Context): DailyReviewOccurrence? = synchronized(lock) {
        val state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        nextDailyReview(load(context), Instant.now(), ZoneId.systemDefault(),
            runCatching { state.getString("last_date", null)?.let(LocalDate::parse) }.getOrNull())
    }

    /**
     * Deliver a still-valid, already-armed due review before rebuilding its plan. This
     * handles resume winning the race with AlarmManager. Reset callers (boot, package,
     * clock and time-zone changes) discard missed times and rebuild strictly future ones.
     */
    fun reconcile(context: Context, force: Boolean = false, deliver: Boolean = false, reset: Boolean = false) =
        reconcile(context, force, deliver, reset, null)

    /** Preserve the alarm's own plan if a simultaneous resume has already advanced the ledger. */
    internal fun onAlarm(context: Context, intent: Intent) = synchronized(lock) {
        val received = if (intent.hasExtra("wake")) ArmedReview(
            intent.getLongExtra("wake", 0L), runCatching { intent.getStringExtra("date")?.let(LocalDate::parse) }.getOrNull(),
            intent.getStringExtra("zone"), intent.getIntExtra("minute", -1), intent.getStringExtra("sound"),
        ) else null
        val state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        val current = received != null && received.wake == state.getLong("wake", 0L) &&
            received.date?.toString() == state.getString("armed_date", null) &&
            received.zone == state.getString("armed_zone", null) &&
            received.minute == state.getInt("armed_minute", -1) && received.sound == state.getString("armed_sound", null)
        // A reset or settings change invalidates already-queued copies of the old Intent.
        // Normal reconcile already delivers a valid armed due item before advancing it.
        reconcile(context, force = true, deliver = current, reset = false, received = if(current)received else null)
    }

    private fun reconcile(context: Context, force: Boolean, deliver: Boolean, reset: Boolean, received: ArmedReview?) = synchronized(lock) {
        val state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        try {
            val settings = load(context)
            ensureChannel(context, settings)
            val manager = context.getSystemService(AlarmManager::class.java)
            val operation = existingWakeIntent(context)
            val now = Instant.now()
            val zone = ZoneId.systemDefault()
            val oldWake = state.getLong("wake", 0L)
            var lastDate = runCatching { state.getString("last_date", null)?.let(LocalDate::parse) }.getOrNull()
            if (reset && operation != null) manager.cancel(operation)
            val postingAllowed = notificationsAllowed(context, settings)
            val armed = received ?: ArmedReview(oldWake,
                runCatching { state.getString("armed_date", null)?.let(LocalDate::parse) }.getOrNull(),
                state.getString("armed_zone", null), state.getInt("armed_minute", -1), state.getString("armed_sound", null))
            if (settings.enabled && postingAllowed && !reset && (deliver || armed.wake == oldWake) &&
                armed.wake > 0L && armed.wake <= now.toEpochMilli()) {
                val date = armed.date
                val sameSettings = armed.minute == settings.minuteOfDay && armed.sound == channelId(settings, context.toastSpace) && armed.zone == zone.id
                val expected = date?.atTime(settings.minuteOfDay / 60, settings.minuteOfDay % 60)?.atZone(zone)?.toInstant()
                if (sameSettings && date == now.atZone(zone).toLocalDate() && date != lastDate &&
                    expected?.toEpochMilli() == armed.wake) {
                    if (post(context, settings, armed.wake)) {
                        lastDate = date
                        check(state.edit().putString("last_date", date.toString()).commit()) { uiText(R.string.loc_daily_review_scheduler_f739da15, "每日回顾状态未保存") }
                    }
                }
            }
            val next = if (settings.enabled && postingAllowed) nextDailyReview(settings, now, zone, lastDate) else null
            val wake = next?.triggerAt?.toEpochMilli() ?: 0L
            val exact = Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()
            val changed = state.getString("armed_zone", null) != zone.id ||
                state.getInt("armed_minute", -1) != settings.minuteOfDay || state.getString("armed_sound", null) != channelId(settings, context.toastSpace)
            if (force || reset || changed || oldWake != wake || exact != state.getBoolean("exact", false)) {
                if (operation != null) manager.cancel(operation)
                if (wake > now.toEpochMilli()) {
                    val nextOperation = armIntent(context, ArmedReview(wake, next?.localDate, zone.id, settings.minuteOfDay, channelId(settings, context.toastSpace)))
                    if (exact) {
                        try { manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, nextOperation) }
                        catch (_: SecurityException) { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, nextOperation) }
                    } else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, nextOperation)
                }
            }
            if (!settings.enabled) context.getSystemService(NotificationManager::class.java).cancel(notificationTag(context), NOTIFICATION_ID)
            val editor = state.edit().putLong("wake", wake).putBoolean("exact", exact)
                .putInt("armed_minute", settings.minuteOfDay).putString("armed_sound", channelId(settings, context.toastSpace))
                .putString("armed_zone", zone.id).remove("error")
            if (next == null) editor.remove("armed_date") else editor.putString("armed_date", next.localDate.toString())
            check(editor.commit()) { uiText(R.string.loc_daily_review_scheduler_8f38e2ec, "每日回顾计划未保存") }
        } catch (failure: Exception) {
            state.edit().putString("error", failure.message ?: uiText(R.string.loc_daily_review_scheduler_1dcb16a1, "每日回顾暂未设置成功")).apply()
        }
    }

    private fun notificationsAllowed(context: Context, settings: DailyReviewSettings): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled() && channelAllowed(context, settings)

    @SuppressLint("MissingPermission") // Live runtime, app and this channel access are checked before every post.
    private fun post(context: Context, settings: DailyReviewSettings, whenMillis: Long): Boolean {
        if (!notificationsAllowed(context, settings)) return false
        val open = Intent(context, MainActivity::class.java).setAction(ACTION_OPEN_REVIEW)
            .setData(Uri.parse(if (context.toastSpace.isPrivate) "toast-calendar://private-review/today" else "toast-calendar://daily-review/today"))
            .putExtra(EXTRA_PRIVATE_SPACE, context.toastSpace.isPrivate)
            .putExtra(EXTRA_OPEN_REVIEW, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(context, NOTIFICATION_ID, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, channelId(settings, context.toastSpace))
            .setSmallIcon(R.drawable.ic_toast_notification)
            .setContentTitle(if (context.toastSpace.isPrivate) uiText(R.string.loc_daily_review_scheduler_0774b7d5, "私密空间每日回顾") else uiText(R.string.loc_daily_review_scheduler_c860dd3a, "查看今天的任务，规划明天"))
            .setContentText(if (context.toastSpace.isPrivate) uiText(R.string.loc_daily_review_scheduler_8d10ac57, "验证身份后回顾今天的任务") else uiText(R.string.loc_daily_review_scheduler_6dd06e55, "留一点时间回顾今天，再为明天安排几件事。"))
            .setContentIntent(pending).setAutoCancel(true).setWhen(whenMillis)
            .setCategory(NotificationCompat.CATEGORY_REMINDER).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
        return try {
            context.getSystemService(NotificationManager::class.java).notify(notificationTag(context), NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) { false }
    }

    private fun notificationTag(context: Context) =
        if (context.toastSpace.isPrivate) "$NOTIFICATION_TAG:private" else NOTIFICATION_TAG

    private fun wakeBaseIntent(context: Context) = Intent(context, DailyReviewReceiver::class.java)
        .setAction(ACTION_WAKE)
        .setData(Uri.parse(if (context.toastSpace.isPrivate) "toast-calendar://private-review/wake" else "toast-calendar://daily-review/wake"))
        .putExtra(EXTRA_PRIVATE_SPACE, context.toastSpace.isPrivate)

    private fun existingWakeIntent(context: Context): PendingIntent? = PendingIntent.getBroadcast(context, NOTIFICATION_ID,
        wakeBaseIntent(context), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)

    private fun armIntent(context: Context, armed: ArmedReview): PendingIntent = PendingIntent.getBroadcast(context, NOTIFICATION_ID,
        wakeBaseIntent(context).putExtra("wake", armed.wake).putExtra("date", armed.date?.toString())
            .putExtra("zone", armed.zone).putExtra("minute", armed.minute).putExtra("sound", armed.sound),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun resolvedSound(context: Context, selected: String?): Uri {
        val uri = selected?.let { runCatching { Uri.parse(it) }.getOrNull() }
        return if (uri != null && isSoundReadable(context, uri)) uri else Settings.System.DEFAULT_NOTIFICATION_URI
    }

    private fun isSoundReadable(context: Context, uri: Uri): Boolean {
        if (RingtoneManager.isDefault(uri)) return true
        if (uri.scheme !in setOf("content", "android.resource")) return false
        return runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false }.getOrDefault(false)
    }
}
