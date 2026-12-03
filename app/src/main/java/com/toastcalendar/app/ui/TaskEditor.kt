package com.toastcalendar.app.ui

import com.toastcalendar.app.localization.AppLanguage
import com.toastcalendar.app.localization.uiText

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toastcalendar.app.data.*
import com.toastcalendar.app.presentation.attributeSummary
import com.toastcalendar.app.presentation.shortLabel
import com.toastcalendar.app.presentation.scheduleCompactLabel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import com.toastcalendar.app.R

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TaskEditor(
    task: ToastTask? = null,
    parentId: String? = null,
    prefillDate: LocalDate? = null,
    prefillMinute: Int? = null,
    tasks: List<ToastTask>,
    furnace: List<FurnaceSlot> = emptyList(),
    suggestions: List<TimeSuggestion> = emptyList(),
    onRequestSuggestions: (ToastTask) -> Unit,
    onSave: (ToastTask) -> Unit,
    onDismiss: () -> Unit,
    notificationControls: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val showPicker = rememberNativePicker()
    val dialogTheme = nativeDialogTheme()
    val focusManager = LocalFocusManager.current
    val newId = rememberSaveable { UUID.randomUUID().toString() }
    val createdAt = rememberSaveable { System.currentTimeMillis() }
    val creationDate = rememberSaveable { Instant.ofEpochMilli(task?.createdAt ?: createdAt).atZone(ZoneId.systemDefault()).toLocalDate() }
    val initialScheduleDate by rememberSaveable { mutableStateOf<LocalDate?>(task?.scheduleDate ?: prefillDate) }
    val initialStartMinute by rememberSaveable { mutableStateOf<Int?>(task?.startMinute ?: prefillMinute?.coerceIn(0, 1425)) }
    val initialEndMinute by rememberSaveable { mutableStateOf<Int?>(task?.endMinute ?: prefillMinute?.let { (it + 60).coerceAtMost(1440) }) }
    val initialEndDate = rememberSaveable { task?.scheduleEndDate ?: initialScheduleDate ?: LocalDate.now() }
    val initialEndEnabled = rememberSaveable { task?.scheduleEndDate != null || initialEndMinute != null }
    val initialAllDay = task?.allDay ?: (initialStartMinute == null)
    var clientVip by rememberSaveable { mutableStateOf(task?.clientVip ?: false) }
    var title by rememberSaveable { mutableStateOf(task?.title.orEmpty()) }
    var quantity by rememberSaveable { mutableStateOf(task?.quantity) }
    var bake by rememberSaveable { mutableStateOf(task?.bake) }
    var urgency by rememberSaveable { mutableStateOf(task?.urgency) }
    var guest by rememberSaveable { mutableStateOf(task?.guest ?: Guest.WORK) }
    var deadline by rememberSaveable { mutableStateOf(task?.deadline) }
    var notes by rememberSaveable { mutableStateOf(task?.notes.orEmpty()) }
    var selectedParent by rememberSaveable { mutableStateOf(task?.parentId ?: parentId) }
    var scheduleDate by rememberSaveable { mutableStateOf<LocalDate?>(initialScheduleDate) }
    var startMinute by rememberSaveable { mutableStateOf<Int?>(initialStartMinute) }
    var endEnabled by rememberSaveable { mutableStateOf(initialEndEnabled) }
    var endDate by rememberSaveable { mutableStateOf(initialEndDate) }
    var endMinute by rememberSaveable { mutableStateOf<Int?>(initialEndMinute) }
    var allDay by rememberSaveable { mutableStateOf(initialAllDay) }
    var repeatRule by rememberSaveable { mutableStateOf(task?.repeatRule) }
    var repeatAutoSchedule by rememberSaveable { mutableStateOf(false) }
    var repeatValidation by rememberSaveable { mutableStateOf<String?>(null) }
    val initialAlertSettings = rememberSaveable { task?.alertSettings ?: if (task == null) AlertSettings() else AlertSettings(emptyList()) }
    var alertSettings by rememberSaveable { mutableStateOf(initialAlertSettings) }
    var alertSelection by rememberSaveable { mutableStateOf<AlertSelection?>(null) }
    var more by rememberSaveable { mutableStateOf(false) }
    var scheduleOpen by rememberSaveable { mutableStateOf(false) }
    var notesOpen by rememberSaveable { mutableStateOf(false) }
    var attribute by rememberSaveable { mutableStateOf<EditorAttribute?>(null) }
    val advancedState = rememberSaveableStateHolder()
    var parentPicker by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var suggestionsRequested by rememberSaveable { mutableStateOf(false) }
    val scheduleEnabled = scheduleDate != null
    val requiredFilled = title.isNotBlank()
    fun draft(): ToastTask {
        val base = (task ?: ToastTask(id = newId, title = title.trim(), createdAt = createdAt)).copy(
            title = title.trim(), quantity = quantity, bake = bake,
            urgency = urgency, guest = guest, clientVip = clientVip, deadline = deadline, notes = notes.trim(),
            parentId = selectedParent, scheduleDate = scheduleDate,
            startMinute = startMinute.takeIf { scheduleEnabled },
            endMinute = endMinute.takeIf { scheduleEnabled && endEnabled && startMinute != null },
            scheduleEndDate = endDate.takeIf { scheduleEnabled && endEnabled &&
                (it != scheduleDate || task?.scheduleEndDate != null || startMinute == null) },
            allDay = scheduleEnabled && startMinute == null && allDay,
            repeatRule = repeatRule,
            alertSettings = alertSettings,
        )
        // The picker belongs to the order draft, so the fixed Save button and
        // keyboard Done must include the latest selection without a second confirm.
        val effective = alertSelection?.takeIf { it.changed }?.applyTo(base, alertSettings) ?: alertSettings
        return base.copy(alertSettings = if (task != null && task.alertSettings == null && effective == initialAlertSettings) null else effective)
    }
    val candidate = draft()
    val alertNow by produceState(initialValue = Instant.now()) {
        while (true) { delay(30_000L); value = Instant.now() }
    }
    val alertZone = ZoneId.systemDefault()
    val alertTimeFormat = remember { DateTimeFormatter.ofPattern(uiText(R.string.loc_alert_scheduler_29b8a027, "M月d日 HH:mm"), AppLanguage.locale()) }
    val alertValidation = alertSelection?.let { selection ->
        selection.inputError() ?: if (selection.changed && selection.isDuplicate(candidate, alertSettings))
            uiText(R.string.loc_alert_editor_1f0cddeb, "已添加相同提醒，请选择其他时间。") else null
    }
    val scheduleError = if (scheduleEnabled) runCatching {
        TaskRules.validate(candidate.copy(title = title.ifBlank { uiText(R.string.loc_task_editor_e3efa071, "待命名订单") }), tasks)
    }.exceptionOrNull()?.message else null
    val formError = repeatValidation ?: alertValidation ?: scheduleError
    val scheduleValid = formError == null
    val canSuggest = requiredFilled && bake != null && scheduleValid &&
        (quantity != null || candidate.scheduledDurationMinutes?.let { it > 0 } == true)
    val dirty = clientVip != (task?.clientVip ?: false) || title != task?.title.orEmpty() || quantity != task?.quantity || bake != task?.bake || urgency != task?.urgency ||
        guest != (task?.guest ?: Guest.WORK) || deadline != task?.deadline || notes != task?.notes.orEmpty() ||
        selectedParent != (task?.parentId ?: parentId) || scheduleDate != initialScheduleDate || allDay != initialAllDay ||
        startMinute != initialStartMinute || endEnabled != initialEndEnabled || endDate != initialEndDate || endMinute != initialEndMinute ||
        repeatRule != task?.repeatRule || repeatValidation != null || candidate.alertSettings != (if (task == null) initialAlertSettings else task.alertSettings) || alertValidation != null
    fun scheduleChanged() { suggestionsRequested = false }
    fun chooseStartDate(date: LocalDate) {
        if (scheduleDate == null || !endEnabled) endDate = date
        scheduleDate = date
        scheduleChanged()
    }
    fun chooseRepeat(rule: RepeatRule?) {
        if (rule != null && scheduleDate == null) {
            scheduleDate = creationDate
            endDate = creationDate
            allDay = true
            repeatAutoSchedule = true
        } else if (rule == null && repeatAutoSchedule) {
            scheduleDate = null
            endDate = initialEndDate
            allDay = initialAllDay
            repeatAutoSchedule = false
        }
        repeatRule = rule
        scheduleChanged()
    }
    fun ensureEndTime() {
        val start = startMinute ?: return
        if (endMinute == null) {
            val minute = start + 60
            endMinute = minute % 1440
            endDate = maxOf(endDate, checkNotNull(scheduleDate).plusDays((minute / 1440).toLong()))
        }
    }
    // Recommendations are derived data owned by the screen, so rebuild them after restoration
    // and once persisted tasks have loaded instead of showing a restored request as no results.
    LaunchedEffect(tasks) {
        if (suggestionsRequested && canSuggest) onRequestSuggestions(draft())
    }
    fun chooseDate(initial: LocalDate, selected: (LocalDate) -> Unit) {
        showPicker(DatePickerDialog(context, dialogTheme, { _, y, m, d -> selected(LocalDate.of(y, m + 1, d)) }, initial.year, initial.monthValue - 1, initial.dayOfMonth))
    }
    fun chooseTime(initial: Int, preserveMidnight: Boolean = false, selected: (Int) -> Unit) {
        showPicker(TimePickerDialog(context, dialogTheme, { _, h, m ->
            val value = h * 60 + m
            selected(if (preserveMidnight && initial == 1440 && value == 0) 1440 else value)
        },
            (initial / 60) % 24, initial % 60, true))
    }
    val sheet = rememberDraftSheet(dirty, onDiscardRequested = { confirmDiscard = true }, onDismiss = onDismiss)
    val titleFocus = remember { FocusRequester() }
    val notesFocus = remember { FocusRequester() }
    val optionRequester = remember { BringIntoViewRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var focusTitleOnOpen by rememberSaveable { mutableStateOf(task == null) }
    var focusNotesOnOpen by remember { mutableStateOf(false) }
    LaunchedEffect(sheet.state) {
        if (focusTitleOnOpen) {
            snapshotFlow { sheet.state.currentValue }.first { it == SheetValue.Expanded }
            titleFocus.requestFocus()
            keyboard?.show()
            focusTitleOnOpen = false
        }
    }
    LaunchedEffect(notesOpen) {
        if (notesOpen && focusNotesOnOpen) {
            notesFocus.requestFocus()
            keyboard?.show()
            focusNotesOnOpen = false
        }
    }
    LaunchedEffect(attribute) {
        if (attribute != null) {
            withFrameNanos { }
            optionRequester.bringIntoView()
        }
    }
    fun leaveTextInput() {
        focusManager.clearFocus()
        keyboard?.hide()
    }

    val today = alertNow.atZone(alertZone).toLocalDate()
    val tomorrow = today.plusDays(1)
    val showQuickDates = repeatRule == null && startMinute == null && !endEnabled &&
        (scheduleDate == null || scheduleDate == today || scheduleDate == tomorrow)
    val previewSchedule = remember(candidate) {
        val first = candidate.scheduleDate?.let { candidate.repeatRule?.firstOccurrenceDate(it) }
        if (first != null && first != candidate.scheduleDate) {
            resolveOccurrence(listOf(candidate), occurrenceId(candidate.id, first)) ?: candidate
        } else candidate
    }
    val scheduleLabel = previewSchedule.scheduleCompactLabel() ?: if (canSuggest) uiText(R.string.loc_task_editor_a604b595, "可查看推荐时段") else null
    val parentTitle = tasks.find { it.id == selectedParent }?.title
    val series = tasks.find { it.id == task?.repeatSeriesId }
    val advancedSummary = listOfNotNull(
        deadline?.let { uiText(R.string.loc_task_editor_1ca2651e, "截止 %1\$s/%2\$s", it.monthValue, it.dayOfMonth) },
        repeatRule?.frequencyLabel(scheduleDate ?: creationDate)
            ?: series?.repeatRule?.frequencyLabel(series.scheduleDate),
        candidate.alertSettings?.alerts?.size?.takeIf { it > 0 &&
            (candidate.deadline != null || candidate.hasAlertEnd() || alertSettings != initialAlertSettings) }?.let { uiText(R.string.loc_task_editor_25d8b983, "%1\$s 个提醒", it) },
        guest.label.takeIf { guest != Guest.WORK },
    ).joinToString(" · ").ifEmpty { uiText(R.string.loc_task_editor_9e84574a, "截止日期、重复、提醒和父订单") }

    ModalBottomSheet(
        onDismissRequest = sheet.onDismissRequest, sheetState = sheet.state,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle(color = Line) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        ProvideSheetTextToolbar {
            Column(Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * .86f).dp).imePadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = sheet.onDismissRequest) { Icon(Icons.Rounded.Close, uiText(R.string.loc_main_activity_6c14bd7f, "关闭")) }
                    Text(
                        if (task == null) uiText(R.string.loc_task_editor_9d5f0710, "新增订单") else uiText(R.string.loc_task_editor_c62b1813, "编辑订单"),
                        fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = { onSave(draft()) }, enabled = requiredFilled && scheduleValid,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(if (task == null) uiText(R.string.loc_task_editor_23dad051, "加入收件箱") else uiText(R.string.loc_task_editor_60b4ae90, "保存修改"), fontWeight = FontWeight.SemiBold)
                    }
                }
                HorizontalDivider(color = Line)
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        title, { title = it }, modifier = Modifier.fillMaxWidth().focusRequester(titleFocus)
                            .semantics { contentDescription = uiText(R.string.loc_collapsing_detail_title_05cfcbe8, "订单标题") },
                        placeholder = { Text(stringResource(R.string.order_title_hint)) }, singleLine = true, shape = RoundedCornerShape(14.dp),
                        textStyle = MaterialTheme.typography.titleMedium,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (requiredFilled && scheduleValid) onSave(draft()) }),
                    )

                    Row(
                        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        EditorDisclosure(uiText(R.string.loc_task_detail_1c660081, "日历安排"), scheduleLabel, if (repeatRule == null) scheduleOpen else more,
                            Modifier.weight(1f), Icons.Rounded.Event) {
                            leaveTextInput()
                            attribute = null
                            if (repeatRule != null) more = !more else scheduleOpen = !scheduleOpen
                        }
                        if (showQuickDates && !scheduleOpen) {
                            listOf(uiText(R.string.loc_task_rules_17e83cc2, "今天") to today, uiText(R.string.loc_daily_review_dialog_b76ce230, "明天") to tomorrow).forEach { (label, date) ->
                                FilterChip(
                                    selected = scheduleDate == date,
                                    onClick = { allDay = true; chooseStartDate(date) },
                                    label = { Text(label, maxLines = 1) },
                                    modifier = Modifier.semantics { contentDescription = uiText(R.string.loc_task_editor_249f42f1, "安排到%1\$s", label) },
                                )
                            }
                        }
                    }
                    if (scheduleOpen && repeatRule == null) {
                        Surface(shape = RoundedCornerShape(14.dp), color = SurfaceGray) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(uiText(R.string.loc_task_editor_1f291968, "开始日期"), modifier = Modifier.weight(1f), fontSize = 13.sp)
                                    TextButton(onClick = { chooseDate(scheduleDate ?: LocalDate.now(), ::chooseStartDate) },
                                        modifier = Modifier.semantics { contentDescription = uiText(R.string.loc_task_editor_1f291968, "开始日期") }) { Text(scheduleDate?.toString() ?: uiText(R.string.loc_task_detail_55a04b58, "未设置")) }
                                    if (scheduleEnabled) IconButton(onClick = {
                                        scheduleDate = null; startMinute = null; endEnabled = false; endMinute = null; allDay = true; repeatRule = null; scheduleChanged()
                                    }, modifier = Modifier.size(40.dp)) { Icon(Icons.Rounded.Close, uiText(R.string.loc_task_editor_d703f052, "清除开始日期"), Modifier.size(16.dp)) }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(uiText(R.string.loc_task_editor_e8868af6, "开始时间"), modifier = Modifier.weight(1f), fontSize = 13.sp)
                                    TextButton(onClick = { chooseTime(startMinute ?: 540) {
                                        startMinute = it; allDay = false; if (endEnabled) ensureEndTime(); scheduleChanged()
                                    } }, enabled = scheduleEnabled,
                                        modifier = Modifier.semantics { contentDescription = uiText(R.string.loc_task_editor_e8868af6, "开始时间") }) { Text(startMinute?.let(::minuteLabel) ?: uiText(R.string.loc_task_editor_0cb04432, "未设置 · 按全天安排")) }
                                    if (startMinute != null) IconButton(onClick = {
                                        startMinute = null; endMinute = null; allDay = true; scheduleChanged()
                                    }, modifier = Modifier.size(40.dp)) { Icon(Icons.Rounded.Close, uiText(R.string.loc_task_editor_54756a7a, "清除开始时间"), Modifier.size(16.dp)) }
                                }
                                if (scheduleEnabled) {
                                    HorizontalDivider(color = Line)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(uiText(R.string.loc_task_editor_66d056e4, "设置结束日期与时间"), modifier = Modifier.weight(1f), fontSize = 13.sp)
                                        Switch(checked = endEnabled, onCheckedChange = {
                                            endEnabled = it; if (it) ensureEndTime(); scheduleChanged()
                                        }, modifier = Modifier.semantics { contentDescription = uiText(R.string.loc_task_editor_66d056e4, "设置结束日期与时间") })
                                    }
                                    if (endEnabled) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(uiText(R.string.loc_task_editor_f4b9b2b5, "结束日期"), modifier = Modifier.weight(1f), fontSize = 13.sp)
                                            TextButton(onClick = { chooseDate(endDate) { endDate = it; scheduleChanged() } },
                                                modifier = Modifier.semantics { contentDescription = uiText(R.string.loc_task_editor_f4b9b2b5, "结束日期") }) { Text(endDate.toString()) }
                                        }
                                        if (startMinute != null) Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(uiText(R.string.loc_alert_scheduler_a0bb9f49, "结束时间"), modifier = Modifier.weight(1f), fontSize = 13.sp)
                                            TextButton(onClick = { chooseTime(endMinute ?: 600, preserveMidnight = true) { endMinute = it; scheduleChanged() } },
                                                modifier = Modifier.semantics { contentDescription = uiText(R.string.loc_alert_scheduler_a0bb9f49, "结束时间") }) { Text(endMinute?.let(::minuteLabel) ?: uiText(R.string.loc_task_detail_55a04b58, "未设置")) }
                                        }
                                    }
                                    Text(when {
                                        startMinute == null -> uiText(R.string.loc_task_editor_2861affa, "未设置具体时间时，会按全天安排，包含结束日期当天。")
                                        !endEnabled -> uiText(R.string.loc_task_editor_8efac54e, "只安排开始时间。")
                                        else -> uiText(R.string.loc_task_editor_e473025c, "截止日期可在更多选项中单独设置。")
                                    }, color = Muted, fontSize = 11.sp)
                                    if (endEnabled && endMinute == 1440) Text(uiText(R.string.loc_task_editor_90f19863, "24:00 指结束日期的次日 00:00。"), color = Muted, fontSize = 11.sp)
                                    if (scheduleValid && candidate.scheduledDurationMinutes?.let { it in 1L..1440L } == true && bake != null) {
                                        val mismatch = remember(candidate.scheduleDate, candidate.scheduleEndDate, candidate.startMinute, candidate.endMinute, bake, furnace) {
                                            listOfNotNull(candidate.scheduleDate, candidate.lastScheduledDate).distinct().any { day ->
                                                val slice = candidate.scheduleSlice(day)
                                                slice != null && TaskRules.furnaceBands(day, furnace).any {
                                                    it.startMinute < (slice.endMinute ?: 0) && it.endMinute > (slice.startMinute ?: 1440) && !TaskRules.fits(bake, it.level)
                                                }
                                            }
                                        }
                                        if (mismatch) Text(uiText(R.string.loc_task_editor_59b39246, "这个时段的炉温与订单所需精力不太匹配。可保留安排，或查看推荐时段。"), color = Brand, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                        OutlinedButton(onClick = { suggestionsRequested = true; onRequestSuggestions(draft()) }, enabled = canSuggest, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { Text(uiText(R.string.loc_task_editor_41df78c6, "查看推荐时段")) }
                        Text(uiText(R.string.loc_task_editor_511aa030, "推荐需要烘焙程度，以及吐司片数或完整的起止时间。跨天安排可手动设置。"), fontSize = 11.sp, color = Muted)
                        if (suggestionsRequested) {
                            if (suggestions.isEmpty()) Text(uiText(R.string.loc_task_editor_aa14341e, "暂无合适时段。可调整炉温，或手动安排时间。"), fontSize = 12.sp, color = Muted)
                            suggestions.forEach { suggestion ->
                                Surface(onClick = { allDay = false; scheduleDate = suggestion.date; startMinute = suggestion.startMinute; endEnabled = true; endDate = suggestion.date; endMinute = suggestion.endMinute; suggestionsRequested = false },
                                    color = BrandSoft, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("${suggestion.date}  ${minuteLabel(suggestion.startMinute)} – ${minuteLabel(suggestion.endMinute)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Brand)
                                        Text(suggestion.reason, fontSize = 12.sp, color = Muted)
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().toggleable(value = clientVip, role = Role.Switch, onValueChange = { clientVip = it })
                        .semantics { contentDescription = uiText(R.string.loc_detail_child_list_e156700b, "VIP 客户") }, verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Star, null, Modifier.size(18.dp), tint = if (clientVip) Brand else Muted)
                        Text(uiText(R.string.loc_detail_child_list_e156700b, "VIP 客户"), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = clientVip, onCheckedChange = null)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EditorAttributeButton(uiText(R.string.loc_task_detail_3fc534bf, "吐司片数"), quantity?.let { if (it == 4) uiText(R.string.loc_task_detail_ca54b262, "4+ 片") else uiText(R.string.loc_task_presentation_0816d828, "%1\$s 片", it) },
                            attribute == EditorAttribute.QUANTITY, Modifier.weight(1f)) {
                            attribute = if (attribute == EditorAttribute.QUANTITY) null else EditorAttribute.QUANTITY
                        }
                        EditorAttributeButton(uiText(R.string.loc_task_detail_9f59356a, "烘焙程度"), bake?.label, attribute == EditorAttribute.BAKE, Modifier.weight(1f)) {
                            attribute = if (attribute == EditorAttribute.BAKE) null else EditorAttribute.BAKE
                        }
                        EditorAttributeButton(uiText(R.string.loc_task_detail_62a7c639, "紧急程度"), urgency?.shortLabel, attribute == EditorAttribute.URGENCY, Modifier.weight(1f)) {
                            attribute = if (attribute == EditorAttribute.URGENCY) null else EditorAttribute.URGENCY
                        }
                    }
                    if (attribute != null) {
                        FlowRow(
                            Modifier.fillMaxWidth().bringIntoViewRequester(optionRequester),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            when (attribute) {
                                EditorAttribute.QUANTITY -> listOf(uiText(R.string.loc_task_editor_da0d4791, "1 片") to uiText(R.string.loc_task_detail_7aca3f34, "约 1 小时"), uiText(R.string.loc_task_editor_9e03cef0, "2 片") to uiText(R.string.loc_task_detail_5d6b8201, "约 2 小时"), uiText(R.string.loc_task_editor_6debb067, "3 片") to uiText(R.string.loc_task_detail_2e0ce308, "约半天"), "4+" to uiText(R.string.loc_task_editor_89332463, "跨天")).forEachIndexed { i, option ->
                                    EditorChoice(option.first, quantity == i + 1, option.second) {
                                        quantity = if (quantity == i + 1) null else i + 1
                                        scheduleChanged()
                                        attribute = null
                                    }
                                }
                                EditorAttribute.BAKE -> Bake.entries.forEach { option ->
                                    EditorChoice(option.label, bake == option) {
                                        bake = if (bake == option) null else option
                                        scheduleChanged()
                                        attribute = null
                                    }
                                }
                                EditorAttribute.URGENCY -> Urgency.entries.forEach { option ->
                                    EditorChoice(option.shortLabel, urgency == option) {
                                        urgency = if (urgency == option) null else option
                                        scheduleChanged()
                                        attribute = null
                                    }
                                }
                                null -> Unit
                            }
                            val hasValue = when (attribute) {
                                EditorAttribute.QUANTITY -> quantity != null
                                EditorAttribute.BAKE -> bake != null
                                EditorAttribute.URGENCY -> urgency != null
                                null -> false
                            }
                            if (hasValue) EditorChoice(uiText(R.string.loc_task_editor_7b15e5e8, "清除"), selected = false) {
                                when (attribute) {
                                    EditorAttribute.QUANTITY -> quantity = null
                                    EditorAttribute.BAKE -> bake = null
                                    EditorAttribute.URGENCY -> urgency = null
                                    null -> Unit
                                }
                                scheduleChanged()
                                attribute = null
                            }
                        }
                    }
                    if (selectedParent != null) {
                        EditorDisclosure(uiText(R.string.loc_task_editor_56798322, "父订单"), parentTitle ?: uiText(R.string.loc_task_editor_1efeec44, "已关联"), null, Modifier.fillMaxWidth()) {
                            leaveTextInput()
                            parentPicker = true
                        }
                    }
                    EditorDisclosure(uiText(R.string.loc_task_detail_e0361480, "备注"), notes.lineSequence().firstOrNull { it.isNotBlank() }?.trim(),
                        notesOpen, Modifier.fillMaxWidth()) {
                        attribute = null
                        if (notesOpen) leaveTextInput() else focusNotesOnOpen = true
                        notesOpen = !notesOpen
                    }
                    if (notesOpen) {
                        OutlinedTextField(
                            notes, { notes = it }, placeholder = { Text(uiText(R.string.loc_task_editor_b82157bf, "添加备注")) },
                            modifier = Modifier.fillMaxWidth().focusRequester(notesFocus)
                                .semantics { contentDescription = uiText(R.string.loc_task_editor_11abeeaf, "备注内容") },
                            minLines = 2, maxLines = 5, shape = RoundedCornerShape(12.dp),
                        )
                    }
                    EditorDisclosure(uiText(R.string.loc_task_editor_dfd99945, "更多选项"), advancedSummary, more, Modifier.fillMaxWidth()) {
                        leaveTextInput()
                        attribute = null
                        more = !more
                    }
                    formError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                    if (more) advancedState.SaveableStateProvider("more") {
                        Surface(shape = RoundedCornerShape(14.dp), color = SurfaceGray) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(uiText(R.string.loc_alert_editor_9b3177f0, "截止日期"), fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    TextButton(onClick = { chooseDate(deadline ?: today) { deadline = it; scheduleChanged() } }) {
                                        Text(deadline?.toString() ?: uiText(R.string.loc_task_editor_7debf9cb, "设置"))
                                    }
                                    if (deadline != null) IconButton(onClick = { deadline = null; scheduleChanged() }) {
                                        Icon(Icons.Rounded.Close, uiText(R.string.loc_task_editor_80569843, "清除截止日期"), Modifier.size(16.dp))
                                    }
                                }
                                HorizontalDivider(color = Line)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(uiText(R.string.loc_board_screen_ed9f6d4d, "类别"), fontSize = 13.sp, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 6.dp))
                                    Guest.entries.forEach { item ->
                                        FilterChip(selected = guest == item, onClick = { guest = item }, label = { Text(item.label, fontSize = 12.sp) })
                                    }
                                }
                                if (selectedParent == null) {
                                    HorizontalDivider(color = Line)
                                    EditorDisclosure(uiText(R.string.loc_task_editor_56798322, "父订单"), uiText(R.string.loc_task_editor_3699c911, "顶层订单"), null, Modifier.fillMaxWidth()) { parentPicker = true }
                                }
                            }
                        }
                        if (task?.repeatSeriesId != null) {
                            val series = tasks.find { it.id == task.repeatSeriesId }
                            Text(uiText(R.string.loc_task_editor_7dcabf55, "重复 · %1\$s", series?.repeatRule?.summary(series.scheduleDate).orEmpty()), color = Muted, fontSize = 13.sp)
                            Text(uiText(R.string.loc_task_editor_1775687c, "这里仅修改本次订单。要调整重复规则，请编辑整个系列。"), color = Muted, fontSize = 11.sp)
                        } else {
                            RepeatOptions(repeatRule, scheduleDate ?: creationDate, onRuleChange = ::chooseRepeat,
                                onValidationChange = { repeatValidation = it })
                            if (repeatRule != null && task != null && tasks.any { it.parentId == task.id }) {
                                Text(uiText(R.string.loc_task_editor_8c029137, "只重复这张订单，子订单保留各自的时间安排。"), color = Muted, fontSize = 11.sp)
                            }
                        }
                        AlertOptions(candidate, alertSettings, onSettingsChange = { alertSettings = it },
                            selection = alertSelection, onSelectionChange = { alertSelection = it })
                        if (candidate.alertSettings?.alerts?.any { resolvedAlertAnchor(candidate, it.anchor) != null } == true) {
                            val timing = remember(candidate, tasks, alertNow, alertZone) {
                                alertTiming(candidate, tasks, alertNow, alertZone)
                            }
                            when (timing.state) {
                                AlertTimingState.NEXT -> Text(uiText(R.string.loc_task_editor_3425090d, "下次提醒：%1\$s", Instant.ofEpochMilli(checkNotNull(timing.nextTriggerAtEpochMillis)).atZone(alertZone).format(alertTimeFormat)), color = Muted, fontSize = 11.sp)
                                AlertTimingState.EXPIRED -> Text(uiText(R.string.loc_task_editor_1fb84ddb, "这次提醒时间已过。可修改提前多久提醒，或调整结束时间、截止日期。"), color = Brand, fontSize = 11.sp)
                                AlertTimingState.INACTIVE -> Text(when {
                                    candidate.repeatCancelled -> uiText(R.string.loc_task_editor_6d79aefc, "订单已跳过，不会发送提醒。")
                                    candidate.status == TaskStatus.DONE -> uiText(R.string.loc_task_editor_2334ec48, "订单已完成，不会发送提醒。")
                                    else -> uiText(R.string.loc_task_editor_558b8bb4, "这个重复系列没有待发送的提醒。")
                                }, color = Muted, fontSize = 11.sp)
                                AlertTimingState.NONE, AlertTimingState.NO_ANCHOR -> Unit
                            }
                            notificationControls()
                        }
                    }
                }
            }
        }
    }
    if (confirmDiscard) AlertDialog(onDismissRequest = { confirmDiscard = false }, title = { Text(uiText(R.string.loc_task_editor_6ab65a64, "放弃未保存的修改？")) },
        text = { Text(uiText(R.string.loc_task_editor_15f07da8, "继续编辑可以保留当前内容，保存后才会写入订单。")) }, confirmButton = { TextButton(onClick = { confirmDiscard = false }) { Text(uiText(R.string.loc_main_activity_3a481bc7, "继续编辑")) } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false; onDismiss() }) { Text(uiText(R.string.loc_furnace_editor_1cead06d, "放弃修改"), color = MaterialTheme.colorScheme.error) } })
    if (parentPicker) {
        val excluded = remember(tasks, task?.id, task?.repeatSeriesId) {
            val sourceId = task?.repeatSeriesId ?: task?.id
            descendantIds(sourceId, tasks) + setOfNotNull(task?.id, sourceId)
        }
        AlertDialog(onDismissRequest = { parentPicker = false }, title = { Text(uiText(R.string.loc_task_editor_202bf96c, "选择父订单")) },
            text = { LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item { Text(uiText(R.string.loc_task_editor_9bf207a0, "无 · 设为顶层订单"), color = Brand, modifier = Modifier.fillMaxWidth().clickable { selectedParent = null; parentPicker = false }.padding(vertical = 16.dp)) }
                items(tasks.filter { it.id !in excluded && it.status != TaskStatus.DONE && it.repeatSeriesId == null && !it.repeatCancelled }, key = { it.id }) { item ->
                    Column(Modifier.fillMaxWidth().clickable { selectedParent = item.id; parentPicker = false }.padding(vertical = 12.dp)) {
                        Text(item.title, color = if (selectedParent == item.id) Brand else Ink)
                        item.attributeSummary().takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 12.sp, color = Muted) }
                    }
                }
            } }, confirmButton = { TextButton(onClick = { parentPicker = false }) { Text(uiText(R.string.loc_main_activity_4d0b4688, "取消")) } })
    }
}

private enum class EditorAttribute { QUANTITY, BAKE, URGENCY }

@Composable
private fun EditorDisclosure(
    title: String,
    summary: String?,
    expanded: Boolean?,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier.background(SurfaceGray, RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(17.dp), tint = Brand)
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(
            summary.orEmpty(), modifier = Modifier.weight(1f), fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Icon(if (expanded == true) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            if (expanded == null) null else if (expanded) uiText(R.string.loc_board_screen_5d581564, "收起") else uiText(R.string.loc_board_screen_b0e24833, "展开"), Modifier.size(18.dp), tint = Muted)
    }
}

@Composable
private fun EditorAttributeButton(
    label: String,
    value: String?,
    expanded: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.semantics { selected = expanded },
        shape = RoundedCornerShape(12.dp),
        color = if (value != null || expanded) BrandSoft else SurfaceGray,
        border = if (expanded) BorderStroke(1.dp, Brand) else null,
    ) {
        Column(Modifier.heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
            Text(value ?: uiText(R.string.loc_task_detail_55a04b58, "未设置"), color = if (value == null) Ink else Brand, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun EditorChoice(title: String, selected: Boolean, subtitle: String? = null, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(title, fontSize = 13.sp)
                subtitle?.let { Text(it, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        },
    )
}

@Composable
internal fun EditorOption(title: String, subtitle: String?, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, color = if (selected) BrandSoft else SurfaceGray, shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (selected) Brand else Line), modifier = modifier.semantics { this.selected = selected }) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = if (selected) Brand else Ink, fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            if (subtitle != null) Text(subtitle, color = if (selected) Brand else Muted, fontSize = 10.sp)
        }
    }
}

internal fun descendantIds(id: String?, tasks: List<ToastTask>): Set<String> {
    if (id == null) return emptySet()
    val found = mutableSetOf<String>()
    val pending = ArrayDeque<String>(); pending.add(id)
    while (pending.isNotEmpty()) {
        val parent = pending.removeFirst()
        tasks.filter { it.parentId == parent && it.id != id }.forEach { if (found.add(it.id)) pending.add(it.id) }
    }
    return found
}
