package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * A floating dock whose glass samples only the page backdrop supplied by its owner.
 * The page remains the source of truth; a drag moves decoration until release.
 * Kyant's published Capsule uses its continuous iOS-style corner geometry.
 */
@Composable
internal fun LiquidBottomNavigation(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    onSearchOrToday: () -> Unit,
    onCreate: () -> Unit,
    backdrop: LayerBackdrop,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassNavigationAction(
            icon = if (selectedTab == 0) Icons.Rounded.Search else Icons.Rounded.MyLocation,
            label = if (selectedTab == 0) uiText(R.string.loc_liquid_bottom_navigation_b75a68ac, "搜索订单") else uiText(R.string.loc_liquid_bottom_navigation_ffee45ca, "回到今天"),
            primary = false,
            backdrop = backdrop,
            onClick = onSearchOrToday,
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            LiquidNavigationTabs(
                selectedTab = selectedTab.coerceIn(0, 1),
                onSelectTab = onSelectTab,
                backdrop = backdrop,
                modifier = Modifier.widthIn(max = 220.dp).fillMaxWidth().height(64.dp),
            )
        }
        GlassNavigationAction(
            icon = Icons.Rounded.Add,
            label = uiText(R.string.loc_liquid_bottom_navigation_bdc2794b, "新建订单"),
            primary = true,
            backdrop = backdrop,
            onClick = onCreate,
        )
    }
}

@Composable
private fun LiquidNavigationTabs(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    backdrop: LayerBackdrop,
    modifier: Modifier,
) {
    val latestSelected by rememberUpdatedState(selectedTab)
    val selectTab by rememberUpdatedState(onSelectTab)
    val arcade = LocalToastPalette.current.arcade
    val shape: Shape = remember(arcade) { if (arcade) CutCornerShape(12.dp) else Capsule() }
    val position = remember { Animatable(selectedTab.toFloat()) }
    val press = remember { Animatable(0f) }
    var target by remember { mutableFloatStateOf(selectedTab.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableFloatStateOf(selectedTab.toFloat()) }
    var pressed by remember { mutableStateOf(false) }
    var settleFrom by remember { mutableStateOf<Float?>(null) }
    var settleRevision by remember { mutableIntStateOf(0) }
    var gestureEpoch by remember { mutableIntStateOf(0) }
    val previewIndex by remember {
        derivedStateOf { if (dragging) dragPosition.roundToInt().coerceIn(0, 1) else latestSelected }
    }

    // Notifications and restored page state must move the lens without selecting a page again.
    LaunchedEffect(selectedTab) {
        if (dragging) {
            settleFrom = dragPosition
            dragging = false
            pressed = false
            gestureEpoch++
        }
        target = selectedTab.toFloat()
    }
    LaunchedEffect(target, dragging, settleRevision) {
        if (!dragging) {
            settleFrom?.let { position.snapTo(it) }
            settleFrom = null
            position.animateTo(target, spring(dampingRatio = .78f, stiffness = 650f))
        }
    }
    LaunchedEffect(pressed) {
        press.animateTo(if (pressed) 1f else 0f, spring(dampingRatio = .8f, stiffness = 950f))
    }
    val fraction = { if (dragging) dragPosition else position.value }

    fun select(index: Int) {
        target = index.toFloat()
        if (index != latestSelected) selectTab(index)
    }
    fun finishDrag(commit: Boolean) {
        settleFrom = dragPosition
        val index = if (commit) dragPosition.roundToInt().coerceIn(0, 1) else latestSelected
        target = index.toFloat()
        dragging = false
        pressed = false
        settleRevision++
        if (commit && index != latestSelected) selectTab(index)
    }

    BoxWithConstraints(modifier, contentAlignment = Alignment.TopStart) {
        val density = LocalDensity.current
        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val inset = with(density) { 4.dp.toPx() }
        val slotWidth = ((constraints.maxWidth - inset * 2f) / 2f).coerceAtLeast(1f)
        val thumbWidth = with(density) { slotWidth.toDp() }

        Box(
            Modifier.fillMaxSize().navigationGlass(backdrop, shape, GlassPart.Container, { press.value }, layerBlock = {
                scaleX = 1f + press.value * .015f
                scaleY = 1f + press.value * .035f
            }),
        )
        Box(
            Modifier.offset {
                val f = fraction().coerceIn(0f, 1f)
                // offset is layout-direction aware; the Row and lens mirror together.
                IntOffset((inset + f * slotWidth).roundToInt(), inset.roundToInt())
            }.width(thumbWidth).height(56.dp).navigationGlass(backdrop, shape, GlassPart.Selection, { press.value }, layerBlock = {
                val f = fraction().coerceIn(0f, 1f)
                val stretch = if (dragging) 1f - abs(f * 2f - 1f) else 0f
                scaleX = 1f + press.value * .045f + stretch * .07f
                // The 56dp lens grows to about 70dp, just past the pressed dock edge.
                scaleY = 1f + press.value * .26f - stretch * .02f
            })
                .clearAndSetSemantics {},
        )
        Row(
            Modifier.fillMaxSize().padding(4.dp).selectableGroup()
                .pointerInput(slotWidth, isLtr, gestureEpoch) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val origin = down.position
                        val originFraction = fraction().coerceIn(0f, 1f)
                        val originTab = latestSelected
                        var horizontal = false
                        var finished = false
                        pressed = true
                        dragPosition = originFraction
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (event.changes.count { it.pressed } > 1) {
                                    event.changes.forEach { it.consume() }
                                    break
                                }
                                if (change.isConsumed) break
                                if (latestSelected != originTab) {
                                    change.consume()
                                    break
                                }
                                if (!change.pressed) {
                                    if (horizontal) {
                                        change.consume()
                                        finishDrag(commit = true)
                                    }
                                    finished = true
                                    break
                                }
                                val delta = change.position - origin
                                if (!horizontal && abs(delta.y) > viewConfiguration.touchSlop && abs(delta.y) > abs(delta.x)) {
                                    // Cancel the tab's pending click as well as this drag.
                                    change.consume()
                                    break
                                }
                                if (!horizontal && abs(delta.x) > viewConfiguration.touchSlop) {
                                    horizontal = true
                                    dragging = true
                                }
                                if (horizontal) {
                                    val distance = delta.x - sign(delta.x) * viewConfiguration.touchSlop
                                    dragPosition = (originFraction + distance / slotWidth * if (isLtr) 1f else -1f).coerceIn(0f, 1f)
                                    change.consume()
                                }
                            }
                        } finally {
                            if (horizontal && !finished) finishDrag(commit = false)
                            pressed = false
                        }
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(uiText(R.string.loc_app_start_page_9dc1a19f, "看板"), uiText(R.string.loc_app_start_page_2ecbc116, "日历")).forEachIndexed { index, label ->
                val interaction = remember { MutableInteractionSource() }
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(shape)
                        .selectable(selected = selectedTab == index, interactionSource = interaction,
                            indication = null, role = Role.Tab, onClick = { select(index) }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    val tint = if (previewIndex == index) Brand else Muted
                    Icon(if (index == 0) Icons.AutoMirrored.Rounded.List else Icons.Rounded.CalendarMonth,
                        contentDescription = null, modifier = Modifier.size(23.dp), tint = tint)
                    Text(label, color = if (previewIndex == index) Brand else Muted, fontSize = 11.sp, lineHeight = 13.sp,
                        fontWeight = if (previewIndex == index) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun GlassNavigationAction(
    icon: ImageVector,
    label: String,
    primary: Boolean,
    backdrop: LayerBackdrop,
    onClick: () -> Unit,
) {
    val arcade = LocalToastPalette.current.arcade
    val shape: Shape = remember(arcade) { if (arcade) CutCornerShape(12.dp) else Capsule() }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val press = remember { Animatable(0f) }
    LaunchedEffect(pressed) {
        press.animateTo(if (pressed) 1f else 0f, spring(dampingRatio = .72f, stiffness = 850f))
    }
    Box(
        Modifier.size(52.dp).navigationGlass(backdrop, shape, if (primary) GlassPart.PrimaryAction else GlassPart.Action, { press.value }, layerBlock = {
            scaleX = 1f - press.value * .065f
            scaleY = scaleX
        })
            .clip(shape).clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (primary) OnBrand else Ink,
            modifier = Modifier.size(if (primary) 27.dp else 22.dp))
    }
}

private enum class GlassPart { Container, Selection, Action, PrimaryAction }

/** API 31 uses RenderEffect blur; API 33 adds the library's RuntimeShader lens. */
@Composable
private fun Modifier.navigationGlass(
    backdrop: LayerBackdrop,
    shape: Shape,
    part: GlassPart,
    press: () -> Float,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
): Modifier {
    val palette = LocalToastPalette.current
    val accent = palette.brand
    val glassSurface = palette.panel
    if (palette.arcade) {
        val fill = when (part) {
            GlassPart.PrimaryAction -> accent
            GlassPart.Selection -> palette.brandSoft
            else -> glassSurface
        }
        val edge = if (part == GlassPart.Selection || part == GlassPart.PrimaryAction) accent else palette.outline
        return (if (layerBlock == null) this else graphicsLayer(layerBlock))
            .shadow(4.dp, shape, clip = false)
            .background(fill, shape).border(1.dp, edge, shape)
    }
    if (Build.VERSION.SDK_INT < 31) {
        val color = when (part) {
            GlassPart.PrimaryAction -> accent
            GlassPart.Selection -> BrandSoft.copy(alpha = .96f)
            else -> glassSurface.copy(alpha = .94f)
        }
        return (if (layerBlock == null) this else graphicsLayer(layerBlock))
            .shadow(if (part == GlassPart.Selection) 2.dp else 6.dp, shape, clip = false)
            .background(color, shape).border(.7.dp, if (part == GlassPart.PrimaryAction) Color.White.copy(alpha = .35f) else Line, shape)
    }
    return drawBackdrop(
        backdrop = backdrop,
        layerBlock = layerBlock,
        shape = { shape },
        effects = {
            vibrancy()
            blur((if (part == GlassPart.Selection) 4.dp else 8.dp).toPx())
            if (Build.VERSION.SDK_INT >= 33) {
                val p = press().coerceIn(0f, 1f)
                val height = if (part == GlassPart.Container) 14.dp.toPx() else (9f + p * 4f).dp.toPx()
                val amount = if (part == GlassPart.Container) 18.dp.toPx() else (12f + p * 6f).dp.toPx()
                lens(height, amount, chromaticAberration = part == GlassPart.Selection)
            }
        },
        highlight = { (if (Build.VERSION.SDK_INT >= 33) Highlight.Default else Highlight.Plain)
            .copy(width = .7.dp, alpha = if (part == GlassPart.Selection) .85f else .65f) },
        shadow = { Shadow(radius = if (part == GlassPart.Selection) 8.dp else 14.dp,
            offset = DpOffset(0.dp, 3.dp), color = Color(0xFF39414A).copy(alpha = if (part == GlassPart.Selection) .10f else .13f)) },
        innerShadow = { InnerShadow(radius = 3.dp, offset = DpOffset(0.dp, 1.dp),
            color = Color.White.copy(alpha = if (palette.dark) .16f else .6f), alpha = .5f) },
        onDrawSurface = {
            drawRect(when (part) {
                GlassPart.PrimaryAction -> accent.copy(alpha = .94f)
                GlassPart.Selection -> accent.copy(alpha = .09f)
                GlassPart.Action -> glassSurface.copy(alpha = if (palette.dark) .87f else .62f)
                GlassPart.Container -> glassSurface.copy(alpha = if (palette.dark) .82f else .48f)
            })
        },
    )
}
