package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import java.time.LocalDate
import java.util.UUID

enum class Bake(private val localizedLabel: () -> String, val color: Long) {
    LIGHT({ uiText(R.string.loc_models_02532c65, "轻烤") }, 0xFF74C0FC), MEDIUM({ uiText(R.string.loc_models_f3b6ae19, "中烤") }, 0xFF1971C2), DEEP({ uiText(R.string.loc_models_14ed57fd, "深烤") }, 0xFF364FC7);

    val label: String get() = localizedLabel()
}
enum class Urgency(private val localizedLabel: () -> String) {
    TODAY({ uiText(R.string.loc_models_22fdaf3e, "希望今天完成") }), WEEK({ uiText(R.string.loc_models_65c4bf37, "希望本周完成") }), MONTH({ uiText(R.string.loc_models_2141a07c, "希望本月完成") }), YEAR({ uiText(R.string.loc_models_982171c9, "希望今年完成") }), LATER({ uiText(R.string.loc_models_210f63e7, "慢慢来") });

    val label: String get() = localizedLabel()
}
enum class Guest(private val localizedLabel: () -> String) { WORK({ uiText(R.string.loc_models_dd9fc2c0, "工作") }), PERSONAL({ uiText(R.string.loc_models_2d7c0c32, "个人") }), FAMILY({ uiText(R.string.loc_models_7cc8d6a5, "家庭") });

    val label: String get() = localizedLabel()
}
enum class TaskStatus(private val localizedLabel: () -> String) { PENDING({ uiText(R.string.loc_models_cd83e6e1, "收件箱") }), IN_PROGRESS({ uiText(R.string.loc_models_6f1972e4, "进行中") }), DONE({ uiText(R.string.loc_models_e99b48a2, "已完成") });

    val label: String get() = localizedLabel()
}
enum class FurnaceLevel(private val localizedLabel: () -> String, val color: Long) {
    HIGH({ uiText(R.string.loc_models_2a35d688, "旺火") }, 0xFFE03131), MEDIUM_HIGH({ uiText(R.string.loc_models_9f23f3bd, "中火") }, 0xFFE8590C), MEDIUM_LOW({ uiText(R.string.loc_models_be5c9edc, "小火") }, 0xFFF59F00), LOW({ uiText(R.string.loc_models_7daf2fc4, "微火") }, 0xFF1971C2), UNAVAILABLE({ uiText(R.string.loc_models_beff4a1c, "不可用") }, 0xFFCED4DA), UNSET({ uiText(R.string.loc_models_d9c32a4c, "未知") }, 0xFFF1F3F5);

    val label: String get() = localizedLabel()
}
data class ToastTask(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val quantity: Int? = null,
    val bake: Bake? = null,
    val urgency: Urgency? = null,
    val guest: Guest = Guest.WORK,
    val deadline: LocalDate? = null,
    val notes: String = "",
    val parentId: String? = null,
    val status: TaskStatus = TaskStatus.PENDING,
    val scheduleDate: LocalDate? = null,
    val startMinute: Int? = null,
    val endMinute: Int? = null,
    val allDay: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    /** Null preserves the original single-day schedule representation. */
    val scheduleEndDate: LocalDate? = null,
    val repeatRule: RepeatRule? = null,
    val repeatSeriesId: String? = null,
    /** Original occurrence date stays stable when an individual occurrence is moved. */
    val repeatOccurrenceDate: LocalDate? = null,
    /** A persisted exception that skips one occurrence without deleting its series. */
    val repeatCancelled: Boolean = false,
    /** Null keeps existing orders quiet; an empty list explicitly disables reminders. */
    val alertSettings: AlertSettings? = null,
    val clientVip: Boolean = false,
    val delegated: Boolean = false,
) : java.io.Serializable {
    val durationMinutes: Int get() = scheduledDurationMinutes?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt() ?: when (quantity) {
        null -> 0
        1 -> 60
        2 -> 120
        3 -> 240
        else -> if (quantity > 0) 480 else 0
    }
    val isScheduled: Boolean get() = scheduleDate != null
    val isDateOnly: Boolean get() = scheduleDate != null && startMinute == null && endMinute == null
    /** A midnight endpoint belongs to the preceding day; date-only ends are inclusive. */
    val lastScheduledDate: LocalDate? get() = scheduleDate?.let { first ->
        val last = scheduleEndDate ?: first
        if (startMinute != null && endMinute == 0 && last.isAfter(first)) last.minusDays(1) else last
    }
    val isOverdue: Boolean get() = status != TaskStatus.DONE && deadline?.isBefore(LocalDate.now()) == true
}
/** A date override wins over weekday templates; null date + null weekday is the daily template. */
data class FurnaceSlot(
    val id: String = UUID.randomUUID().toString(),
    val date: LocalDate? = null,
    val dayOfWeek: Int? = null,
    val startMinute: Int,
    val endMinute: Int,
    val level: FurnaceLevel,
) : java.io.Serializable
data class TimeSuggestion(val date: LocalDate, val startMinute: Int, val endMinute: Int, val reason: String)
fun minuteLabel(minute: Int): String = "%02d:%02d".format(minute / 60, minute % 60)
