package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.app.TimePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toastcalendar.app.data.AlertAnchor
import com.toastcalendar.app.data.AlertSettings
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.data.minuteLabel

/** A staged inline picker keeps alert changes in the surrounding order draft. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AlertOptions(
    task: ToastTask,
    settings: AlertSettings,
    onSettingsChange: (AlertSettings) -> Unit,
    selection: AlertSelection?,
    onSelectionChange: (AlertSelection?) -> Unit,
) {
    val context = LocalContext.current
    val showPicker = rememberNativePicker()
    val dialogTheme = nativeDialogTheme()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    var appliedSummary by rememberSaveable { mutableStateOf<String?>(null) }
    val adding = selection != null
    val custom = selection?.custom == true
    val contentRequester = remember { BringIntoViewRequester() }
    val editorRequester = remember { BringIntoViewRequester() }
    val customRequester = remember { BringIntoViewRequester() }
    val hasEnd = task.hasAlertEnd()
    val hasDeadline = task.deadline != null
    val preferredAnchor = when {
        hasEnd -> AlertAnchor.END
        hasDeadline -> AlertAnchor.DEADLINE
        else -> AlertAnchor.AUTO
    }
    val selectedAnchor = selection?.selectedAnchor(task) ?: preferredAnchor
    val unit = selection?.unit ?: AlertInputUnit.MINUTE
    val inputError = selection?.inputError()
    val pendingMinutes = selection?.minutes()
    val duplicate = selection?.isDuplicate(task, settings) == true
    val selectionError = inputError != null || (selection?.changed == true && duplicate)
    val summarySettings = if (selection?.changed == true) selection.applyTo(task, settings) else settings
    val latestSettings by rememberUpdatedState(settings)
    val latestOnSettingsChange by rememberUpdatedState(onSettingsChange)
    LaunchedEffect(expanded, adding, custom, selection?.editingIndex, settings.alerts.size, appliedSummary) {
        if (expanded) {
            // The reminder row sits at the bottom of a scrollable order form.
            // Wait for the new controls to be measured, then reveal them above
            // the fixed Save area instead of expanding silently below it.
            withFrameNanos { }
            withFrameNanos { }
            when {
                adding && custom -> customRequester
                adding -> editorRequester
                else -> contentRequester
            }.bringIntoView()
        }
    }

    fun finishTyping() { keyboard?.hide(); focus.clearFocus() }
    fun closeAdding() { finishTyping(); onSelectionChange(null) }
    fun startAdding() {
        finishTyping()
        appliedSummary = null
        onSelectionChange(AlertSelection(anchor = preferredAnchor))
    }

    Surface(color = SurfaceGray, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        // Apply the new layout immediately, then reveal it with one smooth scroll.
        // A second height animation would keep moving hit targets during that scroll.
        Column {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button,
                onClickLabel = if (expanded) uiText(R.string.loc_alert_editor_eafd8326, "收起提醒设置") else uiText(R.string.loc_alert_editor_d862df81, "修改提醒")) {
                val opening = !expanded
                finishTyping()
                if (opening && settings.alerts.isEmpty() && selection == null) startAdding()
                expanded = opening
            }
                .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(uiText(R.string.loc_data_backup_81944e48, "提醒"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(if (selectionError) uiText(R.string.loc_alert_editor_f3640121, "请完善提醒设置") else alertCompactSummary(summarySettings, task),
                    color = if (selectionError) MaterialTheme.colorScheme.error else if (summarySettings.alerts.isEmpty()) Muted else Brand,
                    fontSize = 12.sp, modifier = Modifier.weight(1f))
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    if (expanded) uiText(R.string.loc_alert_editor_eafd8326, "收起提醒设置") else uiText(R.string.loc_alert_editor_bdad8b60, "展开提醒设置"), tint = Muted)
            }
            if (expanded) Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HorizontalDivider(color = Line)
                if (!adding) {
                    Column(Modifier.bringIntoViewRequester(contentRequester).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { startAdding() }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                            Text(uiText(R.string.loc_alert_editor_5e477f53, "添加提醒"), modifier = Modifier.padding(start = 6.dp))
                        }
                        appliedSummary?.let { Text(uiText(R.string.loc_alert_editor_0682b667, "%1\$s · 保存订单后生效", it), color = Brand, fontSize = 12.sp) }
                        if (settings.alerts.isEmpty()) Text(uiText(R.string.loc_alert_editor_a0083bfc, "不发送通知，可随时添加提醒。"), color = Muted, fontSize = 12.sp)
                    }
                    settings.alerts.forEachIndexed { index, alert ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Rounded.NotificationsNone, null, tint = Muted, modifier = Modifier.size(20.dp))
                            Column(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = uiText(R.string.loc_alert_editor_d862df81, "修改提醒")) {
                                finishTyping()
                                appliedSummary = null
                                onSelectionChange(AlertSelection.forAlert(index, alert))
                            }.semantics { contentDescription = uiText(R.string.loc_alert_editor_716f0180, "编辑提醒 %1\$s", index + 1) }
                                .heightIn(min = 48.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(alertOffsetLabel(alert.minutesBefore), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(alertTargetDescription(alert.anchor, task, settings.dateOnlyMinute),
                                    color = Muted, fontSize = 11.sp)
                            }
                            IconButton(onClick = {
                                onSettingsChange(settings.copy(alerts = settings.alerts.filterIndexed { item, _ -> item != index }))
                                appliedSummary = null
                            }, modifier = Modifier.size(44.dp)) {
                                Icon(Icons.Rounded.Close, uiText(R.string.loc_alert_editor_8ed3cd04, "移除提醒 %1\$s", index + 1), Modifier.size(17.dp), tint = Muted)
                            }
                        }
                    }
                    if (settings.alerts.isNotEmpty() && !hasEnd && !hasDeadline) {
                        Text(uiText(R.string.loc_alert_editor_23cc6012, "先设置截止日期或结束时间，提醒才会生效。"), color = Muted, fontSize = 11.sp)
                    }
                    val hasDateOnly = settings.alerts.any { alert ->
                        when (alert.anchor.effectiveAnchor(task)) {
                            AlertAnchor.END -> hasEnd && task.endMinute == null
                            AlertAnchor.DEADLINE -> hasDeadline
                            AlertAnchor.AUTO -> false
                        }
                    }
                    if (hasDateOnly) {
                        HorizontalDivider(color = Line)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(uiText(R.string.loc_alert_editor_66f12b3b, "仅日期的基准时间"), fontSize = 12.sp)
                                Text(uiText(R.string.loc_alert_editor_88ceaa18, "只设日期时，从当天这个时刻往前计算提醒。"), color = Muted, fontSize = 11.sp)
                            }
                            TextButton(onClick = {
                                finishTyping()
                                val minute = settings.dateOnlyMinute.coerceIn(0, 1439)
                                showPicker(TimePickerDialog(context, dialogTheme, { _, hour, value ->
                                    latestOnSettingsChange(latestSettings.copy(dateOnlyMinute = hour * 60 + value))
                                }, minute / 60, minute % 60, true))
                            }, modifier = Modifier.semantics { contentDescription = uiText(R.string.loc_alert_editor_66f12b3b, "仅日期的基准时间") }) {
                                Text(minuteLabel(settings.dateOnlyMinute))
                            }
                        }
                    }
                } else {
                    Column(Modifier.bringIntoViewRequester(editorRequester),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (selection?.editingIndex != null || settings.alerts.isEmpty()) uiText(R.string.loc_alert_editor_d862df81, "修改提醒") else uiText(R.string.loc_alert_editor_5e477f53, "添加提醒"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            TextButton(onClick = { closeAdding() },
                                modifier = Modifier.semantics { contentDescription = uiText(R.string.loc_alert_editor_7f3a441e, "取消添加提醒") }) { Text(uiText(R.string.loc_main_activity_4d0b4688, "取消")) }
                        }
                        if (hasEnd && hasDeadline) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(uiText(R.string.loc_alert_scheduler_a0bb9f49, "结束时间") to AlertAnchor.END, uiText(R.string.loc_alert_editor_9b3177f0, "截止日期") to AlertAnchor.DEADLINE).forEach { (label, value) ->
                                    AlertChoice(label, selectedAnchor == value, Modifier.weight(1f).semantics {
                                        contentDescription = uiText(R.string.loc_alert_editor_091f791e, "提醒基准 %1\$s", label)
                                    }) {
                                        finishTyping(); onSelectionChange(selection?.copy(anchor = value, changed = true))
                                    }
                                }
                            }
                        } else Text(when (selectedAnchor) {
                            AlertAnchor.END -> uiText(R.string.loc_alert_editor_394a73d7, "针对结束时间")
                            AlertAnchor.DEADLINE -> uiText(R.string.loc_alert_editor_bf5b12e8, "针对截止日期")
                            AlertAnchor.AUTO -> uiText(R.string.loc_alert_editor_8be43af3, "设置截止日期或结束时间后才会提醒")
                        }, color = Muted, fontSize = 12.sp)
                        listOf(
                            listOf(0L, 5L),
                            listOf(10L, 30L),
                            listOf(60L, 1440L),
                        ).forEach { offsets ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                offsets.forEach { minutes ->
                                    AlertChoice(alertOffsetLabel(minutes), !custom && selection?.presetMinutes == minutes, Modifier.weight(1f).semantics {
                                        contentDescription = uiText(R.string.loc_alert_editor_4b19da7e, "提醒快捷选项 %1\$s", alertOffsetLabel(minutes))
                                    }) {
                                        finishTyping(); onSelectionChange(selection?.copy(custom = false, presetMinutes = minutes, changed = true))
                                    }
                                }
                            }
                        }
                        AlertChoice(uiText(R.string.loc_alert_editor_c493338e, "自定义"), custom, Modifier.fillMaxWidth()) {
                            finishTyping(); onSelectionChange(selection?.copy(custom = true, changed = true))
                        }
                        Column(Modifier.bringIntoViewRequester(customRequester), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (custom) Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(uiText(R.string.loc_alert_editor_d7929557, "提前"), fontSize = 13.sp)
                                    OutlinedTextField(selection?.amountText.orEmpty(), { value ->
                                        if (value.all(Char::isDigit)) onSelectionChange(selection?.copy(amountText = value, changed = true))
                                    }, modifier = Modifier.weight(1f).semantics { contentDescription = uiText(R.string.loc_alert_editor_a0508290, "提前时间数值") },
                                        singleLine = true, shape = RoundedCornerShape(10.dp), isError = inputError != null,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = { finishTyping() }))
                                    Text(unit.label, fontSize = 13.sp)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    AlertInputUnit.entries.forEach { value ->
                                        AlertChoice(value.label, unit == value, Modifier.weight(1f).semantics {
                                            contentDescription = uiText(R.string.loc_alert_editor_0b030b50, "自定义提醒单位 %1\$s", value.label)
                                        }) { finishTyping(); onSelectionChange(selection?.copy(unit = value, changed = true)) }
                                    }
                                }
                            }
                            inputError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                            if (duplicate) Text(uiText(R.string.loc_alert_editor_1f0cddeb, "已添加相同提醒，请选择其他时间。"), color = Muted, fontSize = 12.sp)
                            if (selectedAnchor == AlertAnchor.AUTO) {
                                Text(uiText(R.string.loc_alert_editor_a2b75cda, "自动以结束时间为准；未设置结束时间时，使用截止日期。"), color = Muted, fontSize = 11.sp)
                            }
                            Button(onClick = {
                                // Capture this composition's input explicitly. A local function
                                // reference can compare equal while retaining an older amount.
                                val minutes = pendingMinutes
                                if (minutes != null && inputError == null && !duplicate) {
                                    onSettingsChange(checkNotNull(selection).applyTo(task, settings))
                                    appliedSummary = "${if (selection.editingIndex != null) uiText(R.string.loc_alert_editor_60ba10ef, "已修改为") else uiText(R.string.loc_alert_editor_57828673, "已添加")}${alertOffsetLabel(minutes)}"
                                    closeAdding()
                                }
                            }, enabled = inputError == null && pendingMinutes != null && !duplicate,
                                shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().semantics {
                                    contentDescription = if (selection?.editingIndex != null) uiText(R.string.loc_alert_editor_77f28fd1, "确认修改提醒") else uiText(R.string.loc_alert_editor_e5b88944, "确认添加提醒")
                                }) {
                                Text(if (selection?.editingIndex != null) uiText(R.string.loc_alert_editor_77f28fd1, "确认修改提醒") else uiText(R.string.loc_alert_editor_e5b88944, "确认添加提醒"))
                            }
                            Text(uiText(R.string.loc_alert_editor_5ee9cd7d, "提醒随订单一起保存，保存后生效。"), color = Muted, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

/** Detail copy uses the same resolved targets as the editor without requiring composition. */
fun alertSummary(settings: AlertSettings, task: ToastTask): String {
    if (settings.alerts.isEmpty()) return uiText(R.string.loc_alert_editor_0d85de06, "不提醒")
    return settings.alerts.joinToString("；") { alert ->
        "${alertTargetDescription(alert.anchor, task, settings.dateOnlyMinute)} · ${alertOffsetLabel(alert.minutesBefore)}"
    }
}

private fun alertCompactSummary(settings: AlertSettings, task: ToastTask): String = when {
    settings.alerts.isEmpty() -> uiText(R.string.loc_alert_editor_0d85de06, "不提醒")
    settings.alerts.size > 1 -> uiText(R.string.loc_alert_editor_c575ebfd, "%1\$s 个提醒", settings.alerts.size)
    !task.hasAlertEnd() && task.deadline == null -> uiText(R.string.loc_alert_editor_583ef063, "%1\$s · 待设置日期", alertOffsetLabel(settings.alerts.first().minutesBefore))
    else -> alertOffsetLabel(settings.alerts.first().minutesBefore)
}

private fun alertTargetDescription(anchor: AlertAnchor, task: ToastTask, dateOnlyMinute: Int): String {
    val auto = if (anchor == AlertAnchor.AUTO) uiText(R.string.loc_alert_editor_8c41968d, " · 自动") else ""
    return when (anchor.effectiveAnchor(task)) {
        AlertAnchor.END -> if (task.hasAlertEnd()) {
            uiText(R.string.loc_alert_editor_45608e1b, "结束时间 · %1\$s %2\$s%3\$s", task.scheduleEndDate ?: task.scheduleDate, minuteLabel(task.endMinute ?: dateOnlyMinute), auto)
        } else uiText(R.string.loc_alert_editor_32602634, "结束时间 · 待设置")
        AlertAnchor.DEADLINE -> task.deadline?.let { uiText(R.string.loc_alert_editor_f5cf2a75, "截止日期 · %1\$s %2\$s%3\$s", it, minuteLabel(dateOnlyMinute), auto) } ?: uiText(R.string.loc_alert_editor_2a96dcf1, "截止日期 · 待设置")
        AlertAnchor.AUTO -> uiText(R.string.loc_alert_editor_2770a68c, "设置截止日期或结束时间后生效")
    }
}

internal fun alertOffsetLabel(minutes: Long): String = when {
    minutes == 0L -> uiText(R.string.loc_alert_editor_a3d5ef76, "准时")
    minutes % 10080L == 0L -> uiText(R.string.loc_alert_editor_a90cbcb1, "提前 %1\$s 周", minutes / 10080L)
    minutes % 1440L == 0L -> uiText(R.string.loc_alert_editor_f616ce27, "提前 %1\$s 天", minutes / 1440L)
    minutes % 60L == 0L -> uiText(R.string.loc_alert_editor_5b2b8b00, "提前 %1\$s 小时", minutes / 60L)
    else -> uiText(R.string.loc_alert_editor_2007c172, "提前 %1\$s 分钟", minutes)
}

@Composable
private fun AlertChoice(title: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, color = if (selected) BrandSoft else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (selected) Brand else Line), shape = RoundedCornerShape(10.dp),
        modifier = modifier.semantics { this.selected = selected }) {
        Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = if (selected) Brand else Ink, fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
        }
    }
}
