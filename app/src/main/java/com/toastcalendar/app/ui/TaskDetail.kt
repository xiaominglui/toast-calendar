package com.toastcalendar.app.ui

import com.toastcalendar.app.localization.uiText

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toastcalendar.app.data.*
import com.toastcalendar.app.presentation.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import com.toastcalendar.app.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskDetail(
    task: ToastTask,
    tasks: List<ToastTask>,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onOpen: (String) -> Unit,
    onComplete: () -> Unit,
    onToggleChildComplete: (String) -> Unit,
    onReorderChild: (String, String) -> Unit,
    onReorderChildren: suspend (List<String>) -> Result<Unit>,
    onStart: () -> Unit,
    onAddChild: () -> Unit,
    onDelete: (Boolean) -> Unit,
    onPostpone: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    repeatSummary: String? = null,
    onSpaceTransfer: (() -> Unit)? = null,
    onAiBreakdown: (() -> Unit)? = null,
    onToggleDelegation: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val showPicker = rememberNativePicker()
    val dialogTheme = nativeDialogTheme()
    val privateSpace = LocalPrivateSpace.current
    val toolbarColor = if (privateSpace) Color.White else Ink
    var taskMenuOpen by remember(task.id) { mutableStateOf(false) }
    var deleteDialog by remember(task.id) { mutableStateOf(false) }
    var blockedId by remember(task.id) { mutableStateOf<String?>(null) }
    var postponeDialog by rememberSaveable(task.id) { mutableStateOf(false) }
    val children = tasks.filter { it.parentId == task.id }
    val descendants = descendantIds(task.id, tasks)
    val unfinished = tasks.filter { it.id in descendants && it.status != TaskStatus.DONE }
    val blockedTask = tasks.find { it.id == blockedId }
    val blockedChildren = blockedTask?.let { TaskRules.blockingDescendants(it.id, tasks) }.orEmpty()
    val parent = tasks.find { it.id == task.parentId }
    val done = task.status == TaskStatus.DONE
    val scroll = key(task.id) { rememberScrollState() }
    val scope = rememberCoroutineScope()
    val dragState = remember(scroll, scope) { OrderDragState(scroll, scope) }
    val latestOrderCommit by rememberUpdatedState(onReorderChildren)
    val haptics = LocalHapticFeedback.current
    val layoutDirection = LocalLayoutDirection.current
    val horizontalPadding = 22.dp
    val sortableRows = remember(children) { detailOrderRows(children) }
    val visibleRows = remember(sortableRows, dragState.previewIds) {
        val order = dragState.previewIds
        if (order == null) sortableRows
        else reorderDetailRows(sortableRows, order)
    }
    SideEffect {
        dragState.onCommit = { latestOrderCommit(it) }
        dragState.updateContent(children, visibleRows)
    }
    DisposableEffect(dragState) { onDispose { dragState.cancelImmediately() } }
    val density = LocalDensity.current
    LaunchedEffect(dragState.isDragging, density) {
        if (dragState.isDragging) with(density) { dragState.autoScroll(64.dp.toPx(), 0f, 760.dp.toPx()) }
    }
    val titleTransition = remember(task.id, task.title, scroll, density.density, density.fontScale) { DetailTitleTransition(scroll) }
    BackHandler(onBack = onBack)
    Box(modifier.fillMaxSize().onGloballyPositioned { titleTransition.rootPosition = it.positionInRoot() }) {
        Scaffold(modifier = Modifier.fillMaxSize(), containerColor = WorkspaceBackground,
            topBar = { ToastTopBar(title = {
                Box(Modifier.fillMaxWidth().onGloballyPositioned(titleTransition::recordToolbar)) {
                    Text(if (privateSpace) uiText(R.string.loc_task_detail_250a8864, "私密空间 · 订单") else uiText(R.string.loc_task_detail_dea71f6f, "订单详情"), color = toolbarColor, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.graphicsLayer {
                            alpha = 1f - (titleTransition.progress / .6f).coerceIn(0f, 1f)
                            translationY = -6.dp.toPx() * titleTransition.progress
                        }.clearAndSetSemantics {
                            if (titleTransition.progress < .5f) text = AnnotatedString(if (privateSpace) uiText(R.string.loc_task_detail_250a8864, "私密空间 · 订单") else uiText(R.string.loc_task_detail_dea71f6f, "订单详情"))
                        })
                }
            },
                onBack = onBack,
                actions = {
                    TextButton(onClick = onEdit) {
                        Text(uiText(R.string.loc_task_detail_a7f814c0, "编辑"), color = if (privateSpace) Color.White else Brand, fontWeight = FontWeight.SemiBold)
                    }
                    Box {
                        IconButton(onClick = { taskMenuOpen = true }) { Icon(Icons.Rounded.MoreVert, uiText(R.string.loc_task_detail_d562e986, "更多订单操作")) }
                        DropdownMenu(expanded = taskMenuOpen, onDismissRequest = { taskMenuOpen = false }) {
                            if (task.repeatRule == null && onToggleDelegation != null) DropdownMenuItem(
                                text = { Text(if (task.delegated) uiText(R.string.loc_task_detail_51d083d5, "取消委派标记") else uiText(R.string.loc_task_detail_747c3812, "标记为已委派")) },
                                leadingIcon = { Icon(Icons.Rounded.PersonOutline, null) },
                                onClick = { taskMenuOpen = false; onToggleDelegation() },
                            )
                            if (onSpaceTransfer != null) DropdownMenuItem(
                                text = { Text(uiText(R.string.loc_task_detail_e7a8ee14, "移动或复制订单")) },
                                leadingIcon = { Icon(Icons.Rounded.SwapHoriz, null) },
                                onClick = { taskMenuOpen = false; onSpaceTransfer() },
                            )
                            val errorColor = MaterialTheme.colorScheme.error
                            DropdownMenuItem(
                                text = { Text(uiText(R.string.loc_task_detail_199a0795, "删除订单"), color = errorColor) },
                                leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = errorColor) },
                                onClick = { taskMenuOpen = false; deleteDialog = true },
                            )
                        }
                    }
                }) },
            bottomBar = {
                Surface(color = Panel, shadowElevation = 4.dp) {
                    Row(Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (task.repeatRule != null) {
                            Button(onClick = onEdit, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(12.dp)) { Text(uiText(R.string.loc_task_detail_3a23d34e, "编辑重复系列")) }
                        } else if (!done) {
                            OutlinedButton(onClick = { postponeDialog = true }, modifier = Modifier.height(50.dp), shape = RoundedCornerShape(12.dp)) { Text(uiText(R.string.loc_task_detail_676d08dd, "延后")) }
                            Button(onClick = { if (unfinished.isNotEmpty()) blockedId = task.id else onComplete() },
                                modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(12.dp)) {
                                Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.order_serve))
                            }
                        } else {
                            Button(onClick = onComplete, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(12.dp)) { Text(uiText(R.string.loc_task_detail_0ca639ec, "重新打开订单")) }
                        }
                    }
                }
            }) { padding ->
            Box(Modifier.padding(padding).fillMaxSize().clipToBounds().onGloballyPositioned {
                dragState.viewportTopInRoot = it.positionInRoot().y
                dragState.viewportHeight = it.size.height
            }) {
                Column(
                    Modifier.fillMaxSize().orderDragInput(
                        dragState,
                        canStart = { position, width ->
                            val x = if (layoutDirection == LayoutDirection.Ltr) position.x else width - position.x
                            x >= with(density) { (horizontalPadding + 48.dp).toPx() } &&
                                x < width - with(density) { horizontalPadding.toPx() }
                        },
                        onLift = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                    ).verticalScroll(scroll, enabled = !dragState.hasOverlay).padding(horizontal = horizontalPadding),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Spacer(Modifier.height(2.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = if (done) LocalToastPalette.current.successSoft else BrandSoft, shape = RoundedCornerShape(7.dp)) {
                            val statusColor = if (done) LocalToastPalette.current.success else Brand
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                if (done) Icon(Icons.Rounded.Check, null, Modifier.size(14.dp), tint = statusColor)
                                if (task.status == TaskStatus.IN_PROGRESS) Icon(Icons.Rounded.LocalFireDepartment, null, Modifier.size(14.dp), tint = statusColor)
                                Text(if (task.repeatRule != null) uiText(R.string.loc_task_detail_87e7e34d, "重复系列") else task.status.label,
                                    color = statusColor, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                        if (task.delegated) DelegationBadge(Modifier.padding(start = 8.dp))
                        Spacer(Modifier.weight(1f))
                        if (task.status == TaskStatus.PENDING && task.repeatRule == null) TextButton(onClick = onStart) { Text(stringResource(R.string.order_start_baking)) }
                    }
                    // This keeps the original text's measured space in the document. The visible title
                    // and its single accessibility heading live above the Scaffold for the whole gesture.
                    Text(task.title, fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, color = Ink,
                        onTextLayout = { titleTransition.expandedLayout = it },
                        modifier = Modifier.fillMaxWidth().onGloballyPositioned(titleTransition::recordBody)
                            .graphicsLayer { alpha = if (titleTransition.ready) 0f else 1f }
                            .clearAndSetSemantics {})
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DetailDimension(uiText(R.string.loc_task_detail_3fc534bf, "吐司片数"), task.quantity?.let { if (it == 4) uiText(R.string.loc_task_detail_ca54b262, "4+ 片") else uiText(R.string.loc_task_presentation_0816d828, "%1\$s 片", it) } ?: uiText(R.string.loc_task_detail_55a04b58, "未设置"), when(task.quantity) { null -> uiText(R.string.loc_task_detail_53e32830, "可选"); 1 -> uiText(R.string.loc_task_detail_7aca3f34, "约 1 小时"); 2 -> uiText(R.string.loc_task_detail_5d6b8201, "约 2 小时"); 3 -> uiText(R.string.loc_task_detail_2e0ce308, "约半天"); else -> uiText(R.string.loc_task_detail_1e3e1b7a, "跨天任务") }, if (task.quantity == null) Ink else Brand, Modifier.weight(1f))
                        DetailDimension(uiText(R.string.loc_task_detail_9f59356a, "烘焙程度"), task.bake?.label ?: uiText(R.string.loc_task_detail_55a04b58, "未设置"), if (task.bake == null) uiText(R.string.loc_task_detail_53e32830, "可选") else uiText(R.string.loc_task_detail_8c830bcd, "精力需求"), if (LocalToastPalette.current.dark || LocalToastPalette.current.toasted) Brand else Color(task.displayColor), Modifier.weight(1f))
                        DetailDimension(uiText(R.string.loc_task_detail_62a7c639, "紧急程度"), task.urgency?.shortLabel ?: uiText(R.string.loc_task_detail_55a04b58, "未设置"), task.urgency?.label ?: uiText(R.string.loc_task_detail_53e32830, "可选"), Ink, Modifier.weight(1f))
                    }
                    Surface(color = SurfaceGray, shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            DetailProperty(uiText(R.string.loc_task_detail_f2068706, "客户"), if (task.clientVip) uiText(R.string.loc_detail_child_list_e156700b, "VIP 客户") else uiText(R.string.loc_task_detail_52730fdc, "普通客户"))
                            HorizontalDivider(color = Line)
                            DetailProperty(uiText(R.string.loc_board_screen_ed9f6d4d, "类别"), task.guest.label)
                            HorizontalDivider(color = Line)
                            DetailProperty(uiText(R.string.loc_alert_editor_9b3177f0, "截止日期"), task.deadline?.toString() ?: uiText(R.string.loc_task_detail_55a04b58, "未设置"), if (task.isOverdue) MaterialTheme.colorScheme.error else Ink)
                            if (repeatSummary != null) {
                                HorizontalDivider(color = Line)
                                DetailProperty(uiText(R.string.loc_board_screen_6e708ba7, "重复"), repeatSummary)
                            }
                            HorizontalDivider(color = Line)
                            val reminderSummary = if (done) {
                                stringResource(R.string.loc_task_editor_2334ec48)
                            } else {
                                task.alertSettings?.let { alertSummary(it, task) }
                                    ?: uiText(R.string.loc_task_detail_65b48318, "无提醒")
                            }
                            DetailProperty(uiText(R.string.loc_data_backup_81944e48, "提醒"), reminderSummary)
                            HorizontalDivider(color = Line)
                            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(uiText(R.string.loc_task_detail_1c660081, "日历安排"), fontSize = 13.sp, color = Muted, modifier = Modifier.width(82.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(task.scheduleSummary() ?: uiText(R.string.loc_task_detail_6593bfd9, "暂未安排"), fontSize = 14.sp, lineHeight = 21.sp, color = Ink)
                                }
                                IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) { Icon(Icons.Rounded.Schedule, uiText(R.string.loc_task_detail_5346d6e7, "修改安排"), Modifier.size(19.dp), tint = Brand) }
                            }
                        }
                    }
                    if (parent != null) {
                        Surface(onClick = { onOpen(parent.id) }, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, Line), color = Panel) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(uiText(R.string.loc_task_detail_e3729a29, "所属父订单"), fontSize = 11.sp, color = Muted)
                                    Text(parent.title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                }
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, uiText(R.string.loc_task_detail_142c9da5, "查看父订单"), tint = Muted)
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(uiText(R.string.loc_task_detail_e0361480, "备注"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(task.notes.ifBlank { uiText(R.string.loc_task_detail_bc60089c, "暂无备注") }, fontSize = 14.sp, lineHeight = 22.sp,
                            color = if (task.notes.isBlank()) Muted else Ink)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(uiText(R.string.loc_task_detail_d37a8422, "子订单"), fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text("${children.count { it.status == TaskStatus.DONE }} / ${children.size}", color = Muted, fontSize = 12.sp)
                            if (onAiBreakdown != null) TextButton(onClick = onAiBreakdown, contentPadding = PaddingValues(horizontal = 7.dp)) {
                                Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(16.dp)); Spacer(Modifier.width(5.dp)); Text(uiText(R.string.loc_ai_order_sheets_30c869d8, "AI 拆分"), fontSize = 13.sp)
                            }
                            TextButton(onClick = onAddChild, contentPadding = PaddingValues(horizontal = 7.dp)) {
                                Icon(Icons.Rounded.Add, uiText(R.string.loc_task_detail_b49da773, "手动添加子订单"), Modifier.size(17.dp)); Text(uiText(R.string.loc_task_detail_726ca479, "添加"), fontSize = 13.sp)
                            }
                        }
                        if (children.isEmpty()) {
                            Surface(color = SurfaceGray, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(vertical = 24.dp, horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    ToastMark(Modifier.size(38.dp))
                                    Text(stringResource(R.string.toast_split_title), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text(stringResource(R.string.toast_split_body), color = Muted, fontSize = 12.sp)
                                }
                            }
                        } else {
                            val progress by animateFloatAsState(
                                children.count { it.status == TaskStatus.DONE }.toFloat() / children.size,
                                animationSpec = spring(dampingRatio = .9f, stiffness = 350f), label = "child completion",
                            )
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(5.dp),
                                color = Brand, trackColor = BrandSoft, gapSize = 0.dp, drawStopIndicator = {})
                            DetailChildList(visibleRows, dragState, onOpen = onOpen,
                                onToggle = { child ->
                                    if (child.status != TaskStatus.DONE && TaskRules.blockingDescendants(child.id, tasks).isNotEmpty()) blockedId = child.id
                                    else onToggleChildComplete(child.id)
                                },
                                onReorder = onReorderChild,
                            )
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
                OrderDragOverlay(dragState, horizontalPadding) {
                    dragState.draggedRows.firstOrNull()?.let { DetailChildRow(it.task, showHandle = true) }
                }
            }
        }
        CollapsingDetailTitle(task.title, titleTransition, toolbarColor)
    }
    if (postponeDialog && !done) {
        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)
        val weekend = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY)).let {
            if (it == today) it.plusWeeks(1) else it
        }
        val nextWeek = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
        val dateTitle = if (task.isScheduled) R.string.loc_task_detail_e0409241 else R.string.postpone_deadline_title
        AlertDialog(onDismissRequest = { postponeDialog = false }, title = { Text(stringResource(dateTitle)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(uiText(R.string.loc_daily_review_dialog_b76ce230, "明天") to tomorrow, uiText(R.string.loc_task_detail_760a62a0, "周末") to weekend, uiText(R.string.loc_task_detail_1b029a74, "下周") to nextWeek).forEach { (label, date) ->
                        TextButton(onClick = { postponeDialog = false; onPostpone(date) }, modifier = Modifier.fillMaxWidth()) {
                            Text(label, modifier = Modifier.weight(1f))
                            Text(uiText(R.string.loc_task_detail_c537ccb4, "%1\$s 月 %2\$s 日", date.monthValue, date.dayOfMonth), color = Muted, fontSize = 12.sp)
                        }
                    }
                    HorizontalDivider(color = Line)
                    TextButton(onClick = {
                        postponeDialog = false
                        val initial = (task.scheduleDate ?: task.deadline ?: today).plusDays(1).coerceAtLeast(tomorrow)
                        showPicker(DatePickerDialog(context, dialogTheme, { _, year, month, day -> onPostpone(LocalDate.of(year, month + 1, day)) },
                            initial.year, initial.monthValue - 1, initial.dayOfMonth).apply {
                            datePicker.minDate = tomorrow.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        })
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text(uiText(R.string.loc_task_detail_2b39f48d, "自定义日期"), modifier = Modifier.weight(1f))
                        Icon(Icons.Rounded.Schedule, null, Modifier.size(18.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { postponeDialog = false }) { Text(uiText(R.string.loc_main_activity_4d0b4688, "取消")) } })
    }
    if (blockedTask != null && blockedChildren.isNotEmpty()) AlertDialog(onDismissRequest = { blockedId = null }, title = { Text(uiText(R.string.loc_board_screen_5ef52389, "还有 %1\$s 个子订单未完成", blockedChildren.size)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(uiText(R.string.loc_task_detail_e0fc4f79, "先完成「%1\$s」下的所有子订单，才能标记它完成。", blockedTask.title))
            blockedChildren.take(4).forEach { Text("· ${it.title}", fontSize = 13.sp, color = Muted) }
            if (blockedChildren.size > 4) Text(uiText(R.string.loc_task_detail_91bc616e, "以及另外 %1\$s 个子订单", blockedChildren.size - 4), fontSize = 12.sp, color = Muted)
        } }, confirmButton = { TextButton(onClick = { blockedId = null; blockedChildren.firstOrNull()?.let { onOpen(it.id) } }) { Text(uiText(R.string.loc_task_detail_780ce8ea, "打开未完成子订单")) } },
        dismissButton = { TextButton(onClick = { blockedId = null }) { Text(uiText(R.string.loc_main_activity_cb63c62e, "知道了")) } })
    if (deleteDialog) OrderDeleteDialog(
        title = uiText(R.string.loc_task_detail_fded34ef, "删除这张订单？"),
        orderName = task.title,
        message = if (children.isEmpty()) uiText(R.string.loc_task_detail_bb7f36ef, "删除后无法恢复。")
            else uiText(R.string.loc_task_detail_14fd5cba, "这张订单下有 %1\$s 个子订单。保留时，直属子订单会提升为顶层，原有的下级关系会保留。", descendants.size),
        deleteLabel = if (children.isEmpty()) uiText(R.string.loc_task_detail_3755f56f, "删除") else uiText(R.string.loc_task_detail_7e2b2301, "连同子订单一起删除"),
        onDismiss = { deleteDialog = false },
        onDelete = { deleteDialog = false; onDelete(false) },
        limitedAction = if (children.isEmpty()) null
            else uiText(R.string.loc_task_detail_a7156556, "删除当前订单，保留子订单") to { deleteDialog = false; onDelete(true) },
    )
}

@Composable
private fun DetailDimension(label: String, value: String, subtitle: String, tint: Color, modifier: Modifier) {
    Surface(color = SurfaceGray, shape = RoundedCornerShape(13.dp), modifier = modifier) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = Muted, fontSize = 10.sp)
            Text(value, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = tint)
            Text(subtitle, color = Muted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun DetailProperty(label: String, value: String, color: Color = Ink) {
    Row(Modifier.fillMaxWidth().padding(vertical = 17.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = Muted, modifier = Modifier.width(82.dp))
        Text(value, fontSize = 14.sp, color = color, modifier = Modifier.weight(1f))
    }
}
