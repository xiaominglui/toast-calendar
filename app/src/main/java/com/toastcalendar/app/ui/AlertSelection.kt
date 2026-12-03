package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import com.toastcalendar.app.data.AlertAnchor
import com.toastcalendar.app.data.AlertSettings
import com.toastcalendar.app.data.OrderAlert
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.data.resolvedAlertAnchor
import java.io.Serializable

internal enum class AlertInputUnit(private val localizedLabel: () -> String, val minutes: Long) {
    MINUTE({ uiText(R.string.loc_alert_selection_28bf227b, "分钟") }, 1), HOUR({ uiText(R.string.loc_alert_selection_99f6904f, "小时") }, 60), DAY({ uiText(R.string.loc_recurrence_c3304d1e, "天") }, 1440), WEEK({ uiText(R.string.loc_calendar_geometry_451b8670, "周") }, 10080);

    val label: String get() = localizedLabel()
}

/** A single immutable selection can be read atomically by either reminder or order confirmation. */
internal data class AlertSelection(
    val editingIndex: Int? = null,
    val anchor: AlertAnchor = AlertAnchor.AUTO,
    val presetMinutes: Long = 30,
    val custom: Boolean = false,
    val amountText: String = "1",
    val unit: AlertInputUnit = AlertInputUnit.MINUTE,
    /** Opening or cancelling the picker alone must not alter an existing order. */
    val changed: Boolean = false,
) : Serializable {
    fun selectedAnchor(task: ToastTask): AlertAnchor {
        val hasEnd = task.hasAlertEnd()
        val hasDeadline = task.deadline != null
        val preferred = when {
            hasEnd -> AlertAnchor.END
            hasDeadline -> AlertAnchor.DEADLINE
            else -> AlertAnchor.AUTO
        }
        return when {
            anchor == AlertAnchor.END && !hasEnd -> preferred
            anchor == AlertAnchor.DEADLINE && !hasDeadline -> preferred
            anchor == AlertAnchor.AUTO -> preferred
            else -> anchor
        }
    }

    fun minutes(): Long? {
        if (!custom) return presetMinutes.takeIf { it in 0..MAX_ALERT_MINUTES }
        val amount = amountText.toLongOrNull()?.takeIf { it > 0 } ?: return null
        return runCatching { Math.multiplyExact(amount, unit.minutes) }.getOrNull()
            ?.takeIf { it <= MAX_ALERT_MINUTES }
    }

    fun inputError(): String? {
        if (!custom) return null
        return when {
            amountText.isBlank() || amountText.toLongOrNull()?.let { it <= 0 } == true -> uiText(R.string.loc_alert_selection_b296f918, "请输入大于 0 的提前时间。")
            minutes() == null -> uiText(R.string.loc_alert_selection_5bddeceb, "提前时间太长，请输入较小的数值。")
            else -> null
        }
    }

    fun isDuplicate(task: ToastTask, settings: AlertSettings): Boolean {
        val minutes = minutes() ?: return false
        val target = selectedAnchor(task).effectiveAnchor(task)
        return settings.alerts.withIndex().any { (index, alert) ->
            index != editingIndex && alert.minutesBefore == minutes && alert.anchor.effectiveAnchor(task) == target
        }
    }

    /** This only transforms a draft; the caller decides whether an unchanged selection applies. */
    fun applyTo(task: ToastTask, settings: AlertSettings): AlertSettings {
        val minutes = minutes() ?: return settings
        if (inputError() != null || isDuplicate(task, settings)) return settings
        val replacementAnchor = if (editingIndex != null && anchor == AlertAnchor.AUTO) AlertAnchor.AUTO else selectedAnchor(task)
        val replacement = OrderAlert(replacementAnchor, minutes)
        val index = editingIndex
        val alerts = settings.alerts.toMutableList()
        if (index != null && index in alerts.indices) alerts[index] = replacement else alerts.add(replacement)
        return settings.copy(alerts = alerts.toList())
    }

    companion object {
        private const val MAX_ALERT_MINUTES = Long.MAX_VALUE / 60_000L
        private val PRESET_MINUTES = setOf(0L, 5L, 10L, 30L, 60L, 1440L)

        fun forAlert(index: Int, alert: OrderAlert): AlertSelection {
            if (alert.minutesBefore in PRESET_MINUTES) {
                return AlertSelection(editingIndex = index, anchor = alert.anchor, presetMinutes = alert.minutesBefore)
            }
            val unit = AlertInputUnit.entries.asReversed().firstOrNull {
                alert.minutesBefore > 0 && alert.minutesBefore % it.minutes == 0L
            } ?: AlertInputUnit.MINUTE
            return AlertSelection(
                editingIndex = index, anchor = alert.anchor, custom = true,
                amountText = (alert.minutesBefore / unit.minutes).toString(), unit = unit,
            )
        }
    }
}

internal fun ToastTask.hasAlertEnd(): Boolean = resolvedAlertAnchor(this, AlertAnchor.END) != null
internal fun AlertAnchor.effectiveAnchor(task: ToastTask): AlertAnchor = resolvedAlertAnchor(task, this) ?: this
