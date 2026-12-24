package com.liliumapps.tesselpass

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.liliumapps.tesselpass.data.backup.BackupStore
import com.liliumapps.tesselpass.data.kdbx.ChallengeResponder
import com.liliumapps.tesselpass.data.kdbx.KdbxChallenge
import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.transfer.CredentialTransfer
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.BiometricKeystore
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.security.VaultKeyStore
import com.liliumapps.tesselpass.security.VaultStorage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * A vault protected by a YubiKey, end to end, with a software HMAC-SHA1 slot standing in for the
 * key (variable input mode, as KeePassXC's guides set it up). Test secrets only.
 */
@RunWith(AndroidJUnit4::class)
class YubiKeyVaultInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var keyStore: VaultKeyStore
    private lateinit var crypto: VaultCrypto
    private lateinit var repository: VaultRepository

    private val password = "Vault!Fjord-Cobalt-72"
    private val secret = ByteArray(20) { (it * 7 + 1).toByte() }
    private val item = VaultItem(type = ItemType.LOGIN, title = "Test login", fields = mapOf("password" to "test-only"), createdAt = 1L, updatedAt = 1L)
    private var asked = 0

    private fun softKey(key: ByteArray): ChallengeResponder = ChallengeResponder { seed ->
        asked++
        val challenge = KdbxChallenge.yubiKeyChallenge(seed)
        var length = challenge.size
        while (length > 0 && challenge[length - 1] == challenge[challenge.size - 1]) length--
        Mac.getInstance("HmacSHA1").run {
            init(SecretKeySpec(key, "HmacSHA1"))
            update(challenge, 0, length)
            doFinal()
        }
    }

    private suspend fun fileBytes(): ByteArray {
        crypto.flush()
        val id = keyStore.readActiveProfile()!!.id
        return File(context.filesDir, "vaults/$id.kdbx").readBytes()
    }

    private suspend fun removeAllVaults() {
        crypto.lock()
        keyStore.readProfiles().forEach {
            crypto.selectVault(it.id)
            crypto.wipe()
        }
    }

    @Before
    fun setUp() = runBlocking {
        val settings = SettingsRepository(context)
        keyStore = VaultKeyStore(context)
        crypto = VaultCrypto(keyStore, BiometricKeystore(), VaultStorage(context, keyStore, BackupStore(context)))
        repository = VaultRepository(crypto, ProAccess(settings), CredentialTransfer(context, settings))
        removeAllVaults()
    }

    @After
    fun tearDown() = runBlocking { removeAllVaults() }

    @Test
    fun vaultWithAYubiKey_savesWithoutIt_andOpensOnlyWithIt() = runBlocking {
        crypto.createVault("Keyed", password.toCharArray(), hardwareKey = VaultCrypto.HardwareKey(2, softKey(secret)))
        assertEquals(1, asked)
        assertEquals(2, keyStore.readActiveProfile()!!.yubiKeySlot)
        val seed = KdbxChallenge.seedOf(fileBytes()).bytes
        repository.loadIntoMemory()
        repository.upsert(item)
        // Saving kept the KDF seed, so the key wasn't needed.
        assertArrayEquals(seed, KdbxChallenge.seedOf(fileBytes()).bytes)
        assertEquals(1, asked)

        crypto.lock()
        assertTrue(crypto.unlockWithPassword(password.toCharArray()) is VaultCrypto.UnlockResult.Error)
        assertEquals(VaultCrypto.UnlockResult.WrongPassword, crypto.unlockWithPassword(password.toCharArray(), responder = softKey(ByteArray(20))))
        assertEquals(VaultCrypto.UnlockResult.Success, crypto.unlockWithPassword(password.toCharArray(), responder = softKey(secret)))
        repository.loadIntoMemory()
        assertEquals(item.title, repository.items.value.single().title)
    }

    @Test
    fun changingThePassword_asksTheKeyForANewSeed() = runBlocking {
        crypto.createVault("Keyed", password.toCharArray(), hardwareKey = VaultCrypto.HardwareKey(2, softKey(secret)))
        val seed = KdbxChallenge.seedOf(fileBytes()).bytes
        assertTrue(crypto.changeMasterPassword(password.toCharArray(), "New-Master-Willow-55".toCharArray()) is VaultCrypto.PasswordChange.Failed)
        assertEquals(VaultCrypto.PasswordChange.Done, crypto.changeMasterPassword(password.toCharArray(), "New-Master-Willow-55".toCharArray(), softKey(secret)))
        assertFalse(seed.contentEquals(KdbxChallenge.seedOf(fileBytes()).bytes))
        crypto.lock()
        assertEquals(VaultCrypto.UnlockResult.Success, crypto.unlockWithPassword("New-Master-Willow-55".toCharArray(), responder = softKey(secret)))
    }

    @Test
    fun addingAndRemovingTheKey() = runBlocking {
        crypto.createVault("Plain", password.toCharArray())
        crypto.setYubiKey(VaultCrypto.HardwareKey(1, softKey(secret)))
        assertEquals(1, keyStore.readActiveProfile()!!.yubiKeySlot)
        crypto.lock()
        assertTrue(crypto.unlockWithPassword(password.toCharArray()) is VaultCrypto.UnlockResult.Error)
        assertEquals(VaultCrypto.UnlockResult.Success, crypto.unlockWithPassword(password.toCharArray(), responder = softKey(secret)))
        crypto.setYubiKey(null)
        assertEquals(null, keyStore.readActiveProfile()!!.yubiKeySlot)
        crypto.lock()
        assertEquals(VaultCrypto.UnlockResult.Success, crypto.unlockWithPassword(password.toCharArray()))
    }
}
