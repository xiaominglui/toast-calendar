package com.toastcalendar.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.view.View
import com.toastcalendar.app.calendar.CalendarView
import com.toastcalendar.app.data.Bake
import com.toastcalendar.app.data.FurnaceLevel
import com.toastcalendar.app.data.FurnaceSlot
import com.toastcalendar.app.data.ToastSpace
import com.toastcalendar.app.data.ToastTask
import java.io.File
import java.time.LocalDate
import kotlin.math.roundToInt

/** Samples the actual Canvas output with synthetic orders and isolated viewport preferences. */
class CalendarDividersInstrumentation : Instrumentation() {
    private data class Columns(val date: Int, val hourOffset: Int, val allDay: Int)
    private val columns = listOf(Columns(48, 360, 50), Columns(24, 379, 31), Columns(12, 450, 12))
    private val today = LocalDate.now()
    private val tasks = listOf(
        ToastTask(title = "全天样例", scheduleDate = today, allDay = true, bake = Bake.MEDIUM),
        ToastTask(title = "仅日期样例", scheduleDate = today, scheduleEndDate = today.plusDays(2), bake = Bake.DEEP),
        ToastTask(title = "跨天样例", scheduleDate = today, scheduleEndDate = today.plusDays(1),
            startMinute = 540, endMinute = 660),
    )
    private val slots = listOf(FurnaceSlot(startMinute = 0, endMinute = 1440, level = FurnaceLevel.HIGH))

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val report = StringBuilder()
        val prefs = targetContext.getSharedPreferences("calendar-divider-rendering-fixture", Context.MODE_PRIVATE)
        val out = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.6.9/dividers")
        val result = try {
            check(out.isDirectory || out.mkdirs())
            val isolated = object : ContextWrapper(targetContext) {
                override fun getApplicationContext(): Context = this
                override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs
            }
            for (space in ToastSpace.entries) {
                for (profile in columns) {
                    for (zoom in listOf(0.0, .3, 1.0, 2.0, 3.0, 4.0, 4.45, 5.0)) {
                        val bitmap = render(isolated, prefs, space, profile, zoom)
                        try {
                            val density = isolated.resources.displayMetrics.density
                            verify(bitmap, density, space, profile, zoom)
                            if (zoom == 0.0 || zoom == 3.0) {
                                val empty = render(isolated, prefs, space, profile, zoom, emptyList())
                                try {
                                    verifyHourAxis(empty, density, profile)
                                    if (zoom == 0.0) verifyYearMarkers(bitmap, empty, density, profile)
                                } finally {
                                    empty.recycle()
                                }
                            }
                            if (zoom % 1.0 == 0.0 && (profile == columns.first() || profile == columns.last() && zoom in listOf(0.0, 3.0))) {
                                File(out, "${space.name.lowercase()}-scale-${zoom.toInt()}-date-${profile.date}.png")
                                    .outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                            }
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
                report.appendLine("PASS: ${space.label}: six settled scales, two transition frames, three date and All-day column widths; full-height date and All-day borders, including year; year All-day and timed markers stay in their columns even at the collapsed width, with no count text. Year and week hour lines and centered header labels align.")
            }
            Activity.RESULT_OK
        } catch (error: Throwable) {
            report.appendLine("FAIL: ${error.stackTraceToString()}")
            Activity.RESULT_CANCELED
        } finally {
            prefs.edit().clear().commit()
        }
        if (out.isDirectory) File(out, "report.txt").writeText(report.toString())
        finish(result, Bundle().apply { putString("stream", report.toString()) })
    }

    private fun render(
        context: Context,
        prefs: SharedPreferences,
        space: ToastSpace,
        profile: Columns,
        zoom: Double,
        orders: List<ToastTask> = tasks,
    ): Bitmap {
        val density = context.resources.displayMetrics.density
        val width = (412 * density).roundToInt()
        val height = (700 * density).roundToInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val topTime = if (zoom == 0.0) today.withDayOfMonth(1).minusMonths(1).toEpochDay().toDouble()
            else today.toEpochDay() + .34
        check(prefs.edit()
            .putFloat("date_width", profile.date * density)
            .putFloat("hourOffset", profile.hourOffset * density)
            .putFloat("zoom", zoom.toFloat())
            .putString("top", topTime.toString())
            .commit())
        runOnMainSync {
            val view = CalendarView(context, space)
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
            view.submit(orders, slots)
            view.draw(Canvas(bitmap))
        }
        return bitmap
    }

    private fun verify(bitmap: Bitmap, density: Float, space: ToastSpace, profile: Columns, zoom: Double) {
        val stroke = (.75f * density).roundToInt().coerceAtLeast(1)
        val header = (38 * density).roundToInt()
        val gutterColor = if (space.isPrivate) 0xFFC8B8EB.toInt() else 0xFF74C0FC.toInt()
        val dividerColor = if (space.isPrivate) 0xFFC6B6DF.toInt() else 0xFFC5CDD6.toInt()
        val scope = "${space.name}, zoom=$zoom, date=${profile.date}, offset=${profile.hourOffset}"
        fun pixel(x: Float) = kotlin.math.round(x - stroke / 2f).toInt() + stroke / 2
        fun checkLine(x: Int, range: IntRange, color: Int, label: String) {
            for (y in range) {
                val actual = bitmap.getPixel(x, y)
                check(actual == color) { "$scope: $label gap at ($x,$y), actual=${actual.toUInt().toString(16)}" }
            }
        }
        val monthX = pixel(20 * density)
        val dateX = pixel((20 + profile.date) * density)
        checkLine(monthX, 0 until bitmap.height, gutterColor, "first column")
        checkLine(dateX, 0 until bitmap.height, dividerColor, "second column")
        val t = ((zoom - 4.0) / .94).toFloat().coerceIn(0f, 1f)
        val morph = t * t * (3 - 2 * t)
        val allDayDp = 50 - (50 - profile.allDay) * (1 - morph)
        val allDayX = pixel((20 + profile.date + allDayDp) * density)
        val firstY = if (zoom <= 4.0) 0 else header + 1
        checkLine(allDayX, firstY until bitmap.height, dividerColor, "All-day right edge")
    }

    private fun verifyHourAxis(bitmap: Bitmap, density: Float, columns: Columns) {
        val timeLeft = (20 + columns.date + columns.allDay) * density
        val labelRadius = (16 * density).roundToInt()
        var checkedLines = 0
        var checkedLabels = 0
        for (hour in 0..24) {
            val x = timeLeft + (hour * 60 - columns.hourOffset) * density
            if (x - labelRadius < timeLeft || x + labelRadius >= bitmap.width) continue
            val center = x.roundToInt()
            val clearMargin = (3 * density).roundToInt()
            for (y in listOf((62 * density).roundToInt(), bitmap.height / 2, bitmap.height - 16)) {
                val neighbor = minOf(Color.red(bitmap.getPixel(center - clearMargin, y)),
                    Color.red(bitmap.getPixel(center + clearMargin, y)))
                val onLine = (center - 1..center + 1).minOf { Color.red(bitmap.getPixel(it, y)) }
                check(onLine <= neighbor - 4) { "Missing hour $hour divider at ($center,$y)" }
            }
            checkedLines++
            if (hour % 2 != 0) continue
            val ink = (center - labelRadius..center + labelRadius).filter { px ->
                ((12 * density).roundToInt() until (30 * density).roundToInt()).any { y ->
                    Color.red(bitmap.getPixel(px, y)) < 180
                }
            }
            check(ink.isNotEmpty()) { "Hour $hour label is missing" }
            val midpoint = (ink.first() + ink.last()) / 2f
            check(kotlin.math.abs(midpoint - x) <= 1.5f * density) {
                "Hour $hour label center $midpoint differs from divider x=$x"
            }
            checkedLabels++
        }
        check(checkedLines >= 3 && checkedLabels >= 1) { "Fixture does not expose enough hour positions" }
    }

    private fun verifyYearMarkers(withOrders: Bitmap, empty: Bitmap, density: Float, columns: Columns) {
        val dateEdge = (20 + columns.date) * density
        val allDayEdge = dateEdge + columns.allDay * density
        val allDayRange = (dateEdge.toInt() + 1) until allDayEdge.toInt()
        val timedLeft = allDayEdge + 12 * density
        val timedRange = timedLeft.toInt()..(timedLeft + 6 * density).roundToInt()
        val explicitAllDayColor = Bake.MEDIUM.color.toInt()
        val dateOnlyColor = Bake.DEEP.color.toInt()
        val timedColor = 0xFF68727C.toInt()
        val observed = mutableSetOf<Int>()
        val orderRow = IntArray(withOrders.width)
        val emptyRow = IntArray(empty.width)
        for (y in 0 until withOrders.height) {
            withOrders.getPixels(orderRow, 0, orderRow.size, 0, y, orderRow.size, 1)
            empty.getPixels(emptyRow, 0, emptyRow.size, 0, y, emptyRow.size, 1)
            if (y > (38 * density).roundToInt()) {
                check(allDayRange.all { Color.red(emptyRow[it]) >= 128 }) { "Month text overlaps the All-day column at y=$y" }
            }
            for (x in orderRow.indices) {
                val color = orderRow[x]
                if (color == emptyRow[x]) continue
                check(x in allDayRange || x in timedRange) { "Year view draws content outside marker positions at ($x,$y)" }
                when (color) {
                    explicitAllDayColor, dateOnlyColor -> {
                        check(x in allDayRange) { "All-day marker outside the All-day column at ($x,$y)" }
                        observed += color
                    }
                    timedColor -> {
                        check(x in timedRange) { "Timed marker outside the time column at ($x,$y)" }
                        observed += color
                    }
                }
            }
        }
        check(observed == setOf(explicitAllDayColor, dateOnlyColor, timedColor)) { "Year overview is missing markers at width ${columns.allDay}" }
    }
}
