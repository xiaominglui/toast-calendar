package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.AppLanguage
import com.toastcalendar.app.localization.uiText
import java.time.format.TextStyle

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Month
import java.time.YearMonth
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Calendar units are always calculated from the original date, so clamping never drifts. */
enum class RepeatUnit { DAY, WEEK, MONTH, YEAR }

data class RepeatRule(
    val unit: RepeatUnit,
    val interval: Int = 1,
    val untilDate: LocalDate? = null,
    /** Includes the first occurrence. */
    val count: Int? = null,
    val weekday: DayOfWeek? = null,
    val monthDay: Int? = null,
    val yearMonth: Month? = null,
) : java.io.Serializable {
    init {
        require(interval > 0) { uiText(R.string.loc_recurrence_5cd51bfa, "重复间隔需要大于 0") }
        require(count == null || count > 0) { uiText(R.string.loc_recurrence_dc9e7598, "重复次数需要大于 0") }
        require(untilDate == null || count == null) { uiText(R.string.loc_recurrence_2cde5cc1, "请选择一种重复结束方式") }
        require(weekday == null || unit == RepeatUnit.WEEK) { uiText(R.string.loc_recurrence_47a04795, "只有按周重复可以指定星期") }
        require(yearMonth == null || unit == RepeatUnit.YEAR && monthDay != null) { uiText(R.string.loc_recurrence_9a5a4555, "按年重复需要同时选择月和日") }
        require(monthDay == null || (unit == RepeatUnit.MONTH || yearMonth != null) &&
            monthDay in 1..(yearMonth?.maxLength() ?: 31)) { uiText(R.string.loc_recurrence_5716c428, "重复日期不在所选月份内") }
    }

    internal val hasCustomDate: Boolean get() = weekday != null || monthDay != null
}

internal fun DayOfWeek.repeatLabel(): String {
    val locale = AppLanguage.locale()
    return getDisplayName(if (locale.language == "zh") TextStyle.SHORT else TextStyle.FULL, locale)
}

/** Calendar detail is taken from the original anchor, never a clamped later occurrence. */
fun RepeatRule.frequencyLabel(anchor: LocalDate? = null): String {
    val frequency = if (interval == 1) when (unit) {
        RepeatUnit.DAY -> uiText(R.string.loc_recurrence_5e4715ff, "每天")
        RepeatUnit.WEEK -> uiText(R.string.loc_recurrence_a93b55d8, "每周")
        RepeatUnit.MONTH -> uiText(R.string.loc_recurrence_24aedc36, "每月")
        RepeatUnit.YEAR -> uiText(R.string.loc_recurrence_4a9ee561, "每年")
    } else when (unit) {
        RepeatUnit.DAY -> uiText(R.string.repeat_every_days, "每 %1\$s 天", interval)
        RepeatUnit.WEEK -> uiText(R.string.repeat_every_weeks, "每 %1\$s 周", interval)
        RepeatUnit.MONTH -> uiText(R.string.repeat_every_months, "每 %1\$s 个月", interval)
        RepeatUnit.YEAR -> uiText(R.string.repeat_every_years, "每 %1\$s 年", interval)
    }
    val detail = when (unit) {
        RepeatUnit.DAY -> null
        RepeatUnit.WEEK -> (weekday ?: anchor?.dayOfWeek)?.repeatLabel()
        RepeatUnit.MONTH -> (monthDay ?: anchor?.dayOfMonth)?.let { uiText(R.string.loc_recurrence_cca23f5d, "%1\$s日", it) }
        RepeatUnit.YEAR -> (yearMonth?.value ?: anchor?.monthValue)?.let { uiText(R.string.loc_recurrence_cc0cdf5d, "%1\$s月%2\$s日", it, monthDay ?: anchor?.dayOfMonth) }
    } ?: return frequency
    return if (interval == 1) {
        if (unit == RepeatUnit.WEEK) uiText(R.string.loc_recurrence_86749003, "每%1\$s", detail) else uiText(R.string.repeat_frequency_detail, "%1\$s%2\$s", frequency, detail)
    } else "$frequency · $detail"
}

fun RepeatRule.summary(anchor: LocalDate? = null): String {
    return frequencyLabel(anchor) + when {
        untilDate != null -> uiText(R.string.loc_recurrence_9ed62c3c, " · 至 %1\$s", untilDate)
        count != null -> uiText(R.string.loc_recurrence_7b1628ee, " · 共 %1\$s 次", count)
        else -> uiText(R.string.loc_recurrence_45d1df38, " · 永不结束")
    }
}

private const val OCCURRENCE_MARKER = "@repeat:"
private const val DEFAULT_EXPANSION_LIMIT = 4096

fun occurrenceId(seriesId: String, date: LocalDate): String = "$seriesId$OCCURRENCE_MARKER$date"

private fun occurrenceIdentity(id: String): Pair<String, LocalDate>? {
    val marker = id.lastIndexOf(OCCURRENCE_MARKER)
    if (marker <= 0) return null
    val date = try { LocalDate.parse(id.substring(marker + OCCURRENCE_MARKER.length)) }
    catch (_: DateTimeException) { return null }
    return id.substring(0, marker) to date
}

/** First matching date on or after the series' original start, before applying the end condition. */
internal fun RepeatRule.firstOccurrenceDate(start: LocalDate): LocalDate? = try {
    when {
        weekday != null -> start.with(TemporalAdjusters.nextOrSame(weekday))
        yearMonth != null -> {
            val chosen = YearMonth.of(start.year, yearMonth)
            val day = checkNotNull(monthDay)
            val candidate = chosen.withRepeatDay(day)
            if (candidate < start) chosen.plusYears(1).withRepeatDay(day) else candidate
        }
        monthDay != null -> {
            val month = YearMonth.from(start)
            val candidate = month.withRepeatDay(monthDay)
            if (candidate < start) month.plusMonths(1).withRepeatDay(monthDay) else candidate
        }
        else -> start
    }
} catch (_: DateTimeException) { null }
catch (_: ArithmeticException) { null }

private fun YearMonth.withRepeatDay(day: Int): LocalDate = atDay(day.coerceAtMost(lengthOfMonth()))

private fun RepeatRule.dateAt(anchor: LocalDate, index: Long): LocalDate? {
    if (count != null && index >= count.toLong()) return null
    return dateAtIgnoringEnd(anchor, index)?.takeUnless { untilDate != null && it.isAfter(untilDate) }
}

/** An estimate within one occurrence of a target; no iteration through intervening years. */
private fun RepeatRule.indexAtOrBefore(anchor: LocalDate, target: LocalDate): Long {
    if (target.isBefore(anchor)) return -1
    val units = when (unit) {
        RepeatUnit.DAY -> ChronoUnit.DAYS.between(anchor, target)
        RepeatUnit.WEEK -> ChronoUnit.DAYS.between(anchor, target) / 7L
        RepeatUnit.MONTH -> (target.year.toLong() - anchor.year) * 12L + target.monthValue - anchor.monthValue
        RepeatUnit.YEAR -> target.year.toLong() - anchor.year
    }
    var index = units / interval
    // The calendar-unit estimate can land later in the target month/year.
    val estimated = dateAtIgnoringEnd(anchor, index)
    if (estimated == null || estimated.isAfter(target)) index--
    return index
}

private fun RepeatRule.dateAtIgnoringEnd(anchor: LocalDate, index: Long): LocalDate? {
    if (index < 0) return null
    return try {
        val distance = Math.multiplyExact(index, interval.toLong())
        when (unit) {
            RepeatUnit.DAY -> anchor.plusDays(distance)
            RepeatUnit.WEEK -> anchor.plusWeeks(distance)
            RepeatUnit.MONTH -> if (monthDay == null) anchor.plusMonths(distance)
                else YearMonth.from(anchor).plusMonths(distance).withRepeatDay(monthDay)
            RepeatUnit.YEAR -> if (monthDay == null) anchor.plusYears(distance)
                else YearMonth.from(anchor).plusYears(distance).withRepeatDay(monthDay)
        }
    } catch (_: DateTimeException) { null }
    catch (_: ArithmeticException) { null }
}

/** Inclusive query with direct seeking and a hard result bound, including forever rules. */
fun occurrenceDates(
    rule: RepeatRule,
    anchor: LocalDate,
    from: LocalDate,
    to: LocalDate,
    limit: Int = DEFAULT_EXPANSION_LIMIT,
): List<LocalDate> {
    if (limit <= 0 || to.isBefore(from) || to.isBefore(anchor)) return emptyList()
    val first = rule.firstOccurrenceDate(anchor) ?: return emptyList()
    val start = maxOf(first, from)
    var index = maxOf(0L, rule.indexAtOrBefore(first, start))
    val result = ArrayList<LocalDate>(minOf(limit, 64))
    while (result.size < limit) {
        val date = rule.dateAt(first, index) ?: break
        if (date.isAfter(to)) break
        if (!date.isBefore(start)) result.add(date)
        index++
    }
    return result
}

fun nextOccurrenceDate(rule: RepeatRule, anchor: LocalDate, onOrAfter: LocalDate): LocalDate? =
    occurrenceDates(rule, anchor, onOrAfter, LocalDate.MAX, 1).firstOrNull()

fun isOccurrenceDate(rule: RepeatRule, anchor: LocalDate, date: LocalDate): Boolean {
    val first = rule.firstOccurrenceDate(anchor) ?: return false
    val index = rule.indexAtOrBefore(first, date)
    return index >= 0 && rule.dateAt(first, index) == date
}

/** Null denotes a forever series; finite counts are computed without expanding dates. */
fun occurrenceCount(rule: RepeatRule, anchor: LocalDate): Long? {
    if (rule.count == null && rule.untilDate == null) return null
    val last = rule.untilDate ?: LocalDate.MAX
    val first = rule.firstOccurrenceDate(anchor) ?: return 0
    val available = (rule.indexAtOrBefore(first, last) + 1).coerceAtLeast(0)
    return minOf(available, rule.count?.toLong() ?: Long.MAX_VALUE)
}

private fun safeShift(date: LocalDate, days: Long): LocalDate? = try { date.plusDays(days) }
catch (_: DateTimeException) { null }
catch (_: ArithmeticException) { null }

/** Endpoints and deadlines retain their original offset from the occurrence start. */
private fun ToastTask.occurrence(date: LocalDate): ToastTask? {
    val anchor = scheduleDate ?: return null
    val distance = date.toEpochDay() - anchor.toEpochDay()
    val shiftedEnd = scheduleEndDate?.let { safeShift(it, distance) ?: return null }
    val shiftedDeadline = deadline?.let { safeShift(it, distance) ?: return null }
    return copy(
        id = occurrenceId(id, date), scheduleDate = date, scheduleEndDate = shiftedEnd,
        deadline = shiftedDeadline, repeatRule = null, repeatSeriesId = id,
        repeatOccurrenceDate = date, repeatCancelled = false,
        status = TaskStatus.PENDING, completedAt = null, delegated = false,
    )
}

/** Resolves an ID without expanding a series, including the first virtual occurrence. */
fun resolveOccurrence(tasks: List<ToastTask>, id: String): ToastTask? {
    tasks.firstOrNull { it.id == id }?.let { return it.takeUnless(ToastTask::repeatCancelled) }
    val (seriesId, date) = occurrenceIdentity(id) ?: return null
    val template = tasks.firstOrNull { it.id == seriesId } ?: return null
    val rule = template.repeatRule ?: return null
    val anchor = template.scheduleDate ?: return null
    if (template.repeatCancelled || !isOccurrenceDate(rule, anchor, date)) return null
    return template.occurrence(date)
}

private fun ToastTask.spanDays(): Long {
    val first = scheduleDate ?: return 0
    return ((lastScheduledDate ?: first).toEpochDay() - first.toEpochDay()).coerceAtLeast(0)
}

/**
 * Materializes only the visible date range. Stored exceptions suppress their original slots,
 * even when moved out of this viewport; moved-in exceptions remain visible after rule edits.
 * The limit applies per series; ordinary rows and explicit user exceptions are never truncated.
 */
fun expandRecurringTasks(
    tasks: List<ToastTask>,
    from: LocalDate,
    to: LocalDate,
    limit: Int = DEFAULT_EXPANSION_LIMIT,
): List<ToastTask> {
    val result = tasks.filterTo(ArrayList()) {
        it.repeatRule == null && it.repeatSeriesId == null && !it.repeatCancelled
    }
    if (to.isBefore(from)) return result
    val overrides = tasks.filter { it.repeatSeriesId != null }
    val storedIds = overrides.mapTo(HashSet()) { it.id }
    for (template in tasks) {
        val rule = template.repeatRule ?: continue
        val anchor = template.scheduleDate ?: continue
        if (template.repeatCancelled) continue
        val earliest = safeShift(from, -template.spanDays()) ?: LocalDate.MIN
        for (date in occurrenceDates(rule, anchor, earliest, to, limit)) {
            if (occurrenceId(template.id, date) in storedIds) continue
            val instance = template.occurrence(date) ?: continue
            if (instance.overlapsScheduleRange(from, to)) result.add(instance)
        }
    }
    overrides.filterTo(result) { !it.repeatCancelled && it.overlapsScheduleRange(from, to) }
    return orderRecurringPresentation(tasks, result)
}

/**
 * Keeps the board finite: normal orders and all stored history/exceptions, plus one current or
 * next untouched occurrence per series. Merely visiting the board never writes future orders.
 */
fun recurringBoardTasks(tasks: List<ToastTask>, today: LocalDate): List<ToastTask> {
    val result = tasks.filterTo(ArrayList()) { it.repeatRule == null && !it.repeatCancelled }
    val storedIds = tasks.filter { it.repeatSeriesId != null }.mapTo(HashSet()) { it.id }
    for (template in tasks) {
        val rule = template.repeatRule ?: continue
        val anchor = template.scheduleDate ?: continue
        if (template.repeatCancelled) continue
        val first = rule.firstOccurrenceDate(anchor) ?: continue
        val currentIndex = minOf(rule.indexAtOrBefore(first, today),
            occurrenceCount(rule, anchor)?.minus(1) ?: Long.MAX_VALUE)
        val currentDate = rule.dateAt(first, currentIndex)
        val current = currentDate?.let(template::occurrence)
        if (current != null && current.id !in storedIds && current.overlapsScheduleRange(today, today)) {
            result.add(current)
            continue
        }
        var next = nextOccurrenceDate(rule, anchor, today)
        var generated = false
        // Every rejected candidate consumes a persisted exception, giving a finite bound.
        var remaining = storedIds.size + 1
        while (next != null && remaining-- > 0) {
            val date = next
            val id = occurrenceId(template.id, date)
            if (id !in storedIds) {
                template.occurrence(date)?.let { result.add(it); generated = true }
                next = null
            } else {
                next = safeShift(date, 1)?.let { nextOccurrenceDate(rule, anchor, it) }
            }
        }
        // A finite series must remain discoverable after its final date if it was never
        // handled. Looking past saved exceptions costs at most their count plus one.
        if (!generated && occurrenceCount(rule, anchor) != null) {
            var pendingDate = nextOccurrenceDate(rule, anchor, anchor)
            var pastRemaining = storedIds.size + 1
            while (pendingDate != null && !pendingDate.isAfter(today) && pastRemaining-- > 0) {
                val date = pendingDate
                if (occurrenceId(template.id, date) !in storedIds) {
                    template.occurrence(date)?.let(result::add)
                    break
                }
                pendingDate = safeShift(date, 1)?.let { nextOccurrenceDate(rule, anchor, it) }
            }
        }
    }
    return presentRecurringHierarchy(tasks, result, today)
}

/** Date-filtered board projection, retaining normal rows for the board's own filter rules. */
fun recurringTasksForRange(tasks: List<ToastTask>, from: LocalDate, to: LocalDate): List<ToastTask> =
    presentRecurringHierarchy(tasks, expandRecurringTasks(tasks, from, to), from)

/**
 * Reparents presentation copies to visible instances. If a finite parent has ended, its source
 * is retained only as an ancestor for children; a source never replaces a visible occurrence.
 * Under repeating parents, repeating children align by their original occurrence date.
 */
fun presentRecurringHierarchy(
    tasks: List<ToastTask>,
    presented: List<ToastTask>,
    referenceDate: LocalDate,
): List<ToastTask> {
    val masters = tasks.filter { it.repeatRule != null && !it.repeatCancelled }.associateBy { it.id }
    val storedIds = tasks.filter { it.repeatSeriesId != null }.mapTo(HashSet()) { it.id }
    val candidates = presented.filter { it.repeatSeriesId != null }.groupBy { it.repeatSeriesId }
    fun byDistance(target: LocalDate) = compareBy<ToastTask> {
        it.scheduleDate?.let { day -> kotlin.math.abs(day.toEpochDay() - target.toEpochDay()) } ?: Long.MAX_VALUE
    }.thenBy { it.scheduleDate }.thenBy { it.id }
    fun parentFor(task: ToastTask): ToastTask? {
        val series = candidates[task.parentId].orEmpty()
        val sameOccurrence = task.repeatOccurrenceDate?.let { date ->
            series.firstOrNull { it.repeatOccurrenceDate == date }
        }
        val generated = series.filter { it.id !in storedIds }.minWithOrNull(byDistance(referenceDate))
        val pending = series.filter { it.status != TaskStatus.DONE }.minWithOrNull(byDistance(referenceDate))
        val history = series.maxWithOrNull(compareBy<ToastTask> { it.scheduleDate }.thenBy { it.id })
        return sameOccurrence ?: generated ?: pending ?: history
    }
    val result = ArrayList(presented)
    val includedIds = presented.mapTo(HashSet()) { it.id }
    var index = 0
    // Added context ancestors can themselves require an ended repeating ancestor.
    while (index < result.size) {
        val task = result[index]
        val parent = task.parentId?.let(masters::get)
        if (parent != null) {
            val occurrence = parentFor(task)
            if (occurrence != null) result[index] = task.copy(parentId = occurrence.id)
            else if (includedIds.add(parent.id)) result.add(parent)
        }
        index++
    }
    return orderRecurringPresentation(tasks, result)
}

/** A generated instance occupies its source's saved position, so reordering survives projection. */
private fun orderRecurringPresentation(tasks: List<ToastTask>, presented: List<ToastTask>): List<ToastTask> {
    val sourcePositions = tasks.mapIndexed { position, task -> task.id to position }.toMap()
    return presented.sortedWith(compareBy<ToastTask> {
        sourcePositions[it.repeatSeriesId ?: it.id] ?: Int.MAX_VALUE
    }.thenBy { it.repeatOccurrenceDate }.thenBy { it.id })
}
