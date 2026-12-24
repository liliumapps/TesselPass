package com.liliumapps.tesselpass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.domain.AppSettings
import com.liliumapps.tesselpass.ui.theme.AccentPalette
import com.liliumapps.tesselpass.ui.theme.AmoledBackground
import com.liliumapps.tesselpass.ui.theme.AmoledCard
import com.liliumapps.tesselpass.ui.theme.PaperBackground
import com.liliumapps.tesselpass.ui.theme.PaperCard
import com.liliumapps.tesselpass.ui.theme.SlateBackground
import com.liliumapps.tesselpass.ui.theme.SlateCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class AccentPaletteTest {

    private val extra = AccentPalette.entries.filter { it.isPro }

    @Test
    fun theFirstTwoStayFree_andTenMoreComeWithPro() {
        assertEquals(
            listOf(AccentPalette.Teal, AccentPalette.Lilium),
            AccentPalette.entries.filter { !it.isPro },
        )
        assertEquals(10, extra.size)
    }

    @Test
    fun aProAccent_fallsBackToTheDefaultWithoutPro() {
        extra.forEach { accent ->
            assertEquals(AccentPalette.Default, accent.shownWith(pro = false))
            assertEquals(accent, accent.shownWith(pro = true))
        }
        AccentPalette.entries.filter { !it.isPro }.forEach { assertEquals(it, it.shownWith(pro = false)) }
    }

    @Test
    fun theChoiceIsRemembered_whileTheDefaultShows() {
        val chosen = AccentPalette.Forest
        val settings = AppSettings(accent = chosen.shownWith(ProAccess.isPro(debugPro = false)), chosenAccent = chosen)
        assertEquals(AccentPalette.Default, settings.accent)
        assertEquals(AccentPalette.Forest, settings.chosenAccent)
        // Installing the Pro unlocker restores the remembered accent in all builds; the debug
        // developer switch only applies in DEV_CHANNEL builds.
        assertEquals(AccentPalette.Forest, chosen.shownWith(ProAccess.isPro(debugPro = false, unlockerInstalled = true)))
        val expectedWithDebugSwitch = if (BuildConfig.DEV_CHANNEL) AccentPalette.Forest else AccentPalette.Default
        assertEquals(expectedWithDebugSwitch, chosen.shownWith(ProAccess.isPro(debugPro = true, unlockerInstalled = false)))
    }

    @Test
    fun textOnEveryPrimary_meetsWcagAa() {
        AccentPalette.entries.forEach { accent ->
            assertContrast("${accent.name} light", accent.onPrimaryLight, accent.primaryLight)
            assertContrast("${accent.name} dark", accent.onPrimaryDark, accent.primaryDark)
            assertContrast("${accent.name} light container", accent.onPrimaryContainerLight, accent.primaryContainerLight)
            assertContrast("${accent.name} dark container", accent.onPrimaryContainerDark, accent.primaryContainerDark)
        }
    }

    @Test
    fun extraAccents_readAsTextOnLightDarkAndPureBlack() {
        extra.forEach { accent ->
            listOf(PaperBackground, PaperCard, accent.primaryContainerLight).forEach { assertContrast("${accent.name} light", accent.primaryLight, it) }
            listOf(SlateBackground, SlateCard, AmoledBackground, AmoledCard, accent.primaryContainerDark).forEach {
                assertContrast("${accent.name} dark", accent.primaryDark, it)
            }
        }
    }

    @Test
    fun kdbxColor_roundTripsExactAndMapsArbitraryHex() {
        AccentPalette.entries.forEach { accent ->
            assertEquals(accent, AccentPalette.fromKdbxColor(accent.kdbxHex))
            assertEquals(accent, AccentPalette.fromKdbxColor(accent.kdbxHex.lowercase()))
        }
        assertEquals(null, AccentPalette.fromKdbxColor(null))
        assertEquals(null, AccentPalette.fromKdbxColor(""))
        assertEquals(null, AccentPalette.fromKdbxColor("not-a-color"))
        // Arbitrary KeePassXC blue maps cleanly to a palette.
        assertTrue(AccentPalette.fromKdbxColor("#2060D0") != null)
    }

    private fun assertContrast(what: String, a: Color, b: Color) {
        val ratio = (max(a.luminance(), b.luminance()) + 0.05f) / (min(a.luminance(), b.luminance()) + 0.05f)
        assertTrue("$what: contrast $ratio < 4.5", ratio >= 4.5f)
    }
}
