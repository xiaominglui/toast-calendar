package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.icu.text.BreakIterator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Coordinates are measured in the same root, including the actual toolbar and system insets. */
@Stable
internal class DetailTitleTransition(val scroll: ScrollState) {
    var rootPosition by mutableStateOf(Offset.Zero)
    var bodyBounds by mutableStateOf<Rect?>(null)
        private set
    var toolbarBounds by mutableStateOf<Rect?>(null)
        private set
    var expandedLayout by mutableStateOf<TextLayoutResult?>(null)

    val ready: Boolean get() = bodyBounds != null && toolbarBounds != null && expandedLayout != null
    val collapsedScale: Float get() = 17f / 28f

    fun recordBody(coordinates: LayoutCoordinates) {
        val position = coordinates.positionInRoot()
        // Keep the unscrolled position. ScrollState is saved by Compose, so restored scroll
        // positions and a body title already outside the viewport still yield the same anchor.
        val top = position.y + scroll.value
        bodyBounds = Rect(position.x, top, position.x + coordinates.size.width, top + coordinates.size.height)
    }

    fun recordToolbar(coordinates: LayoutCoordinates) {
        val position = coordinates.positionInRoot()
        toolbarBounds = Rect(position.x, position.y, position.x + coordinates.size.width, position.y + coordinates.size.height)
    }

    private val collapsedTop: Float
        get() {
            val toolbar = toolbarBounds ?: return 0f
            val layout = expandedLayout ?: return toolbar.top
            val lineHeight = layout.getLineBottom(0) - layout.getLineTop(0)
            return toolbar.center.y - lineHeight * collapsedScale / 2f
        }

    val progress: Float
        get() {
            if (!ready) return 0f
            return (scroll.value / max(1f, bodyBounds!!.top - collapsedTop)).coerceIn(0f, 1f)
        }

    fun position(progress: Float): Offset {
        val body = bodyBounds ?: return Offset.Zero
        val toolbar = toolbarBounds ?: return Offset.Zero
        return Offset(mix(body.left, toolbar.left, progress), mix(body.top, collapsedTop, progress)) - rootPosition
    }
}

private data class TitleFragment(val clip: Rect, val destination: Offset?, val line: Int)

/**
 * One title is painted throughout the gesture. Its expanded glyphs are reused, grouped into
 * contiguous fragments that have the same destination. A fragment that also fits the toolbar
 * travels there; overflow fades out, and only the ellipsis from the compact layout fades in.
 * No maxLines threshold or whole-title crossfade can suddenly reflow the heading mid-gesture.
 */
@Composable
internal fun CollapsingDetailTitle(title: String, transition: DetailTitleTransition, toolbarColor: Color = Ink) {
    val expanded = transition.expandedLayout ?: return
    val body = transition.bodyBounds ?: return
    val toolbar = transition.toolbarBounds ?: return
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val measurer = rememberTextMeasurer()
    val compact = remember(expanded, toolbar.width, density.density, density.fontScale, direction) {
        measurer.measure(
            text = expanded.layoutInput.text,
            style = expanded.layoutInput.style,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            layoutDirection = direction,
            constraints = Constraints(maxWidth = (toolbar.width / transition.collapsedScale).roundToInt().coerceAtLeast(1)),
        )
    }
    val fragments = remember(expanded, compact) { titleFragments(expanded, compact) }
    val ellipsisWidth = remember(compact) {
        measurer.measure(AnnotatedString("…"), style = compact.layoutInput.style, maxLines = 1).size.width.toFloat()
    }
    val progress = transition.progress
    val glyphColor = lerp(Ink, toolbarColor, ((progress - .72f) / .28f).coerceIn(0f, 1f))
    val scale = mix(1f, transition.collapsedScale, progress)
    val position = transition.position(progress)
    val width = mix(body.width, toolbar.width / transition.collapsedScale, progress)
    val height = mix(body.height, compact.size.height.toFloat(), progress)
    val description = when {
        progress <= 0f -> uiText(R.string.loc_collapsing_detail_title_b49fc4a9, "标题展开")
        progress >= 1f -> uiText(R.string.loc_collapsing_detail_title_5fc1926f, "标题折叠")
        else -> uiText(R.string.loc_collapsing_detail_title_b723f59d, "标题过渡 %1\$s", "${(progress * 100).roundToInt()}%")
    }
    Canvas(
        Modifier
            .wrapContentSize(Alignment.TopStart, unbounded = true)
            .width(with(density) { width.toDp() })
            .height(with(density) { height.toDp() })
            .graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = position.x
                translationY = position.y
                scaleX = scale
                scaleY = scale
                clip = true
            }
            .semantics {
                text = AnnotatedString(title)
                contentDescription = uiText(R.string.loc_collapsing_detail_title_05cfcbe8, "订单标题")
                stateDescription = description
                heading()
            },
    ) {
        for (fragment in fragments) {
            val destination = fragment.destination
            // Clear overflow before wrapped survivors travel through its old line.
            // Move those survivors sideways first, then up, so glyphs never cross
            // the first line or the fading remainder while the title collapses.
            val overflowAlpha = (1f - (progress / .18f).coerceIn(0f, 1f))
            val alpha = if (destination != null) 1f else overflowAlpha * overflowAlpha
            if (alpha <= 0f) continue
            val offset = when {
                destination == null -> Offset.Zero
                fragment.line == 0 -> destination * progress
                else -> Offset(destination.x * ((progress - .18f) / .32f).coerceIn(0f, 1f),
                    destination.y * ((progress - .5f) / .5f).coerceIn(0f, 1f))
            }
            if (fragment.clip.top + offset.y >= size.height || fragment.clip.bottom + offset.y <= 0f) continue
            translate(offset.x, offset.y) {
                clipRect(fragment.clip.left, fragment.clip.top, fragment.clip.right, fragment.clip.bottom) {
                    drawText(expanded, color = glyphColor, alpha = alpha)
                }
            }
        }
        if (progress > 0f && compact.isLineEllipsized(0)) {
            val rtl = compact.getParagraphDirection(0) == ResolvedTextDirection.Rtl
            val left = if (rtl) compact.getLineLeft(0) else compact.getLineRight(0) - ellipsisWidth
            clipRect(left, 0f, left + ellipsisWidth, compact.size.height.toFloat()) {
                drawText(compact, color = glyphColor, alpha = progress)
            }
        }
    }
}

private fun titleFragments(expanded: TextLayoutResult, compact: TextLayoutResult): List<TitleFragment> {
    val text = expanded.layoutInput.text.text
    if (text.isEmpty()) return emptyList()
    val visibleEnd = compact.getLineEnd(0, visibleEnd = true)
    val iterator = BreakIterator.getCharacterInstance().apply { setText(text) }
    val result = mutableListOf<TitleFragment>()
    var start = iterator.first()
    var end = iterator.next()
    while (end != BreakIterator.DONE) {
        val line = expanded.getLineForOffset(start)
        var left = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        for (offset in start until end) {
            val bounds = expanded.getBoundingBox(offset)
            left = minOf(left, bounds.left)
            right = maxOf(right, bounds.right)
        }
        if (right > left && text.substring(start, end).any { it != '\n' && it != '\r' }) {
            val source = expanded.getBoundingBox(start)
            val destination = if (end <= visibleEnd) {
                val target = compact.getBoundingBox(start)
                Offset(target.left - source.left, target.top - source.top)
            } else null
            val clip = Rect(left, expanded.getLineTop(line), right, expanded.getLineBottom(line))
            val previous = result.lastOrNull()
            val sameDestination = if (destination == null) previous?.destination == null else
                previous?.destination?.let { abs(it.x - destination.x) < .1f && abs(it.y - destination.y) < .1f } == true
            if (previous != null && previous.line == line && sameDestination &&
                clip.left <= previous.clip.right + .5f && clip.right >= previous.clip.left - .5f) {
                result[result.lastIndex] = previous.copy(clip = Rect(minOf(previous.clip.left, clip.left), clip.top, maxOf(previous.clip.right, clip.right), clip.bottom))
            } else result += TitleFragment(clip, destination, line)
        }
        start = end
        end = iterator.next()
    }
    return result
}

private fun mix(start: Float, end: Float, fraction: Float): Float = start + (end - start) * fraction
