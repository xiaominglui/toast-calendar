package com.toastcalendar.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser

/** The slice silhouette comes from the launcher icon. */
@Composable
internal fun ToastMark(modifier: Modifier = Modifier, toasted: Boolean = false) {
    if (LocalToastPalette.current.arcade) {
        PixelToaster(modifier, toasted)
        return
    }
    val crust = Brand
    val crumb = if (!toasted) BrandSoft else if (LocalPrivateSpace.current) Color(0xFFF1DBAA) else Color(0xFFFFCF83)
    val outside = remember {
        PathParser().parsePathString("M27,44C15,35 23,20 40,20L68,20C85,20 93,35 81,44L81,80Q81,87 74,87L34,87Q27,87 27,80Z").toPath()
    }
    val inside = remember {
        PathParser().parsePathString("M35,43C24,34 33,28 43,28L65,28C75,28 84,34 73,43L73,76Q73,79 70,79L38,79Q35,79 35,76Z").toPath()
    }
    Canvas(modifier) {
        scale(size.minDimension / 108f, pivot = Offset.Zero) {
            drawPath(outside, crust)
            drawPath(inside, crumb)
            if (toasted) {
                drawLine(crust, Offset(44f, 56f), Offset(51f, 63f), strokeWidth = 5f, cap = StrokeCap.Round)
                drawLine(crust, Offset(51f, 63f), Offset(65f, 48f), strokeWidth = 5f, cap = StrokeCap.Round)
            } else {
                drawLine(crust, Offset(43f, 53f), Offset(65f, 53f), strokeWidth = 4f, cap = StrokeCap.Round)
                drawLine(crust, Offset(43f, 64f), Offset(57f, 64f), strokeWidth = 4f, cap = StrokeCap.Round)
            }
        }
    }
}

// Explicit pixel cells retain crisp edges at different Android display densities.
private val toasterPixels = listOf(
    "................",
    ".....oooooo.....",
    "....ooYYYYoo....",
    "...ooYYYYYYoo...",
    "...oYYYyYYYYo...",
    "....oYYYYYYo....",
    "....oYYyYYYo....",
    "....oooooooo....",
    "..RRRRRRRRRRRR..",
    ".RRssssssssssRR.",
    ".RssssssssssssR.",
    ".RsssLsLsLssssR.",
    ".RssssssssssssR.",
    ".RRRRRRRRRRRRRR.",
    "..RR........RR..",
    "................",
)

@Composable
private fun PixelToaster(modifier: Modifier, toasted: Boolean) {
    val p = LocalToastPalette.current
    val crust = if (LocalPrivateSpace.current) p.brand else Color(0xFFB85B32)
    val shell = if (LocalPrivateSpace.current) p.gutterInk else p.error
    val crumb = if (toasted) p.brand else p.rank
    val toastGrain = Color(0xFFE58C48)
    Canvas(modifier) {
        val unit = kotlin.math.floor(size.minDimension / 16f).coerceAtLeast(1f)
        val origin = Offset(
            kotlin.math.floor((size.width - unit * 16) / 2),
            kotlin.math.floor((size.height - unit * 16) / 2),
        )
        fun cell(x: Int, y: Int, color: Color) {
            drawRect(color, origin + Offset(x * unit, y * unit), Size(unit, unit))
        }
        toasterPixels.forEachIndexed { row, line ->
            line.forEachIndexed { column, pixel ->
                val color = when (pixel) {
                    'o' -> crust
                    'Y' -> crumb
                    'y' -> toastGrain
                    'R' -> shell
                    's' -> p.soft
                    'L' -> p.brand
                    else -> null
                }
                if (color != null) cell(column, row, color)
            }
        }
        if (toasted) {
            cell(2, 3, p.subRank)
            cell(13, 2, p.subRank)
            cell(12, 1, p.subRank)
            cell(14, 1, p.subRank)
            cell(13, 0, p.subRank)
        }
    }
}
