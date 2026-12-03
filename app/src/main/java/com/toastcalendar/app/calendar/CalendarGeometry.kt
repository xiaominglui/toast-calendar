package com.toastcalendar.app.calendar

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import java.time.LocalDate
import kotlin.math.*

/** Continuous, reversible calendar coordinates. Geometry alone changes, never text scale. */
class CalendarGeometry(var viewportHeight: Double, val baseDate: LocalDate = LocalDate.of(2020, 1, 1)) {
    var zoom: Double = 3.0
    var topTime: Double = LocalDate.now().toEpochDay().toDouble() - 2.0
    val baseEpoch = baseDate.toEpochDay().toDouble()
    private val densities = doubleArrayOf(36.5, 17.5, 8.5, 3.5, 14.5 / 24.0)
    fun rowHeight(level: Double = zoom): Double {
        val l = (level - 1).coerceIn(0.0, 4.0)
        val i = floor(l).toInt().coerceAtMost(3)
        return viewportHeight / exp(ln(densities[i]) * (1 - (l-i)) + ln(densities[i+1]) * (l-i))
    }
    fun world(time: Double, level: Double = zoom): Double {
        if (level >= 1) return (time - baseEpoch) * rowHeight(level)
        val date = LocalDate.ofEpochDay(floor(time).toLong())
        val months = (date.year-baseDate.year)*12 + date.monthValue-baseDate.monthValue
        val monthPosition = months + (date.dayOfMonth-1 + time-floor(time)) / date.lengthOfMonth()
        return monthPosition * viewportHeight / 15.5 * (1-level) + (time-baseEpoch) * viewportHeight / 36.5 * level
    }
    fun inverse(world: Double, level: Double = zoom): Double {
        if (level >= 1) return baseEpoch + world / rowHeight(level)
        // Each month is affine. Find its segment, then invert exactly (including leap years).
        val approximate = world / (viewportHeight / 15.5 * (1-level) + 30.436875 * viewportHeight / 36.5 * level)
        var month = baseDate.plusMonths(floor(approximate).toLong()).withDayOfMonth(1)
        while (world < world(month.toEpochDay().toDouble(), level)) month = month.minusMonths(1)
        while (world >= world(month.plusMonths(1).toEpochDay().toDouble(), level)) month = month.plusMonths(1)
        val a = world(month.toEpochDay().toDouble(), level)
        val b = world(month.plusMonths(1).toEpochDay().toDouble(), level)
        return month.toEpochDay() + (world-a)/(b-a)*month.lengthOfMonth()
    }
    fun y(time: Double): Double = world(time) - world(topTime)
    fun timeAt(y: Double): Double = inverse(world(topTime) + y)
    fun zoomAround(next: Double, focalY: Double, anchor: Double = timeAt(focalY)) {
        zoom = next.coerceIn(0.0, 5.0)
        topTime = inverse(world(anchor) - focalY)
    }
    fun scrollBy(pixels: Double) { topTime = inverse(world(topTime) + pixels) }
    companion object {
        val LABELS get() = listOf(uiText(R.string.loc_calendar_geometry_6f14c264, "年"), uiText(R.string.loc_calendar_geometry_d9b59879, "月"), uiText(R.string.loc_calendar_geometry_d934a447, "双周"), uiText(R.string.loc_calendar_geometry_451b8670, "周"), uiText(R.string.loc_calendar_geometry_482dccb7, "三日"), uiText(R.string.loc_calendar_geometry_15917f3b, "日"))
        fun snapMinute(value: Double, step: Int = 30): Int = (round(value / step) * step).toInt()
    }
}
