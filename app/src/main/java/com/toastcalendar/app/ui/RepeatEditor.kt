package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.app.DatePickerDialog
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toastcalendar.app.data.RepeatRule
import com.toastcalendar.app.data.RepeatUnit
import com.toastcalendar.app.data.occurrenceDates
import com.toastcalendar.app.data.firstOccurrenceDate
import com.toastcalendar.app.data.repeatLabel
import com.toastcalendar.app.data.summary
import com.toastcalendar.app.data.frequencyLabel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.ZoneId

/** Inline recurrence editor; the surrounding task editor owns the draft and its save action. */
@Composable
fun RepeatOptions(
    rule: RepeatRule?,
    startDate: LocalDate,
    onRuleChange: (RepeatRule?) -> Unit,
    onValidationChange: (String?) -> Unit = {},
) {
    val context = LocalContext.current
    val showPicker = rememberNativePicker()
    val dialogTheme = nativeDialogTheme()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    var custom by rememberSaveable {
        mutableStateOf(rule != null && (rule.interval != 1 || rule.untilDate != null || rule.count != null || rule.hasCustomDate))
    }
    var intervalText by rememberSaveable { mutableStateOf((rule?.interval ?: 1).toString()) }
    var unitName by rememberSaveable { mutableStateOf((rule?.unit ?: RepeatUnit.DAY).name) }
    var untilName by rememberSaveable {
        mutableStateOf(when { rule?.untilDate != null -> "DATE"; rule?.count != null -> "COUNT"; else -> "FOREVER" })
    }
    var untilEpochDay by rememberSaveable { mutableLongStateOf((rule?.untilDate ?: startDate).toEpochDay()) }
    var countText by rememberSaveable { mutableStateOf((rule?.count ?: 10).toString()) }
    var chosenWeekday by rememberSaveable { mutableStateOf(rule?.weekday) }
    var chosenMonthDay by rememberSaveable { mutableStateOf(rule?.monthDay.takeIf { rule?.unit == RepeatUnit.MONTH }) }
    var chosenYearMonth by rememberSaveable { mutableStateOf(rule?.yearMonth) }
    var chosenYearDay by rememberSaveable { mutableStateOf(rule?.monthDay.takeIf { rule?.unit == RepeatUnit.YEAR }) }
    var dateField by rememberSaveable { mutableStateOf<RepeatDateField?>(null) }
    val unit = RepeatUnit.valueOf(unitName)
    val untilDate = LocalDate.ofEpochDay(untilEpochDay)
    val interval = intervalText.toIntOrNull()
    val count = countText.toIntOrNull()
    fun calendarPattern(value: RepeatUnit) = RepeatRule(
        unit = value,
        weekday = chosenWeekday.takeIf { value == RepeatUnit.WEEK },
        monthDay = when (value) {
            RepeatUnit.MONTH -> chosenMonthDay
            RepeatUnit.YEAR -> chosenYearDay.takeIf { chosenYearMonth != null }
            else -> null
        },
        yearMonth = chosenYearMonth.takeIf { value == RepeatUnit.YEAR },
    )
    val firstDate = calendarPattern(unit).firstOccurrenceDate(startDate)
    val error = if (!custom) null else when {
        interval == null || interval < 1 -> uiText(R.string.loc_repeat_editor_2527de6f, "请输入大于 0 的重复间隔。")
        untilName == "COUNT" && (count == null || count < 1) -> uiText(R.string.loc_repeat_editor_32a8b168, "请输入大于 0 的重复次数。")
        firstDate == null -> uiText(R.string.loc_repeat_editor_d93fcea5, "找不到首次重复日期。")
        untilName == "DATE" && untilDate < firstDate -> uiText(R.string.loc_repeat_editor_86625f2f, "结束日期不能早于第一次重复的日期。")
        else -> null
    }
    val validationCallback by rememberUpdatedState(onValidationChange)
    LaunchedEffect(error) { validationCallback(error) }

    fun publishCustom(
        newIntervalText: String = intervalText,
        newUnit: RepeatUnit = unit,
        newUntil: String = untilName,
        newUntilDate: LocalDate = untilDate,
        newCountText: String = countText,
    ) {
        val every = newIntervalText.toIntOrNull()?.takeIf { it > 0 } ?: return
        val occurrences = if (newUntil == "COUNT") newCountText.toIntOrNull()?.takeIf { it > 0 } ?: return else null
        val pattern = calendarPattern(newUnit)
        val first = pattern.firstOccurrenceDate(startDate) ?: return
        if (newUntil == "DATE" && newUntilDate < first) return
        onRuleChange(pattern.copy(interval = every,
            untilDate = newUntilDate.takeIf { newUntil == "DATE" }, count = occurrences))
    }
    fun finishTyping() { keyboard?.hide(); focus.clearFocus() }
    fun choosePreset(value: RepeatUnit?) {
        finishTyping()
        custom = false
        chosenWeekday = null
        chosenMonthDay = null
        chosenYearMonth = null
        chosenYearDay = null
        if (value == null) onRuleChange(null)
        else {
            unitName = value.name
            intervalText = "1"
            untilName = "FOREVER"
            onRuleChange(RepeatRule(unit = value))
        }
    }
    fun chooseUntil(value: String) {
        finishTyping()
        untilName = value
        val earliest = firstDate ?: startDate
        if (value == "DATE" && untilDate < earliest) {
            untilEpochDay = earliest.toEpochDay()
            publishCustom(newUntil = value, newUntilDate = earliest)
        } else publishCustom(newUntil = value)
    }

    Surface(color = SurfaceGray, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.animateContentSize()) {
            Row(Modifier.fillMaxWidth().clickable { finishTyping(); expanded = !expanded }.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(uiText(R.string.loc_board_screen_6e708ba7, "重复"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(if (error != null) uiText(R.string.loc_repeat_editor_07fc3e03, "请完善重复设置") else repeatEditorSummary(rule, startDate), color = if (rule == null) Muted else Brand,
                    fontSize = 12.sp, modifier = Modifier.weight(1f))
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    if (expanded) uiText(R.string.loc_repeat_editor_bf1764a2, "收起重复设置") else uiText(R.string.loc_repeat_editor_29c8516d, "展开重复设置"), tint = Muted)
            }
            if (expanded) Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HorizontalDivider(color = Line)
                val presetRows = listOf(
                    listOf(uiText(R.string.loc_repeat_editor_d081b5aa, "不重复") to null, uiText(R.string.loc_recurrence_5e4715ff, "每天") to RepeatUnit.DAY, RepeatRule(RepeatUnit.WEEK).frequencyLabel(startDate) to RepeatUnit.WEEK),
                    listOf(RepeatRule(RepeatUnit.MONTH).frequencyLabel(startDate) to RepeatUnit.MONTH, RepeatRule(RepeatUnit.YEAR).frequencyLabel(startDate) to RepeatUnit.YEAR),
                )
                presetRows.forEachIndexed { row, options ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        options.forEach { (title, value) ->
                            RepeatChoice(title, if (value == null) rule == null && !custom else !custom && rule?.unit == value,
                                Modifier.weight(1f)) { choosePreset(value) }
                        }
                        if (row == 1) RepeatChoice(uiText(R.string.loc_alert_editor_c493338e, "自定义"), custom, Modifier.weight(1f)) {
                            finishTyping(); custom = true
                            publishCustom()
                        }
                    }
                }
                if (custom) {
                    HorizontalDivider(color = Line)
                    Text(uiText(R.string.loc_repeat_editor_6888e19d, "重复间隔"), fontSize = 12.sp, color = Muted)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(uiText(R.string.loc_repeat_editor_7757f757, "每"), fontSize = 13.sp)
                        OutlinedTextField(intervalText, { value ->
                            if (value.all(Char::isDigit)) { intervalText = value; publishCustom(newIntervalText = value) }
                        }, modifier = Modifier.weight(1f).semantics { contentDescription = uiText(R.string.loc_repeat_editor_a1314100, "重复间隔数值") },
                            singleLine = true, shape = RoundedCornerShape(10.dp),
                            isError = interval == null || interval < 1,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { finishTyping() }))
                        Text(unit.repeatUnitLabel(), fontSize = 13.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RepeatUnit.entries.forEach { item ->
                            RepeatChoice(item.repeatUnitLabel(), unit == item, Modifier.weight(1f)) {
                                finishTyping(); unitName = item.name; publishCustom(newUnit = item)
                            }
                        }
                    }
                    val yearMonth = chosenYearMonth ?: startDate.month
                    val yearDay = chosenYearDay ?: startDate.dayOfMonth.coerceAtMost(yearMonth.maxLength())
                    when (unit) {
                        RepeatUnit.DAY -> Unit
                        RepeatUnit.WEEK -> RepeatDateRow(uiText(R.string.loc_repeat_editor_60f0e055, "重复星期")) {
                            TextButton(onClick = { finishTyping(); dateField = RepeatDateField.WEEKDAY },
                                modifier = Modifier.semantics { contentDescription = uiText(R.string.loc_repeat_editor_fef1e657, "选择重复星期") }) {
                                Text((chosenWeekday ?: startDate.dayOfWeek).repeatLabel())
                                Icon(Icons.Rounded.ExpandMore, null)
                            }
                        }
                        RepeatUnit.MONTH -> RepeatDateRow(uiText(R.string.loc_repeat_editor_0d3bdf6e, "每月日期")) {
                            TextButton(onClick = { finishTyping(); dateField = RepeatDateField.MONTH_DAY },
                                modifier = Modifier.semantics { contentDescription = uiText(R.string.loc_repeat_editor_4bc94109, "选择每月日期") }) {
                                Text(uiText(R.string.loc_recurrence_cca23f5d, "%1\$s日", chosenMonthDay ?: startDate.dayOfMonth))
                                Icon(Icons.Rounded.ExpandMore, null)
                            }
                        }
                        RepeatUnit.YEAR -> RepeatDateRow(uiText(R.string.loc_repeat_editor_65090eae, "每年日期")) {
                            TextButton(onClick = { finishTyping(); dateField = RepeatDateField.YEAR_MONTH },
                                modifier = Modifier.semantics { contentDescription = uiText(R.string.loc_repeat_editor_ee7c2a7d, "选择重复月份") }) {
                                Text(uiText(R.string.loc_calendar_view_653f66b7, "%1\$s月", yearMonth.value))
                                Icon(Icons.Rounded.ExpandMore, null)
                            }
                            TextButton(onClick = { finishTyping(); dateField = RepeatDateField.YEAR_DAY },
                                modifier = Modifier.semantics { contentDescription = uiText(R.string.loc_repeat_editor_437afef9, "选择每年日期") }) {
                                Text(uiText(R.string.loc_recurrence_cca23f5d, "%1\$s日", yearDay))
                                Icon(Icons.Rounded.ExpandMore, null)
                            }
                        }
                    }
                    dateField?.let { field ->
                        val values = when (field) {
                            RepeatDateField.WEEKDAY -> DayOfWeek.entries.map { it.repeatLabel() }
                            RepeatDateField.MONTH_DAY -> (1..31).map { uiText(R.string.loc_recurrence_cca23f5d, "%1\$s日", it) }
                            RepeatDateField.YEAR_MONTH -> (1..12).map { uiText(R.string.loc_calendar_view_653f66b7, "%1\$s月", it) }
                            RepeatDateField.YEAR_DAY -> (1..yearMonth.maxLength()).map { uiText(R.string.loc_recurrence_cca23f5d, "%1\$s日", it) }
                        }
                        val selected = when (field) {
                            RepeatDateField.WEEKDAY -> (chosenWeekday ?: startDate.dayOfWeek).value
                            RepeatDateField.MONTH_DAY -> chosenMonthDay ?: startDate.dayOfMonth
                            RepeatDateField.YEAR_MONTH -> yearMonth.value
                            RepeatDateField.YEAR_DAY -> yearDay
                        }
                        RepeatDateDialog(field, values, selected, onDismiss = { dateField = null }) { value ->
                            when (field) {
                                RepeatDateField.WEEKDAY -> chosenWeekday = DayOfWeek.of(value)
                                RepeatDateField.MONTH_DAY -> chosenMonthDay = value
                                RepeatDateField.YEAR_MONTH -> {
                                    chosenYearMonth = Month.of(value)
                                    chosenYearDay = yearDay.coerceAtMost(Month.of(value).maxLength())
                                }
                                RepeatDateField.YEAR_DAY -> {
                                    chosenYearMonth = yearMonth
                                    chosenYearDay = value
                                }
                            }
                            dateField = null
                            publishCustom()
                        }
                    }
                    Text(uiText(R.string.loc_repeat_editor_9ea115ae, "何时结束重复"), fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 2.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(uiText(R.string.loc_repeat_editor_a3752d4f, "永不结束") to "FOREVER", uiText(R.string.loc_furnace_editor_eb42973f, "指定日期") to "DATE", uiText(R.string.loc_repeat_editor_bfcb1f58, "重复次数") to "COUNT").forEach { (label, value) ->
                            RepeatChoice(label, untilName == value, Modifier.weight(1f)) { chooseUntil(value) }
                        }
                    }
                    if (untilName == "DATE") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(uiText(R.string.loc_repeat_editor_39f32966, "结束重复日期"), fontSize = 12.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                finishTyping()
                                val earliest = firstDate ?: startDate
                                val initial = maxOf(earliest, untilDate)
                                showPicker(DatePickerDialog(context, dialogTheme, { _, year, month, day ->
                                    val chosen = LocalDate.of(year, month + 1, day)
                                    untilEpochDay = chosen.toEpochDay(); publishCustom(newUntilDate = chosen)
                                }, initial.year, initial.monthValue - 1, initial.dayOfMonth).apply {
                                    datePicker.minDate = earliest.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                                })
                            }, modifier = Modifier.semantics { contentDescription = uiText(R.string.loc_repeat_editor_368cd5ca, "重复结束日期") }) { Text(untilDate.toString()) }
                        }
                        Text(uiText(R.string.loc_repeat_editor_419c0f4b, "当天开始的订单也会生成。"), color = Muted, fontSize = 11.sp)
                    }
                    if (untilName == "COUNT") {
                        OutlinedTextField(countText, { value ->
                            if (value.all(Char::isDigit)) { countText = value; publishCustom(newCountText = value) }
                        }, label = { Text(uiText(R.string.loc_repeat_editor_bfcb1f58, "重复次数")) }, suffix = { Text(uiText(R.string.loc_repeat_editor_5e5b8169, "次")) },
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = uiText(R.string.loc_repeat_editor_39c2a067, "重复次数数值") },
                            singleLine = true, shape = RoundedCornerShape(10.dp), isError = count == null || count < 1,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { finishTyping() }))
                        Text(uiText(R.string.loc_repeat_editor_e7fecdab, "次数包含第一次。选 1 次表示只生成第一次。"), color = Muted, fontSize = 11.sp)
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                }
                if (error == null && rule != null) {
                    val preview = remember(rule, startDate) {
                        occurrenceDates(rule, startDate, startDate, LocalDate.MAX, limit = 3)
                    }
                    preview.firstOrNull()?.let { first ->
                        Text(uiText(R.string.loc_repeat_editor_e128e3cc, "首次 %1\$s · %2\$s", first, repeatEditorSummary(rule, startDate)), color = Muted, fontSize = 11.sp)
                    }
                    Text(uiText(R.string.loc_repeat_editor_00feb422, "日期预览：%1\$s", preview.joinToString("、")), color = Muted, fontSize = 11.sp)
                    Text(uiText(R.string.loc_repeat_editor_5ccae433, "每次订单可单独完成。"), color = Muted, fontSize = 11.sp)
                }
            }
        }
    }
}

private enum class RepeatDateField(val title: String, val columns: Int) {
    WEEKDAY(uiText(R.string.loc_furnace_editor_6e42eba8, "选择星期"), 4),
    MONTH_DAY(uiText(R.string.loc_repeat_editor_4bc94109, "选择每月日期"), 5),
    YEAR_MONTH(uiText(R.string.loc_repeat_editor_b369243d, "选择月份"), 4),
    YEAR_DAY(uiText(R.string.loc_repeat_editor_437afef9, "选择每年日期"), 5),
}

@Composable
private fun RepeatDateRow(title: String, choices: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 13.sp, modifier = Modifier.weight(1f))
        choices()
    }
}

@Composable
private fun RepeatDateDialog(field: RepeatDateField, values: List<String>, selected: Int, onDismiss: () -> Unit, onChoose: (Int) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(field.title) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                values.chunked(field.columns).forEachIndexed { row, labels ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        labels.forEachIndexed { column, label ->
                            val value = row * field.columns + column + 1
                            RepeatChoice(label, selected == value, Modifier.weight(1f)) { onChoose(value) }
                        }
                        repeat(field.columns - labels.size) { Box(Modifier.weight(1f)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.loc_main_activity_4d0b4688, "取消")) } },
    )
}

internal fun repeatEditorSummary(rule: RepeatRule?, startDate: LocalDate): String {
    return rule?.summary(startDate) ?: uiText(R.string.loc_repeat_editor_d081b5aa, "不重复")
}

private fun RepeatUnit.repeatUnitLabel(): String = when (this) {
    RepeatUnit.DAY -> uiText(R.string.loc_recurrence_c3304d1e, "天")
    RepeatUnit.WEEK -> uiText(R.string.loc_calendar_geometry_451b8670, "周")
    RepeatUnit.MONTH -> uiText(R.string.loc_calendar_geometry_d9b59879, "月")
    RepeatUnit.YEAR -> uiText(R.string.loc_calendar_geometry_6f14c264, "年")
}

@Composable
private fun RepeatChoice(title: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, color = if (selected) BrandSoft else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (selected) Brand else Line), shape = RoundedCornerShape(10.dp),
        modifier = modifier.semantics { this.selected = selected }) {
        Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 4.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = if (selected) Brand else Ink, fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
        }
    }
}
