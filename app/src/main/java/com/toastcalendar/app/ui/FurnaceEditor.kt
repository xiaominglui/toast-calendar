package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.app.DatePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toastcalendar.app.data.*
import java.time.LocalDate
import java.util.UUID

// Keep an empty list as a real saved value, so deleting every interval survives recreation.
private val FurnaceDraftSaver = Saver<List<FurnaceSlot>, ArrayList<FurnaceSlot>>(
    save = { ArrayList(it) },
    restore = { it.toList() },
)

/** Edits a complete date, daily, or weekday scope. Other scopes are preserved by the caller. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FurnaceEditor(
    date: LocalDate? = null,
    slots: List<FurnaceSlot>,
    onSave: (List<FurnaceSlot>, LocalDate?, Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val showPicker = rememberNativePicker()
    val dialogTheme = nativeDialogTheme()
    var scopeDate by rememberSaveable { mutableStateOf(date) }
    var scopeWeekday by rememberSaveable { mutableStateOf<Int?>(null) }
    fun scopeSlots(day: LocalDate?, weekday: Int?): List<FurnaceSlot> {
        val scoped = slots.filter { it.date == day && it.dayOfWeek == weekday }.sortedBy { it.startMinute }
        // The repository uses this single record to preserve an explicitly unknown scope.
        // Show it as blank so adding a real interval never overlaps an implementation marker.
        val onlySlot = scoped.singleOrNull()
        return if (onlySlot != null && onlySlot.level == FurnaceLevel.UNSET && onlySlot.startMinute == 0 && onlySlot.endMinute == 1440) emptyList() else scoped
    }
    var initialSlots by rememberSaveable(stateSaver = FurnaceDraftSaver) { mutableStateOf(scopeSlots(date, null)) }
    var draft by rememberSaveable(stateSaver = FurnaceDraftSaver) { mutableStateOf(initialSlots) }
    var editingSlot by rememberSaveable { mutableStateOf<FurnaceSlot?>(null) }
    var addSlot by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var pendingScope by rememberSaveable { mutableStateOf<Pair<LocalDate?, Int?>?>(null) }
    var weekdayMenu by rememberSaveable { mutableStateOf(false) }
    var validation by rememberSaveable { mutableStateOf<String?>(null) }
    val dirty = draft != initialSlots
    fun changeScope(day: LocalDate?, weekday: Int?) {
        scopeDate = day; scopeWeekday = weekday
        initialSlots = scopeSlots(day, weekday); draft = initialSlots; validation = null
    }
    fun requestScope(day: LocalDate?, weekday: Int?) {
        if (scopeDate == day && scopeWeekday == weekday) return
        if (dirty) pendingScope = day to weekday else changeScope(day, weekday)
    }
    fun pickDate() {
        val initial = scopeDate ?: LocalDate.now()
        showPicker(DatePickerDialog(context, dialogTheme, { _, y, m, d -> requestScope(LocalDate.of(y, m + 1, d), null) }, initial.year, initial.monthValue - 1, initial.dayOfMonth))
    }
    val sheet = rememberDraftSheet(dirty, onDiscardRequested = { confirmDiscard = true }, onDismiss = onDismiss)
    ModalBottomSheet(onDismissRequest = sheet.onDismissRequest, sheetState = sheet.state, containerColor = Panel,
        dragHandle = { BottomSheetDefaults.DragHandle(color = Line) }) {
        Column(Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * .86f).dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(uiText(R.string.loc_furnace_editor_5f82361e, "炉温设定"), fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text(uiText(R.string.loc_furnace_editor_b001a1ca, "照顾自己的精力节奏"), color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
                IconButton(onClick = sheet.onDismissRequest) { Icon(Icons.Rounded.Close, uiText(R.string.loc_main_activity_6c14bd7f, "关闭")) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Spacer(Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EditorOption(uiText(R.string.loc_furnace_editor_eb42973f, "指定日期"), null, scopeDate != null, Modifier.weight(1f)) { if (scopeDate == null) requestScope(date ?: LocalDate.now(), null) }
                    EditorOption(uiText(R.string.loc_furnace_editor_04219df6, "每天模板"), null, scopeDate == null && scopeWeekday == null, Modifier.weight(1f)) { requestScope(null, null) }
                    EditorOption(uiText(R.string.loc_furnace_editor_ecd98c35, "每周模板"), null, scopeWeekday != null, Modifier.weight(1f)) { if (scopeWeekday == null) requestScope(null, LocalDate.now().dayOfWeek.value) }
                }
                if (scopeDate != null) {
                    OutlinedButton(onClick = ::pickDate, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { Text(scopeDate.toString()); Spacer(Modifier.width(8.dp)); Icon(Icons.Rounded.ExpandMore, uiText(R.string.loc_furnace_editor_8be21651, "选择日期"), Modifier.size(18.dp)) }
                } else if (scopeWeekday != null) {
                    Box {
                        OutlinedButton(onClick = { weekdayMenu = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { Text(weekdayName(scopeWeekday!!)); Spacer(Modifier.width(8.dp)); Icon(Icons.Rounded.ExpandMore, uiText(R.string.loc_furnace_editor_6e42eba8, "选择星期"), Modifier.size(18.dp)) }
                        DropdownMenu(expanded = weekdayMenu, onDismissRequest = { weekdayMenu = false }) {
                            (1..7).forEach { weekday -> DropdownMenuItem(text = { Text(weekdayName(weekday)) }, onClick = { weekdayMenu = false; requestScope(null, weekday) }) }
                        }
                    }
                }
                Text(when { scopeDate != null -> uiText(R.string.loc_furnace_editor_c350d7aa, "只用于这一天，优先于每周和每天模板。"); scopeWeekday != null -> uiText(R.string.loc_furnace_editor_31aa7327, "用于每个%1\$s，优先于每天模板。", weekdayName(scopeWeekday!!)); else -> uiText(R.string.loc_furnace_editor_7e27ce67, "每天默认使用这份模板。") }, color = Muted, fontSize = 11.sp)
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    FurnacePreview(draft, Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(5.dp)))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { listOf("00:00", "06:00", "12:00", "18:00", "24:00").forEach { Text(it, color = Muted, fontSize = 10.sp) } }
                }
                Surface(color = SurfaceGray, shape = RoundedCornerShape(12.dp)) {
                    Text(uiText(R.string.loc_furnace_editor_72350b04, "未设置炉温的时段显示为「未知」，时间推荐会跳过这些时段。"), color = Muted, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(12.dp))
                }
                if (draft.isEmpty()) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(uiText(R.string.loc_furnace_editor_e165de55, "还没有设定炉温"), fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Text(uiText(R.string.loc_furnace_editor_f2ebb5b5, "添加时段，设置这段时间可投入的精力。"), fontSize = 12.sp, color = Muted)
                    }
                }
                draft.sortedBy { it.startMinute }.forEach { slot ->
                    Surface(color = Panel, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, Line)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(9.dp).clip(RoundedCornerShape(3.dp)).background(Color(slot.level.color)))
                                TextButton(onClick = { editingSlot = slot }) { Text("${minuteLabel(slot.startMinute)}  →  ${minuteLabel(slot.endMinute)}", color = Ink, fontWeight = FontWeight.SemiBold) }
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { draft = draft.filterNot { it.id == slot.id }; validation = null }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.DeleteOutline, uiText(R.string.loc_furnace_editor_a82c7608, "删除 %1\$s 的炉温时段", minuteLabel(slot.startMinute)), tint = Muted, modifier = Modifier.size(19.dp)) }
                            }
                            FurnaceLevel.entries.chunked(3).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    row.forEach { level -> FurnaceLevelChip(level, slot.level == level, Modifier.weight(1f)) {
                                        draft = draft.map { if (it.id == slot.id) it.copy(level = level) else it }; validation = null
                                    } }
                                }
                            }
                        }
                    }
                }
                OutlinedButton(onClick = { addSlot = true }, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, Line)) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(uiText(R.string.loc_furnace_editor_0c4fd5f8, "添加时段"))
                }
                validation?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                Spacer(Modifier.height(2.dp))
            }
            Button(onClick = {
                val problem = validateFurnaceSlots(draft)
                if (problem != null) validation = problem
                else onSave(draft.sortedBy { it.startMinute }.map { it.copy(date = scopeDate, dayOfWeek = scopeWeekday) }, scopeDate, scopeWeekday)
            }, modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 12.dp).height(50.dp), shape = RoundedCornerShape(14.dp)) { Text(uiText(R.string.loc_furnace_editor_6fbd57f0, "保存炉温"), fontWeight = FontWeight.SemiBold) }
        }
    }
    if (addSlot || editingSlot != null) {
        val existing = editingSlot
        val defaultStart = firstFreeQuarter(draft)
        FurnaceSlotDialog(existing, defaultStart, onDismiss = { addSlot = false; editingSlot = null }, onConfirm = { start, end, level ->
            val next = FurnaceSlot(id = existing?.id ?: UUID.randomUUID().toString(), date = scopeDate, dayOfWeek = scopeWeekday, startMinute = start, endMinute = end, level = level)
            val updated = draft.filterNot { it.id == next.id } + next
            val problem = validateFurnaceSlots(updated)
            if (problem != null) problem else { draft = updated.sortedBy { it.startMinute }; validation = null; addSlot = false; editingSlot = null; null }
        })
    }
    if (confirmDiscard) AlertDialog(onDismissRequest = { confirmDiscard = false }, title = { Text(uiText(R.string.loc_furnace_editor_7de3153c, "放弃未保存的炉温？")) }, text = { Text(uiText(R.string.loc_furnace_editor_bc529e78, "继续编辑可保留当前设定。")) },
        confirmButton = { TextButton(onClick = { confirmDiscard = false }) { Text(uiText(R.string.loc_main_activity_3a481bc7, "继续编辑")) } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false; onDismiss() }) { Text(uiText(R.string.loc_furnace_editor_1cead06d, "放弃修改"), color = MaterialTheme.colorScheme.error) } })
    if (pendingScope != null) AlertDialog(onDismissRequest = { pendingScope = null }, title = { Text(uiText(R.string.loc_furnace_editor_67148763, "切换炉温设置范围？")) }, text = { Text(uiText(R.string.loc_furnace_editor_17aeb744, "切换会丢弃当前修改。要保存，请先返回。")) },
        confirmButton = { TextButton(onClick = { pendingScope?.let { changeScope(it.first, it.second) }; pendingScope = null }) { Text(uiText(R.string.loc_furnace_editor_49c3c4c8, "放弃并切换")) } },
        dismissButton = { TextButton(onClick = { pendingScope = null }) { Text(uiText(R.string.loc_main_activity_3a481bc7, "继续编辑")) } })
}

@Composable
private fun FurnaceSlotDialog(
    slot: FurnaceSlot?,
    defaultStart: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int, FurnaceLevel) -> String?,
) {
    var start by rememberSaveable(slot?.id) { mutableIntStateOf(slot?.startMinute ?: defaultStart) }
    var end by rememberSaveable(slot?.id) { mutableIntStateOf(slot?.endMinute ?: (defaultStart + 60).coerceAtMost(1440)) }
    var level by rememberSaveable(slot?.id) { mutableStateOf(slot?.level ?: FurnaceLevel.UNSET) }
    var choosingStart by rememberSaveable(slot?.id) { mutableStateOf(true) }
    var error by rememberSaveable(slot?.id) { mutableStateOf<String?>(null) }
    val selectedTime = if (choosingStart) start else end
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (slot == null) uiText(R.string.loc_furnace_editor_3118665f, "添加炉温时段") else uiText(R.string.loc_furnace_editor_7be36e8d, "编辑炉温时段"), fontSize = 20.sp) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    EditorOption(minuteLabel(start), uiText(R.string.loc_furnace_editor_79cc871c, "开始"), choosingStart, Modifier.weight(1f)) { choosingStart = true }
                    EditorOption(minuteLabel(end), uiText(R.string.loc_furnace_editor_76b98808, "结束"), !choosingStart, Modifier.weight(1f)) { choosingStart = false }
                }
                Text(if (choosingStart) uiText(R.string.loc_furnace_editor_062a76b6, "选择开始小时") else uiText(R.string.loc_furnace_editor_204741fc, "选择结束小时"), fontSize = 12.sp, color = Muted)
                (0..23).chunked(6).forEach { hours ->
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { hours.forEach { hour ->
                        TimeCell("%02d".format(hour), selectedTime / 60 == hour, Modifier.weight(1f)) {
                            val minute = if (selectedTime == 1440) 0 else selectedTime % 60
                            if (choosingStart) start = hour * 60 + minute else end = hour * 60 + minute
                            error = null
                        }
                    } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 15, 30, 45).forEach { minute ->
                        TimeCell(":%02d".format(minute), selectedTime < 1440 && selectedTime % 60 == minute, Modifier.weight(1f), selectedTime < 1440) {
                            if (choosingStart) start = (start / 60) * 60 + minute else end = (end / 60) * 60 + minute
                            error = null
                        }
                    }
                }
                if (!choosingStart) OutlinedButton(onClick = { end = 1440; error = null }, modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, if (end == 1440) Brand else Line)) { Text(uiText(R.string.loc_furnace_editor_e0eb4117, "24:00 · 次日零点")) }
                HorizontalDivider(color = Line)
                Text(uiText(R.string.loc_furnace_editor_4129e391, "这个时段的炉温"), color = Muted, fontSize = 12.sp)
                FurnaceLevel.entries.chunked(3).forEach { levels -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { levels.forEach { item -> FurnaceLevelChip(item, level == item, Modifier.weight(1f)) { level = item } } } }
                if (end <= start) Text(uiText(R.string.loc_furnace_editor_7c3cf98c, "结束时间需要晚于开始时间。"), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            }
        },
        confirmButton = { TextButton(enabled = end > start, onClick = { error = onConfirm(start, end, level) }) { Text(if (slot == null) uiText(R.string.loc_furnace_editor_94191ce2, "添加") else uiText(R.string.loc_furnace_editor_f526c899, "确定")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.loc_main_activity_4d0b4688, "取消")) } })
}

@Composable
private fun TimeCell(label: String, selected: Boolean, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, color = if (selected) BrandSoft else SurfaceGray, shape = RoundedCornerShape(7.dp),
        border = BorderStroke(1.dp, if (selected) Brand else Line), modifier = modifier) {
        Box(Modifier.height(40.dp), contentAlignment = Alignment.Center) { Text(label, fontSize = 12.sp, color = if (!enabled) Line else if (selected) Brand else Ink) }
    }
}

@Composable
private fun FurnaceLevelChip(level: FurnaceLevel, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, color = if (selected) Color(level.color).copy(alpha = .12f) else SurfaceGray, shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (selected) if (level == FurnaceLevel.UNSET || level == FurnaceLevel.UNAVAILABLE) Muted else Color(level.color) else Line), modifier = modifier) {
        Row(Modifier.padding(horizontal = 6.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Box(Modifier.size(7.dp).clip(RoundedCornerShape(2.dp)).background(if (level == FurnaceLevel.UNSET) Line else Color(level.color)))
            Spacer(Modifier.width(5.dp)); Text(level.label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = Ink)
        }
    }
}

@Composable
private fun FurnacePreview(slots: List<FurnaceSlot>, modifier: Modifier) {
    Canvas(modifier.background(SurfaceGray)) {
        slots.sortedBy { it.startMinute }.forEach { slot ->
            val left = slot.startMinute.coerceIn(0, 1440) / 1440f * size.width
            val right = slot.endMinute.coerceIn(0, 1440) / 1440f * size.width
            if (right > left) drawRect(Color(slot.level.color), topLeft = Offset(left, 0f), size = Size(right - left, size.height))
        }
    }
}

private fun validateFurnaceSlots(slots: List<FurnaceSlot>): String? {
    if (slots.any { it.startMinute !in 0..1439 || it.endMinute !in 1..1440 || it.startMinute >= it.endMinute }) return uiText(R.string.loc_furnace_editor_7efe51db, "结束时间应晚于开始时间，且不晚于 24:00。")
    if (slots.any { it.startMinute % 15 != 0 || it.endMinute % 15 != 0 }) return uiText(R.string.loc_furnace_editor_5d1f3928, "请选择 15 分钟刻度的时间。")
    val sorted = slots.sortedBy { it.startMinute }
    if (sorted.zipWithNext().any { (left, right) -> left.endMinute > right.startMinute }) return uiText(R.string.loc_furnace_editor_c027ed38, "这个时段与已有炉温重叠，请调整开始或结束时间。")
    return null
}

private fun firstFreeQuarter(slots: List<FurnaceSlot>): Int {
    val start = (32..95).firstOrNull { q -> slots.none { it.startMinute < q * 15 + 15 && it.endMinute > q * 15 } }
        ?: (0..31).firstOrNull { q -> slots.none { it.startMinute < q * 15 + 15 && it.endMinute > q * 15 } }
    return (start ?: 32) * 15
}

private fun weekdayName(day: Int): String = listOf(uiText(R.string.loc_furnace_editor_dded7a48, "星期一"), uiText(R.string.loc_furnace_editor_c80c6361, "星期二"), uiText(R.string.loc_furnace_editor_584bd4db, "星期三"), uiText(R.string.loc_furnace_editor_712173f5, "星期四"), uiText(R.string.loc_furnace_editor_9e51ca47, "星期五"), uiText(R.string.loc_furnace_editor_77bef63c, "星期六"), uiText(R.string.loc_furnace_editor_d9636d4a, "星期日"))[(day - 1).coerceIn(0, 6)]
