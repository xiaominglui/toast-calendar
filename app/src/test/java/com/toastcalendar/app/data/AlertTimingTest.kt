package com.toastcalendar.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class AlertTimingTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 10, 25)
    private val now = Instant.parse("2026-10-25T00:00:00Z")
    private fun order() = ToastTask(
        id = "order", title = "提醒订单", scheduleDate = day, startMinute = 540, endMinute = 600,
        alertSettings = AlertSettings(),
    )
    private fun timing(task: ToastTask, tasks: List<ToastTask> = emptyList(), at: Instant = now) =
        alertTiming(task, tasks, at, zone)
    private fun next(instant: String) = AlertTiming(AlertTimingState.NEXT, Instant.parse(instant).toEpochMilli())

    @Test fun defaultThirtyMinuteReminderShowsTheActualLocalTrigger() {
        assertEquals(next("2026-10-25T01:30:00Z"), timing(order()))
    }

    @Test fun aReminderAtOrBeforeNowIsExpiredAndNeverBackfilled() {
        assertEquals(AlertTiming(AlertTimingState.EXPIRED), timing(order(), at = Instant.parse("2026-10-25T01:30:00Z")))
        assertEquals(AlertTiming(AlertTimingState.EXPIRED), timing(order(), at = Instant.parse("2026-10-26T01:00:00Z")))
    }

    @Test fun dateOnlyDeadlineDefaultsTo2329WithoutInventingAnEnd() {
        val task = order().copy(scheduleDate = null, startMinute = null, endMinute = null, deadline = day)
        assertEquals(next("2026-10-25T15:29:00Z"), timing(task))
    }

    @Test fun explicitDateOnlyEndUsesTheConfiguredLocalBaseline() {
        val task = order().copy(startMinute = null, endMinute = null, scheduleEndDate = day.plusDays(1),
            alertSettings = AlertSettings(dateOnlyMinute = 540))
        assertEquals(next("2026-10-26T00:30:00Z"), timing(task))
    }

    @Test fun startOnlyCannotSupplyAReminderAnchor() {
        assertEquals(AlertTiming(AlertTimingState.NO_ANCHOR), timing(order().copy(endMinute = null)))
        assertEquals(AlertTiming(AlertTimingState.NO_ANCHOR), timing(order().copy(
            alertSettings = AlertSettings(listOf(OrderAlert(AlertAnchor.DEADLINE))))))
    }

    @Test fun legacyNoneAndExplicitNoneRemainQuiet() {
        assertEquals(AlertTiming(AlertTimingState.NONE), timing(order().copy(alertSettings = null)))
        assertEquals(AlertTiming(AlertTimingState.NONE), timing(order().copy(alertSettings = AlertSettings(emptyList()))))
    }

    @Test fun completedAndSkippedOrdersAreInactiveRatherThanExpired() {
        assertEquals(AlertTiming(AlertTimingState.INACTIVE), timing(order().copy(status = TaskStatus.DONE)))
        assertEquals(AlertTiming(AlertTimingState.INACTIVE), timing(order().copy(repeatCancelled = true)))
    }

    @Test fun foreverSeriesShowsTheNextOccurrenceAfterTodaysTriggerPassed() {
        val series = order().copy(repeatRule = RepeatRule(RepeatUnit.DAY))
        assertEquals(next("2026-10-26T01:30:00Z"), timing(series, at = Instant.parse("2026-10-25T02:00:00Z")))
    }

    @Test fun savedCompletedAndSkippedOccurrencesMoveTheNextReminderToTheDayAfterTomorrow() {
        val series = order().copy(repeatRule = RepeatRule(RepeatUnit.DAY))
        var tasks = RepeatChanges.toggleComplete(occurrenceId(series.id, day), listOf(series))
        tasks = RepeatChanges.deleteOccurrence(occurrenceId(series.id, day.plusDays(1)), tasks)
        assertEquals(next("2026-10-27T01:30:00Z"), timing(series, tasks))
    }

    @Test fun detachedCompletionStillSuppressesItsDateWhenTheSeriesRestarts() {
        val series = order().copy(repeatRule = RepeatRule(RepeatUnit.DAY))
        val completed = RepeatChanges.toggleComplete(occurrenceId(series.id, day), listOf(series))
        val stopped = RepeatChanges.saveSeries(series.copy(repeatRule = null), completed)
        val restarted = RepeatChanges.saveSeries(series, stopped)
        val history = restarted.single { it.id == occurrenceId(series.id, day) }
        assertNull(history.repeatSeriesId)
        assertEquals(TaskStatus.DONE, history.status)
        assertEquals(next("2026-10-26T01:30:00Z"), timing(series, restarted))
        assertEquals(upcomingAlerts(restarted, now, zone).first().triggerAtEpochMillis,
            timing(series, restarted).nextTriggerAtEpochMillis)
    }

    @Test fun detachedRecordThatBecameAnotherSeriesOnlySuppressesItsOriginalSlot() {
        val series = order().copy(repeatRule = RepeatRule(RepeatUnit.DAY))
        val detached = order().copy(id = occurrenceId(series.id, day), endMinute = 570,
            repeatRule = RepeatRule(RepeatUnit.DAY))
        val unrelated = order().copy(id = "other@repeat:$day", endMinute = 570,
            repeatRule = RepeatRule(RepeatUnit.DAY))
        assertEquals(next("2026-10-26T01:30:00Z"), timing(series, listOf(series, detached, unrelated)))
    }

    @Test fun draftReplacesSavedSeriesAndOtherOrdersCannotSupplyTheNextTime() {
        val saved = order().copy(repeatRule = RepeatRule(RepeatUnit.DAY))
        val draft = saved.copy(endMinute = 660)
        val unrelated = order().copy(id = "another", endMinute = 570)
        assertEquals(next("2026-10-25T02:30:00Z"), timing(draft, listOf(saved, unrelated)))
    }

    @Test fun finiteSeriesWithNoFutureReminderIsExpired() {
        val series = order().copy(repeatRule = RepeatRule(RepeatUnit.DAY, count = 1))
        assertEquals(AlertTiming(AlertTimingState.EXPIRED), timing(series, at = Instant.parse("2026-10-25T02:00:00Z")))
    }

    @Test fun finiteSeriesWithAllFutureOccurrencesCompletedOrSkippedIsInactive() {
        val series = order().copy(repeatRule = RepeatRule(RepeatUnit.DAY, count = 2))
        var tasks = RepeatChanges.toggleComplete(occurrenceId(series.id, day), listOf(series))
        tasks = RepeatChanges.deleteOccurrence(occurrenceId(series.id, day.plusDays(1)), tasks)
        assertEquals(AlertTiming(AlertTimingState.INACTIVE), timing(series, tasks))
    }

    @Test fun earliestRemainingOffsetWinsWhenAnotherOffsetHasExpired() {
        val task = order().copy(alertSettings = AlertSettings(listOf(OrderAlert(minutesBefore = 120), OrderAlert(minutesBefore = 5))))
        assertEquals(next("2026-10-25T01:55:00Z"), timing(task))
    }
}
