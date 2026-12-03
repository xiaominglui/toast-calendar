package com.toastcalendar.app.data

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class PostponeOrderTest {
    private val today = LocalDate.of(2026, 9, 10)

    @Test fun postponingScheduledOrderPreservesUnsetAndLongTermUrgency() {
        listOf(null to null, Urgency.MONTH to Urgency.MONTH, Urgency.YEAR to Urgency.YEAR,
            Urgency.TODAY to Urgency.WEEK, Urgency.WEEK to Urgency.WEEK, Urgency.LATER to Urgency.WEEK).forEach { (before, after) ->
            val task = ToastTask(id = "scheduled", title = "保留原来的紧急程度", urgency = before,
                scheduleDate = today, startMinute = 540, endMinute = 600, deadline = today.plusDays(10),
                status = TaskStatus.IN_PROGRESS, notes = "备注不变")
            val result = postponeOrder(task.id, listOf(task), today, targetDate = today.plusDays(2)).single()
            assertEquals(task.copy(scheduleDate = today.plusDays(2), urgency = after), result)
            assertNull(result.quantity)
            assertNull(result.bake)
        }
    }

    @Test fun postponingUnscheduledOrderPreservesUnsetAndLongTermUrgency() {
        listOf(null to null, Urgency.MONTH to Urgency.MONTH, Urgency.YEAR to Urgency.YEAR,
            Urgency.TODAY to Urgency.WEEK, Urgency.WEEK to Urgency.WEEK, Urgency.LATER to Urgency.WEEK).forEach { (before, after) ->
            val task = ToastTask(id = "inbox", title = "随手记录", urgency = before, notes = "备注不变")
            val result = postponeOrder(task.id, listOf(task), today, targetDate = today.plusDays(2)).single()
            assertEquals(task.copy(deadline = today.plusDays(2), urgency = after), result)
            assertNull(result.quantity)
            assertNull(result.bake)
            assertFalse(result.isScheduled)
        }
    }

    @Test fun scheduledTaskMovesExactlyOneDayAndPreservesDeadlineAndTime() {
        val task = ToastTask(id = "planned", title = "交稿", status = TaskStatus.IN_PROGRESS,
            scheduleDate = today.plusDays(5), startMinute = 540, endMinute = 600, deadline = today.plusDays(10))
        val result = postponeOrder(task.id, listOf(task), today).single()
        assertEquals(today.plusDays(6), result.scheduleDate)
        assertEquals(task.deadline, result.deadline)
        assertEquals(task.startMinute, result.startMinute)
        assertEquals(task.endMinute, result.endMinute)
        assertEquals(TaskStatus.IN_PROGRESS, result.status)
    }

    @Test fun movingPastDeadlineFailsWithoutChangingOriginalCommitment() {
        val task = ToastTask(id = "due", title = "今天交稿", scheduleDate = today,
            startMinute = 540, endMinute = 600, deadline = today)
        val original = listOf(task)
        try {
            postponeOrder(task.id, original, today)
            fail("Moving past the fixed deadline must be rejected")
        } catch (error: IllegalArgumentException) {
            assertEquals("计划日期不能晚于截止日期", error.message)
        }
        assertEquals(today, original.single().deadline)
        assertEquals(today, original.single().scheduleDate)
    }

    @Test fun futureDeadlineOfUnscheduledOrderMovesFromThatDeadline() {
        val task = ToastTask(id = "future", title = "下周的事", deadline = today.plusDays(5))
        val result = postponeOrder(task.id, listOf(task), today).single()
        assertEquals(today.plusDays(6), result.deadline)
        assertFalse(result.isScheduled)
        assertNull(result.scheduleDate)
    }

    @Test fun overdueAndUndatedUnscheduledOrdersBothMoveToTomorrow() {
        listOf<LocalDate?>(null, today.minusDays(10)).forEach { deadline ->
            val task = ToastTask(id = "pending", title = "待安排", deadline = deadline)
            val result = postponeOrder(task.id, listOf(task), today).single()
            assertEquals(today.plusDays(1), result.deadline)
            assertFalse(result.isScheduled)
        }
    }

    @Test fun allDayOrderMovesDateWithoutAddingFakeClockTimes() {
        val task = ToastTask(id = "all-day", title = "出行", allDay = true, scheduleDate = today, deadline = today.plusDays(2))
        val result = postponeOrder(task.id, listOf(task), today).single()
        assertEquals(today.plusDays(1), result.scheduleDate)
        assertTrue(result.allDay)
        assertNull(result.startMinute)
        assertNull(result.endMinute)
        assertEquals(task.deadline, result.deadline)
    }

    @Test fun specifiedDateReschedulesTheOrderWithoutMovingItsDeadlineOrOtherOrders() {
        val task = ToastTask(id = "planned", title = "交稿", status = TaskStatus.IN_PROGRESS,
            scheduleDate = today, startMinute = 540, endMinute = 600, deadline = today.plusDays(10))
        val other = ToastTask(id = "other", title = "另一张订单", deadline = today)
        val result = postponeOrder(task.id, listOf(task, other), today, targetDate = today.plusDays(4))
        assertEquals(today.plusDays(4), result.first().scheduleDate)
        assertEquals(task.deadline, result.first().deadline)
        assertEquals(task.startMinute, result.first().startMinute)
        assertEquals(task.endMinute, result.first().endMinute)
        assertEquals(other, result.last())
    }

    @Test fun specifiedDateSetsAnUnscheduledDeadlineWithoutInventingAnAppointment() {
        val task = ToastTask(id = "pending", title = "待安排", deadline = today.plusDays(10))
        val result = postponeOrder(task.id, listOf(task), today, targetDate = today.plusDays(4)).single()
        assertEquals(today.plusDays(4), result.deadline)
        assertFalse(result.isScheduled)
        assertNull(result.scheduleDate)
        assertNull(result.startMinute)
        assertNull(result.endMinute)
    }

    @Test fun specifiedDatePastDeadlineIsRejectedForAllDayOrdersToo() {
        val task = ToastTask(id = "all-day", title = "出行", allDay = true, scheduleDate = today, deadline = today.plusDays(2))
        try {
            postponeOrder(task.id, listOf(task), today, targetDate = today.plusDays(3))
            fail("An explicit date must still respect the existing deadline")
        } catch (error: IllegalArgumentException) {
            assertEquals("计划日期不能晚于截止日期", error.message)
        }
        assertEquals(today, task.scheduleDate)
        assertEquals(today.plusDays(2), task.deadline)
    }
}
