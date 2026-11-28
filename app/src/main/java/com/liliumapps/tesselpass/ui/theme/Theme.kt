package com.liliumapps.tesselpass.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** App-specific colors that Material's ColorScheme doesn't model. */
@Immutable
data class ExtendedColors(
    val isDark: Boolean,
    val appBackground: Color,
    /** Grouped-list cards. */
    val card: Color,
    val gradientStart: Color,
    val gradientEnd: Color,
    val ok: Color,
    val warn: Color,
    val danger: Color,
    val warnSoft: Color,
    val dangerSoft: Color,
    val accentSoft: Color,
    val textHigh: Color,
    val textMed: Color,
    val textLow: Color,
    val hairline: Color,
    val strength: List<Color>,
    val monograms: List<Pair<Color, Color>>,
)

private val strengthRamp = listOf(StrengthCritical, StrengthWeak, StrengthFair, StrengthGood, StrengthStrong)

val LocalExtendedColors = staticCompositionLocalOf {
    ExtendedColors(
        isDark = false,
        appBackground = PaperBackground,
        card = PaperCard,
        gradientStart = AccentPalette.Lilium.gradientStart,
        gradientEnd = AccentPalette.Lilium.gradientEnd,
        ok = OkLight, warn = WarnLight, danger = DangerLight,
        warnSoft = Color(0xFFFBF0DD), dangerSoft = Color(0xFFFAE5E3),
        accentSoft = AccentPalette.Lilium.primaryContainerLight,
        textHigh = PaperTextHigh, textMed = PaperTextMed, textLow = PaperTextLow,
        hairline = PaperHairline,
        strength = strengthRamp,
        monograms = MonogramLight,
    )
}

private fun darkScheme(p: AccentPalette, amoled: Boolean) = darkColorScheme(
    primary = p.primaryDark,
    onPrimary = p.onPrimaryDark,
    primaryContainer = p.primaryContainerDark,
    onPrimaryContainer = p.onPrimaryContainerDark,
    secondary = p.primaryDark,
    onSecondary = p.onPrimaryDark,
    secondaryContainer = if (amoled) AmoledContainer else SlateHigh,
    onSecondaryContainer = SlateTextHigh,
    tertiary = p.gradientStart,
    onTertiary = Color.Black,
    background = if (amoled) AmoledBackground else SlateBackground,
    onBackground = SlateTextHigh,
    surface = if (amoled) AmoledBackground else SlateBackground,
    onSurface = SlateTextHigh,
    surfaceVariant = if (amoled) AmoledContainer else SlateContainer,
    onSurfaceVariant = SlateTextMed,
    surfaceContainerLowest = if (amoled) AmoledCard else SlateCard,
    surfaceContainerLow = if (amoled) AmoledCard else SlateLow,
    surfaceContainer = if (amoled) AmoledContainer else SlateContainer,
    surfaceContainerHigh = if (amoled) AmoledContainer else SlateHigh,
    surfaceContainerHighest = SlateHighest,
    outline = SlateOutline,
    outlineVariant = SlateHairline,
    error = DangerDark,
    onError = Color.Black,
    errorContainer = Color(0xFF4A1F1F),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = SlateTextHigh,
    inverseOnSurface = SlateBackground,
    inversePrimary = p.primaryLight,
    scrim = Color(0xCC000000),
)

private fun lightScheme(p: AccentPalette) = lightColorScheme(
    primary = p.primaryLight,
    onPrimary = p.onPrimaryLight,
    primaryContainer = p.primaryContainerLight,
    onPrimaryContainer = p.onPrimaryContainerLight,
    secondary = p.primaryLight,
    onSecondary = p.onPrimaryLight,
    secondaryContainer = PaperHigh,
    onSecondaryContainer = PaperTextHigh,
    tertiary = p.gradientStart,
    onTertiary = Color.White,
    background = PaperBackground,
    onBackground = PaperTextHigh,
    surface = PaperBackground,
    onSurface = PaperTextHigh,
    surfaceVariant = PaperContainer,
    onSurfaceVariant = PaperTextMed,
    surfaceContainerLowest = PaperCard,
    surfaceContainerLow = PaperLow,
    surfaceContainer = PaperContainer,
    surfaceContainerHigh = PaperHigh,
    surfaceContainerHighest = PaperHighest,
    outline = PaperOutline,
    outlineVariant = PaperHairline,
    error = DangerLight,
    onError = Color.White,
    errorContainer = Color(0xFFFAE5E3),
    onErrorContainer = Color(0xFF410007),
    inverseSurface = PaperTextHigh,
    inverseOnSurface = PaperBackground,
    inversePrimary = p.primaryDark,
    scrim = Color(0x99000000),
)

@Composable
fun TesselPassTheme(
    darkTheme: Boolean,
    accent: AccentPalette = AccentPalette.Lilium,
    amoled: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) darkScheme(accent, amoled) else lightScheme(accent)

    val extended = if (darkTheme) {
        ExtendedColors(
            isDark = true,
            appBackground = if (amoled) AmoledBackground else SlateBackground,
            card = if (amoled) AmoledCard else SlateCard,
            gradientStart = accent.gradientStart,
            gradientEnd = accent.gradientEnd,
            ok = OkDark, warn = WarnDark, danger = DangerDark,
            warnSoft = Color(0xFF362A17), dangerSoft = Color(0xFF3A1E1E),
            accentSoft = accent.primaryContainerDark,
            textHigh = SlateTextHigh, textMed = SlateTextMed, textLow = SlateTextLow,
            hairline = SlateHairline,
            strength = strengthRamp,
            monograms = MonogramDark,
        )
    } else {
        ExtendedColors(
            isDark = false,
            appBackground = PaperBackground,
            card = PaperCard,
            gradientStart = accent.gradientStart,
            gradientEnd = accent.gradientEnd,
            ok = OkLight, warn = WarnLight, danger = DangerLight,
            warnSoft = Color(0xFFFBF0DD), dangerSoft = Color(0xFFFAE5E3),
            accentSoft = accent.primaryContainerLight,
            textHigh = PaperTextHigh, textMed = PaperTextMed, textLow = PaperTextLow,
            hairline = PaperHairline,
            strength = strengthRamp,
            monograms = MonogramLight,
        )
    }

    CompositionLocalProvider(LocalExtendedColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}

/** Convenience accessor: `MaterialTheme.ext.danger`. */
val MaterialTheme.ext: ExtendedColors
    @Composable
    get() = LocalExtendedColors.current
