package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

enum class AlertAnchor { AUTO, END, DEADLINE }

data class OrderAlert(
    val anchor: AlertAnchor = AlertAnchor.AUTO,
    val minutesBefore: Long = 30,
) : java.io.Serializable

data class AlertSettings(
    val alerts: List<OrderAlert> = listOf(OrderAlert()),
    /** Date-only deadlines and explicit date-only ends use the user's chosen local minute. */
    val dateOnlyMinute: Int = 1439,
) : java.io.Serializable

data class PlannedAlert(
    val taskId: String,
    /** Always END or DEADLINE, never AUTO. */
    val anchor: AlertAnchor,
    val minutesBefore: Long,
    val eventAtEpochMillis: Long,
    val triggerAtEpochMillis: Long,
    val title: String,
) {
    /** Stable across rescheduling; a replacement cancels the old alarm for this same reminder. */
    val key: String get() = "$taskId|${anchor.name}|$minutesBefore"
}

fun validateAlertSettings(settings: AlertSettings): String? = when {
    settings.dateOnlyMinute !in 0..1439 -> uiText(R.string.loc_alerts_1627c7bb, "提醒基准时间需要在 00:00–23:59 内")
    settings.alerts.any { it.minutesBefore < 0 } -> uiText(R.string.loc_alerts_90889c32, "提醒提前量不能小于 0")
    settings.alerts.any { it.minutesBefore > Long.MAX_VALUE / 60_000L } -> uiText(R.string.loc_alerts_3fbbce8d, "提醒提前量过大")
    else -> null
}

fun AlertSettings.normalized(): AlertSettings {
    validateAlertSettings(this)?.let { throw IllegalArgumentException(it) }
    return copy(alerts = alerts.distinctBy { it.anchor to it.minutesBefore }.toList())
}

fun resolvedAlertAnchor(task: ToastTask, requested: AlertAnchor): AlertAnchor? = when (requested) {
    AlertAnchor.END -> AlertAnchor.END.takeIf { task.endMinute != null && task.scheduleDate != null || task.scheduleEndDate != null }
    AlertAnchor.DEADLINE -> AlertAnchor.DEADLINE.takeIf { task.deadline != null }
    AlertAnchor.AUTO -> resolvedAlertAnchor(task, AlertAnchor.END) ?: resolvedAlertAnchor(task, AlertAnchor.DEADLINE)
}

/** A start-only commitment is not an end; an explicit date-only end is inclusive at 23:59. */
fun alertEventTime(task: ToastTask, anchor: AlertAnchor, dateOnlyMinute: Int = 1439, zone: ZoneId): ZonedDateTime? {
    if (dateOnlyMinute !in 0..1439) return null
    val resolved = resolvedAlertAnchor(task, anchor) ?: return null
    val date: LocalDate
    val minute: Int
    when (resolved) {
        AlertAnchor.END -> {
            date = task.scheduleEndDate ?: task.scheduleDate ?: return null
            minute = task.endMinute ?: dateOnlyMinute
            if (minute !in 0..1440) return null
        }
        AlertAnchor.DEADLINE -> {
            date = task.deadline ?: return null
            minute = dateOnlyMinute
        }
        AlertAnchor.AUTO -> return null
    }
    return try { date.atStartOfDay().plusMinutes(minute.toLong()).atZone(zone) }
    catch (_: DateTimeException) { null }
    catch (_: ArithmeticException) { null }
}

private fun plannedAlert(task: ToastTask, alert: OrderAlert, settings: AlertSettings, now: Instant, zone: ZoneId): PlannedAlert? {
    if (task.repeatCancelled || task.status == TaskStatus.DONE) return null
    val anchor = resolvedAlertAnchor(task, alert.anchor) ?: return null
    val event = alertEventTime(task, anchor, settings.dateOnlyMinute, zone)?.toInstant() ?: return null
    return try {
        val advanceMillis = Math.multiplyExact(alert.minutesBefore, 60_000L)
        val eventMillis = event.toEpochMilli()
        val triggerMillis = Math.subtractExact(eventMillis, advanceMillis)
        // Expired reminders never burst on permission grant, upgrade, restart, or reschedule.
        if (!Instant.ofEpochMilli(triggerMillis).isAfter(now)) null else PlannedAlert(
            task.id, anchor, alert.minutesBefore, eventMillis, triggerMillis, task.title,
        )
    } catch (_: DateTimeException) { null }
    catch (_: ArithmeticException) { null }
}

/**
 * One future untouched instance per alert/series plus every explicit future exception.
 * Seeking uses the endpoint's day offset and alert lead time, not an expanding time horizon.
 * Each skipped candidate consumes a persisted exception, keeping forever-series work bounded.
 */
fun upcomingAlerts(tasks: List<ToastTask>, now: Instant, zone: ZoneId): List<PlannedAlert> {
    val result = ArrayList<PlannedAlert>()
    val byId = tasks.associateBy { it.id }
    for (task in tasks) {
        val settings = task.alertSettings ?: continue
        if (validateAlertSettings(settings) != null || task.repeatCancelled) continue
        val alerts = settings.alerts.distinctBy { it.anchor to it.minutesBefore }
        if (task.repeatRule == null) {
            for (alert in alerts) plannedAlert(task, alert, settings, now, zone)?.let(result::add)
            continue
        }
        if (task.status == TaskStatus.DONE) continue
        val rule = task.repeatRule
        val first = task.scheduleDate ?: continue
        for (alert in alerts) {
            val resolved = resolvedAlertAnchor(task, alert.anchor) ?: continue
            val endpointDate = when (resolved) {
                AlertAnchor.END -> (task.scheduleEndDate ?: task.scheduleDate)?.let {
                    if (task.endMinute == 1440) try { it.plusDays(1) } catch (_: DateTimeException) { null } else it
                }
                AlertAnchor.DEADLINE -> task.deadline
                AlertAnchor.AUTO -> null
            } ?: continue
            val eventDayOffset = endpointDate.toEpochDay() - first.toEpochDay()
            val seekDate = try {
                // Comparing the eventual instant below handles both DST gaps and overlaps.
                now.plusMillis(Math.multiplyExact(alert.minutesBefore, 60_000L)).atZone(zone)
                    .toLocalDate().minusDays(eventDayOffset).minusDays(2)
            } catch (_: DateTimeException) { continue }
            catch (_: ArithmeticException) { continue }
            var date = nextOccurrenceDate(rule, first, maxOf(first, seekDate))
            // Two preceding local dates cover timezone changes that skip a calendar day.
            var remaining = tasks.size + 4
            while (date != null && remaining-- > 0) {
                val id = occurrenceId(task.id, date)
                if (id !in byId) {
                    val occurrence = resolveOccurrence(tasks, id)
                    val planned = occurrence?.let { plannedAlert(it, alert, settings, now, zone) }
                    if (planned != null) {
                        result.add(planned)
                        break
                    }
                }
                date = try { nextOccurrenceDate(rule, first, date.plusDays(1)) }
                catch (_: DateTimeException) { null }
                catch (_: ArithmeticException) { null }
            }
        }
    }
    return result.distinctBy { it.key }.sortedWith(compareBy<PlannedAlert> { it.triggerAtEpochMillis }.thenBy { it.key })
}
