package com.toastcalendar.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class AlertsTest {
    private val utc = ZoneId.of("UTC")
    private val day = LocalDate.of(2026, 10, 21)
    private val now = Instant.parse("2026-10-21T08:00:00Z")
    private fun order(settings: AlertSettings? = AlertSettings()) = ToastTask(
        id = "order", title = "提醒订单", scheduleDate = day, startMinute = 540, endMinute = 600,
        deadline = day.plusDays(2), alertSettings = settings,
    )
    private fun series(alerts: List<OrderAlert> = listOf(OrderAlert()), rule: RepeatRule = RepeatRule(RepeatUnit.DAY)) =
        order(AlertSettings(alerts)).copy(id = "series", repeatRule = rule)
    private fun plan(task: ToastTask, time: Instant = now, zone: ZoneId = utc) = upcomingAlerts(listOf(task), time, zone)

    @Test fun newSettingsDefaultToThirtyMinutesBeforeAndDateOnly2359() {
        assertEquals(listOf(OrderAlert(AlertAnchor.AUTO, 30)), AlertSettings().alerts)
        assertEquals(1439, AlertSettings().dateOnlyMinute)
        assertEquals(Instant.parse("2026-10-21T09:30:00Z").toEpochMilli(), plan(order()).single().triggerAtEpochMillis)
    }

    @Test fun legacyNullAndExplicitlyEmptySettingsStayQuiet() {
        assertTrue(plan(order(null)).isEmpty())
        assertTrue(plan(order(AlertSettings(emptyList()))).isEmpty())
    }

    @Test fun autoUsesActualEndBeforeDeadlineAndExplicitAnchorsRemainIndependent() {
        val task = order(AlertSettings(listOf(OrderAlert(), OrderAlert(AlertAnchor.DEADLINE, 0))))
        val alerts = plan(task)
        assertEquals(listOf(AlertAnchor.END, AlertAnchor.DEADLINE), alerts.map { it.anchor })
        assertEquals(Instant.parse("2026-10-23T23:59:00Z").toEpochMilli(), alerts.last().triggerAtEpochMillis)
    }

    @Test fun startOnlyDoesNotInventAnEndAndAutoFallsBackToDeadline() {
        val task = order().copy(endMinute = null)
        assertNull(alertEventTime(task, AlertAnchor.END, zone = utc))
        assertEquals(AlertAnchor.DEADLINE, plan(task).single().anchor)
        assertTrue(plan(task.copy(deadline = null)).isEmpty())
    }

    @Test fun dateOnlyEndIsExplicitAndUsesTheChosenDateMinute() {
        val task = order().copy(startMinute = null, endMinute = null, allDay = true, scheduleEndDate = day.plusDays(1))
        assertEquals(Instant.parse("2026-10-22T23:59:00Z"), alertEventTime(task, AlertAnchor.END, zone = utc)?.toInstant())
        val adjusted = task.copy(alertSettings = AlertSettings(dateOnlyMinute = 540))
        assertEquals(Instant.parse("2026-10-22T08:30:00Z").toEpochMilli(), plan(adjusted).single().triggerAtEpochMillis)
        assertNull(alertEventTime(task.copy(scheduleEndDate = null), AlertAnchor.END, zone = utc))
    }

    @Test fun crossDayAnd2400EndpointsNormalizeToTheRealEndInstant() {
        val cross = order().copy(startMinute = 1320, scheduleEndDate = day.plusDays(1), endMinute = 60)
        assertEquals(Instant.parse("2026-10-22T00:30:00Z").toEpochMilli(), plan(cross).single().triggerAtEpochMillis)
        assertEquals(Instant.parse("2026-10-22T00:00:00Z"), alertEventTime(order().copy(endMinute = 1440), AlertAnchor.END, zone = utc)?.toInstant())
        assertEquals(Instant.parse("2026-10-22T00:00:00Z"), alertEventTime(cross.copy(endMinute = 0), AlertAnchor.END, zone = utc)?.toInstant())
    }

    @Test fun completedCancelledAndPastRemindersDoNotFireOnRestart() {
        assertTrue(plan(order().copy(status = TaskStatus.DONE)).isEmpty())
        assertTrue(plan(order().copy(repeatCancelled = true)).isEmpty())
        assertTrue(plan(order(), Instant.parse("2026-10-21T09:30:00Z")).isEmpty())
        assertTrue(plan(order(), Instant.parse("2026-10-22T09:30:00Z")).isEmpty())
    }

    @Test fun duplicateSourceSettingsAndAutoAliasesOnlyProduceOneRealReminder() {
        val task = order(AlertSettings(listOf(OrderAlert(), OrderAlert(), OrderAlert(AlertAnchor.END, 30))))
        assertEquals(2, task.alertSettings!!.normalized().alerts.size)
        assertEquals(1, plan(task).size)
    }

    @Test fun multipleOffsetsHaveStableIndependentKeysAndFollowTimeChanges() {
        val task = order(AlertSettings(listOf(OrderAlert(minutesBefore = 0), OrderAlert(minutesBefore = 5), OrderAlert(minutesBefore = 60))))
        val alerts = plan(task)
        assertEquals(listOf(60L, 5L, 0L), alerts.map { it.minutesBefore })
        assertEquals(3, alerts.map { it.key }.distinct().size)
        val changed = plan(task.copy(endMinute = 660))
        assertEquals(alerts.map { it.key }, changed.map { it.key })
        assertEquals(3_600_000L, changed.first().triggerAtEpochMillis - alerts.first().triggerAtEpochMillis)
    }

    @Test fun validationRejectsNegativeOverflowAndInvalidDateMinutesWithoutArbitraryCountLimits() {
        assertNotNull(validateAlertSettings(AlertSettings(listOf(OrderAlert(minutesBefore = -1)))))
        assertNotNull(validateAlertSettings(AlertSettings(listOf(OrderAlert(minutesBefore = Long.MAX_VALUE)))))
        assertNotNull(validateAlertSettings(AlertSettings(dateOnlyMinute = -1)))
        assertNotNull(validateAlertSettings(AlertSettings(dateOnlyMinute = 1440)))
        assertNull(validateAlertSettings(AlertSettings((0L..10_000L).map { OrderAlert(minutesBefore = it) })))
        assertEquals(10_001, AlertSettings((0L..10_000L).map { OrderAlert(minutesBefore = it) }).normalized().alerts.size)
    }

    @Test fun invalidSettingsCannotBePersistedThroughBusinessRules() {
        try {
            TaskRules.saveTask(order(AlertSettings(listOf(OrderAlert(minutesBefore = -5)))), emptyList())
            fail("Invalid settings must fail before a database write")
        } catch (_: IllegalArgumentException) { }
        val saved = TaskRules.saveTask(order(AlertSettings(listOf(OrderAlert(), OrderAlert()))), emptyList()).single()
        assertEquals(1, saved.alertSettings!!.alerts.size)
    }

    @Test fun foreverSeriesCreatesOneNextAlertPerOffsetWithoutExpandingFutureRows() {
        val source = series(listOf(OrderAlert(minutesBefore = 30), OrderAlert(minutesBefore = 1440)))
        val planned = plan(source)
        assertEquals(2, planned.size)
        assertEquals(occurrenceId(source.id, day), planned.first { it.minutesBefore == 30L }.taskId)
        assertEquals(occurrenceId(source.id, day.plusDays(1)), planned.first { it.minutesBefore == 1440L }.taskId)
        assertEquals(2, upcomingAlerts(listOf(source), Instant.parse("2226-10-21T08:00:00Z"), utc).size)
    }

    @Test fun firingTimeAdvancesToTheFollowingUntouchedOccurrence() {
        val source = series()
        val first = plan(source).single()
        val second = plan(source, Instant.ofEpochMilli(first.triggerAtEpochMillis)).single()
        assertEquals(occurrenceId(source.id, day.plusDays(1)), second.taskId)
        assertEquals(86_400_000L, second.triggerAtEpochMillis - first.triggerAtEpochMillis)
    }

    @Test fun completedSkippedAndMovedOriginalSlotsAreSuppressedAndMovedExceptionIsKept() {
        val source = series()
        var tasks = RepeatChanges.toggleComplete(occurrenceId(source.id, day), listOf(source))
        tasks = RepeatChanges.deleteOccurrence(occurrenceId(source.id, day.plusDays(1)), tasks)
        val thirdId = occurrenceId(source.id, day.plusDays(2))
        val moved = resolveOccurrence(tasks, thirdId)!!.shiftScheduleTo(day.plusDays(8), 540).copy(deadline = day.plusDays(10))
        tasks = RepeatChanges.save(moved, tasks)
        val planned = upcomingAlerts(tasks, now, utc)
        assertEquals(2, planned.size)
        assertEquals(occurrenceId(source.id, day.plusDays(3)), planned.first().taskId)
        assertEquals(thirdId, planned.last().taskId)
        assertEquals(Instant.parse("2026-10-29T09:30:00Z").toEpochMilli(), planned.last().triggerAtEpochMillis)
    }

    @Test fun editedSingleOccurrenceCanHaveItsOwnOrExplicitlyNoReminders() {
        val source = series()
        val first = resolveOccurrence(listOf(source), occurrenceId(source.id, day))!!
        val none = RepeatChanges.save(first.copy(alertSettings = AlertSettings(emptyList())), listOf(source))
        assertEquals(occurrenceId(source.id, day.plusDays(1)), upcomingAlerts(none, now, utc).single().taskId)
        val custom = RepeatChanges.save(first.copy(alertSettings = AlertSettings(listOf(OrderAlert(minutesBefore = 5)))), listOf(source))
        val alerts = upcomingAlerts(custom, now, utc)
        assertEquals(2, alerts.size)
        assertEquals(5L, alerts.first().minutesBefore)
        assertEquals(30L, alerts.last().minutesBefore)
    }

    @Test fun finiteCountAndUntilStopAndHistoricalExceptionsSurviveRuleEdits() {
        val source = series(rule = RepeatRule(RepeatUnit.DAY, count = 1))
        assertEquals(1, plan(source).size)
        assertTrue(plan(source, Instant.parse("2026-10-22T08:00:00Z")).isEmpty())
        assertTrue(plan(source.copy(repeatRule = RepeatRule(RepeatUnit.DAY, untilDate = day)), Instant.parse("2026-10-22T08:00:00Z")).isEmpty())
        val edited = resolveOccurrence(listOf(source), occurrenceId(source.id, day))!!.copy(notes = "保留提醒")
        val tasks = RepeatChanges.save(edited, listOf(source))
        val changed = RepeatChanges.saveSeries(source.copy(scheduleDate = day.plusDays(1)), tasks)
        assertEquals(2, upcomingAlerts(changed, now, utc).size)
    }

    @Test fun deadlineOffsetAndLongCrossDaySpanAreUsedForDirectSeeking() {
        val first = LocalDate.of(2000, 1, 1)
        val source = series().copy(scheduleDate = first, scheduleEndDate = first.plusDays(400), deadline = first.plusDays(500))
        val planned = plan(source).single()
        assertEquals(occurrenceId(source.id, day.minusDays(400)), planned.taskId)
        val deadline = source.copy(alertSettings = AlertSettings(listOf(OrderAlert(AlertAnchor.DEADLINE, 10_080))))
        assertEquals(occurrenceId(source.id, day.minusDays(493)), plan(deadline).single().taskId)
    }

    @Test fun largeLeadTimesSeekForwardWithoutTruncatingAtAHorizon() {
        val source = series(listOf(OrderAlert(minutesBefore = 525_600_000)))
        val planned = plan(source).single()
        assertTrue(planned.taskId.endsWith("3026-02-21"))
        assertTrue(planned.triggerAtEpochMillis > now.toEpochMilli())
        assertTrue(plan(source.copy(alertSettings = AlertSettings(listOf(OrderAlert(minutesBefore = Long.MAX_VALUE))))).isEmpty())
    }

    @Test fun monthlyAndLeapYearRulesRetainOriginalCalendarAnchors() {
        val source = series(rule = RepeatRule(RepeatUnit.MONTH)).copy(scheduleDate = LocalDate.of(2026, 1, 31), deadline = null)
        val february = plan(source, Instant.parse("2026-02-01T00:00:00Z")).single()
        assertEquals(occurrenceId(source.id, LocalDate.of(2026, 2, 28)), february.taskId)
        val yearly = source.copy(scheduleDate = LocalDate.of(2024, 2, 29), repeatRule = RepeatRule(RepeatUnit.YEAR))
        assertEquals(occurrenceId(yearly.id, LocalDate.of(2027, 2, 28)), plan(yearly).single().taskId)
    }

    @Test fun springGapResolvesToARealInstantAndLeadTimeIsElapsedMinutes() {
        val zone = ZoneId.of("America/New_York")
        val source = series().copy(scheduleDate = LocalDate.of(2026, 3, 8), startMinute = 60, endMinute = 150, deadline = null)
        val planned = plan(source, Instant.parse("2026-03-08T05:00:00Z"), zone).single()
        assertEquals(Instant.parse("2026-03-08T07:30:00Z").toEpochMilli(), planned.eventAtEpochMillis)
        assertEquals(Instant.parse("2026-03-08T07:00:00Z").toEpochMilli(), planned.triggerAtEpochMillis)
    }

    @Test fun autumnOverlapUsesOneUnambiguousEventAndNextDayUsesNewOffset() {
        val zone = ZoneId.of("America/New_York")
        val source = series().copy(scheduleDate = LocalDate.of(2026, 11, 1), startMinute = 0, endMinute = 90, deadline = null)
        val first = plan(source, Instant.parse("2026-11-01T04:00:00Z"), zone).single()
        assertEquals(Instant.parse("2026-11-01T05:00:00Z").toEpochMilli(), first.triggerAtEpochMillis)
        val following = plan(source, Instant.ofEpochMilli(first.triggerAtEpochMillis), zone).single()
        assertEquals(Instant.parse("2026-11-02T06:00:00Z").toEpochMilli(), following.triggerAtEpochMillis)
    }

    @Test fun aSkippedLocalCalendarDayDoesNotHideItsFutureShiftedEvent() {
        val zone = ZoneId.of("Pacific/Apia")
        val source = series(rule = RepeatRule(RepeatUnit.DAY, count = 1)).copy(
            scheduleDate = LocalDate.of(2011, 12, 30), startMinute = 540, endMinute = 600, deadline = null,
        )
        val planned = plan(source, Instant.parse("2011-12-30T12:00:00Z"), zone).single()
        assertEquals(Instant.parse("2011-12-30T19:30:00Z").toEpochMilli(), planned.triggerAtEpochMillis)
    }

    @Test fun extremeDatesAndAdvanceAmountsNeverOverflowOrHang() {
        val source = series().copy(scheduleDate = LocalDate.MAX, deadline = null, endMinute = 1440)
        assertTrue(plan(source).isEmpty())
        val extreme = series(listOf(OrderAlert(minutesBefore = Long.MAX_VALUE / 60_000)))
        assertTrue(plan(extreme, Instant.MAX).isEmpty())
        assertNull(alertEventTime(order(), AlertAnchor.END, dateOnlyMinute = 1440, zone = utc))
    }
}
