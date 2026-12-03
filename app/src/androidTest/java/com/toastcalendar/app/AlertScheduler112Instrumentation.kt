package com.toastcalendar.app

import android.app.Activity
import android.app.Instrumentation
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.toastcalendar.app.alerts.AlertScheduler
import com.toastcalendar.app.data.*
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

/** Real notifications/AlarmManager, isolated preferences and synthetic orders; no repository. */
class AlertScheduler112Instrumentation : Instrumentation() {
    private val report = StringBuilder()
    private val stamp = SystemClock.uptimeMillis()
    private val idPrefix = "scheduler112-$stamp-"
    private val prefPrefix = "scheduler112-$stamp-"
    private val zone = ZoneId.systemDefault()
    private lateinit var isolated: Context
    private lateinit var preferences: SharedPreferences
    private lateinit var manager: NotificationManager
    private var originalProductionPreferences: Map<String, *> = emptyMap<String, Any>()
    private var lastWakeDiagnostic = "No AlarmManager query yet"

    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        var result = Activity.RESULT_CANCELED
        try {
            check(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone") || Build.HARDWARE.contains("ranchu")) { "Emulator-only verifier" }
            originalProductionPreferences = targetContext.getSharedPreferences("alerts_state", Context.MODE_PRIVATE).all.toMap()
            isolated = object : ContextWrapper(targetContext) {
                override fun getApplicationContext(): Context = this
                override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                    targetContext.getSharedPreferences(prefPrefix + name, mode)
            }
            preferences = isolated.getSharedPreferences("alerts_state", Context.MODE_PRIVATE)
            manager = isolated.getSystemService(NotificationManager::class.java)
            preferences.edit().clear().commit()
            AlertScheduler.ensureChannel(isolated)
            check(AlertScheduler.notificationsAllowed(isolated)) { "Grant emulator POST_NOTIFICATIONS and enable the order_reminders channel before this runner" }
            verifyResumeWinsDispatchRaceAndDeduplication()
            verifyStableRescheduleAndSingleWake()
            verifyLegacyNullAndInvalidatedPlansAreQuiet()
            verifyBootDropsExpiredPlans()
            verifyDismissedNotificationLedgerCleanup()
            check(targetContext.getSharedPreferences("alerts_state", Context.MODE_PRIVATE).all == originalProductionPreferences) { "Production scheduler preferences changed" }
            report.appendLine("PASS: no production repository/database was opened; all scheduler preferences were prefixed $prefPrefix and every notification used order:$idPrefix; the one shared OS wake was scheduled only for tomorrow or later")
            result = Activity.RESULT_OK
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            report.appendLine("Own alarm diagnostics: $lastWakeDiagnostic")
        } finally {
            if (::isolated.isInitialized) {
                runCatching { AlertScheduler.reconcile(isolated, emptyList(), force = true) }
                if (::manager.isInitialized) runCatching {
                    manager.activeNotifications.filter { it.tag?.startsWith("order:$idPrefix") == true }.forEach { manager.cancel(it.tag, it.id) }
                }
                if (::preferences.isInitialized) preferences.edit().clear().commit()
                // Delete the explicitly renamed file, never the underlying production name.
                runCatching { targetContext.deleteSharedPreferences(prefPrefix + "alerts_state") }
                if (targetContext.getSharedPreferences("alerts_state", Context.MODE_PRIVATE).all != originalProductionPreferences) {
                    report.appendLine("FAIL: production scheduler preferences differ after cleanup")
                    result = Activity.RESULT_CANCELED
                }
            }
            val directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.1.2").apply { mkdirs() }
            File(directory, "alert-scheduler-report.txt").writeText(report.toString())
            finish(result, Bundle().apply { putString("stream", report.toString()) })
        }
    }

    private fun taskEnding(suffix: String, end: LocalDateTime, settings: AlertSettings? = AlertSettings(listOf(OrderAlert(minutesBefore = 0)))): ToastTask {
        val minute = end.hour * 60 + end.minute
        val firstDate = if (minute == 0) end.toLocalDate().minusDays(1) else end.toLocalDate()
        return ToastTask(
            id = idPrefix + suffix, title = "提醒验证 $suffix", scheduleDate = firstDate,
            startMinute = if (minute == 0) 1439 else minute - 1, endMinute = minute,
            scheduleEndDate = end.toLocalDate().takeIf { it != firstDate }, alertSettings = settings,
        ).also { TaskRules.validate(it, listOf(it)) }
    }

    private fun planFor(task: ToastTask, offset: Long = 0): PlannedAlert {
        val event = checkNotNull(alertEventTime(task, AlertAnchor.END, zone = zone)).toInstant().toEpochMilli()
        return PlannedAlert(task.id, AlertAnchor.END, offset, event, event - offset * 60_000L, "计划中的旧标题")
    }

    private fun planJson(plan: PlannedAlert) = JSONObject().apply {
        put("taskId", plan.taskId); put("anchor", plan.anchor.name); put("minutesBefore", plan.minutesBefore)
        put("eventAt", plan.eventAtEpochMillis); put("triggerAt", plan.triggerAtEpochMillis); put("title", plan.title)
    }

    private fun seed(vararg plans: PlannedAlert) {
        preferences.edit().putString("plans", JSONArray().apply { plans.forEach { put(planJson(it)) } }.toString())
            .putLong("wake", plans.minOfOrNull { it.triggerAtEpochMillis } ?: 0L).commit()
    }

    private fun token(plan: PlannedAlert) = "${plan.key}|${plan.eventAtEpochMillis}|${plan.triggerAtEpochMillis}"
    private fun tag(task: ToastTask) = "order:${task.id}:${AlertAnchor.END.name}"
    private fun fired() = JSONObject(preferences.getString("fired", "{}").orEmpty())
    private fun posted() = JSONObject(preferences.getString("posted", "{}").orEmpty())
    private fun visible(tag: String) = manager.activeNotifications.firstOrNull { it.tag == tag && it.id == 1 }

    private fun await(message: String, condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 5_000
        while (!condition()) {
            check(SystemClock.uptimeMillis() < until) { message }
            SystemClock.sleep(40)
        }
    }

    private fun ownWakeCount(): Int {
        val dump = ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand("dumpsys alarm")).bufferedReader().use { it.readText() }
        val count = dump.lineSequence().count { line -> line.trim().startsWith("tag=") && line.contains(AlertScheduler.ACTION_WAKE) }
        lastWakeDiagnostic = "active tag count=$count; " + dump.lineSequence().filter { it.contains(AlertScheduler.ACTION_WAKE) }.take(12).joinToString(" | ") { it.trim() }
        return count
    }

    private fun assertWakeCount(expected: Int) = await("Expected $expected active ALERT_WAKE alarms; dumpsys tag count differs") { ownWakeCount() == expected }

    private fun verifyResumeWinsDispatchRaceAndDeduplication() {
        val task = taskEnding("resume-race", LocalDateTime.now(zone).minusMinutes(3))
        val plan = planFor(task)
        check(plan.triggerAtEpochMillis < System.currentTimeMillis())
        seed(plan)
        // This is the failing order: refresh/resume reconciles before AlarmReceiver captures due.
        AlertScheduler.reconcile(isolated, listOf(task), force = true)
        await("Reconcile lost an already-armed due reminder") { visible(tag(task)) != null }
        val notification = checkNotNull(visible(tag(task)))
        check(notification.notification.extras.getString(Notification.EXTRA_TITLE) == task.title)
        check(fired().length() == 1 && fired().has(token(plan)))
        check(posted().has(tag(task)))
        check(AlertScheduler.scheduledPlans(isolated).isEmpty())
        val firstPostTime = notification.postTime
        val firedTimestamp = fired().getLong(token(plan))
        SystemClock.sleep(120)
        AlertScheduler.deliverDue(isolated, listOf(plan), listOf(task))
        AlertScheduler.reconcile(isolated, listOf(task))
        check(checkNotNull(visible(tag(task))).postTime == firstPostTime) { "A repeated token posted/sounded again" }
        check(fired().length() == 1 && fired().getLong(token(plan)) == firedTimestamp)
        AlertScheduler.reconcile(isolated, listOf(task.copy(status = TaskStatus.DONE)), force = true)
        await("Completing an order failed to cancel its visible reminder") { visible(tag(task)) == null }
        check(!posted().has(tag(task)))
        assertWakeCount(0)
        report.appendLine("PASS: resume/refresh before OS receiver dispatch delivers the persisted due reminder with the current title; duplicate token preserves notification postTime/fired timestamp; completion cancels the notification and removes posted ledger")
    }

    private fun verifyStableRescheduleAndSingleWake() {
        val tomorrow = LocalDateTime.now(zone).toLocalDate().plusDays(1).atTime(10, 0)
        val task = taskEnding("future", tomorrow, AlertSettings(listOf(OrderAlert(minutesBefore = 30), OrderAlert(minutesBefore = 0))))
        AlertScheduler.reconcile(isolated, listOf(task), force = true)
        val before = AlertScheduler.scheduledPlans(isolated)
        check(before.size == 2 && before.all { it.triggerAtEpochMillis > System.currentTimeMillis() + 6 * 3_600_000L })
        assertWakeCount(1)
        val moved = task.copy(endMinute = 11 * 60)
        AlertScheduler.reconcile(isolated, listOf(moved), force = true)
        val after = AlertScheduler.scheduledPlans(isolated)
        check(before.map { it.key } == after.map { it.key })
        check(before.zip(after).all { (old, new) -> new.triggerAtEpochMillis - old.triggerAtEpochMillis == 3_600_000L })
        check(preferences.getLong("wake", 0) == after.minOf { it.triggerAtEpochMillis })
        assertWakeCount(1)
        AlertScheduler.reconcile(isolated, listOf(moved.copy(alertSettings = AlertSettings(emptyList()))), force = true)
        check(AlertScheduler.scheduledPlans(isolated).isEmpty() && preferences.getLong("wake", -1) == 0L)
        assertWakeCount(0)
        report.appendLine("PASS: multiple future reminders share exactly one actual AlarmManager wake; rescheduling retains stable keys and replaces trigger times; removing all reminders cancels the system wake (dumpsys verified)")
    }

    private fun verifyLegacyNullAndInvalidatedPlansAreQuiet() {
        val past = taskEnding("legacy-null", LocalDateTime.now(zone).minusMinutes(3), null)
        val stale = planFor(past)
        seed(stale)
        AlertScheduler.reconcile(isolated, listOf(past), force = true)
        check(visible(tag(past)) == null && !fired().has(token(stale)))
        check(AlertScheduler.scheduledPlans(isolated).isEmpty())
        val future = past.copy(id = idPrefix + "legacy-future", scheduleDate = LocalDateTime.now(zone).toLocalDate().plusDays(2), startMinute = 540, endMinute = 600, scheduleEndDate = null)
        AlertScheduler.reconcile(isolated, listOf(future), force = true)
        check(AlertScheduler.scheduledPlans(isolated).isEmpty())
        val modified = taskEnding("stale-endpoint", LocalDateTime.now(zone).minusMinutes(3))
        val old = planFor(modified)
        seed(old)
        val replacement = taskEnding("stale-endpoint", LocalDateTime.now(zone).toLocalDate().plusDays(2).atTime(10, 0))
        AlertScheduler.reconcile(isolated, listOf(replacement), force = true)
        check(visible(tag(modified)) == null && !fired().has(token(old)))
        check(AlertScheduler.scheduledPlans(isolated).single().triggerAtEpochMillis > Instant.now().toEpochMilli())
        AlertScheduler.reconcile(isolated, emptyList(), force = true)
        assertWakeCount(0)
        report.appendLine("PASS: legacy NULL settings remain silent for past armed and future orders; a stale due plan whose endpoint changed is rejected instead of sending a ghost notification")
    }

    private fun verifyBootDropsExpiredPlans() {
        val past = taskEnding("boot-past", LocalDateTime.now(zone).minusMinutes(3))
        val future = taskEnding("boot-future", LocalDateTime.now(zone).toLocalDate().plusDays(2).atTime(12, 0))
        val old = planFor(past)
        val next = planFor(future)
        seed(old, next)
        AlertScheduler.discardExpiredPlans(isolated)
        check(AlertScheduler.scheduledPlans(isolated) == listOf(next))
        AlertScheduler.reconcile(isolated, listOf(past, future), force = true)
        check(visible(tag(past)) == null && !fired().has(token(old)))
        check(AlertScheduler.scheduledPlans(isolated).single().taskId == future.id)
        assertWakeCount(1)
        AlertScheduler.reconcile(isolated, emptyList(), force = true)
        assertWakeCount(0)
        report.appendLine("PASS: boot/clock-change discard removes expired persisted plans while retaining future plans; reconciliation does not replay the powered-off period and restores one future wake")
    }

    private fun verifyDismissedNotificationLedgerCleanup() {
        val task = taskEnding("dismissed", LocalDateTime.now(zone).minusMinutes(3))
        val plan = planFor(task)
        seed(plan)
        AlertScheduler.reconcile(isolated, listOf(task), force = true)
        await("Dismissal fixture notification was not posted") { visible(tag(task)) != null }
        check(posted().has(tag(task)))
        manager.cancel(tag(task), 1)
        await("Notification did not leave activeNotifications after simulated dismissal") { visible(tag(task)) == null }
        // A short grace protects posts that NotificationManager has not made observable yet.
        // Wait once, then reconcile once; avoid force-rescheduling in a polling loop.
        val observationEnds = fired().getLong(token(plan)) + 5_200L
        val remaining = observationEnds - System.currentTimeMillis()
        if (remaining > 0) SystemClock.sleep(remaining)
        AlertScheduler.reconcile(isolated, listOf(task))
        check(!posted().has(tag(task)) && fired().has(token(plan)))
        AlertScheduler.deliverDue(isolated, listOf(plan), listOf(task))
        check(visible(tag(task)) == null) { "Dismissal cleared fired deduplication and caused a repeated notification" }
        assertWakeCount(0)
        report.appendLine("PASS: after the bounded visibility grace, a dismissed/cancelled notification is pruned from posted ledger using activeNotifications; fired-token protection remains and prevents an accidental repost")
    }
}
