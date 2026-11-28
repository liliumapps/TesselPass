package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.domain.ItemIcon
import com.liliumapps.tesselpass.domain.ItemIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemIconsTest {

    @Test
    fun everySymbol_isWrittenAsAStandardIdOtherThanTheDefault() {
        ItemIcons.choices.forEach { choice ->
            assertTrue(choice.key, choice.kdbxId in 1..ItemIcons.MAX_KDBX_ID)
        }
        assertEquals(ItemIcons.choices.size, ItemIcons.choices.map { it.key }.toSet().size)
    }

    @Test
    fun everySymbol_readsBackAsItself() {
        ItemIcons.choices.forEach { choice ->
            assertEquals(ItemIcon.Symbol(choice.key), ItemIcons.fromKdbx(choice.kdbxId, choice.key))
        }
    }

    @Test
    fun theStandardSet_isTheSpecsIcons1To68_onePerId() {
        assertEquals((1..ItemIcons.MAX_KDBX_ID).toList(), ItemIcons.standard.map { it.kdbxId })
    }

    @Test
    fun everyStandardId_readsBackAsItsOwnSymbol_exceptTheDefaultKey() {
        assertNull(ItemIcons.keyForKdbxId(0))
        assertNull(ItemIcons.fromKdbx(0, null))
        ItemIcons.standard.forEach { choice ->
            assertEquals("ID ${choice.kdbxId}", choice.key, ItemIcons.keyForKdbxId(choice.kdbxId))
            assertEquals(ItemIcon.Symbol(choice.key), ItemIcons.fromKdbx(choice.kdbxId, null))
        }
        assertNull(ItemIcons.keyForKdbxId(69))
        assertNull(ItemIcons.keyForKdbxId(-1))
    }

    @Test
    fun specIds_meanWhatTheSpecSays() {
        assertEquals("email", ItemIcons.keyForKdbxId(19)) // E-Mail or letter
        assertEquals("percent", ItemIcons.keyForKdbxId(37)) // a percentage
        assertEquals("folder_open", ItemIcons.keyForKdbxId(49)) // Open folder
        assertEquals("linux", ItemIcons.keyForKdbxId(62)) // Tux penguin
        assertEquals("mobile", ItemIcons.keyForKdbxId(68)) // A mobile device
    }

    @Test
    fun extras_areWrittenAsTheNearestStandardIcon_andKeptExactlyByTesselPass() {
        assertEquals(66, ItemIcons.kdbxIdOf("bank")) // money or finances
        assertEquals(ItemIcon.Symbol("bank"), ItemIcons.fromKdbx(66, "bank"))
        // Without the saved name (another app wrote it), the ID reads as its standard icon.
        assertEquals(ItemIcon.Symbol("money"), ItemIcons.fromKdbx(66, null))
    }

    @Test
    fun aSavedSymbol_countsOnlyWhileTheIdStillMatches() {
        // Changed to the Email icon in KeePassXC after Tessel Pass saved "star".
        assertEquals(ItemIcon.Symbol("email"), ItemIcons.fromKdbx(19, "star"))
        // Reset to the default key in KeePassXC: no icon of its own.
        assertNull(ItemIcons.fromKdbx(0, "star"))
        // An unknown saved name falls back to the ID.
        assertEquals(ItemIcon.Symbol("star"), ItemIcons.fromKdbx(61, "rocket"))
    }

    @Test
    fun imageIcons_compareByIdAndContent() {
        assertEquals(ItemIcon.Image("a", byteArrayOf(1, 2)), ItemIcon.Image("a", byteArrayOf(1, 2)))
        assertTrue(ItemIcon.Image("a", byteArrayOf(1, 2)) != ItemIcon.Image("a", byteArrayOf(1, 3)))
        assertTrue(ItemIcon.Image("a", byteArrayOf(1)) != ItemIcon.Image("b", byteArrayOf(1)))
    }
}
