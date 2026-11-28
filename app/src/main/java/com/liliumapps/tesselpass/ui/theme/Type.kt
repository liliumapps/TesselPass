package com.liliumapps.tesselpass.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.liliumapps.tesselpass.R

/**
 * Manrope (bundled, OFL) for the interface: geometric but warm, with tight headings.
 * JetBrains Mono (bundled, OFL) for secrets, codes and keys, so `0`/`O` and `1`/`l` never
 * blur together. Both are variable fonts; each weight is a variation instance.
 */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun manrope(weight: FontWeight) = Font(
    R.font.manrope,
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun mono(weight: FontWeight) = Font(
    R.font.jetbrains_mono,
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

val Manrope = FontFamily(
    manrope(FontWeight.Normal),
    manrope(FontWeight.Medium),
    manrope(FontWeight.SemiBold),
    manrope(FontWeight.Bold),
    manrope(FontWeight.ExtraBold),
)

val MonoFamily = FontFamily(
    mono(FontWeight.Normal),
    mono(FontWeight.Medium),
    mono(FontWeight.SemiBold),
    mono(FontWeight.Bold),
)

private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = Manrope,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp,
)

val AppTypography = Typography(
    displayLarge = style(44, 50, FontWeight.ExtraBold, -1.0),
    displayMedium = style(36, 42, FontWeight.ExtraBold, -0.8),
    displaySmall = style(30, 36, FontWeight.ExtraBold, -0.6),
    headlineLarge = style(28, 34, FontWeight.ExtraBold, -0.5),
    headlineMedium = style(24, 30, FontWeight.Bold, -0.3),
    headlineSmall = style(20, 26, FontWeight.Bold, -0.2),
    titleLarge = style(18, 24, FontWeight.Bold, -0.1),
    titleMedium = style(16, 22, FontWeight.SemiBold),
    titleSmall = style(14, 20, FontWeight.SemiBold),
    bodyLarge = style(16, 24, FontWeight.Medium),
    bodyMedium = style(14, 20, FontWeight.Medium),
    bodySmall = style(12, 16, FontWeight.Medium),
    labelLarge = style(14, 20, FontWeight.Bold, 0.1),
    labelMedium = style(12, 16, FontWeight.Bold, 0.3),
    labelSmall = style(11, 16, FontWeight.Bold, 0.5),
)

/** Secrets, codes and keys. */
val SecretStyle = TextStyle(fontFamily = MonoFamily, fontWeight = FontWeight.Medium, fontSize = 16.sp, letterSpacing = 0.5.sp)
val CodeStyle = TextStyle(fontFamily = MonoFamily, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, letterSpacing = 3.sp)
