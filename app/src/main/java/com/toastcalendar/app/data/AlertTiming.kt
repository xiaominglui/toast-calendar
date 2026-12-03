package com.toastcalendar.app.data

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class AlertTimingState { NONE, NO_ANCHOR, INACTIVE, EXPIRED, NEXT }

data class AlertTiming(
    val state: AlertTimingState,
    val nextTriggerAtEpochMillis: Long? = null,
)

/** Uses the same planning rules as actual alarms, including saved recurrence exceptions. */
fun alertTiming(
    task: ToastTask,
    tasks: List<ToastTask> = emptyList(),
    now: Instant = Instant.now(),
    zone: ZoneId = ZoneId.systemDefault(),
): AlertTiming {
    val settings = task.alertSettings
    if (settings == null || settings.alerts.isEmpty()) return AlertTiming(AlertTimingState.NONE)
    if (task.status == TaskStatus.DONE || task.repeatCancelled) return AlertTiming(AlertTimingState.INACTIVE)
    if (settings.alerts.none { resolvedAlertAnchor(task, it.anchor) != null }) {
        return AlertTiming(AlertTimingState.NO_ANCHOR)
    }
    // Only this order's series can contribute. Detached history still occupies its
    // original ID after stopping/restarting repeat, but cannot supply this series' alarm.
    val relevant = if (task.repeatRule == null) listOf(task) else
        listOf(task) + tasks.mapNotNull { saved ->
            when {
                saved.id == task.id -> null
                saved.repeatSeriesId == task.id -> saved
                isSavedOccurrenceId(task.id, saved.id) -> saved.copy(alertSettings = null)
                else -> null
            }
        }
    val next = upcomingAlerts(relevant, now, zone).firstOrNull()?.triggerAtEpochMillis
    if (next == null && relevant.size > 1 && upcomingAlerts(listOf(task), now, zone).isNotEmpty()) {
        return AlertTiming(AlertTimingState.INACTIVE)
    }
    return if (next == null) AlertTiming(AlertTimingState.EXPIRED)
    else AlertTiming(AlertTimingState.NEXT, next)
}

private fun isSavedOccurrenceId(sourceId: String, id: String): Boolean {
    val prefix = "$sourceId@repeat:"
    if (!id.startsWith(prefix)) return false
    val date = try { LocalDate.parse(id.substring(prefix.length)) }
    catch (_: DateTimeException) { return false }
    return id == occurrenceId(sourceId, date)
}
