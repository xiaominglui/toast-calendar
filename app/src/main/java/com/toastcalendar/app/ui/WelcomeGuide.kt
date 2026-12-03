package com.toastcalendar.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.toastcalendar.app.BuildConfig
import com.toastcalendar.app.R
import kotlinx.coroutines.launch

private enum class GuideCard(@StringRes val title: Int, @StringRes val copy: Int, @StringRes val tip: Int) {
    CAPTURE(R.string.guide_capture, R.string.guide_capture_copy, R.string.guide_capture_tip),
    BOARD(R.string.guide_board, R.string.guide_board_copy, R.string.guide_board_tip),
    CALENDAR(R.string.guide_calendar, R.string.guide_calendar_copy, R.string.guide_calendar_tip),
    HEAT(R.string.guide_heat, R.string.guide_heat_copy, R.string.guide_heat_tip),
}

@Composable
internal fun WelcomeGuide(onClose: () -> Unit) {
    val pager = rememberPagerState { GuideCard.entries.size }
    val scope = rememberCoroutineScope()
    val last = GuideCard.entries.lastIndex
    fun previous() {
        if (pager.currentPage == 0) onClose()
        else scope.launch { pager.animateScrollToPage((pager.currentPage - 1).coerceAtLeast(0)) }
    }
    BackHandler { previous() }

    Column(Modifier.fillMaxSize().background(WorkspaceBackground)) {
        ToastTopBar(title = { Text(stringResource(R.string.welcome_guide), Modifier.semantics { heading() }) }) {
            TextButton(onClick = onClose, modifier = Modifier.padding(end = 8.dp)) {
                Text(stringResource(R.string.guide_skip))
            }
        }
        HorizontalDivider(color = Line)
        HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalAlignment = Alignment.Top) { page ->
            GuidePage(GuideCard.entries[page])
        }
        HorizontalDivider(color = Line)
        Column(Modifier.fillMaxWidth().background(Panel).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GuideCard.entries.indices.forEach { position ->
                    val active = position == pager.currentPage
                    Box(Modifier.size(if (active) 16.dp else 6.dp, 6.dp)
                        .background(if (active) Brand else LocalToastPalette.current.outline, CircleShape))
                }
                Spacer(Modifier.weight(1f))
                Text(stringResource(R.string.guide_progress, pager.currentPage + 1, pager.pageCount),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = Muted, style = MaterialTheme.typography.labelMedium)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (pager.currentPage > 0) {
                    TextButton(onClick = ::previous) { Text(stringResource(R.string.guide_previous)) }
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = {
                        if (pager.currentPage == last) onClose()
                        else scope.launch { pager.animateScrollToPage((pager.currentPage + 1).coerceAtMost(last)) }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(if (pager.currentPage == last) R.string.guide_finish else R.string.guide_next))
                }
            }
        }
    }
}

@Composable
private fun GuidePage(card: GuideCard) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GuidePreview(card)
        Text(stringResource(card.title), Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineMedium, color = Ink, fontWeight = FontWeight.SemiBold)
        Text(stringResource(card.copy), style = MaterialTheme.typography.bodyLarge, color = Ink)
        Surface(color = BrandSoft, shape = MaterialTheme.shapes.medium) {
            Text(stringResource(card.tip), modifier = Modifier.fillMaxWidth().padding(14.dp),
                style = MaterialTheme.typography.bodyMedium, color = Ink)
        }
    }
}

@Composable
private fun GuidePreview(card: GuideCard) {
    val palette = LocalToastPalette.current
    val frame = MaterialTheme.shapes.extraLarge
    Box(Modifier.fillMaxWidth().height(176.dp).background(SurfaceGray, frame).border(1.dp, Line, frame),
        contentAlignment = Alignment.Center) {
        if (card == GuideCard.CAPTURE) {
            ToastMark(Modifier.size(132.dp))
        } else {
            Canvas(Modifier.fillMaxWidth(.76f).widthIn(max = 265.dp).height(110.dp)) {
                val w = size.width
                val h = size.height
                val curve = CornerRadius(if (palette.arcade) 3.dp.toPx() else 8.dp.toPx())
                fun bar(x: Float, y: Float, width: Float, height: Float, color: androidx.compose.ui.graphics.Color) {
                    drawRoundRect(color, Offset(x * w, y * h), Size(width * w, height * h), curve)
                }
                bar(0f, 0f, 1f, 1f, palette.panel)
                when (card) {
                    GuideCard.BOARD -> {
                        bar(.07f, .12f, .28f, .12f, palette.brand)
                        listOf(.35f, .61f).forEachIndexed { index, top ->
                            bar(.07f, top, .86f, .20f, if (index == 0) palette.brandSoft else palette.soft)
                            val center = Offset(w * .14f, (top + .10f) * h)
                            drawCircle(if (index == 0) palette.brand else palette.outline, 6.dp.toPx(), center)
                            bar(.23f, top + .075f, if (index == 0) .46f else .32f, .05f, palette.muted)
                        }
                    }
                    GuideCard.CALENDAR -> {
                        bar(.03f, .04f, .94f, .19f, palette.gutter)
                        for (column in 1..4) {
                            val x = column * w / 5
                            drawLine(palette.outline, Offset(x, .25f * h), Offset(x, .91f * h))
                        }
                        listOf(.43f, .66f, .89f).forEach { y ->
                            drawLine(palette.outline, Offset(.05f * w, y * h), Offset(.95f * w, y * h))
                        }
                        bar(.22f, .31f, .36f, .17f, palette.brand)
                        bar(.62f, .61f, .35f, .17f, palette.subRank)
                    }
                    GuideCard.HEAT -> {
                        bar(.08f, .16f, .84f, .12f, palette.brandSoft)
                        listOf(palette.subRank, palette.rankOutline, palette.brand, palette.error).forEachIndexed { index, color ->
                            val amount = .22f + .105f * index
                            bar(.12f + .205f * index, .84f - amount, .13f, amount, color)
                        }
                        drawLine(palette.muted, Offset(.10f * w, .86f * h), Offset(.9f * w, .86f * h), cap = StrokeCap.Round)
                    }
                    GuideCard.CAPTURE -> Unit
                }
            }
        }
    }
}

@Composable
internal fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val version = remember(context) {
        runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: BuildConfig.VERSION_NAME
    }
    Column(Modifier.fillMaxSize().background(WorkspaceBackground)) {
        ToastTopBar(title = { Text(stringResource(R.string.about_app), Modifier.semantics { heading() }) }, onBack = onBack)
        HorizontalDivider(color = Line)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ToastMark(Modifier.size(88.dp))
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold, color = Ink)
            Surface(color = SurfaceGray, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.installed_version), Modifier.weight(1f),
                        color = Muted, style = MaterialTheme.typography.bodyLarge)
                    SelectionContainer {
                        Text(version, color = Ink, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
