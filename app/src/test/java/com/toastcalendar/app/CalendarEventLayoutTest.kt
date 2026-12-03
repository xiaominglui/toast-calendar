package com.toastcalendar.app

import com.toastcalendar.app.calendar.CalendarDragAnchor
import com.toastcalendar.app.calendar.layoutCalendarDay
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.data.scheduleSlice
import com.toastcalendar.app.data.scheduledDurationMinutes
import com.toastcalendar.app.data.shiftScheduleTo
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class CalendarEventLayoutTest {
    private val first = LocalDate.of(2026, 10, 15)

    @Test fun continuationAndLocalOrderGetSeparateLanesOnlyWhileTheyOverlap() {
        val overnight = ToastTask(id="overnight",title="夜间订单",scheduleDate=first,startMinute=1380,endMinute=60,scheduleEndDate=first.plusDays(1))
        val overlapping = ToastTask(id="overlap",title="早间订单",scheduleDate=first.plusDays(1),startMinute=30,endMinute=90)
        val adjacent = overlapping.copy(id="adjacent",startMinute=90,endMinute=120)
        val layout = layoutCalendarDay(listOf(overnight,overlapping,adjacent).mapNotNull { it.scheduleSlice(first.plusDays(1)) })
        assertEquals(listOf("overnight","overlap","adjacent"),layout.timed.map { it.task.id })
        assertEquals(2,layout.laneCount)
        assertArrayEquals(intArrayOf(0,1,0),layout.lanes)
        assertTrue(layout.timed.first().continuesBefore)
        assertEquals(0,layout.timed.first().startMinute)
        assertEquals(60,layout.timed.first().endMinute)
    }

    @Test fun dateOnlyRangeUsesAllDayLayoutEvenWithoutLegacyAllDayFlag() {
        val order = ToastTask(title="出差",scheduleDate=first,scheduleEndDate=first.plusDays(2))
        val layout = layoutCalendarDay(listOf(order.scheduleSlice(first.plusDays(1))!!))
        assertTrue(layout.timed.isEmpty())
        assertEquals(1,layout.allDay.size)
        assertSame(order,layout.allDay.single().task)
        assertTrue(layout.allDay.single().continuesBefore)
        assertTrue(layout.allDay.single().continuesAfter)
    }

    @Test fun startMarkerHasNoFabricatedEndAndKeepsItsOwnLaneNearMidnight() {
        val point = ToastTask(id="point",title="开始准备",quantity=4,scheduleDate=first,startMinute=1439)
        val another = point.copy(id="other")
        val layout = layoutCalendarDay(listOf(point.scheduleSlice(first)!!,another.scheduleSlice(first)!!))
        assertEquals(2,layout.laneCount)
        assertArrayEquals(intArrayOf(0,1),layout.lanes)
        layout.timed.forEach { assertTrue(it.isStartMarker);assertNull(it.endMinute) }
        assertNull(point.endMinute)
        assertNull(point.scheduleEndDate)
    }

    @Test fun midnightEndingOrderDoesNotReserveALaneOnTheFollowingDay() {
        val ending = ToastTask(title="截止午夜",scheduleDate=first,startMinute=1380,endMinute=0,scheduleEndDate=first.plusDays(1))
        val layout = layoutCalendarDay(listOfNotNull(ending.scheduleSlice(first.plusDays(1))))
        assertTrue(layout.timed.isEmpty())
        assertTrue(layout.allDay.isEmpty())
    }

    @Test fun startMarkerLabelDoesNotCoverAnOrderNinetyMinutesLater() {
        val point = ToastTask(id="point",title="只有开始",scheduleDate=first,startMinute=540)
        val next = ToastTask(id="next",title="十点半",scheduleDate=first,startMinute=630,endMinute=690)
        val layout = layoutCalendarDay(listOf(point.scheduleSlice(first)!!,next.scheduleSlice(first)!!))
        assertEquals(2,layout.laneCount)
        assertNotEquals(layout.lanes[0],layout.lanes[1])
        assertNull(layout.timed[0].endMinute)
    }

    @Test fun grabbingAContinuationMovesTheWholeTwentySevenHourOrder() {
        val original = ToastTask(title="跨天订单",scheduleDate=first,startMinute=1380,endMinute=120,scheduleEndDate=first.plusDays(2))
        val anchor = CalendarDragAnchor(first,1380,first.plusDays(1),0)
        val target = anchor.moveTo(first.plusDays(2),120)
        val moved = original.shiftScheduleTo(target.first,target.second)
        assertEquals(first.plusDays(2),moved.scheduleDate)
        assertEquals(60,moved.startMinute)
        assertEquals(first.plusDays(3),moved.scheduleEndDate)
        assertEquals(240,moved.endMinute)
        assertEquals(1620L,moved.scheduledDurationMinutes)
        assertEquals(original.id,moved.id)
    }

    @Test fun draggingLeftAcrossMidnightNormalizesTheStartInsteadOfClampingDuration() {
        val anchor = CalendarDragAnchor(first,30,first,30)
        val target = anchor.moveTo(first,-30)
        assertEquals(first.minusDays(1),target.first)
        assertEquals(1410,target.second)
    }

    @Test fun aGrabInTheMiddlePreservesTheOriginalTimeOnADateOnlyMove() {
        val anchor = CalendarDragAnchor(first,540,first,540)
        assertEquals(first.plusDays(1) to 540,anchor.moveTo(first.plusDays(1),540))
        val continuation = CalendarDragAnchor(first,1380,first.plusDays(1),0)
        assertEquals(first.plusDays(1) to 1380,continuation.moveTo(first.plusDays(2),0))
    }
}
