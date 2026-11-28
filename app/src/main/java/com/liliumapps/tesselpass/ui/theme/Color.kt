package com.liliumapps.tesselpass.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Tessel Pass color system: warm "paper" neutrals in light, deep slate in dark, and one quiet
 * accent used for primary actions and live state only. Accents are selectable at runtime
 * ([AccentPalette]); everything else stays neutral so secrets, not chrome, carry the eye.
 */

// ---- Neutrals (light) ---------------------------------------------------------------

val PaperBackground = Color(0xFFFAF8F4)
val PaperCard = Color(0xFFFFFFFF)
val PaperLow = Color(0xFFFCFBF8)
val PaperContainer = Color(0xFFF0EEE8)
val PaperHigh = Color(0xFFE8E5DE)
val PaperHighest = Color(0xFFDFDCD4)
val PaperOutline = Color(0xFFD8D5CC)
val PaperHairline = Color(0xFFE6E3DC)
val PaperTextHigh = Color(0xFF18191B)
val PaperTextMed = Color(0xFF5B5D61)
val PaperTextLow = Color(0xFF8C8E92)

// ---- Neutrals (dark) ----------------------------------------------------------------

val SlateBackground = Color(0xFF0F1112)
val SlateCard = Color(0xFF181B1C)
val SlateLow = Color(0xFF141718)
val SlateContainer = Color(0xFF1F2324)
val SlateHigh = Color(0xFF272B2D)
val SlateHighest = Color(0xFF303537)
val SlateOutline = Color(0xFF353B3D)
val SlateHairline = Color(0xFF24282A)
val SlateTextHigh = Color(0xFFEDEFEF)
val SlateTextMed = Color(0xFFA2A7A9)
val SlateTextLow = Color(0xFF6D7375)

val AmoledBackground = Color(0xFF000000)
val AmoledCard = Color(0xFF0D0F10)
val AmoledContainer = Color(0xFF16191A)

// ---- Semantic -----------------------------------------------------------------------

val DangerLight = Color(0xFFC33B3B)
val DangerDark = Color(0xFFFF7A72)
val WarnLight = Color(0xFF9A6100)
val WarnDark = Color(0xFFF2B65A)
val OkLight = Color(0xFF1C8A5A)
val OkDark = Color(0xFF57D69B)

// Password-strength ramp (very weak → strong).
val StrengthCritical = Color(0xFFD9483B)
val StrengthWeak = Color(0xFFE2843A)
val StrengthFair = Color(0xFFD5A82A)
val StrengthGood = Color(0xFF3FA57A)
val StrengthStrong = Color(0xFF1B8C69)

/** Soft tile colors for item monograms, picked per title so a vault scans at a glance. */
val MonogramLight = listOf(
    Color(0xFFE4E7FB) to Color(0xFF4A52BF),
    Color(0xFFDDF1E8) to Color(0xFF1B7A57),
    Color(0xFFFCE7D6) to Color(0xFFA9581B),
    Color(0xFFF2E3F7) to Color(0xFF8A3DAD),
    Color(0xFFDCEEF7) to Color(0xFF1F6E96),
    Color(0xFFF8E1E4) to Color(0xFFA83A4E),
    Color(0xFFEFEBD9) to Color(0xFF7A6720),
    Color(0xFFE5E7EA) to Color(0xFF4B5360),
)
val MonogramDark = listOf(
    Color(0xFF262A4A) to Color(0xFFAEB4FF),
    Color(0xFF173329) to Color(0xFF7FDDB5),
    Color(0xFF3A2818) to Color(0xFFF2B07E),
    Color(0xFF33223C) to Color(0xFFD9A6F0),
    Color(0xFF16303D) to Color(0xFF8CCBEA),
    Color(0xFF3A1F25) to Color(0xFFF2A1AE),
    Color(0xFF332E19) to Color(0xFFE0CB7A),
    Color(0xFF282C31) to Color(0xFFBCC3CC),
)

/** Calm folder dot & accent colors on dark notebook pills, indexed by [com.liliumapps.tesselpass.domain.Folder.colorIndex]. */
val FolderDotColors = listOf(
    Color(0xFF5AD3AE), // 0: Teal
    Color(0xFF6AD39B), // 1: Green
    Color(0xFF8CBCFF), // 2: Blue
    Color(0xFFF6BB5E), // 3: Amber
    Color(0xFFBBA3FF), // 4: Purple
    Color(0xFFFF9EB5), // 5: Rose
    Color(0xFF5DD5EB), // 6: Cyan
    Color(0xFFFFB596), // 7: Copper
)

fun folderDotColor(colorIndex: Int): Color =
    FolderDotColors[Math.floorMod(colorIndex, FolderDotColors.size)]

/**
 * An accent: the primary hue and its container in light and dark, plus a two-stop gradient
 * used sparingly (the logo and the unlock seal). The first two are free; [isPro] ones come with
 * Tessel Pass Pro (extra themes).
 */
enum class AccentPalette(
    val label: String,
    val primaryLight: Color,
    val onPrimaryLight: Color,
    val primaryContainerLight: Color,
    val onPrimaryContainerLight: Color,
    val primaryDark: Color,
    val onPrimaryDark: Color,
    val primaryContainerDark: Color,
    val onPrimaryContainerDark: Color,
    val gradientStart: Color,
    val gradientEnd: Color,
    val isPro: Boolean = false,
) {
    Teal(
        label = "Teal",
        primaryLight = Color(0xFF0B7A61),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFD3EFE6),
        onPrimaryContainerLight = Color(0xFF00241B),
        primaryDark = Color(0xFF5AD3AE),
        onPrimaryDark = Color(0xFF00382A),
        primaryContainerDark = Color(0xFF123F34),
        onPrimaryContainerDark = Color(0xFFC5F2E2),
        gradientStart = Color(0xFF2BCB98),
        gradientEnd = Color(0xFF0B7A61),
    ),
    Lilium(
        label = "Lilium violet",
        primaryLight = Color(0xFF6A45E8),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFE9E1FF),
        onPrimaryContainerLight = Color(0xFF22005E),
        primaryDark = Color(0xFFBBA3FF),
        onPrimaryDark = Color(0xFF2C0E78),
        primaryContainerDark = Color(0xFF34236F),
        onPrimaryContainerDark = Color(0xFFE9E1FF),
        gradientStart = Color(0xFFC39BFF),
        gradientEnd = Color(0xFF7C4DFF),
    ),
    Ocean(
        label = "Ocean",
        primaryLight = Color(0xFF1E62C9),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFD9E5FF),
        onPrimaryContainerLight = Color(0xFF001A43),
        primaryDark = Color(0xFF9DC1FF),
        onPrimaryDark = Color(0xFF002F66),
        primaryContainerDark = Color(0xFF173B70),
        onPrimaryContainerDark = Color(0xFFD9E5FF),
        gradientStart = Color(0xFF5EA2FF),
        gradientEnd = Color(0xFF1E62C9),
        isPro = true,
    ),
    Amber(
        label = "Amber",
        primaryLight = Color(0xFF935500),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFFFE1B8),
        onPrimaryContainerLight = Color(0xFF2E1700),
        primaryDark = Color(0xFFF6BB5E),
        onPrimaryDark = Color(0xFF4A2800),
        primaryContainerDark = Color(0xFF5A3600),
        onPrimaryContainerDark = Color(0xFFFFE1B8),
        gradientStart = Color(0xFFF6BB5E),
        gradientEnd = Color(0xFFC26F00),
        isPro = true,
    ),
    Rose(
        label = "Rose",
        primaryLight = Color(0xFFB3305A),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFFFD9E2),
        onPrimaryContainerLight = Color(0xFF3E0018),
        primaryDark = Color(0xFFFFB0C3),
        onPrimaryDark = Color(0xFF65002B),
        primaryContainerDark = Color(0xFF6A1C38),
        onPrimaryContainerDark = Color(0xFFFFD9E2),
        gradientStart = Color(0xFFFF8FAE),
        gradientEnd = Color(0xFFB3305A),
        isPro = true,
    ),
    Graphite(
        label = "Graphite",
        primaryLight = Color(0xFF353A40),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFE1E4E8),
        onPrimaryContainerLight = Color(0xFF15181B),
        primaryDark = Color(0xFFD3D8DE),
        onPrimaryDark = Color(0xFF1C1F23),
        primaryContainerDark = Color(0xFF353A40),
        onPrimaryContainerDark = Color(0xFFE1E4E8),
        gradientStart = Color(0xFF8C939C),
        gradientEnd = Color(0xFF353A40),
        isPro = true,
    ),
    Forest(
        label = "Forest",
        primaryLight = Color(0xFF2F6B34),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFD5EDD3),
        onPrimaryContainerLight = Color(0xFF062107),
        primaryDark = Color(0xFF8FD48F),
        onPrimaryDark = Color(0xFF003910),
        primaryContainerDark = Color(0xFF1D4421),
        onPrimaryContainerDark = Color(0xFFC9EEC6),
        gradientStart = Color(0xFF7FD67F),
        gradientEnd = Color(0xFF2F6B34),
        isPro = true,
    ),
    Lagoon(
        label = "Lagoon",
        primaryLight = Color(0xFF00687A),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFC9EEF5),
        onPrimaryContainerLight = Color(0xFF001F26),
        primaryDark = Color(0xFF5DD5EB),
        onPrimaryDark = Color(0xFF00363F),
        primaryContainerDark = Color(0xFF0F4652),
        onPrimaryContainerDark = Color(0xFFC9EEF5),
        gradientStart = Color(0xFF46D2E8),
        gradientEnd = Color(0xFF00687A),
        isPro = true,
    ),
    Indigo(
        label = "Indigo",
        primaryLight = Color(0xFF3F4FB8),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFDFE0FF),
        onPrimaryContainerLight = Color(0xFF000F5C),
        primaryDark = Color(0xFFBBC3FF),
        onPrimaryDark = Color(0xFF0E1F80),
        primaryContainerDark = Color(0xFF2A3780),
        onPrimaryContainerDark = Color(0xFFDFE0FF),
        gradientStart = Color(0xFF8C9BFF),
        gradientEnd = Color(0xFF3F4FB8),
        isPro = true,
    ),
    Orchid(
        label = "Orchid",
        primaryLight = Color(0xFF8E3B8C),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFFFD6F8),
        onPrimaryContainerLight = Color(0xFF37003A),
        primaryDark = Color(0xFFF4AEEC),
        onPrimaryDark = Color(0xFF561E55),
        primaryContainerDark = Color(0xFF6A2A68),
        onPrimaryContainerDark = Color(0xFFFFD6F8),
        gradientStart = Color(0xFFE58BE0),
        gradientEnd = Color(0xFF8E3B8C),
        isPro = true,
    ),
    Copper(
        label = "Copper",
        primaryLight = Color(0xFFA2441B),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFFFDBCC),
        onPrimaryContainerLight = Color(0xFF380D00),
        primaryDark = Color(0xFFFFB596),
        onPrimaryDark = Color(0xFF571E00),
        primaryContainerDark = Color(0xFF6B2C10),
        onPrimaryContainerDark = Color(0xFFFFDBCC),
        gradientStart = Color(0xFFFF9A6B),
        gradientEnd = Color(0xFFA2441B),
        isPro = true,
    ),
    Mocha(
        label = "Mocha",
        primaryLight = Color(0xFF6D5446),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFF2DFD3),
        onPrimaryContainerLight = Color(0xFF271910),
        primaryDark = Color(0xFFDDC0AE),
        onPrimaryDark = Color(0xFF3E2C21),
        primaryContainerDark = Color(0xFF56423A),
        onPrimaryContainerDark = Color(0xFFF2DFD3),
        gradientStart = Color(0xFFC9A48C),
        gradientEnd = Color(0xFF6D5446),
        isPro = true,
    );

    /** The accent to show: a Pro accent falls back to the default while Pro is off (the choice is kept). */
    fun shownWith(pro: Boolean): AccentPalette = if (isPro && !pro) Default else this

    /** Standard `#RRGGBB` hex stored in KDBX `<Meta><Color>`. */
    val kdbxHex: String
        get() {
            val r = (primaryLight.red * 255f + 0.5f).toInt().coerceIn(0, 255)
            val g = (primaryLight.green * 255f + 0.5f).toInt().coerceIn(0, 255)
            val b = (primaryLight.blue * 255f + 0.5f).toInt().coerceIn(0, 255)
            return "#%02X%02X%02X".format(r, g, b)
        }

    companion object {
        val Default = Lilium

        fun fromName(name: String?): AccentPalette = entries.firstOrNull { it.name == name } ?: Default

        /**
         * Match a KDBX `<Meta><Color>` hex string (`#RRGGBB` or `RRGGBB`) to an [AccentPalette]:
         * exact match first, otherwise the closest palette in RGB space so colors set in KeePassXC
         * still map cleanly to an accessible theme. Returns null when blank or invalid.
         */
        fun fromKdbxColor(hex: String?): AccentPalette? {
            val clean = hex?.trim()?.removePrefix("#")?.takeIf { it.length == 6 } ?: return null
            val rgb = clean.toIntOrNull(16) ?: return null
            val normalized = "#${clean.uppercase()}"
            entries.firstOrNull { it.kdbxHex.equals(normalized, ignoreCase = true) }?.let { return it }
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            return entries.minByOrNull { p ->
                val pr = (p.primaryLight.red * 255f + 0.5f).toInt()
                val pg = (p.primaryLight.green * 255f + 0.5f).toInt()
                val pb = (p.primaryLight.blue * 255f + 0.5f).toInt()
                (r - pr) * (r - pr) + (g - pg) * (g - pg) + (b - pb) * (b - pb)
            }
        }
    }
}
