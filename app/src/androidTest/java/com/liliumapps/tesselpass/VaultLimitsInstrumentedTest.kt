package com.liliumapps.tesselpass

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import com.liliumapps.tesselpass.data.backup.BackupStore
import com.liliumapps.tesselpass.data.repository.OverLimitException
import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.transfer.CredentialTransfer
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.LimitBlock
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.BiometricKeystore
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.security.VaultKeyStore
import com.liliumapps.tesselpass.security.VaultStorage

/** The free limits are enforced by the repository for the person's edits, never for imports. */
@RunWith(AndroidJUnit4::class)
class VaultLimitsInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var keyStore: VaultKeyStore
    private lateinit var crypto: VaultCrypto
    private lateinit var pro: ProAccess
    private lateinit var repository: VaultRepository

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
        pro = ProAccess(settings)
        pro.setDebugPro(false)
        pro.isPro.first { !it }
        repository = VaultRepository(crypto, pro, CredentialTransfer(context, settings))
        removeAllVaults()
        crypto.createVault("Limits", "Vault!Fjord-Cobalt-72".toCharArray())
        repository.loadIntoMemory()
    }

    @After
    fun tearDown() = runBlocking { removeAllVaults() }

    private suspend fun expectBlocked(block: suspend () -> Unit): LimitBlock {
        try {
            block()
        } catch (e: OverLimitException) {
            return e.block
        }
        fail("expected the change to be refused")
        error("unreachable")
    }

    @Test
    fun importsGoPastTheLimits_editsDoNot() = runBlocking {
        val folders = (0 until 22).map { Folder(name = "Folder $it", sortOrder = it) }
        val items = (0 until 30).map { VaultItem(title = "Item $it", folderId = folders[it % 22].id, tags = listOf("tag%02d".format(it))) }
        repository.addAll(items, folders)
        assertEquals(22, repository.folders.value.size)
        assertEquals(30, repository.items.value.size)

        assertTrue(expectBlocked { repository.upsertFolder(Folder(name = "One more")) } is LimitBlock.TooManyFolders)
        assertTrue(expectBlocked { repository.upsertFolder(folders[21].copy(name = "Renamed")) } is LimitBlock.ReadOnlyFolder)
        assertTrue(expectBlocked { repository.upsert(VaultItem(title = "New", folderId = folders[21].id)) } is LimitBlock.ReadOnlyFolder)
        assertTrue(expectBlocked { repository.upsert(VaultItem(title = "New", tags = listOf("brand new"))) } is LimitBlock.TooManyTags)

        // Items in a read-only folder, with a read-only tag, can still be edited and moved out.
        val inside = repository.items.value.first { it.folderId == folders[21].id }
        repository.upsert(inside.copy(title = "Edited"))
        repository.upsert(inside.copy(folderId = folders[0].id))
        repository.upsertFolder(folders[0].copy(name = "Renamed"))
        repository.deleteFolder(folders[21].id)
        crypto.flush()
    }

    @Test
    fun attachmentsPastTheFreeLimits_areOfferedPro() = runBlocking {
        val item = VaultItem(title = "Files")
        repository.upsert(item)
        repeat(5) { repository.addAttachment(item.id, "f$it.txt", byteArrayOf(it.toByte())) }
        assertTrue(repository.addAttachment(item.id, "f6.txt", byteArrayOf(6)) is VaultRepository.AttachResult.OverLimit)
        val other = VaultItem(title = "Large")
        repository.upsert(other)
        assertTrue(repository.addAttachment(other.id, "big.bin", ByteArray(6 * 1024 * 1024)) is VaultRepository.AttachResult.OverLimit)
        assertTrue(repository.addAttachment(other.id, "huge.bin", ByteArray(21 * 1024 * 1024)) is VaultRepository.AttachResult.TooLarge)
    }
}
