package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.security.KeyPart
import com.liliumapps.tesselpass.security.PasswordPolicy
import com.liliumapps.tesselpass.security.PasswordStrength
import com.liliumapps.tesselpass.ui.design.MasterPassphrase
import com.liliumapps.tesselpass.security.yubikey.OtpStatus
import com.liliumapps.tesselpass.security.yubikey.SlotState
import com.liliumapps.tesselpass.ui.design.YubiKeySlotToggle
import com.liliumapps.tesselpass.ui.screens.setup.ExtraProtection
import com.liliumapps.tesselpass.ui.screens.setup.IntroCard
import com.liliumapps.tesselpass.ui.screens.setup.Onboarding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** First run for people new to password managers: the intro, the new-vault extras, and the YubiKey slot toggle. */
class OnboardingTest {

    @Test
    fun theIntroShowsOnceOnAFreshInstallOnly() {
        assertTrue(Onboarding.startsWithIntro(onboardingComplete = false, addingVault = false))
        // Finished or skipped once: never again.
        assertFalse(Onboarding.startsWithIntro(onboardingComplete = true, addingVault = false))
        // Adding another vault goes straight to the welcome screen.
        assertFalse(Onboarding.startsWithIntro(onboardingComplete = false, addingVault = true))
        assertFalse(Onboarding.startsWithIntro(onboardingComplete = true, addingVault = true))
    }

    @Test
    fun theIntroTellsItsStoryInFourCards() {
        assertEquals(listOf(IntroCard.SAFE, IntroCard.PASSWORD, IntroCard.OFFLINE, IntroCard.AUTOFILL), IntroCard.entries)
        // Next until the last card, which gets started.
        assertFalse(IntroCard.isLast(0))
        assertFalse(IntroCard.isLast(2))
        assertTrue(IntroCard.isLast(3))
        // Every card has its own picture, title and words.
        assertEquals(4, IntroCard.entries.map { it.art }.toSet().size)
        assertEquals(4, IntroCard.entries.map { it.title }.toSet().size)
        assertEquals(4, IntroCard.entries.map { it.body }.toSet().size)
    }

    @Test
    fun extraProtectionIsClosedAndEmptyByDefault() {
        val none = ExtraProtection()
        assertTrue(none.isEmpty)
        assertFalse(none.startsOpen)
        assertEquals(listOf(KeyPart.PASSWORD), none.keyParts.parts)
    }

    @Test
    fun extraProtectionOpensOnlyOverAChoiceAndKeepsThePassword() {
        val keyFile = ExtraProtection(keyFileName = "Tessel Pass.keyx")
        assertTrue(keyFile.startsOpen)
        assertEquals(listOf(KeyPart.PASSWORD, KeyPart.KEY_FILE), keyFile.keyParts.parts)

        val yubiKey = ExtraProtection(yubiKeySlot = 1)
        assertTrue(yubiKey.startsOpen)
        assertEquals(listOf(KeyPart.PASSWORD, KeyPart.YUBIKEY), yubiKey.keyParts.parts)

        val both = ExtraProtection(keyFileName = "Tessel Pass.keyx", yubiKeySlot = 2)
        assertFalse(both.isEmpty)
        assertEquals(listOf(KeyPart.PASSWORD, KeyPart.KEY_FILE, KeyPart.YUBIKEY), both.keyParts.parts)
    }

    /** The closed tile's line, with the English strings. */
    private fun ExtraProtection.englishSummary() = summary(
        keyFileText = { name -> name?.let { "Key file: $it" } ?: "Key file: none" },
        yubiKeyText = { slot -> slot?.let { "YubiKey: slot $it" } ?: "YubiKey: none" },
    )

    @Test
    fun theClosedTileSaysWhatIsChosenInPlainWords() {
        assertEquals("Key file: none · YubiKey: none", ExtraProtection().englishSummary())
        assertEquals("Key file: Tessel Pass.keyx · YubiKey: none", ExtraProtection(keyFileName = "Tessel Pass.keyx").englishSummary())
        assertEquals("Key file: none · YubiKey: slot 1", ExtraProtection(yubiKeySlot = 1).englishSummary())
        assertEquals(
            "Key file: Work.keyx · YubiKey: slot 2",
            ExtraProtection(keyFileName = "Work.keyx", yubiKeySlot = 2).englishSummary(),
        )
    }

    @Test
    fun theSuggestedMasterPasswordIsFourWordsAndANumberThatPassTheBar() {
        // Split only between capitalised words so hyphenated EFF words (e.g. "Drop-down", "Yo-yo") stay intact.
        val wordBoundary = Regex("-(?=[A-Z])")
        repeat(20) {
            val suggestion = MasterPassphrase.suggest()
            val words = suggestion.split(wordBoundary)
            assertEquals(suggestion, 4, words.size)
            assertTrue(suggestion, words.all { it.first().isUpperCase() })
            assertEquals(suggestion, 1, words.count { word -> word.any(Char::isDigit) })
            assertTrue(suggestion, PasswordPolicy.isAcceptable(suggestion))
            assertTrue(suggestion, PasswordPolicy.isStrong(suggestion))
        }
        // Another tap gives another one.
        assertTrue((1..5).map { MasterPassphrase.suggest() }.toSet().size > 1)
        // The sheet's strength line: the suggestion's exact entropy, above the vault minimum.
        assertTrue(MasterPassphrase.strength.entropyBits >= PasswordStrength.MIN_VAULT_BITS)
    }

    private fun status(touchLevel: Int, reliable: Boolean = true) =
        OtpStatus(major = 5, minor = 4, micro = 3, programmingSequence = 1, touchLevel = touchLevel, flagsReliable = reliable)

    @Test
    fun beforeAKeyIsReadBothSlotsCanBeChosen() {
        val toggle = YubiKeySlotToggle(status = null, chosen = YubiKeySlotToggle.USUAL)
        assertEquals(2, YubiKeySlotToggle.USUAL)
        assertEquals(listOf(1, 2), YubiKeySlotToggle.SLOTS)
        assertTrue(toggle.usable(1))
        assertTrue(toggle.usable(2))
        assertNull(toggle.autoPick)
        assertFalse(toggle.noneUsable)
        assertTrue(toggle.lines.isEmpty())
    }

    @Test
    fun theOnlySlotThatCanAnswerIsPickedAndTheOtherSaysWhy() {
        // Slot 1 types a Yubico OTP when touched (as from the factory); slot 2 is challenge-response.
        val key = status(OtpStatus.CONFIG1_VALID or OtpStatus.CONFIG2_VALID or OtpStatus.CONFIG1_TOUCH)
        val onSlot1 = YubiKeySlotToggle(key, chosen = 1)
        assertFalse(onSlot1.usable(1))
        assertTrue(onSlot1.usable(2))
        assertEquals(2, onSlot1.autoPick)

        val onSlot2 = YubiKeySlotToggle(key, chosen = 2)
        assertNull(onSlot2.autoPick)
        assertEquals(listOf(1 to SlotState.TOUCH_TRIGGERED, 2 to SlotState.PROGRAMMED_NOT_TOUCH), onSlot2.lines)

        // Only slot 1 set up, slot 2 empty: slot 1 is picked.
        val slot1Only = status(OtpStatus.CONFIG1_VALID)
        val beforePick = YubiKeySlotToggle(slot1Only, chosen = 2)
        assertEquals(1, beforePick.autoPick)
        assertEquals(listOf(2 to SlotState.EMPTY), beforePick.lines)
        val afterPick = YubiKeySlotToggle(slot1Only, chosen = beforePick.autoPick!!)
        assertNull(afterPick.autoPick)
        assertEquals(listOf(1 to SlotState.PROGRAMMED_NOT_TOUCH, 2 to SlotState.EMPTY), afterPick.lines)
    }

    @Test
    fun aKeyWithTwoUsableSlotsOrNoneLeavesTheChoiceAlone() {
        val both = YubiKeySlotToggle(status(OtpStatus.CONFIG1_VALID or OtpStatus.CONFIG2_VALID), chosen = 2)
        assertTrue(both.usable(1) && both.usable(2))
        assertNull(both.autoPick)
        // Just what the chosen slot holds.
        assertEquals(listOf(2 to SlotState.PROGRAMMED_NOT_TOUCH), both.lines)

        val empty = YubiKeySlotToggle(status(0), chosen = 2)
        assertTrue(empty.noneUsable)
        assertNull(empty.autoPick)
        assertFalse(empty.usable(1) || empty.usable(2))

        // Flags that can't be trusted (some NFC firmware): both slots stay open, checked when used.
        val unknown = YubiKeySlotToggle(status(0, reliable = false), chosen = 2)
        assertTrue(unknown.usable(1) && unknown.usable(2))
        assertNull(unknown.autoPick)
    }
}
