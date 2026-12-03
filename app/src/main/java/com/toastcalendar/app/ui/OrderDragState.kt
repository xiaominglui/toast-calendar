package com.toastcalendar.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.toastcalendar.app.data.ToastTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

internal val BoardRow.key: String get() = if (addChild) "add-${task.id}" else task.id

/** Every visible descendant and the parent's add row travel with the grabbed order. */
internal fun boardDragBlock(rows: List<BoardRow>, id: String): List<BoardRow> {
    val start = rows.indexOfFirst { !it.addChild && it.task.id == id }
    if (start < 0) return emptyList()
    val depth = rows[start].depth
    var end = start + 1
    while (end < rows.size && rows[end].depth > depth) end++
    return rows.subList(start, end).toList()
}

internal fun moveBoardSibling(ids: List<String>, source: String, target: String, after: Boolean): List<String> {
    if (source == target || source !in ids || target !in ids) return ids
    return ids.toMutableList().apply {
        remove(source)
        add(indexOf(target) + if (after) 1 else 0, source)
    }.toList()
}

internal data class BoardDragBounds(val top: Float, val height: Int)

/** Local drag preview. The repository is touched once, after a successful pointer release. */
@Stable
internal class OrderDragState(
    private val scrollState: ScrollableState,
    private val scope: CoroutineScope,
) {
    var previewIds by mutableStateOf<List<String>?>(null)
        private set
    var draggedRows by mutableStateOf<List<BoardRow>>(emptyList())
        private set
    var isDragging by mutableStateOf(false)
        private set
    var overlayTop by mutableFloatStateOf(0f)
        private set
    var blockHeight by mutableIntStateOf(1)
        private set
    var pointerY by mutableFloatStateOf(0f)
        private set
    val liftedId: String? get() = draggedRows.firstOrNull()?.task?.id
    val hasOverlay: Boolean get() = draggedRows.isNotEmpty()
    var viewportHeight = 0
    var viewportTopInRoot = 0f
    var onCommit: suspend (List<String>) -> Result<Unit> = { Result.success(Unit) }

    private val listState = scrollState as? LazyListState
    private var rows = emptyList<BoardRow>()
    private var tasks = emptyList<ToastTask>()
    private var baseTasks = emptyList<ToastTask>()
    private var originalIds = emptyList<String>()
    private val bounds = mutableMapOf<String, BoardDragBounds>()
    private val measuredHeights = mutableMapOf<String, Int>()
    private var grabOffset = 0f
    private var headerHeight = 1
    private var awaitingIds: List<String>? = null
    private var committing = false
    private var settleJob: Job? = null
    private data class ScrollAnchor(val index: Int, val offset: Int, val order: List<String>)
    private var pendingAnchor: ScrollAnchor? = null

    fun updateContent(tasks: List<ToastTask>, rows: List<BoardRow>) {
        this.tasks = tasks
        this.rows = rows
        if (isDragging && tasks != baseTasks) cancelImmediately()
        clearAcknowledgedPreview()
    }

    fun recordBounds(key: String, topInRoot: Float, height: Int, placeholder: Boolean = false) {
        bounds[key] = BoardDragBounds(topInRoot - viewportTopInRoot, height)
        if (!placeholder) measuredHeights[key] = height
    }

    fun measureBlock(height: Int) { if (height > 0) blockHeight = height }

    private fun visibleBounds(key: String, visibleKeys: Set<Any>?): BoardDragBounds? {
        if (visibleKeys != null && key !in visibleKeys) return null
        return bounds[key]?.takeIf { it.top < viewportHeight && it.top + it.height > 0 }
    }

    fun start(position: Offset): Boolean {
        if (hasOverlay || committing || awaitingIds != null) return false
        val visibleKeys = listState?.layoutInfo?.visibleItemsInfo?.mapTo(mutableSetOf()) { it.key }
        val row = rows.firstOrNull { row ->
            !row.addChild && !row.contextOnly && row.reorderable && visibleBounds(row.key, visibleKeys)?.let { position.y >= it.top && position.y < it.top + it.height } == true
        } ?: return false
        val siblings = rows.filter { !it.addChild && !it.contextOnly && it.reorderable && it.task.parentId == row.task.parentId }.map { it.task.id }
        if (siblings.size < 2) return false
        val firstBounds = bounds[row.key] ?: return false
        baseTasks = tasks
        originalIds = siblings
        draggedRows = boardDragBlock(rows, row.task.id)
        headerHeight = firstBounds.height
        blockHeight = draggedRows.sumOf { measuredHeights[it.key] ?: firstBounds.height }.coerceAtLeast(1)
        pointerY = position.y
        grabOffset = position.y - firstBounds.top
        overlayTop = firstBounds.top
        previewIds = siblings
        isDragging = true
        return true
    }

    fun drag(position: Offset) {
        if (!isDragging) return
        val direction = position.y - pointerY
        pointerY = position.y
        overlayTop = pointerY - grabOffset
        updateTarget(direction)
    }

    fun updateTarget(direction: Float) {
        if (!isDragging || pendingAnchor != null || abs(direction) < .1f) return
        val id = liftedId ?: return
        val order = previewIds ?: return
        val from = order.indexOf(id)
        val center = overlayTop + min(headerHeight, blockHeight) / 2f
        val visibleKeys = listState?.layoutInfo?.visibleItemsInfo?.mapTo(mutableSetOf()) { it.key }
        val crossed = order.mapIndexedNotNull { index, candidate ->
            if (candidate == id) return@mapIndexedNotNull null
            val b = visibleBounds(candidate, visibleKeys) ?: return@mapIndexedNotNull null
            val targetCenter = b.top + b.height / 2f
            if (direction > 0 && index > from && center > targetCenter || direction < 0 && index < from && center < targetCenter) index else null
        }
        val target = if (direction > 0) crossed.maxOrNull() else crossed.minOrNull()
        if (target != null) {
            val next = moveBoardSibling(order, id, order[target], direction > 0)
            // Stable item keys otherwise make LazyColumn follow the old first card
            // when the lifted group crosses it. Preserve the viewport's numeric slot.
            pendingAnchor = listState?.let { ScrollAnchor(it.firstVisibleItemIndex, it.firstVisibleItemScrollOffset, next) }
            previewIds = next
        }
    }

    suspend fun restoreViewportAfterPreview() {
        val anchor = pendingAnchor ?: return
        if (previewIds == anchor.order) listState?.scrollToItem(anchor.index, anchor.offset)
        if (pendingAnchor === anchor) pendingAnchor = null
    }

    suspend fun autoScroll(edge: Float, bottomInset: Float, speed: Float) {
        var previous = withFrameNanos { it }
        while (isDragging) {
            val now = withFrameNanos { it }
            val dt = ((now - previous) / 1_000_000_000f).coerceIn(0f, .035f)
            previous = now
            val bottom = (viewportHeight - bottomInset).coerceAtLeast(edge * 2)
            val amount = when {
                pointerY < edge -> -((edge - pointerY) / edge).coerceIn(0f, 1f)
                pointerY > bottom - edge -> ((pointerY - bottom + edge) / edge).coerceIn(0f, 1f)
                else -> 0f
            } * speed * dt
            if (abs(amount) > .1f && pendingAnchor == null) {
                scrollState.scrollBy(amount)
                // Keep checking while the finger rests at an edge, including the
                // final frame where layout has advanced but scrolling hits its limit.
                updateTarget(amount)
            }
        }
    }

    fun release() {
        if (!isDragging) return
        isDragging = false
        val order = previewIds.orEmpty()
        if (order != originalIds) {
            awaitingIds = order
            committing = true
            scope.launch {
                val result = try { onCommit(order) } catch (error: CancellationException) {
                    committing = false; awaitingIds = null; previewIds = null
                    throw error
                } catch (error: Exception) { Result.failure(error) }
                committing = false
                if (result.isFailure) { awaitingIds = null; previewIds = null }
                else clearAcknowledgedPreview()
            }
        } else previewIds = null
        settleOverlay()
    }

    fun cancel() {
        if (!isDragging) return
        isDragging = false
        pendingAnchor = null
        previewIds = null
        settleOverlay()
    }

    fun cancelImmediately() {
        settleJob?.cancel()
        pendingAnchor = null
        isDragging = false
        draggedRows = emptyList()
        if (!committing) { previewIds = null; awaitingIds = null }
    }

    private fun clearAcknowledgedPreview() {
        val expected = awaitingIds ?: return
        val selected = expected.toSet()
        val parent = baseTasks.firstOrNull { it.id == expected.firstOrNull() }?.parentId
        if (!committing && expected.any { id -> tasks.none { it.id == id && it.parentId == parent } }) {
            awaitingIds = null
            previewIds = null
            return
        }
        if (tasks.filter { it.id in selected }.map { it.id } == expected) {
            awaitingIds = null
            previewIds = null
        }
    }

    private fun settleOverlay() {
        settleJob?.cancel()
        val id = liftedId ?: return
        settleJob = scope.launch {
            // Let the new placeholder location be measured before lowering the lifted group.
            repeat(2) { withFrameNanos { } }
            val target = bounds[id]?.top ?: overlayTop
            Animatable(overlayTop).animateTo(target, spring(dampingRatio = .9f, stiffness = 550f)) { overlayTop = value }
            draggedRows = emptyList()
        }
    }
}

/** Stable key: local preview changes never restart the ongoing pointer coroutine. */
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.orderDragInput(
    state: OrderDragState,
    canStart: (Offset, Int) -> Boolean = { _, _ -> true },
    onLift: () -> Unit,
): Modifier = pointerInput(state) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (!canStart(down.position, size.width)) return@awaitEachGesture
        val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        if (!state.start(held.position)) return@awaitEachGesture
        onLift()
        held.consume()
        var released = false
        try {
            while (true) {
                // Once held, consume before child swipe and list scroll recognizers see movement.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == held.id } ?: break
                if (!change.pressed) {
                    // Compose represents Android ACTION_CANCEL as an already-consumed
                    // synthetic up event. Only an unconsumed release may commit a drop.
                    if (change.isConsumed) break
                    change.consume()
                    state.release()
                    released = true
                    break
                }
                if (event.changes.count { it.pressed } > 1) break
                state.drag(change.position)
                event.changes.forEach { it.consume() }
            }
        } finally {
            if (!released) state.cancel()
        }
    }
}

/** Feed board and detail the same lift, shadow and drop treatment. */
@Composable
internal fun OrderDragOverlay(state: OrderDragState, horizontalPadding: Dp, content: @Composable () -> Unit) {
    if (!state.hasOverlay) return
    val density = LocalDensity.current
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.zIndex(3f).offset { IntOffset(0, state.overlayTop.roundToInt()) }
        .fillMaxWidth().padding(horizontal = horizontalPadding).wrapContentHeight(unbounded = true)
        .onSizeChanged { state.measureBlock(it.height) }
        .graphicsLayer {
            shadowElevation = with(density) { 8.dp.toPx() }
            this.shape = shape
            clip = true
        }
        .background(MaterialTheme.colorScheme.surface, shape)
        .clearAndSetSemantics {},
    ) { content() }
}
