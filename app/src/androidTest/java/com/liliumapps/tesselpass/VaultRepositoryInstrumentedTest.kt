package com.liliumapps.tesselpass

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import com.liliumapps.tesselpass.data.backup.BackupStore
import com.liliumapps.tesselpass.data.kdbx.Kdbx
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
import java.io.File

@RunWith(AndroidJUnit4::class)
class VaultRepositoryInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var keyStore: VaultKeyStore
    private lateinit var crypto: VaultCrypto
    private lateinit var repository: VaultRepository

    private val password = "Vault!Fjord-Cobalt-72"
    private val item = VaultItem(
        type = ItemType.LOGIN,
        title = "Repository secret title",
        fields = mapOf("username" to "alice", "password" to "not-in-the-raw-file"),
        createdAt = 1L,
        updatedAt = 1L,
    )

    private fun vaultFile(id: String) = File(context.filesDir, "vaults/$id.kdbx")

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
    fun itemsPersistEncryptedInTheKdbxFileAndReloadAfterLock() = runBlocking {
        crypto.createVault("Personal", password.toCharArray())
        repository.loadIntoMemory()
        withTimeout(180_000L) {
            repository.upsert(item)
            crypto.flush()
        }
        val raw = vaultFile(keyStore.readActiveProfile()!!.id).readBytes()
        val text = String(raw, Charsets.ISO_8859_1)
        assertFalse(text.contains(item.title))
        assertFalse(text.contains("not-in-the-raw-file"))
        // KeePass 2.x signature: the file is a KDBX database.
        assertEquals(0x9AA2D903.toInt(), java.nio.ByteBuffer.wrap(raw, 0, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int)

        crypto.lock()
        repository.clear()
        assertEquals(VaultCrypto.UnlockResult.WrongPassword, crypto.unlockWithPassword("wrong-password".toCharArray()))
        assertTrue(crypto.unlockWithPassword(password.toCharArray()) is VaultCrypto.UnlockResult.Success)
        repository.loadIntoMemory()
        assertEquals(item.title, repository.items.value.single().title)
    }

    @Test
    fun vaultsAreSeparateAndChosenPerSession() = runBlocking {
        crypto.createVault("Personal", password.toCharArray())
        repository.loadIntoMemory()
        repository.upsert(item)
        crypto.flush()
        val personal = keyStore.readActiveProfile()!!.id
        crypto.lock()
        repository.clear()

        crypto.createVault("Work", "Work-Pass-Granite-91".toCharArray())
        repository.loadIntoMemory()
        assertTrue(repository.items.value.isEmpty())
        val work = keyStore.readActiveProfile()!!.id
        crypto.lock()
        repository.clear()

        assertEquals(2, keyStore.readProfiles().size)
        crypto.selectVault(personal)
        assertEquals(VaultCrypto.UnlockResult.WrongPassword, crypto.unlockWithPassword("Work-Pass-Granite-91".toCharArray()))
        assertTrue(crypto.unlockWithPassword(password.toCharArray()) is VaultCrypto.UnlockResult.Success)
        repository.loadIntoMemory()
        assertEquals(item.title, repository.items.value.single().title)
        crypto.lock()
        repository.clear()

        // Removing one vault leaves the other.
        crypto.selectVault(work)
        crypto.wipe()
        assertFalse(vaultFile(work).exists())
        assertTrue(vaultFile(personal).exists())
        assertEquals(listOf(personal), keyStore.readProfiles().map { it.id })
    }

    @Test
    fun aVaultFileRestoredFromBackupIsListedAgain() = runBlocking {
        crypto.createVault("Personal", password.toCharArray())
        repository.loadIntoMemory()
        repository.upsert(item)
        crypto.flush()
        val id = keyStore.readActiveProfile()!!.id
        crypto.lock()
        repository.clear()
        // What a restore leaves behind: the file, without the device's vault list.
        keyStore.removeProfile(id)
        assertTrue(vaultFile(id).exists())

        VaultStorage(context, keyStore, BackupStore(context)).adoptRestoredVaults()
        assertEquals(id, keyStore.readActiveProfile()!!.id)
        assertEquals("Restored vault", keyStore.readActiveProfile()!!.name)
        assertTrue(crypto.unlockWithPassword(password.toCharArray()) is VaultCrypto.UnlockResult.Success)
        repository.loadIntoMemory()
        assertEquals(item.title, repository.items.value.single().title)
    }

    @Test
    fun exportOpensWithTheExportPasswordAndImportMerges() = runBlocking {
        crypto.createVault("Personal", password.toCharArray())
        repository.loadIntoMemory()
        repository.upsert(item)
        val exported = withTimeout(180_000L) { repository.exportKdbx("Export-Pass-Granite-91".toCharArray()) }
        val opened = Kdbx.open(exported, Kdbx.credentials(Kdbx.passwordKey("Export-Pass-Granite-91".toCharArray())))
        assertTrue(opened is Kdbx.OpenResult.Success)

        // Importing our own export matches by UUID: nothing is duplicated.
        val result = repository.importKdbx(exported, "Export-Pass-Granite-91".toCharArray())
        assertEquals(VaultRepository.ImportResult.Success(added = 0, updated = 0, removed = 0), result)
        assertEquals(1, repository.items.value.size)
    }

    @Test
    fun changingTheMasterPasswordReKeysTheFile() = runBlocking {
        crypto.createVault("Personal", password.toCharArray())
        repository.loadIntoMemory()
        repository.upsert(item)
        assertEquals(VaultCrypto.PasswordChange.WrongCurrent, crypto.changeMasterPassword("not-it".toCharArray(), "x".toCharArray()))
        assertEquals(VaultCrypto.PasswordChange.Done, crypto.changeMasterPassword(password.toCharArray(), "New-Master-Willow-55".toCharArray()))

        crypto.lock()
        assertEquals(VaultCrypto.UnlockResult.WrongPassword, crypto.unlockWithPassword(password.toCharArray()))
        assertTrue(crypto.unlockWithPassword("New-Master-Willow-55".toCharArray()) is VaultCrypto.UnlockResult.Success)
        repository.loadIntoMemory()
        assertEquals(item.title, repository.items.value.single().title)
    }
}
