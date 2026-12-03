package com.toastcalendar.app.data

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ScheduleRangeTest {
    private val first = LocalDate.of(2026, 10, 15)
    private fun capture() = ToastTask(id = "task", title = "跨天订单", createdAt = 42, notes = "保留备注")
    private fun invalid(task: ToastTask) {
        try { TaskRules.validate(task, emptyList()); fail("Expected invalid schedule: $task") }
        catch (_: IllegalArgumentException) { }
    }

    @Test fun optionalDateAndStartDoNotInventAnEndOrChangeUnsetAttributes() {
        val undated = TaskRules.saveTask(capture(), emptyList()).single()
        assertFalse(undated.isScheduled)
        assertNull(undated.scheduleSlice(first))
        val dated = TaskRules.saveTask(capture().copy(scheduleDate = first), emptyList()).single()
        assertTrue(dated.isScheduled)
        assertTrue(dated.isDateOnly)
        assertFalse(dated.allDay)
        assertNull(dated.startMinute)
        assertNull(dated.endMinute)
        val marker = TaskRules.saveTask(capture().copy(scheduleDate = first, startMinute = 540), emptyList()).single()
        assertTrue(marker.isScheduled)
        assertFalse(marker.isDateOnly)
        assertNull(marker.endMinute)
        assertNull(marker.scheduleEndDate)
        assertNull(marker.quantity)
        assertNull(marker.bake)
        assertNull(marker.urgency)
        assertEquals(0, marker.durationMinutes)
        assertTrue(marker.scheduleSlice(first)!!.isStartMarker)
        assertNull(marker.scheduleSlice(first)!!.endMinute)
        assertNull(marker.scheduleSlice(first.plusDays(1)))
    }

    @Test fun dateOnlyRangeIncludesBothDatesWithoutExpandingAllDays() {
        val task = capture().copy(scheduleDate = first, scheduleEndDate = first.plusYears(20))
        TaskRules.validate(task, emptyList())
        assertEquals(first.plusYears(20), task.lastScheduledDate)
        assertNull(task.scheduleSlice(first.minusDays(1)))
        assertNull(task.scheduleSlice(first.plusYears(20).plusDays(1)))
        val start = task.scheduleSlice(first)!!
        assertNull(start.startMinute)
        assertNull(start.endMinute)
        assertFalse(start.continuesBefore)
        assertTrue(start.continuesAfter)
        val middle = task.scheduleSlice(first.plusYears(10))!!
        assertTrue(middle.continuesBefore && middle.continuesAfter)
        val end = task.scheduleSlice(first.plusYears(20))!!
        assertTrue(end.continuesBefore)
        assertFalse(end.continuesAfter)
    }

    @Test fun overnightRangeSplitsAtMidnightAndRetainsOneTaskIdentity() {
        val task = capture().copy(scheduleDate = first, startMinute = 1380,
            scheduleEndDate = first.plusDays(1), endMinute = 120)
        TaskRules.validate(task, emptyList())
        assertEquals(180, task.durationMinutes)
        val start = task.scheduleSlice(first)!!
        val end = task.scheduleSlice(first.plusDays(1))!!
        assertSame(task, start.task)
        assertSame(task, end.task)
        assertEquals(1380, start.startMinute)
        assertEquals(1440, start.endMinute)
        assertFalse(start.continuesBefore)
        assertTrue(start.continuesAfter)
        assertEquals(0, end.startMinute)
        assertEquals(120, end.endMinute)
        assertTrue(end.continuesBefore)
        assertFalse(end.continuesAfter)
        assertNull(task.scheduleSlice(first.minusDays(1)))
        assertNull(task.scheduleSlice(first.plusDays(2)))
    }

    @Test fun midnightRepresentationsCoverTheSameDayAndDoNotCreateAnEmptyFollowingSlice() {
        val old = capture().copy(scheduleDate = first, startMinute = 1380, endMinute = 1440, deadline = first)
        val midnight = old.copy(scheduleEndDate = first.plusDays(1), endMinute = 0)
        listOf(old, midnight).forEach { task ->
            TaskRules.validate(task, emptyList())
            assertEquals(60, task.durationMinutes)
            assertEquals(first, task.lastScheduledDate)
            assertFalse(task.scheduleSlice(first)!!.continuesAfter)
            assertNull(task.scheduleSlice(first.plusDays(1)))
            assertFalse(task.overlapsScheduleRange(first.plusDays(1), first.plusDays(1)))
        }
    }

    @Test fun multipleDayTimedRangeShowsFullMiddleDaysAndUsesActualDuration() {
        val task = capture().copy(scheduleDate = first, startMinute = 1380,
            scheduleEndDate = first.plusDays(2), endMinute = 120, quantity = 1)
        TaskRules.validate(task, emptyList())
        assertEquals(1620, task.durationMinutes)
        val middle = task.scheduleSlice(first.plusDays(1))!!
        assertEquals(0, middle.startMinute)
        assertEquals(1440, middle.endMinute)
        assertTrue(middle.continuesBefore && middle.continuesAfter)
    }

    @Test fun invalidPartialAndReversedSchedulesCannotBeSaved() {
        val task = capture()
        listOf(
            task.copy(scheduleEndDate = first),
            task.copy(startMinute = 540),
            task.copy(scheduleDate = first, endMinute = 600),
            task.copy(scheduleDate = first, startMinute = 540, scheduleEndDate = first.plusDays(1)),
            task.copy(scheduleDate = first, scheduleEndDate = first.minusDays(1)),
            task.copy(scheduleDate = first, startMinute = -1),
            task.copy(scheduleDate = first, startMinute = 1440),
            task.copy(scheduleDate = first, startMinute = 540, endMinute = -1),
            task.copy(scheduleDate = first, startMinute = 540, endMinute = 1441),
            task.copy(scheduleDate = first, startMinute = 540, endMinute = 540),
            task.copy(scheduleDate = first, startMinute = 540, endMinute = 0),
            task.copy(scheduleDate = first, allDay = true, startMinute = 540),
        ).forEach(::invalid)
    }

    @Test fun finalCoveredDayMustRespectDeadlineWhileMidnightRemainsThePreviousDay() {
        val task = capture().copy(scheduleDate = first, startMinute = 1380, scheduleEndDate = first.plusDays(1), endMinute = 30)
        invalid(task.copy(deadline = first))
        TaskRules.validate(task.copy(deadline = first.plusDays(1)), emptyList())
        TaskRules.validate(task.copy(endMinute = 0, deadline = first), emptyList())
        invalid(capture().copy(scheduleDate = first, scheduleEndDate = first.plusDays(2), deadline = first.plusDays(1)))
    }

    @Test fun overlappingFiltersFindOrdersThatStartedInAPreviousMonth() {
        val start = LocalDate.of(2026, 9, 30)
        val span = capture().copy(scheduleDate = start, startMinute = 1380, scheduleEndDate = start.plusDays(2), endMinute = 120)
        assertTrue(span.overlapsScheduleRange(start.plusDays(1), start.plusDays(1)))
        assertFalse(span.overlapsScheduleRange(start.plusDays(3), start.plusDays(3)))
        assertFalse(span.overlapsScheduleRange(start.plusDays(2), start))
        assertEquals(listOf(span), TaskRules.filterByDate(listOf(span), "本月", start.plusDays(1)))
        assertEquals(listOf(span), TaskRules.filterByDate(listOf(span), "今天", start.plusDays(1)))
        val last = capture().copy(scheduleDate = LocalDate.MAX, allDay = true)
        assertTrue(last.overlapsScheduleRange(LocalDate.MAX, LocalDate.MAX))
    }

    @Test fun shiftingWholeRangePreservesDurationAndOptionalFields() {
        val task = capture().copy(scheduleDate = first, startMinute = 1380, scheduleEndDate = first.plusDays(2), endMinute = 120)
        val moved = task.shiftScheduleTo(first.plusDays(5), 1410)
        assertEquals(first.plusDays(5), moved.scheduleDate)
        assertEquals(first.plusDays(7), moved.scheduleEndDate)
        assertEquals(1410, moved.startMinute)
        assertEquals(150, moved.endMinute)
        assertEquals(task.scheduledDurationMinutes, moved.scheduledDurationMinutes)
        assertEquals(task.copy(scheduleDate = moved.scheduleDate, scheduleEndDate = moved.scheduleEndDate,
            startMinute = moved.startMinute, endMinute = moved.endMinute), moved)
        assertNull(moved.quantity)
        assertNull(moved.bake)
        assertNull(moved.urgency)
    }

    @Test fun movingSingleDayRangeAcrossMidnightCreatesTheRequiredEndDate() {
        val task = capture().copy(scheduleDate = first, startMinute = 540, endMinute = 660)
        val moved = task.shiftScheduleTo(first, 1380)
        assertEquals(first.plusDays(1), moved.scheduleEndDate)
        assertEquals(60, moved.endMinute)
        assertEquals(120, moved.durationMinutes)
        val stillSingleDay = task.shiftScheduleTo(first.plusDays(1), 600)
        assertNull(stillSingleDay.scheduleEndDate)
        assertEquals(720, stillSingleDay.endMinute)
    }

    @Test fun dateShiftPreservesLegacyMidnightEncodingAndMarkerNullEnd() {
        listOf(
            capture().copy(scheduleDate = first, startMinute = 1380, endMinute = 1440),
            capture().copy(scheduleDate = first, startMinute = 1380, scheduleEndDate = first.plusDays(1), endMinute = 0),
        ).forEach { task ->
            val moved = task.shiftScheduleTo(first.plusDays(4))
            assertEquals(task.endMinute, moved.endMinute)
            assertEquals(task.scheduleEndDate?.plusDays(4), moved.scheduleEndDate)
            assertEquals(task.scheduledDurationMinutes, moved.scheduledDurationMinutes)
        }
        val marker = capture().copy(scheduleDate = first, startMinute = 540)
        assertEquals(marker.copy(scheduleDate = first.plusDays(2), startMinute = 600), marker.shiftScheduleTo(first.plusDays(2), 600))
        val dateOnly = capture().copy(scheduleDate = first, scheduleEndDate = first.plusDays(3))
        assertEquals(dateOnly.copy(scheduleDate = first.plusDays(4), scheduleEndDate = first.plusDays(7)), dateOnly.shiftScheduleTo(first.plusDays(4)))
    }

    @Test fun postponingCrossDayOrderMovesTheEntireRangeAndKeepsItsDeadline() {
        val task = capture().copy(scheduleDate = first, startMinute = 1380,
            scheduleEndDate = first.plusDays(2), endMinute = 120, deadline = first.plusDays(10))
        val result = postponeOrder(task.id, listOf(task), first, first.plusDays(3)).single()
        assertEquals(task.copy(scheduleDate = first.plusDays(3), scheduleEndDate = first.plusDays(5)), result)
        try { postponeOrder(task.id, listOf(task), first, first.plusDays(9)); fail("Range end must respect deadline") }
        catch (error: IllegalArgumentException) { assertEquals("结束日期不能晚于截止日期", error.message) }
        assertEquals(first.plusDays(2), task.scheduleEndDate)
    }

    @Test fun durationDoesNotOverflowForVeryLongSchedules() {
        val task = capture().copy(scheduleDate = LocalDate.MIN, startMinute = 0,
            scheduleEndDate = LocalDate.MAX, endMinute = 1440)
        TaskRules.validate(task, emptyList())
        assertEquals(Int.MAX_VALUE, task.durationMinutes)
        assertTrue(task.scheduledDurationMinutes!! > Int.MAX_VALUE)
    }

    @Test fun recommendationsAvoidTheContinuationOfAnOrderThatStartedYesterday() {
        val request = capture().copy(id = "request", quantity = 1, bake = Bake.LIGHT, urgency = Urgency.TODAY)
        val busy = capture().copy(scheduleDate = first.minusDays(1), startMinute = 1380, scheduleEndDate = first, endMinute = 120)
        val heat = listOf(FurnaceSlot(date = first, startMinute = 60, endMinute = 240, level = FurnaceLevel.LOW))
        val suggestions = TaskRules.recommend(request, listOf(busy), heat, first.atStartOfDay())
        assertEquals(listOf(120, 180), suggestions.map { it.startMinute })
    }

    @Test fun dateOnlyRangeBlocksEachIncludedDayButStartMarkerDoesNotInventBusyTime() {
        val request = capture().copy(id = "request", quantity = 1, bake = Bake.LIGHT, urgency = Urgency.TODAY)
        val heat = listOf(FurnaceSlot(date = first, startMinute = 60, endMinute = 120, level = FurnaceLevel.LOW))
        val range = capture().copy(scheduleDate = first.minusDays(1), scheduleEndDate = first.plusDays(1))
        assertTrue(TaskRules.recommend(request, listOf(range), heat, first.atStartOfDay()).isEmpty())
        val marker = capture().copy(scheduleDate = first, startMinute = 60, quantity = 4)
        assertEquals(60, TaskRules.recommend(request, listOf(marker), heat, first.atStartOfDay()).single().startMinute)
        assertNull(marker.endMinute)
    }

    @Test fun midnightEndpointDoesNotBlockTheFollowingDaysRecommendations() {
        val request = capture().copy(id = "request", quantity = 1, bake = Bake.LIGHT, urgency = Urgency.TODAY)
        val heat = listOf(FurnaceSlot(date = first, startMinute = 0, endMinute = 60, level = FurnaceLevel.LOW))
        val previous = capture().copy(scheduleDate = first.minusDays(1), startMinute = 1380, scheduleEndDate = first, endMinute = 0)
        assertEquals(0, TaskRules.recommend(request, listOf(previous), heat, first.atStartOfDay()).single().startMinute)
    }

    @Test fun longExplicitRangeDoesNotBecomeAShortQuantityBasedRecommendation() {
        val request = capture().copy(scheduleDate = first, startMinute = 1380, scheduleEndDate = first.plusDays(2),
            endMinute = 120, quantity = 1, bake = Bake.LIGHT)
        val heat = listOf(FurnaceSlot(startMinute = 0, endMinute = 1440, level = FurnaceLevel.LOW))
        assertTrue(TaskRules.recommend(request, emptyList(), heat, first.atStartOfDay()).isEmpty())
    }
}
