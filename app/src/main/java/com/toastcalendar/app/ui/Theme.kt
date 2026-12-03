package com.toastcalendar.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import com.toastcalendar.app.R

enum class ToastThemeMode(@StringRes val label: Int) {
    SYSTEM(R.string.theme_system), LIGHT(R.string.theme_light),
    DARK(R.string.theme_dark), TOAST(R.string.theme_toast), ARCADE(R.string.theme_arcade);

    companion object {
        const val PREFERENCES = "app_appearance"
        const val KEY = "theme"
        fun fromPreference(value: String?) = entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

internal data class ToastPalette(
    val dark: Boolean,
    val toasted: Boolean,
    val background: Color,
    val panel: Color,
    val soft: Color,
    val ink: Color,
    val muted: Color,
    val line: Color,
    val outline: Color,
    val brand: Color,
    val onBrand: Color,
    val brandSoft: Color,
    val error: Color,
    val success: Color,
    val successSoft: Color,
    val rank: Color,
    val rankSoft: Color,
    val rankPanel: Color,
    val rankOutline: Color,
    val subRank: Color,
    val subRankSoft: Color,
    val gutter: Color,
    val gutterInk: Color,
    val gutterLine: Color,
    val selected: Color,
    val arcade: Boolean = false,
)

internal val PrivateAccent = Color(0xFF6043AA)
internal val PrivateHeader = Color(0xFF30215A)
internal val LocalPrivateSpace = staticCompositionLocalOf { false }
internal val LocalThemeMode = staticCompositionLocalOf { ToastThemeMode.SYSTEM }
internal val LocalSetThemeMode = staticCompositionLocalOf<(ToastThemeMode) -> Unit> { {} }

private val lightPalette = ToastPalette(
    dark = false, toasted = false,
    background = Color.White, panel = Color.White, soft = Color(0xFFFAF8F5),
    ink = Color(0xFF212529), muted = Color(0xFF68717A), line = Color(0xFFE9ECEF),
    outline = Color(0xFFC5CDD6), brand = Color(0xFFC14912), onBrand = Color.White,
    brandSoft = Color(0xFFFFF1E4), error = Color(0xFFB72A32),
    success = Color(0xFF23753B), successSoft = Color(0xFFEBFBEE),
    rank = Color(0xFF88601D), rankSoft = Color(0xFFF4E3B9), rankPanel = Color(0xFFFFF9EC),
    rankOutline = Color(0xFFD4AA58), subRank = Color(0xFF314E7A), subRankSoft = Color(0xFFE5EDF9),
    gutter = Color(0xFFE7F5FF), gutterInk = Color(0xFF1864AB), gutterLine = Color(0xFF74C0FC),
    selected = Color(0xFFFFFBF8),
)

private val darkPalette = ToastPalette(
    dark = true, toasted = false,
    background = Color(0xFF171A1F), panel = Color(0xFF22272F), soft = Color(0xFF2C323B),
    ink = Color(0xFFF2F1EF), muted = Color(0xFFB4BDC9), line = Color(0xFF343D49),
    outline = Color(0xFF525F6D), brand = Color(0xFFFFB68F), onBrand = Color(0xFF432014),
    brandSoft = Color(0xFF493023), error = Color(0xFFFFB3B6),
    success = Color(0xFF9BE0AD), successSoft = Color(0xFF213B2B),
    rank = Color(0xFFF7CE7D), rankSoft = Color(0xFF503B23), rankPanel = Color(0xFF2D2822),
    rankOutline = Color(0xFF97703D), subRank = Color(0xFFB6CFFF), subRankSoft = Color(0xFF293B56),
    gutter = Color(0xFF243344), gutterInk = Color(0xFFB9D9FF), gutterLine = Color(0xFF547398),
    selected = Color(0xFF352820),
)

private val toastPalette = lightPalette.copy(
    toasted = true,
    background = Color(0xFFFFF3DE), panel = Color(0xFFFFFBF2), soft = Color(0xFFF5E4CC),
    ink = Color(0xFF392519), muted = Color(0xFF76543D), line = Color(0xFFE7CEAA), outline = Color(0xFFC7A47D),
    brand = Color(0xFFA04420), onBrand = Color(0xFFFFFCF7), brandSoft = Color(0xFFF8D6A8),
    rank = Color(0xFF714018), rankSoft = Color(0xFFF2CB83), rankPanel = Color(0xFFFFEAC2),
    rankOutline = Color(0xFFB98549), subRank = Color(0xFF3E5F4B), subRankSoft = Color(0xFFE0E9D4),
    gutter = Color(0xFFF1D7B1), gutterInk = Color(0xFF75401D), gutterLine = Color(0xFFB88457),
    selected = Color(0xFFFBE4BE),
)

private val arcadePalette = darkPalette.copy(
    arcade = true,
    background = Color(0xFF160F1B), panel = Color(0xFF26182C), soft = Color(0xFF35223B),
    ink = Color(0xFFFFF2DF), muted = Color(0xFFD4B8D2), line = Color(0xFF4A3351),
    outline = Color(0xFF7A537F), brand = Color(0xFFFFBC54), onBrand = Color(0xFF2D1512),
    brandSoft = Color(0xFF523019), error = Color(0xFFFF8D9A),
    success = Color(0xFF81EAC3), successSoft = Color(0xFF163B37),
    rank = Color(0xFFFFD988), rankSoft = Color(0xFF553019), rankPanel = Color(0xFF342018),
    rankOutline = Color(0xFFFFAD4C), subRank = Color(0xFF8AEBF9), subRankSoft = Color(0xFF203745),
    gutter = Color(0xFF322039), gutterInk = Color(0xFFF6BDEB), gutterLine = Color(0xFF98659D),
    selected = Color(0xFF3F242B),
)

private val arcadeShapes = Shapes(
    extraSmall = CutCornerShape(4.dp),
    small = CutCornerShape(6.dp),
    medium = CutCornerShape(8.dp),
    large = CutCornerShape(12.dp),
    extraLarge = CutCornerShape(16.dp),
)

internal fun toastPaletteFor(mode: ToastThemeMode, systemDark: Boolean, privateSpace: Boolean): ToastPalette {
    val base = when (mode) {
        ToastThemeMode.SYSTEM -> if (systemDark) darkPalette else lightPalette
        ToastThemeMode.LIGHT -> lightPalette
        ToastThemeMode.DARK -> darkPalette
        ToastThemeMode.TOAST -> toastPalette
        ToastThemeMode.ARCADE -> arcadePalette
    }
    if (!privateSpace) return base
    return if (base.dark) base.copy(
        background = Color(0xFF1D1728), panel = Color(0xFF292136), soft = Color(0xFF372D48),
        line = Color(0xFF463853), outline = Color(0xFF66557E),
        brand = Color(0xFFD6C3FF), onBrand = Color(0xFF34225B), brandSoft = Color(0xFF483666),
        gutter = Color(0xFF37284F), gutterInk = Color(0xFFE0CFFF), gutterLine = Color(0xFF776298),
        selected = Color(0xFF352746), rankPanel = Color(0xFF33263B),
    ) else base.copy(
        background = Color(0xFFFDFBFF), panel = Color(0xFFFDFCFF), soft = Color(0xFFF6F3FA),
        ink = lightPalette.ink, muted = lightPalette.muted, line = Color(0xFFE8E2F2), outline = Color(0xFFC6B6DF),
        brand = PrivateAccent, onBrand = Color.White, brandSoft = Color(0xFFF1EBFF),
        gutter = Color(0xFFF0E9FC), gutterInk = Color(0xFF51368D), gutterLine = Color(0xFFC8B8EB),
        selected = Color(0xFFF8F3FF), rankPanel = Color(0xFFFBF5FF),
    )
}

internal val LocalToastPalette = staticCompositionLocalOf { lightPalette }
val Brand: Color @Composable get() = LocalToastPalette.current.brand
val BrandSoft: Color @Composable get() = LocalToastPalette.current.brandSoft
val Ink: Color @Composable get() = LocalToastPalette.current.ink
val Muted: Color @Composable get() = LocalToastPalette.current.muted
val Line: Color @Composable get() = LocalToastPalette.current.line
val SurfaceGray: Color @Composable get() = LocalToastPalette.current.soft
internal val WorkspaceBackground: Color @Composable get() = LocalToastPalette.current.background
internal val Panel: Color @Composable get() = LocalToastPalette.current.panel
internal val OnBrand: Color @Composable get() = LocalToastPalette.current.onBrand

@Composable
fun ToastTheme(
    privateSpace: Boolean = false,
    mode: ToastThemeMode = ToastThemeMode.LIGHT,
    onModeChange: (ToastThemeMode) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val p = toastPaletteFor(mode, isSystemInDarkTheme(), privateSpace)
    val scheme = (if (p.dark) darkColorScheme() else lightColorScheme()).copy(
        primary = p.brand, onPrimary = p.onBrand, primaryContainer = p.brandSoft, onPrimaryContainer = p.brand,
        secondary = p.brand, onSecondary = p.onBrand, secondaryContainer = p.brandSoft, onSecondaryContainer = p.ink,
        tertiary = p.success, onTertiary = p.background, tertiaryContainer = p.successSoft, onTertiaryContainer = p.success,
        background = p.background, onBackground = p.ink, surface = p.panel, onSurface = p.ink,
        surfaceVariant = p.soft, onSurfaceVariant = p.muted, outline = p.outline, outlineVariant = p.line,
        surfaceContainerLowest = p.background, surfaceContainerLow = p.panel, surfaceContainer = p.soft,
        surfaceContainerHigh = p.soft, surfaceContainerHighest = p.soft, surfaceTint = p.brand,
        inverseSurface = p.ink, inverseOnSurface = p.background, inversePrimary = p.brandSoft,
        error = p.error, onError = p.background,
        errorContainer = p.error.copy(alpha = .16f).compositeOver(p.panel), onErrorContainer = p.error,
    )
    CompositionLocalProvider(
        LocalPrivateSpace provides privateSpace,
        LocalToastPalette provides p,
        LocalThemeMode provides mode,
        LocalSetThemeMode provides onModeChange,
    ) {
        MaterialTheme(colorScheme = scheme, shapes = if (p.arcade) arcadeShapes else MaterialTheme.shapes, content = content)
    }
}
