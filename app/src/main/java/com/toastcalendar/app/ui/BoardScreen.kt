package com.toastcalendar.app.ui

import com.toastcalendar.app.localization.uiText

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toastcalendar.app.data.Guest
import com.toastcalendar.app.data.TaskStatus
import com.toastcalendar.app.data.TaskRules
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.presentation.scheduleCompactLabel
import java.time.LocalDate
import kotlinx.coroutines.launch
import com.toastcalendar.app.R

private val BoardNeutral100: Color @Composable get() = SurfaceGray
private val BoardNeutral300: Color @Composable get() = LocalToastPalette.current.outline
internal enum class BoardRange(private val localizedLabel: () -> String) { TODAY({ uiText(R.string.loc_task_rules_17e83cc2, "今天") }), WEEK({ uiText(R.string.loc_task_rules_e16e8248, "本周") }), MONTH({ uiText(R.string.loc_task_rules_389f0007, "本月") }), YEAR({ uiText(R.string.loc_task_rules_fe9ea3f0, "今年") }), ALL({ uiText(R.string.loc_board_screen_778fc8f9, "全部") });

    val label: String get() = localizedLabel()
}
internal data class BoardRow(val task: ToastTask, val depth: Int, val last: Boolean = false, val addChild: Boolean = false, val contextOnly: Boolean = false, val reorderable: Boolean = true)
private data class BoardReorderTargets(val previousId: String?, val nextId: String?)

/** Filters preserve the real ancestor paths without changing stored order relationships. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoardScreen(
    tasks: List<ToastTask>,
    selection: BoardSelection,
    onSelection: (BoardSelection) -> Unit,
    highlightTopThree: Boolean,
    modifier: Modifier = Modifier,
    structure: Boolean,
    searchQuery: String,
    onOpen: (String) -> Unit,
    onComplete: (String) -> Unit,
    onAddChild: (String) -> Unit,
    onReorder: (String, String) -> Unit,
    onReorderVisibleSiblings: suspend (List<String>) -> Result<Unit>,
    onLoadDemo: () -> Unit,
    reviewToken: Long? = null,
    onReviewFocused: () -> Unit = {},
    onSpaceTransfer: ((String) -> Unit)? = null,
) {
    val statusName = selection.statusName
    // Start dates are optional plans; future orders should remain discoverable on entry.
    val rangeName = selection.rangeName
    val guestName = selection.guestName
    var blockedId by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val dragState = remember(listState, scope) { OrderDragState(listState, scope) }
    val latestCommit by rememberUpdatedState(onReorderVisibleSiblings)
    val range = BoardRange.valueOf(rangeName)
    val today = LocalDate.now()
    LaunchedEffect(reviewToken) {
        if (reviewToken != null) {
            onSelection(BoardSelection(statusName = "ALL", rangeName = BoardRange.TODAY.name))
            dragState.cancelImmediately()
            listState.scrollToItem(0)
            onReviewFocused()
        }
    }
    val presented = remember(tasks, range, today) { boardTasksForRange(tasks, range, today) }
    val displayTasks = remember(presented, dragState.previewIds) {
        dragState.previewIds?.let { ids -> runCatching { TaskRules.reorderVisibleSiblings(ids, presented) }.getOrDefault(presented) } ?: presented
    }
    val query = searchQuery.trim()
    val presentation = remember(displayTasks, structure, selection, query, today) {
        presentBoard(displayTasks, structure, selection, query, today)
    }
    val projection = presentation.projection
    val children = presentation.children
    val projectedChildren = presentation.projectedChildren
    val expanded = presentation.expanded
    val visibleRows = presentation.rows
    val filteredRoots = projection.cards
    val topRanks = if (highlightTopThree) presentation.topRanks else emptyMap()
    // Context ancestors are navigation groups, not matching orders to mutate or reorder.
    val reorderTargets = remember(visibleRows) {
        visibleRows.filterNot { it.addChild || it.contextOnly || !it.reorderable }.map { it.task }.groupBy { it.parentId }.values.flatMap { siblings ->
            siblings.mapIndexed { index, task ->
                task.id to BoardReorderTargets(siblings.getOrNull(index - 1)?.id, siblings.getOrNull(index + 1)?.id)
            }
        }.toMap()
    }
    val toggleExpand: (String) -> Unit = { id ->
        val scope = selection.expansionKey(query)
        val oldExpanded = selection.expandedIds.takeIf { selection.expansionScope == scope }.orEmpty()
        val oldCollapsed = selection.collapsedIds.takeIf { selection.expansionScope == scope }.orEmpty()
        onSelection(selection.copy(expansionScope = scope,
            expandedIds = if (id in expanded) oldExpanded - id else oldExpanded + id,
            collapsedIds = if (id in expanded) oldCollapsed + id else oldCollapsed - id))
    }
    val attemptComplete: (ToastTask) -> Unit = { task ->
        if (task.repeatRule != null) onOpen(task.id)
        else if (task.status != TaskStatus.DONE && boardIncompleteDescendants(task.id, children).isNotEmpty()) blockedId = task.id
        else onComplete(task.id)
    }
    SideEffect {
        dragState.onCommit = { latestCommit(it) }
        dragState.updateContent(presented, visibleRows)
    }
    DisposableEffect(dragState) { onDispose { dragState.cancelImmediately() } }
    LaunchedEffect(dragState.previewIds) { dragState.restoreViewportAfterPreview() }
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(dragState.isDragging, density) {
        if (dragState.isDragging) with(density) { dragState.autoScroll(64.dp.toPx(), 105.dp.toPx(), 760.dp.toPx()) }
    }
    val renderRow: @Composable (BoardRow, Boolean) -> Unit = { row, interactive ->
        // Progress describes the real direct children, independently of queue/date/search filters.
        val rank = topRanks[row.task.id].takeUnless { row.addChild }
        val child = row.task.parentId != null
        OrderHighlight(rank.takeUnless { child }, row.task.clientVip && !row.addChild, structure, row.depth) {
        BoardDisplayRow(row, children[row.task.id].orEmpty(), projectedChildren[row.task.id].orEmpty().isNotEmpty(), row.task.id in expanded,
            structure, children[row.task.id].orEmpty().any { it.status != TaskStatus.DONE }, reorderTargets[row.task.id] ?: BoardReorderTargets(null, null),
            childRank = rank.takeIf { child },
            swipeEnabled = interactive && !dragState.hasOverlay,
            onExpand = { if (interactive) toggleExpand(row.task.id) },
            onOpen = { if (interactive) onOpen(row.task.id) },
            onComplete = { if (interactive) attemptComplete(row.task) },
            onAddChild = { if (interactive) onAddChild(row.task.id) },
            onReorder = { if (interactive) onReorder(row.task.id, it) },
            onSpaceTransfer = if (interactive && onSpaceTransfer != null) ({ onSpaceTransfer(row.task.id) }) else null)
        }
    }

    Column(modifier.fillMaxSize().background(WorkspaceBackground)) {
        BoardFilters(selection, onSelection)
        HorizontalDivider(color = Line, thickness = 0.5.dp)
        LaunchedEffect(structure, statusName, rangeName, guestName, query) {
            dragState.cancelImmediately()
            listState.scrollToItem(0)
        }
        val horizontalPadding = if (structure) 16.dp else 12.dp
        val liftedKeys = dragState.draggedRows.mapTo(mutableSetOf()) { it.key }
        val listedRows = visibleRows.filter { it.key !in liftedKeys || it.key == dragState.liftedId }
        Box(Modifier.fillMaxSize().onGloballyPositioned {
            dragState.viewportTopInRoot = it.positionInRoot().y
            dragState.viewportHeight = it.size.height
        }) {
            LazyColumn(
                state = listState,
                userScrollEnabled = !dragState.hasOverlay,
                modifier = Modifier.fillMaxSize().orderDragInput(dragState) { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                contentPadding = PaddingValues(start = horizontalPadding, end = horizontalPadding, top = 12.dp, bottom = 105.dp),
            ) {
                if (filteredRoots.isEmpty()) {
                    item(key = "empty") {
                        val unfiltered = BoardSelection(statusName = "ALL")
                        val canClear = selection.expansionKey("") != unfiltered.expansionKey("")
                        BoardEmpty(tasks.isEmpty(), query.isNotEmpty(), onLoadDemo,
                            onClearFilters = if (canClear) ({ onSelection(unfiltered) }) else null)
                    }
                }
                // A lifted first item must not remain LazyColumn's scroll anchor as
                // its slot moves: that would scroll the whole list after the finger.
                items(listedRows, key = { if (it.key == dragState.liftedId) "board-drag-slot:${it.key}:${dragState.previewIds?.indexOf(it.task.id)}" else it.key }, contentType = { if (it.key == dragState.liftedId) "placeholder" else if (it.addChild) "add" else if (structure) "tree" else if (it.depth == 0) "card" else "child" }) { row ->
                    val placeholder = row.key == dragState.liftedId
                    Box(Modifier.fillMaxWidth()
                        .then(if (placeholder) Modifier else Modifier.animateItem(fadeInSpec = null, placementSpec = spring(stiffness = 400f), fadeOutSpec = null))
                        .onGloballyPositioned { dragState.recordBounds(row.key, it.positionInRoot().y, it.size.height, placeholder) }) {
                        if (placeholder) Spacer(Modifier.height(with(density) { dragState.blockHeight.toDp() }).fillMaxWidth())
                        else renderRow(row, true)
                    }
                }
            }
            OrderDragOverlay(dragState, horizontalPadding) {
                Column { dragState.draggedRows.forEach { row -> key(row.key) { renderRow(row, false) } } }
            }
        }
    }

    val blocked = displayTasks.firstOrNull { it.id == blockedId }
    if (blocked != null) {
        val unfinished = boardIncompleteDescendants(blocked.id, children)
        ModalBottomSheet(onDismissRequest = { blockedId = null }, containerColor = Panel, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 24.dp)) {
                Text(uiText(R.string.loc_board_screen_5ef52389, "还有 %1\$s 个子订单未完成", unfinished.size), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Ink)
                Text(uiText(R.string.loc_board_screen_29cab058, "请先完成所有子订单，再标记这张订单完成。"), fontSize = 14.sp, color = Muted, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                    items(unfinished, key = { it.id }) { task ->
                        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { blockedId = null; onOpen(task.id) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.RadioButtonUnchecked, null, tint = Muted, modifier = Modifier.size(18.dp))
                            Text(task.title, fontSize = 14.sp, color = Ink, modifier = Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.Default.ChevronRight, uiText(R.string.loc_board_screen_6b1d7819, "打开子订单"), tint = Muted)
                        }
                    }
                }
                Button(onClick = { blockedId = null; toggleExpand(blocked.id); onOpen(blocked.id) }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(48.dp), shape = RoundedCornerShape(12.dp)) { Text(uiText(R.string.loc_board_screen_2dd0feb3, "查看未完成子订单")) }
                TextButton(onClick = { blockedId = null }, modifier = Modifier.fillMaxWidth()) { Text(uiText(R.string.loc_board_screen_dd3760c8, "我知道了"), color = Muted) }
            }
        }
    }
}

@Composable
private fun BoardDisplayRow(
    row: BoardRow, kids: List<ToastTask>, hasVisibleChildren: Boolean, expanded: Boolean, structure: Boolean,
    hasIncompleteChildren: Boolean, reorderTargets: BoardReorderTargets, childRank: Int?, swipeEnabled: Boolean,
    onExpand: () -> Unit, onOpen: () -> Unit, onComplete: () -> Unit, onAddChild: () -> Unit,
    onReorder: (String) -> Unit, onSpaceTransfer: (() -> Unit)?,
) {
    when {
        row.addChild -> Row(Modifier.fillMaxWidth().padding(start = (12 + row.depth.coerceAtMost(5) * 12).dp)
            .heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onAddChild), verticalAlignment = Alignment.CenterVertically) {
            Text("└", color = Muted, fontFamily = FontFamily.Monospace)
            Icon(Icons.Default.Add, null, tint = Muted, modifier = Modifier.padding(start = 4.dp).size(16.dp))
            Text(uiText(R.string.loc_ai_order_sheets_04a5747f, "添加子订单"), color = Muted, fontSize = 13.sp)
        }
        row.contextOnly -> BoardContextRow(row, kids, expanded, onExpand, onOpen)
        structure -> TreeOrderRow(row, kids, hasVisibleChildren, expanded, childRank, onExpand, onOpen, onComplete, reorderTargets, onReorder, onSpaceTransfer)
        row.depth == 0 && row.task.parentId == null -> SwipeOrderCard(row.task, kids, hasVisibleChildren, expanded, hasIncompleteChildren, onExpand, onOpen, onComplete, reorderTargets, onReorder, onSpaceTransfer, swipeEnabled)
        else -> InlineChildRow(row, kids, hasVisibleChildren, expanded, childRank, onExpand, onOpen, onComplete, reorderTargets, onReorder, onSpaceTransfer)
    }
}

private val boardStatusOptions get() = listOf("ALL" to uiText(R.string.loc_board_screen_1a4c26d9, "全部状态"), BOARD_UNFINISHED to uiText(R.string.loc_board_screen_b61b08ae, "未完成")) +
    TaskStatus.entries.map { it.name to it.label } + (BOARD_DELEGATED to uiText(R.string.loc_board_screen_f537647c, "已委派"))
private val boardDateOptions get() = BoardRange.entries.reversed().map {
    it.name to if (it == BoardRange.ALL) uiText(R.string.loc_board_screen_bf76c37d, "全部日期") else it.label
}
private val boardGuestOptions get() = listOf("ALL" to uiText(R.string.loc_board_screen_8b507479, "全部类别")) + Guest.entries.map { it.name to it.label }

@Composable
private fun BoardFilters(selection: BoardSelection, onSelection: (BoardSelection) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BoardFilterMenu(uiText(R.string.loc_board_screen_62e951a6, "状态"), selection.statusName, boardStatusOptions, Modifier.weight(1f)) {
            onSelection(BoardSelection(it, selection.rangeName, selection.guestName))
        }
        BoardFilterMenu(uiText(R.string.loc_board_screen_b6fed9af, "日期"), selection.rangeName, boardDateOptions, Modifier.weight(1f)) {
            onSelection(BoardSelection(selection.statusName, it, selection.guestName))
        }
        BoardFilterMenu(uiText(R.string.loc_board_screen_ed9f6d4d, "类别"), selection.guestName, boardGuestOptions, Modifier.weight(1f)) {
            onSelection(BoardSelection(selection.statusName, selection.rangeName, it))
        }
    }
}

@Composable
private fun BoardFilterMenu(
    label: String,
    value: String,
    options: List<Pair<String, String>>,
    modifier: Modifier,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val valueLabel = options.first { it.first == value }.second
    Box(modifier) {
        FilterChip(
            selected = value != "ALL",
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .semantics { contentDescription = "$label：$valueLabel" },
            label = { Text(valueLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = { Icon(Icons.Default.ExpandMore, null, Modifier.size(16.dp)) },
            shape = RoundedCornerShape(12.dp),
            colors = FilterChipDefaults.filterChipColors(
                labelColor = Ink, selectedContainerColor = BrandSoft,
                selectedLabelColor = Brand, selectedTrailingIconColor = Brand,
            ),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (key, title) ->
                val selected = key == value
                DropdownMenuItem(
                    text = { Text(title, color = if (selected) Brand else Ink) },
                    onClick = { open = false; if (!selected) onSelect(key) },
                    trailingIcon = { if (selected) Icon(Icons.Default.Check, uiText(R.string.loc_board_screen_69eaec7a, "当前选项"), tint = Brand) },
                )
            }
        }
    }
}

@Composable
private fun BoardContextRow(row: BoardRow, kids: List<ToastTask>, expanded: Boolean, onExpand: () -> Unit, onOpen: () -> Unit) {
    val task = row.task
    Row(Modifier.fillMaxWidth().padding(start = (row.depth.coerceAtMost(5) * 12).dp, bottom = 8.dp)
        .draggable(state = rememberDraggableState { }, orientation = Orientation.Horizontal)
        .clip(RoundedCornerShape(12.dp)).background(SurfaceGray).border(.5.dp, Line, RoundedCornerShape(12.dp)),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(role = Role.Button, onClick = onOpen).padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(task.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(task.status.label, fontSize = 11.sp, color = Muted, modifier = Modifier.padding(top = 3.dp))
            if (task.delegated) DelegationBadge(Modifier.padding(top = 4.dp))
            if (kids.isNotEmpty()) BoardProgress(kids.count { it.status == TaskStatus.DONE }, kids.size, blocks = false)
        }
        IconButton(onClick = onExpand, modifier = Modifier.size(48.dp)) {
            Icon(if (expanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                uiText(R.string.loc_board_screen_8f739f3e, "%1\$s「%2\$s」的子订单", if (expanded) uiText(R.string.loc_board_screen_5d581564, "收起") else uiText(R.string.loc_board_screen_b0e24833, "展开"), task.title), tint = Muted)
        }
    }
}

@Composable
private fun SwipeOrderCard(task: ToastTask, kids: List<ToastTask>, hasVisibleChildren: Boolean, expanded: Boolean, hasIncompleteChildren: Boolean, onExpand: () -> Unit, onOpen: () -> Unit, onComplete: () -> Unit, reorderTargets: BoardReorderTargets, onReorder: (String) -> Unit, onSpaceTransfer: (() -> Unit)?, swipeEnabled: Boolean = true) {
    val palette = LocalToastPalette.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val threshold = with(density) { 80.dp.toPx() }
    var dragX by remember(task.id) { mutableFloatStateOf(0f) }
    val rebound = remember(task.id) { Animatable(0f) }
    var settling by remember(task.id) { mutableStateOf(false) }
    val latestComplete by rememberUpdatedState(onComplete)
    val shape = if (palette.arcade) CutCornerShape(8.dp) else RoundedCornerShape(12.dp)
    Box(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        if (dragX > 1f) {
            Box(Modifier.matchParentSize().background(palette.success, shape).padding(start = 20.dp), contentAlignment = Alignment.CenterStart) {
                Text(uiText(R.string.loc_board_screen_2ff3c181, "✓  完成"), color = palette.background, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
        val done = task.status == TaskStatus.DONE
        val cardColor = if (!task.isScheduled || done) SurfaceGray else Panel
        Column(
            Modifier.fillMaxWidth().graphicsLayer { translationX = dragX }
                .draggable(
                    state = rememberDraggableState { delta -> if (!settling) dragX = (dragX + delta).coerceAtLeast(0f) },
                    orientation = Orientation.Horizontal,
                    enabled = swipeEnabled && !done && !settling,
                    onDragStopped = {
                        val complete = dragX >= threshold
                        settling = true
                        scope.launch {
                            rebound.snapTo(dragX)
                            rebound.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 400f)) { dragX = value }
                            settling = false
                            if (complete) latestComplete()
                        }
                    },
                )
                .clip(shape).background(cardColor)
                .then(if (!task.isScheduled && !done && !palette.arcade) Modifier.drawBehind {
                    val stroke = 1.dp.toPx()
                    drawRoundRect(palette.outline, Offset(stroke / 2, stroke / 2), Size(size.width - stroke, size.height - stroke), CornerRadius(12.dp.toPx()), style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx()))))
                } else Modifier.border(1.dp, if (done) Line else if (palette.arcade && task.isScheduled) palette.brand else BoardNeutral300, shape))
                .drawBehind { if (task.isOverdue) drawRect(palette.error, size = Size(4.dp.toPx(), size.height)) }
                .clickable(role = Role.Button, onClick = onOpen).padding(start = if (task.isOverdue) 16.dp else 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(task.title, color = if (done) Muted else Ink, fontWeight = if (done) FontWeight.Normal else FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textDecoration = if (done) TextDecoration.LineThrough else null, modifier = Modifier.weight(1f))
                if (!task.isScheduled) Text(uiText(R.string.loc_board_screen_0bf49114, "未安排时间"), fontSize = 11.sp, color = Muted, modifier = Modifier.background(BoardNeutral100, RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
                val disabledStyle = done || hasIncompleteChildren
                Text(if (done) "✓" else uiText(R.string.loc_alert_access_dialog_33246f6a, "完成"), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (disabledStyle) Muted else Brand,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(if (disabledStyle) BoardNeutral100 else BrandSoft).clickable(enabled = !done, role = Role.Button, onClick = onComplete).semantics { contentDescription = if (done) uiText(R.string.loc_board_screen_25ff73d4, "%1\$s，已完成", task.title) else uiText(R.string.loc_board_screen_ba95b509, "标记「%1\$s」完成", task.title) }.padding(horizontal = 10.dp, vertical = 6.dp))
                OrderActions(task, reorderTargets, onOpen, onReorder, onSpaceTransfer)
            }
            if (task.delegated) DelegationBadge(Modifier.padding(top = 5.dp))
            if (boardMeta(task).isNotEmpty()) Text(boardMeta(task), fontSize = 13.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            if (kids.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(top = 10.dp), thickness = 0.5.dp, color = Line)
                Row(Modifier.fillMaxWidth().then(if (hasVisibleChildren) Modifier.clickable(role = Role.Button, onClick = onExpand)
                    .semantics { contentDescription = uiText(R.string.loc_board_screen_8f739f3e, "%1\$s「%2\$s」的子订单", if (expanded) uiText(R.string.loc_board_screen_5d581564, "收起") else uiText(R.string.loc_board_screen_b0e24833, "展开"), task.title) } else Modifier)
                    .padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("↳ ", fontSize = 13.sp, color = Muted)
                    if (hasVisibleChildren) Text(if (expanded) "▼" else "▶", fontSize = 11.sp, color = Brand)
                    Text(uiText(R.string.loc_board_screen_5252c40b, " %1\$s 个子订单  ", kids.size), fontSize = 12.sp, color = Muted)
                    BoardProgress(kids.count { it.status == TaskStatus.DONE }, kids.size, blocks = true)
                }
            }
        }
    }
}

@Composable
private fun InlineChildRow(row: BoardRow, kids: List<ToastTask>, hasVisibleChildren: Boolean, expanded: Boolean, childRank: Int?, onExpand: () -> Unit, onOpen: () -> Unit, onComplete: () -> Unit, reorderTargets: BoardReorderTargets, onReorder: (String) -> Unit, onSpaceTransfer: (() -> Unit)?) {
    val task = row.task
    val done = task.status == TaskStatus.DONE
    val accent = Brand
    Row(Modifier.fillMaxWidth().padding(start = (12 + (row.depth - 1).coerceIn(0, 5) * 12).dp, end = 12.dp, bottom = 4.dp).clip(RoundedCornerShape(8.dp)).border(0.5.dp, Line, RoundedCornerShape(8.dp)).drawBehind { drawRect(accent, size = Size(3.dp.toPx(), size.height)) }, verticalAlignment = Alignment.CenterVertically) {
        CompleteCircle(task, onComplete)
        Column(Modifier.weight(1f).clickable(role = Role.Button, onClick = onOpen).padding(vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                childRank?.let { ChildRankBadge(it) }
                Text(task.title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (done) Muted else Ink,
                    textDecoration = if (done) TextDecoration.LineThrough else null, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            if (task.delegated) DelegationBadge(Modifier.padding(top = 4.dp))
            if (boardMeta(task).isNotEmpty()) Text(boardMeta(task), fontSize = 12.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        if (kids.isNotEmpty()) {
            Row(Modifier.then(if (hasVisibleChildren) Modifier.clickable(role = Role.Button, onClick = onExpand)
                .semantics { contentDescription = uiText(R.string.loc_board_screen_8f739f3e, "%1\$s「%2\$s」的子订单", if (expanded) uiText(R.string.loc_board_screen_5d581564, "收起") else uiText(R.string.loc_board_screen_b0e24833, "展开"), task.title) } else Modifier).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (hasVisibleChildren) Text(if (expanded) "▼" else "▶", color = Muted, fontSize = 12.sp)
                BoardProgress(kids.count { it.status == TaskStatus.DONE }, kids.size, blocks = false)
            }
        }
        OrderActions(task, reorderTargets, onOpen, onReorder, onSpaceTransfer)
    }
}

@Composable
private fun TreeOrderRow(row: BoardRow, kids: List<ToastTask>, hasVisibleChildren: Boolean, expanded: Boolean, childRank: Int?, onExpand: () -> Unit, onOpen: () -> Unit, onComplete: () -> Unit, reorderTargets: BoardReorderTargets, onReorder: (String) -> Unit, onSpaceTransfer: (() -> Unit)?) {
    val task = row.task
    val done = task.status == TaskStatus.DONE
    Column {
        Row(Modifier.fillMaxWidth().padding(start = (row.depth.coerceAtMost(5) * 16).dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (row.depth > 0) Text(if (row.last) "└" else "├", color = Muted, fontSize = 14.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(16.dp))
            if (task.repeatRule != null) {
                IconButton(onClick = onOpen, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.Repeat, uiText(R.string.loc_board_screen_45a0ed4c, "查看重复系列 %1\$s", task.title), tint = Muted, modifier = Modifier.size(18.dp))
                }
            } else CompleteCircle(task, onComplete)
            Column(Modifier.weight(1f).clickable(role = Role.Button) { if (hasVisibleChildren) onExpand() else onOpen() }.padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    childRank?.let { ChildRankBadge(it) }
                    Text((if (hasVisibleChildren) if (expanded) "▼ " else "▶ " else "") + task.title + if (task.isOverdue) "  ⚠" else "", color = if (done) Muted else Ink, fontSize = 15.sp, fontWeight = if (done) FontWeight.Normal else FontWeight.SemiBold, textDecoration = if (done) TextDecoration.LineThrough else null, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (kids.isNotEmpty()) BoardProgress(kids.count { it.status == TaskStatus.DONE }, kids.size, blocks = false)
                }
                if (task.delegated) DelegationBadge(Modifier.padding(top = 4.dp))
                if (boardMeta(task).isNotEmpty() || task.deadline != null) Text(boardMeta(task) + (task.deadline?.let { uiText(R.string.loc_board_screen_f1fc485d, "  截止%1\$s/%2\$s", it.monthValue, it.dayOfMonth) } ?: ""), color = Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            }
            OrderActions(task, reorderTargets, onOpen, onReorder, onSpaceTransfer)
        }
        if (row.depth == 0 && !expanded) HorizontalDivider(Modifier.padding(vertical = 6.dp), color = Line, thickness = 0.5.dp)
    }
}

@Composable
private fun OrderActions(task: ToastTask, targets: BoardReorderTargets, onOpen: () -> Unit, onReorder: (String) -> Unit, onSpaceTransfer: (() -> Unit)?) {
    var menuOpen by remember(task.id) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.MoreVert, uiText(R.string.loc_board_screen_5a5393ca, "更多操作 %1\$s", task.title), tint = Muted, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(text = { Text(uiText(R.string.loc_board_screen_86940ce5, "查看订单")) }, onClick = { menuOpen = false; onOpen() })
            if (onSpaceTransfer != null) DropdownMenuItem(text = { Text(uiText(R.string.loc_board_screen_19cd1431, "移动或复制到另一空间")) },
                onClick = { menuOpen = false; onSpaceTransfer() })
            DropdownMenuItem(text = { Text(uiText(R.string.loc_board_screen_8a0c8397, "上移")) }, enabled = targets.previousId != null,
                onClick = { menuOpen = false; targets.previousId?.let(onReorder) })
            DropdownMenuItem(text = { Text(uiText(R.string.loc_board_screen_05c46fa3, "下移")) }, enabled = targets.nextId != null,
                onClick = { menuOpen = false; targets.nextId?.let(onReorder) })
        }
    }
}

@Composable
private fun CompleteCircle(task: ToastTask, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
        Icon(if (task.status == TaskStatus.DONE) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            if (task.status == TaskStatus.DONE) uiText(R.string.loc_board_screen_6f807394, "重新打开 %1\$s", task.title) else uiText(R.string.loc_board_screen_ba95b509, "标记「%1\$s」完成", task.title),
            tint = if (task.status == TaskStatus.DONE) Brand else Muted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun BoardProgress(done: Int, total: Int, blocks: Boolean) {
    val arcade = LocalToastPalette.current.arcade
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = uiText(R.string.loc_board_screen_6f86f5db, "%1\$s 个子订单，已完成 %2\$s 个", total, done) }) {
        if (arcade) {
            val segments = total.coerceIn(1, 5)
            val lit = if (total == 0) 0 else ((done.toLong() * segments) / total).toInt()
            Row(Modifier.padding(start = 4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                repeat(segments) { index ->
                    Box(Modifier.size(7.dp, 6.dp).background(
                        if (index < lit) Brand else LocalToastPalette.current.outline, CutCornerShape(1.dp)))
                }
            }
        } else if (blocks) {
            repeat(total.coerceAtMost(5)) { index -> Box(Modifier.padding(end = 2.dp).size(width = 10.dp, height = 6.dp).background(if (index < done) Brand else Line, RoundedCornerShape(2.dp))) }
        } else {
            Box(Modifier.padding(start = 6.dp).size(width = 40.dp, height = 6.dp).background(Line, RoundedCornerShape(3.dp))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(if (total == 0) 0f else done.toFloat() / total).background(Brand, RoundedCornerShape(3.dp)))
            }
        }
        Text(" $done/$total${if (done == total) " ✓" else ""}", color = if (done == total) Brand else Muted, fontSize = 11.sp, fontFamily = if (arcade) FontFamily.Monospace else FontFamily.Default)
    }
}

@Composable
private fun BoardEmpty(noTasks: Boolean, searching: Boolean, onLoadDemo: () -> Unit, onClearFilters: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().padding(top = 60.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (noTasks) Box(Modifier.size(72.dp).background(BrandSoft, RoundedCornerShape(24.dp)),
            contentAlignment = Alignment.Center) { ToastMark(Modifier.size(66.dp)) }
        Text(if (noTasks) stringResource(R.string.toast_first_title) else if (searching) uiText(R.string.loc_board_screen_e338981f, "没有找到匹配的订单") else uiText(R.string.loc_board_screen_b3d30757, "这里暂时没有订单"), color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 14.dp))
        Text(if (noTasks) stringResource(R.string.toast_first_body) else uiText(R.string.loc_board_screen_4eb56316, "试试其他筛选，或点击 ＋ 新建订单。"), color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        if (noTasks) TextButton(onClick = onLoadDemo, modifier = Modifier.padding(top = 18.dp)) { Text(uiText(R.string.loc_board_screen_4df13d62, "载入示例订单"), color = Brand) }
        else if (onClearFilters != null) TextButton(onClick = onClearFilters) { Text(uiText(R.string.loc_board_screen_4bbc4e5f, "清除筛选"), color = Brand) }
    }
}

private fun boardMeta(task: ToastTask): String = buildList {
    if (task.repeatSeriesId != null) add(uiText(R.string.loc_board_screen_6e708ba7, "重复"))
    task.quantity?.let { count -> add("🍞".repeat(count.coerceIn(1, 4)) + if (count > 4) "+" else "") }
    task.bake?.let { add(it.label) }
    task.urgency?.let { add(it.label) }
    task.scheduleCompactLabel()?.let { add(it) }
}.joinToString("  ")

private fun boardIncompleteDescendants(id: String, children: Map<String, List<ToastTask>>): List<ToastTask> = buildList {
    val visited = mutableSetOf(id)
    fun visit(parentId: String) {
        children[parentId].orEmpty().forEach { task ->
            if (visited.add(task.id)) {
                if (task.status != TaskStatus.DONE) add(task)
                visit(task.id)
            }
        }
    }
    visit(id)
}
