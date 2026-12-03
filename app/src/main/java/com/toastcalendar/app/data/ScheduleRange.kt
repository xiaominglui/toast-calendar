package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import java.time.LocalDate

/** One visible day of a schedule, retaining the original order identity and optional fields. */
data class ScheduleDaySlice(
    val task: ToastTask,
    val date: LocalDate,
    val startMinute: Int?,
    val endMinute: Int?,
    val continuesBefore: Boolean,
    val continuesAfter: Boolean,
    val isStartMarker: Boolean,
)

private fun LocalDate.absoluteMinute(minute: Int): Long = toEpochDay() * 1440L + minute

/** An explicitly set interval, never a guessed end for an order with only a start. */
val ToastTask.scheduledDurationMinutes: Long? get() {
    val first = scheduleDate ?: return null
    val start = startMinute ?: return null
    val end = endMinute ?: return null
    return (scheduleEndDate ?: first).absoluteMinute(end) - first.absoluteMinute(start)
}

/** Computes a single day directly, so a long date range never creates an unbounded list. */
fun ToastTask.scheduleSlice(date: LocalDate): ScheduleDaySlice? {
    val first = scheduleDate ?: return null
    if (isDateOnly) {
        val last = scheduleEndDate ?: first
        if (date.isBefore(first) || date.isAfter(last)) return null
        return ScheduleDaySlice(this, date, null, null, date.isAfter(first), date.isBefore(last), false)
    }
    val start = startMinute ?: return null
    val end = endMinute
    if (end == null) {
        if (date != first || scheduleEndDate != null) return null
        return ScheduleDaySlice(this, date, start, null, false, false, true)
    }
    val absoluteStart = first.absoluteMinute(start)
    val absoluteEnd = (scheduleEndDate ?: first).absoluteMinute(end)
    val dayStart = date.absoluteMinute(0)
    val dayEnd = dayStart + 1440L
    val sliceStart = maxOf(absoluteStart, dayStart)
    val sliceEnd = minOf(absoluteEnd, dayEnd)
    if (sliceStart >= sliceEnd) return null
    return ScheduleDaySlice(
        this, date, (sliceStart - dayStart).toInt(), (sliceEnd - dayStart).toInt(),
        (absoluteStart < dayStart), (absoluteEnd > dayEnd), false,
    )
}

/** Inclusive date query; timed intervals retain their exclusive endpoint at midnight. */
fun ToastTask.overlapsScheduleRange(from: LocalDate, toInclusive: LocalDate): Boolean {
    if (toInclusive.isBefore(from)) return false
    val first = scheduleDate ?: return false
    if (isDateOnly) return !first.isAfter(toInclusive) && !(scheduleEndDate ?: first).isBefore(from)
    val start = startMinute ?: return false
    val end = endMinute ?: return scheduleEndDate == null && !first.isBefore(from) && !first.isAfter(toInclusive)
    val absoluteStart = first.absoluteMinute(start)
    val absoluteEnd = (scheduleEndDate ?: first).absoluteMinute(end)
    return absoluteEnd > absoluteStart && absoluteStart < toInclusive.absoluteMinute(0) + 1440L && absoluteEnd > from.absoluteMinute(0)
}

/** Moves the entire original range; a start marker remains a marker and an unset end stays unset. */
fun ToastTask.shiftScheduleTo(newDate: LocalDate, newStartMinute: Int? = startMinute): ToastTask {
    val first = scheduleDate ?: throw IllegalArgumentException(uiText(R.string.loc_schedule_range_c5d0c600, "这张订单尚未设置开始日期"))
    if (isDateOnly) {
        return copy(scheduleDate = newDate, scheduleEndDate = scheduleEndDate?.plusDays(newDate.toEpochDay() - first.toEpochDay()))
    }
    require(newStartMinute != null && newStartMinute in 0..1439) { uiText(R.string.loc_schedule_range_7742e55b, "开始时间需要在 00:00–23:59 内") }
    val duration = scheduledDurationMinutes
    if (duration == null) return copy(scheduleDate = newDate, startMinute = newStartMinute)
    require(duration > 0) { uiText(R.string.loc_schedule_range_ed24bc5b, "结束时间需要晚于开始时间") }
    // A date-only move preserves the existing midnight representation (00:00 or 24:00).
    if (newStartMinute == startMinute) {
        return copy(scheduleDate = newDate, scheduleEndDate = scheduleEndDate?.plusDays(newDate.toEpochDay() - first.toEpochDay()))
    }
    val absoluteEnd = newDate.absoluteMinute(newStartMinute) + duration
    val endDay = Math.floorDiv(absoluteEnd, 1440L)
    val minute = Math.floorMod(absoluteEnd, 1440L).toInt()
    val endDate = LocalDate.ofEpochDay(if (minute == 0) endDay - 1 else endDay)
    return copy(
        scheduleDate = newDate,
        startMinute = newStartMinute,
        endMinute = if (minute == 0) 1440 else minute,
        scheduleEndDate = if (endDate == newDate && scheduleEndDate == null) null else endDate,
    )
}
