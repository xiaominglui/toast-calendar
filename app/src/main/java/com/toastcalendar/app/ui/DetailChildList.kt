package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import androidx.compose.animation.animateBounds
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.toastcalendar.app.data.TaskStatus
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.presentation.attributeSummary

internal fun detailOrderRows(children: List<ToastTask>): List<BoardRow> {
    // Multiple occurrences of one series share a single persisted sort position.
    val seriesCounts = children.mapNotNull { it.repeatSeriesId }.groupingBy { it }.eachCount()
    return children.map { child ->
        BoardRow(child, depth = 0, reorderable = (seriesCounts[child.repeatSeriesId] ?: 0) < 2)
    }
}

internal fun reorderDetailRows(rows: List<BoardRow>, ids: List<String>): List<BoardRow> {
    val byId = rows.associateBy { it.key }
    val selected = ids.toHashSet()
    val moved = ids.mapNotNull(byId::get).iterator()
    return rows.map { if (it.key in selected) moved.next() else it }
}

@Composable
internal fun DetailChildList(
    rows: List<BoardRow>,
    dragState: OrderDragState,
    onOpen: (String) -> Unit,
    onToggle: (ToastTask) -> Unit,
    onReorder: (String, String) -> Unit,
) {
    val density = LocalDensity.current
    val sortable = rows.filter { it.reorderable }.map { it.key }
    val positions = sortable.withIndex().associate { it.value to it.index }
    LookaheadScope {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            rows.forEach { row ->
                key(row.key) {
                    val child = row.task
                    val placeholder = row.key == dragState.liftedId
                    val index = positions[row.key]
                    val canReorder = index != null && sortable.size > 1
                    Box(Modifier.fillMaxWidth()
                        .onGloballyPositioned {
                            dragState.recordBounds(row.key, it.positionInRoot().y, it.size.height, placeholder)
                        }
                        .then(if (placeholder) Modifier else Modifier.animateBounds(this@LookaheadScope,
                            boundsTransform = { _, _ -> spring(dampingRatio = .9f, stiffness = 400f) })),
                    ) {
                        if (placeholder) {
                            Spacer(Modifier.fillMaxWidth().height(with(density) { dragState.blockHeight.toDp() })
                                .background(BrandSoft, RoundedCornerShape(14.dp)))
                        } else {
                            val actions = if (index == null || dragState.hasOverlay) emptyList() else buildList {
                                sortable.getOrNull(index - 1)?.let { previous ->
                                    add(CustomAccessibilityAction(uiText(R.string.loc_board_screen_8a0c8397, "上移")) { onReorder(child.id, previous); true })
                                }
                                sortable.getOrNull(index + 1)?.let { next ->
                                    add(CustomAccessibilityAction(uiText(R.string.loc_board_screen_05c46fa3, "下移")) { onReorder(child.id, next); true })
                                }
                            }
                            DetailChildRow(child, showHandle = canReorder, onOpen = { onOpen(child.id) },
                                onToggle = { onToggle(child) }, actions = actions)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DetailChildRow(
    child: ToastTask,
    showHandle: Boolean,
    onOpen: (() -> Unit)? = null,
    onToggle: (() -> Unit)? = null,
    actions: List<CustomAccessibilityAction> = emptyList(),
) {
    val done = child.status == TaskStatus.DONE
    val background = if (onOpen == null) MaterialTheme.colorScheme.surface else SurfaceGray
    val brand = Brand
    val fill by animateColorAsState(if (done) brand else Color.Transparent, label = "child completion fill")
    val outline by animateColorAsState(if (done) brand else Muted, label = "child completion outline")
    val checkedProgress by animateFloatAsState(if (done) 1f else 0f, label = "child check")
    val checkbox = if (onToggle == null) Modifier else Modifier
        .toggleable(value = done, role = Role.Checkbox, onValueChange = { onToggle() })
        .semantics { contentDescription = uiText(R.string.loc_detail_child_list_9f748fff, "切换子订单完成状态：%1\$s", child.title) }
    Surface(shape = RoundedCornerShape(14.dp), color = background) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).then(checkbox), contentAlignment = Alignment.Center) {
                Box(Modifier.size(22.dp).background(fill, CircleShape).border(BorderStroke(1.5.dp, outline), CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Check, null, tint = OnBrand, modifier = Modifier.size(16.dp).graphicsLayer {
                        alpha = checkedProgress
                        scaleX = .75f + .25f * checkedProgress
                        scaleY = scaleX
                    })
                }
            }
            val open = if (onOpen == null) Modifier else Modifier
                .clickable(role = Role.Button, onClick = onOpen)
                .semantics { customActions = actions }
            Row(Modifier.weight(1f).then(open).heightIn(min = 56.dp).padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(child.title, color = if (done) Muted else Ink, fontWeight = FontWeight.Medium,
                        style = MaterialTheme.typography.bodyMedium,
                        textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None)
                    if (child.delegated) DelegationBadge()
                    if (child.clientVip) Text(uiText(R.string.loc_detail_child_list_e156700b, "VIP 客户"), style = MaterialTheme.typography.labelSmall, color = Brand)
                    child.attributeSummary().takeIf { it.isNotEmpty() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = Muted)
                    }
                }
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    if (showHandle) Icon(Icons.Rounded.DragHandle, uiText(R.string.loc_detail_child_list_c10c6524, "长按拖动排序"), tint = Muted, modifier = Modifier.size(20.dp))
                    else Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Muted, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}
