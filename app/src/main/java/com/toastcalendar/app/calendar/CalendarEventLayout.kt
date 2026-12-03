package com.toastcalendar.app.calendar

import com.toastcalendar.app.data.ScheduleDaySlice
import java.time.LocalDate
import kotlin.math.max

/** Local-day intervals let each calendar scale reuse one overlap layout. */
internal data class CalendarDayLayout(
    val timed: List<ScheduleDaySlice>,
    val allDay: List<ScheduleDaySlice>,
    val lanes: IntArray,
    val laneCount: Int,
)

internal fun layoutCalendarDay(events: List<ScheduleDaySlice>): CalendarDayLayout {
    val timed = events.filter { it.startMinute != null }.sortedWith(
        compareBy<ScheduleDaySlice> { it.startMinute }.thenBy { it.endMinute ?: it.startMinute },
    )
    val lanes = IntArray(timed.size)
    val ends = ArrayList<Int>()
    timed.forEachIndexed { index, slice ->
        val start = slice.startMinute!!
        var lane = ends.indexOfFirst { it <= start }
        if (lane < 0) { lane = ends.size; ends += 0 }
        lanes[index] = lane
        // A point reserves label space in its lane, without changing the order's duration.
        ends[lane] = slice.endMinute ?: (start + 120).coerceAtMost(1440)
    }
    return CalendarDayLayout(timed, events.filter { it.startMinute == null }, lanes, max(1, ends.size))
}

/** Moving a continuation segment offsets its original start, rather than shortening the order. */
internal data class CalendarDragAnchor(
    val orderDate: LocalDate,
    val orderStartMinute: Int,
    val grabbedDate: LocalDate,
    val grabbedStartMinute: Int,
) {
    fun moveTo(date: LocalDate, minute: Int): Pair<LocalDate, Int> {
        val dayDelta = date.toEpochDay() - grabbedDate.toEpochDay()
        val delta = dayDelta * 1440 + minute - grabbedStartMinute
        val result = orderDate.atStartOfDay().plusMinutes(orderStartMinute + delta)
        return result.toLocalDate() to (result.hour * 60 + result.minute)
    }
}
