package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.security.KeyPart
import com.liliumapps.tesselpass.security.PersonCheck
import com.liliumapps.tesselpass.security.VaultKeyParts
import com.liliumapps.tesselpass.ui.screens.auth.UnlockParts
import com.liliumapps.tesselpass.ui.screens.settings.KeyPartRemoval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings › Vault security and the unlock screen's parts: what can be removed, how, and what shows. */
class VaultSecurityTest {

    private val passwordOnly = VaultKeyParts(password = true, keyFile = false, yubiKey = false)
    private val all = VaultKeyParts(password = true, keyFile = true, yubiKey = true)
    private val keyFileOnly = VaultKeyParts(password = false, keyFile = true, yubiKey = false)
    private val yubiKeyOnly = VaultKeyParts(password = false, keyFile = false, yubiKey = true)
    private val keyFileAndYubiKey = VaultKeyParts(password = false, keyFile = true, yubiKey = true)

    @Test
    fun theLastPartIsNeverRemovable() {
        assertFalse(passwordOnly.canRemove(KeyPart.PASSWORD))
        assertFalse(keyFileOnly.canRemove(KeyPart.KEY_FILE))
        assertFalse(yubiKeyOnly.canRemove(KeyPart.YUBIKEY))
        for (parts in listOf(passwordOnly, keyFileOnly, yubiKeyOnly)) {
            KeyPart.entries.forEach { assertNull("$parts $it", KeyPartRemoval.start(parts, it, fingerprintAvailable = true)) }
        }
    }

    @Test
    fun removalFollowsWhatTheVaultCodeSupports() {
        // The master password is changed, never removed.
        assertFalse(all.canRemove(KeyPart.PASSWORD))
        assertTrue(all.canRemove(KeyPart.KEY_FILE))
        assertTrue(all.canRemove(KeyPart.YUBIKEY))
        // A key file is re-keyed around the password: without one it stays.
        assertFalse(keyFileAndYubiKey.canRemove(KeyPart.KEY_FILE))
        assertTrue(keyFileAndYubiKey.canRemove(KeyPart.YUBIKEY))
        // A part the vault doesn't have can't be removed.
        assertFalse(passwordOnly.canRemove(KeyPart.KEY_FILE))
        assertFalse(passwordOnly.canRemove(KeyPart.YUBIKEY))
        assertEquals(VaultKeyParts(password = true, keyFile = false, yubiKey = true), all.without(KeyPart.KEY_FILE))
    }

    @Test
    fun removalWaitsForThePersonToConfirm() {
        val removal = KeyPartRemoval.start(all, KeyPart.KEY_FILE, fingerprintAvailable = true)!!
        assertFalse(removal.confirmed)
        assertEquals(listOf(PersonCheck.PASSWORD, PersonCheck.FINGERPRINT), removal.checks)

        val wrong = removal.checked(PersonCheck.PASSWORD, passed = false)
        assertFalse(wrong.confirmed)
        assertEquals(PersonCheck.PASSWORD, wrong.failed)

        val right = wrong.checked(PersonCheck.PASSWORD, passed = true)
        assertTrue(right.confirmed)
        assertNull(right.failed)
        assertTrue(removal.checked(PersonCheck.FINGERPRINT, passed = true).confirmed)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aCheckThatIsNotOfferedCannotConfirm() {
        // No fingerprint on this phone: a fingerprint can't stand in for the password.
        val removal = KeyPartRemoval.start(all, KeyPart.YUBIKEY, fingerprintAvailable = false)!!
        assertEquals(listOf(PersonCheck.PASSWORD), removal.checks)
        removal.checked(PersonCheck.FINGERPRINT, passed = true)
    }

    @Test
    fun aVaultWithoutAPasswordConfirmsWithItsKeyFile() {
        assertEquals(listOf(PersonCheck.KEY_FILE), keyFileAndYubiKey.personChecks(fingerprintAvailable = false))
        assertEquals(listOf(PersonCheck.KEY_FILE, PersonCheck.FINGERPRINT), keyFileAndYubiKey.personChecks(fingerprintAvailable = true))
        assertEquals(keyFileOnly, KeyPartRemoval.start(keyFileAndYubiKey, KeyPart.YUBIKEY, fingerprintAvailable = false)!!.after)
    }

    @Test
    fun fingerprintTurnsOffUnlessTheYubiKeyStays() {
        // A vault that keeps its YubiKey keeps quick unlock; otherwise the wrapped key no longer matches.
        assertFalse(KeyPartRemoval.start(all, KeyPart.KEY_FILE, false, fingerprintOn = true)!!.turnsFingerprintOff)
        assertTrue(KeyPartRemoval.start(all, KeyPart.YUBIKEY, false, fingerprintOn = true)!!.turnsFingerprintOff)
        assertTrue(KeyPartRemoval.start(passwordOnly.copy(keyFile = true), KeyPart.KEY_FILE, false, fingerprintOn = true)!!.turnsFingerprintOff)
        assertFalse(KeyPartRemoval.start(all, KeyPart.YUBIKEY, false, fingerprintOn = false)!!.turnsFingerprintOff)
    }

    @Test
    fun summaryListsTheVaultsParts() {
        val names = mapOf(KeyPart.PASSWORD to "password", KeyPart.KEY_FILE to "key file", KeyPart.YUBIKEY to "YubiKey")
        fun summary(parts: VaultKeyParts) = VaultKeyParts.summary(parts.parts.map { names.getValue(it) })
        assertEquals("password + key file + YubiKey", summary(all))
        assertEquals("password", summary(passwordOnly))
        assertEquals("key file + YubiKey", summary(keyFileAndYubiKey))
        assertEquals("password + YubiKey", summary(all.without(KeyPart.KEY_FILE)))
    }

    @Test
    fun unlockScreenShowsOnlyTheConfiguredParts() {
        val passwordVault = UnlockParts.of(yubiKeySlot = null, rememberedKeyFile = null)
        assertTrue(passwordVault.isEmpty)
        assertFalse(passwordVault.canUnlock(""))
        assertTrue(passwordVault.canUnlock("hunter2"))

        val keyFile = UnlockParts.of(yubiKeySlot = null, rememberedKeyFile = "Work.keyx")
        assertEquals(UnlockParts(keyFileName = "Work.keyx"), keyFile)
        // A key-file-only database (from KeePassXC) unlocks with an empty password.
        assertTrue(keyFile.canUnlock(""))

        val both = UnlockParts.of(yubiKeySlot = 2, rememberedKeyFile = "Work.keyx")
        assertEquals(UnlockParts("Work.keyx", 2), both)

        assertEquals(UnlockParts(yubiKeySlot = 1), UnlockParts.of(yubiKeySlot = 1, rememberedKeyFile = null))
    }

    @Test
    fun unlockOptionsOverrideTheRememberedKeyFile() {
        // Picked for this unlock ("Change"), before the remembered one.
        assertEquals("Other.keyx", UnlockParts.of(null, "Work.keyx", pickedKeyFile = "Other.keyx").keyFileName)
        // Unlock options › No key file: the card has nothing to show.
        val none = UnlockParts.of(null, "Work.keyx", withoutKeyFile = true)
        assertTrue(none.isEmpty)
        assertFalse(none.canUnlock(""))
        // Picking a file again wins over "No key file".
        assertEquals("Other.keyx", UnlockParts.of(null, "Work.keyx", pickedKeyFile = "Other.keyx", withoutKeyFile = true).keyFileName)
    }
}
