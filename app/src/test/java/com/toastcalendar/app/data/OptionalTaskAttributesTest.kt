package com.toastcalendar.app.data

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class OptionalTaskAttributesTest {
    private val today = LocalDate.of(2026, 9, 22)
    private fun capture() = ToastTask(id = "capture", title = "随手记下的想法", createdAt = 10L)
    private fun oneHour(date: LocalDate) = FurnaceSlot(
        date = date, startMinute = 540, endMinute = 600, level = FurnaceLevel.LOW,
    )
    private fun request(urgency: Urgency?) = capture().copy(quantity = 1, bake = Bake.LIGHT, urgency = urgency)

    @Test fun titleOnlyCaptureSavesWithoutInventingAttributesOrSchedule() {
        val result = TaskRules.saveTask(capture().copy(title = "  随手记下的想法  "), emptyList()).single()
        assertEquals("随手记下的想法", result.title)
        assertNull(result.quantity)
        assertNull(result.bake)
        assertNull(result.urgency)
        assertNull(result.scheduleDate)
        assertEquals(TaskStatus.PENDING, result.status)
        assertEquals(0, result.durationMinutes)
        assertFalse(result.isScheduled)
    }

    @Test fun clearingOptionalAttributesPreservesIdentityHierarchyDatesAndNotes() {
        val parent = ToastTask(id = "parent", title = "项目")
        val original = request(Urgency.YEAR).copy(
            parentId = parent.id, notes = "需要保留的备注", deadline = today.plusDays(3),
            scheduleDate = today, startMinute = 540, endMinute = 630,
            status = TaskStatus.IN_PROGRESS,
        )
        val cleared = original.copy(quantity = null, bake = null, urgency = null)
        val saved = TaskRules.saveTask(cleared, listOf(parent, original)).last()
        assertEquals(cleared, saved)
        assertEquals(90, saved.durationMinutes)
    }

    @Test fun optionalQuantityStillRejectsZeroAndNegativeEstimates() {
        listOf(0, -1).forEach { quantity ->
            try {
                TaskRules.saveTask(capture().copy(quantity = quantity), emptyList())
                fail("A supplied estimate must remain positive")
            } catch (_: IllegalArgumentException) { }
        }
        TaskRules.validate(capture(), emptyList())
        TaskRules.validate(capture().copy(quantity = 6), emptyList())
    }

    @Test fun recommendationsRequireBakeAndKnownDurationButNotUrgency() {
        val slots = listOf(oneHour(today))
        val now = today.atTime(8, 0)
        assertTrue(TaskRules.recommend(capture(), emptyList(), slots, now).isEmpty())
        assertTrue(TaskRules.recommend(capture().copy(quantity = 1), emptyList(), slots, now).isEmpty())
        assertTrue(TaskRules.recommend(capture().copy(bake = Bake.LIGHT), emptyList(), slots, now).isEmpty())
        assertEquals(540, TaskRules.recommend(request(null), emptyList(), slots, now).single().startMinute)
        FurnaceLevel.entries.forEach { assertFalse(TaskRules.fits(null, it)) }
    }

    @Test fun actualScheduledDurationCanDriveRecommendationsWithoutQuantity() {
        val task = capture().copy(bake = Bake.LIGHT, scheduleDate = today, startMinute = 480, endMinute = 510)
        val slots = listOf(FurnaceSlot(date = today, startMinute = 600, endMinute = 630, level = FurnaceLevel.LOW))
        val result = TaskRules.recommend(task, listOf(task), slots, today.atTime(9, 0)).single()
        assertEquals(600, result.startMinute)
        assertEquals(630, result.endMinute)
        assertNull(task.quantity)
    }

    @Test fun unclassifiedRecommendationsSearchFourteenDaysWithoutChangingStoredUrgency() {
        val task = request(null)
        val slots = listOf(oneHour(today.plusDays(13)), oneHour(today.plusDays(14)))
        val result = TaskRules.recommend(task, emptyList(), slots, today.atStartOfDay())
        assertEquals(listOf(today.plusDays(13)), result.map { it.date })
        assertEquals(result, TaskRules.recommend(task.copy(urgency = Urgency.LATER), emptyList(), slots, today.atStartOfDay()))
        assertNull(task.urgency)
    }

    @Test fun monthRecommendationsIncludeLeapMonthEndAndExcludeNextMonth() {
        val first = LocalDate.of(2028, 2, 1)
        val last = LocalDate.of(2028, 2, 29)
        val result = TaskRules.recommend(request(Urgency.MONTH), emptyList(),
            listOf(oneHour(last), oneHour(last.plusDays(1))), first.atStartOfDay())
        assertEquals(listOf(last), result.map { it.date })
    }

    @Test fun yearRecommendationsReachDecemberButNeverEnterNextYear() {
        val first = LocalDate.of(2026, 1, 1)
        val last = LocalDate.of(2026, 12, 31)
        val result = TaskRules.recommend(request(Urgency.YEAR), emptyList(),
            listOf(oneHour(last), oneHour(last.plusDays(1))), first.atStartOfDay())
        assertEquals(listOf(last), result.map { it.date })
    }

    @Test fun explicitDeadlineStillBoundsMonthYearAndUnclassifiedRecommendations() {
        val deadline = today.plusDays(2)
        val slots = listOf(oneHour(deadline), oneHour(deadline.plusDays(1)))
        listOf(Urgency.MONTH, Urgency.YEAR, null).forEach { urgency ->
            val result = TaskRules.recommend(request(urgency).copy(deadline = deadline), emptyList(), slots, today.atStartOfDay())
            assertEquals(listOf(deadline), result.map { it.date })
            assertTrue(TaskRules.recommend(request(urgency).copy(deadline = today.minusDays(1)), emptyList(), slots, today.atStartOfDay()).isEmpty())
        }
    }

    @Test fun undatedQuickCaptureStaysVisibleAcrossDateFiltersButRealDatesStillApply() {
        val capture = capture()
        val dated = capture.copy(id = "dated", deadline = today.plusDays(1))
        listOf("今天", "本周", "本月", "今年", "全部").forEach { range ->
            assertTrue(TaskRules.filterByDate(listOf(capture, dated), range, today).contains(capture))
        }
        assertEquals(listOf(capture), TaskRules.filterByDate(listOf(capture, dated), "今天", today))
    }

    @Test fun monthAndYearUrgenciesHaveCalendarBucketsWithoutInventingDates() {
        val month = capture().copy(id = "month", urgency = Urgency.MONTH)
        val year = capture().copy(id = "year", urgency = Urgency.YEAR)
        val tasks = listOf(month, year)
        assertTrue(TaskRules.filterByDate(tasks, "今天", today).isEmpty())
        assertTrue(TaskRules.filterByDate(tasks, "本周", today).isEmpty())
        assertEquals(listOf(month), TaskRules.filterByDate(tasks, "本月", today))
        assertEquals(tasks, TaskRules.filterByDate(tasks, "今年", today))
        assertTrue(tasks.all { it.deadline == null && it.scheduleDate == null })
    }
}
