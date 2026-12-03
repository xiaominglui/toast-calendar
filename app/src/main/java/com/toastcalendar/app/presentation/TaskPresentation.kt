package com.toastcalendar.app.presentation

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.data.Urgency
import com.toastcalendar.app.data.minuteLabel

/** Unclassified orders use a neutral color, never the color of an implied bake level. */
val ToastTask.displayColor: Long get() = bake?.color ?: 0xFF68727C

val Urgency.shortLabel: String get() = when (this) {
    Urgency.TODAY -> uiText(R.string.loc_task_rules_17e83cc2, "今天")
    Urgency.WEEK -> uiText(R.string.loc_task_rules_e16e8248, "本周")
    Urgency.MONTH -> uiText(R.string.loc_task_rules_389f0007, "本月")
    Urgency.YEAR -> uiText(R.string.loc_task_rules_fe9ea3f0, "今年")
    Urgency.LATER -> uiText(R.string.loc_task_presentation_2c4df454, "不急")
}

fun ToastTask.attributeSummary(): String = buildList {
    quantity?.let { add(if (it == 4) uiText(R.string.loc_task_presentation_5299edf6, "%1\$s+ 片", it) else uiText(R.string.loc_task_presentation_0816d828, "%1\$s 片", it)) }
    bake?.let { add(it.label) }
    urgency?.let { add(it.label) }
}.joinToString(" · ")

/** The end is independent of the deadline; never invent an end for a start marker. */
fun ToastTask.scheduleSummary(): String? {
    val first = scheduleDate ?: return null
    val last = scheduleEndDate ?: first
    if (isDateOnly) return if (last == first) uiText(R.string.loc_task_presentation_1ef3a9e7, "%1\$s · 全天", first) else uiText(R.string.loc_task_presentation_771794ac, "%1\$s → %2\$s · 全天", first, last)
    val start = startMinute ?: return first.toString()
    val end = endMinute ?: return uiText(R.string.loc_task_presentation_cb6684b2, "%1\$s %2\$s 开始 · 未设置结束", first, minuteLabel(start))
    return if (last == first) "$first ${minuteLabel(start)}–${minuteLabel(end)}"
        else "$first ${minuteLabel(start)} → $last ${minuteLabel(end)}"
}

fun ToastTask.scheduleCompactLabel(): String? {
    val first = scheduleDate ?: return null
    val last = scheduleEndDate ?: first
    fun java.time.LocalDate.shortDate() = "$monthValue/$dayOfMonth"
    if (isDateOnly) return if (first == last) uiText(R.string.loc_task_presentation_d15fdd5a, "%1\$s 全天", first.shortDate()) else uiText(R.string.loc_task_presentation_7a644fb7, "%1\$s–%2\$s 全天", first.shortDate(), last.shortDate())
    val start = startMinute ?: return first.shortDate()
    val end = endMinute ?: return uiText(R.string.loc_task_presentation_09b090bf, "%1\$s %2\$s 开始", first.shortDate(), minuteLabel(start))
    return if (first == last) "${first.shortDate()} ${minuteLabel(start)}–${minuteLabel(end)}"
        else "${first.shortDate()} ${minuteLabel(start)}→${last.shortDate()} ${minuteLabel(end)}"
}
