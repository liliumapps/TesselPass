package com.liliumapps.tesselpass.security

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import com.liliumapps.tesselpass.data.kdbx.Kdbx
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private val Context.vaultStateStore by preferencesDataStore(
    name = "tesselpass_vaults",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * One vault Tessel Pass knows about: a KDBX file in app storage (`files/vaults/<id>.kdbx`) or a
 * user-chosen document, plus where its key file is, if it uses one.
 */
data class VaultProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    /** Null for a vault in app storage. */
    val documentUri: String? = null,
    val documentName: String? = null,
    /** The folder grant a created-in-folder vault came from, released when it's forgotten. */
    val treeUri: String? = null,
    val keyFileUri: String? = null,
    val keyFileName: String? = null,
    val lastOpenedAt: Long = 0L,
    /**
     * The YubiKey slot (1 or 2) whose HMAC-SHA1 challenge-response protects the vault, or null.
     * A KDBX file doesn't record this (KeePassXC also keeps it in its own settings).
     */
    val yubiKeySlot: Int? = null,
    /**
     * Optional `#RRGGBB` color synced with KDBX `<Meta><Color>`, so color-coded vaults (Pro)
     * show their color in the vault switcher and tint the app when unlocked.
     */
    val color: String? = null,
    /** Pinned to the top of the multi-vault unlock screen. */
    val favorite: Boolean = false,
    /** When true, the vault can be unlocked, searched and copied, but writes are blocked. */
    val readOnly: Boolean = false,
) {
    val usesYubiKey: Boolean get() = yubiKeySlot != null

    val inAppStorage: Boolean get() = documentUri == null

    internal fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        documentUri?.let { put("documentUri", it) }
        documentName?.let { put("documentName", it) }
        treeUri?.let { put("treeUri", it) }
        keyFileUri?.let { put("keyFileUri", it) }
        keyFileName?.let { put("keyFileName", it) }
        put("lastOpenedAt", lastOpenedAt)
        yubiKeySlot?.let { put("yubiKeySlot", it) }
        color?.let { put("color", it) }
        if (favorite) put("favorite", true)
        if (readOnly) put("readOnly", true)
    }

    internal companion object {
        private fun JSONObject.optNonBlank(key: String): String? =
            if (isNull(key)) null else optString(key).ifEmpty { null }

        fun fromJson(o: JSONObject) = VaultProfile(
            id = o.getString("id"),
            name = o.optNonBlank("name") ?: "Vault",
            documentUri = o.optNonBlank("documentUri"),
            documentName = o.optNonBlank("documentName"),
            treeUri = o.optNonBlank("treeUri"),
            keyFileUri = o.optNonBlank("keyFileUri"),
            keyFileName = o.optNonBlank("keyFileName"),
            lastOpenedAt = o.optLong("lastOpenedAt"),
            // An older "yubiKeyAlways" is ignored (and dropped at the next write): fingerprint unlock of a
            // vault with a YubiKey is now always quick unlock (see QuickUnlockSession).
            yubiKeySlot = o.optInt("yubiKeySlot", 0).takeIf { it == 1 || it == 2 },
            color = o.optNonBlank("color"),
            favorite = o.optBoolean("favorite", false),
            readOnly = o.optBoolean("readOnly", false),
        )
    }
}

/**
 * Persists the device-local state beside the vault files:
 *  - the list of vaults and which one this session uses
 *  - per vault: the biometric-wrapped key material and the brute-force lockout counter
 *
 * The wrapped keys are useless without their hardware-gated keystore keys, so DataStore (plain
 * prefs) is an acceptable home for them. None of this is part of the portable vaults.
 *
 * Everything vault-specific below acts on the active vault (see [setActive]).
 */
@Singleton
class VaultKeyStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        val VAULTS = stringPreferencesKey("vaults")
        val ACTIVE = stringPreferencesKey("active_vault")
        fun bioWrap(id: String) = stringPreferencesKey("bio_wrap_$id")
        fun bioIv(id: String) = stringPreferencesKey("bio_iv_$id")
        /** SHA-256 of the KDF seed a wrapped YubiKey result belongs to (not secret: the seed is in the file header). */
        fun bioSeed(id: String) = stringPreferencesKey("bio_seed_$id")
        fun failed(id: String) = intPreferencesKey("failed_attempts_$id")
        fun lockout(id: String) = longPreferencesKey("lockout_started_at_$id")
        fun lockoutElapsed(id: String) = longPreferencesKey("lockout_started_elapsed_$id")
        fun lockoutBoot(id: String) = intPreferencesKey("lockout_started_boot_$id")
    }

    private val store get() = context.vaultStateStore

    private fun enc(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun dec(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP)

    private fun Preferences.profiles(): List<VaultProfile> =
        this[Keys.VAULTS]?.let { raw ->
            runCatching {
                val array = JSONArray(raw)
                (0 until array.length()).map { VaultProfile.fromJson(array.getJSONObject(it)) }
            }.getOrNull()
        }.orEmpty()

    private fun MutablePreferences.setProfiles(list: List<VaultProfile>) {
        this[Keys.VAULTS] = JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()
    }

    /** The chosen vault, else the most recently opened one. */
    private fun Preferences.activeId(): String? {
        val list = profiles()
        val id = this[Keys.ACTIVE]
        return list.firstOrNull { it.id == id }?.id ?: list.maxByOrNull { it.lastOpenedAt }?.id
    }

    // ---- Vaults ---------------------------------------------------------------------

    val profiles: Flow<List<VaultProfile>> = store.data.map { it.profiles() }

    val activeProfile: Flow<VaultProfile?> = store.data.map { prefs ->
        val id = prefs.activeId()
        prefs.profiles().firstOrNull { it.id == id }
    }

    suspend fun readActiveProfile(): VaultProfile? = activeProfile.first()

    suspend fun readProfiles(): List<VaultProfile> = profiles.first()

    suspend fun setActive(id: String) {
        store.edit { it[Keys.ACTIVE] = id }
    }

    /** Add or replace a profile. */
    suspend fun saveProfile(profile: VaultProfile) {
        store.edit { prefs ->
            val list = prefs.profiles()
            prefs.setProfiles(
                if (list.any { it.id == profile.id }) list.map { if (it.id == profile.id) profile else it } else list + profile,
            )
        }
    }

    /** Apply [transform] to the active vault's profile. */
    suspend fun updateActive(transform: (VaultProfile) -> VaultProfile) {
        store.edit { prefs ->
            val id = prefs.activeId() ?: return@edit
            prefs.setProfiles(prefs.profiles().map { if (it.id == id) transform(it) else it })
        }
    }

    /** Apply [transform] to vault [id]'s profile without changing which vault is active. */
    suspend fun updateProfile(id: String, transform: (VaultProfile) -> VaultProfile) {
        store.edit { prefs ->
            prefs.setProfiles(prefs.profiles().map { if (it.id == id) transform(it) else it })
        }
    }

    /** Forget a vault and all of its device-local state. */
    suspend fun removeProfile(id: String) {
        store.edit { prefs ->
            prefs.setProfiles(prefs.profiles().filterNot { it.id == id })
            prefs.remove(Keys.bioWrap(id))
            prefs.remove(Keys.bioIv(id))
            prefs.remove(Keys.bioSeed(id))
            prefs.remove(Keys.failed(id))
            prefs.remove(Keys.lockout(id))
            prefs.remove(Keys.lockoutElapsed(id))
            prefs.remove(Keys.lockoutBoot(id))
            if (prefs[Keys.ACTIVE] == id) prefs.remove(Keys.ACTIVE)
        }
    }

    // ---- Biometric (active vault) ---------------------------------------------------

    suspend fun hasBiometricWrap(): Boolean {
        val prefs = store.data.first()
        val id = prefs.activeId() ?: return false
        return prefs[Keys.bioWrap(id)] != null && prefs[Keys.bioIv(id)] != null
    }

    suspend fun hasBiometricWrap(id: String): Boolean {
        val prefs = store.data.first()
        return prefs[Keys.bioWrap(id)] != null && prefs[Keys.bioIv(id)] != null
    }

    suspend fun readBiometricWrap(): Pair<ByteArray, ByteArray>? {
        val prefs = store.data.first()
        val id = prefs.activeId() ?: return null
        val blob = prefs[Keys.bioWrap(id)] ?: return null
        val iv = prefs[Keys.bioIv(id)] ?: return null
        val decodedBlob = dec(blob)
        val decodedIv = dec(iv)
        require(decodedIv.size == GCM_IV_BYTES) { "invalid biometric IV" }
        // A flags byte, then the password key, the key file's key and/or a YubiKey result (see VaultCrypto).
        require(
            (1..3).any { parts -> decodedBlob.size == 1 + parts * Kdbx.PASSWORD_KEY_BYTES + GCM_TAG_BYTES },
        ) { "invalid biometric key wrap" }
        return decodedBlob to decodedIv
    }

    /** [seedDigest]: SHA-256 of the KDF seed when the wrap holds a YubiKey result for it. */
    suspend fun writeBiometricWrap(wrappedKey: ByteArray, iv: ByteArray, seedDigest: ByteArray? = null) {
        store.edit {
            val id = it.activeId() ?: return@edit
            it[Keys.bioWrap(id)] = enc(wrappedKey)
            it[Keys.bioIv(id)] = enc(iv)
            if (seedDigest != null) it[Keys.bioSeed(id)] = enc(seedDigest) else it.remove(Keys.bioSeed(id))
        }
    }

    /** The KDF seed digest stored with the active vault's wrap, if it holds a YubiKey result. */
    suspend fun readBiometricSeedDigest(): ByteArray? {
        val prefs = store.data.first()
        val id = prefs.activeId() ?: return null
        return prefs[Keys.bioSeed(id)]?.let { runCatching { dec(it) }.getOrNull() }
    }

    suspend fun clearBiometricWrap() {
        store.edit {
            val id = it.activeId() ?: return@edit
            it.remove(Keys.bioWrap(id))
            it.remove(Keys.bioIv(id))
            it.remove(Keys.bioSeed(id))
        }
    }

    suspend fun clearBiometricWrap(id: String) {
        store.edit {
            it.remove(Keys.bioWrap(id))
            it.remove(Keys.bioIv(id))
            it.remove(Keys.bioSeed(id))
        }
    }

    // ---- Brute-force lockout state (active vault) -----------------------------------
    // Persisted (not just held in a ViewModel) so a failed-attempt streak — and its
    // lockout — survives the app being killed and relaunched between guesses.

    /**
     * Consecutive failed unlock attempts and when the current lockout began (0 = none): the
     * epoch-ms, and the [SystemClock.elapsedRealtime] if it began since the phone last started
     * (0 otherwise), which moving the device clock can't change. [rebooted] is true when the
     * recorded lockout began on an earlier boot.
     */
    data class LockState(
        val failedAttempts: Int,
        val lockoutStartedAt: Long,
        val lockoutStartedElapsed: Long = 0L,
        val rebooted: Boolean = false,
    )

    private fun bootCount(): Int = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    val lockState: Flow<LockState> = store.data.map { prefs ->
        val id = prefs.activeId()
        val currentBoot = bootCount()
        val savedBoot = id?.let { prefs[Keys.lockoutBoot(it)] }
        val sameBoot = savedBoot != null && savedBoot != -1 && currentBoot != -1 && savedBoot == currentBoot
        val rebooted = savedBoot != null && savedBoot != -1 && currentBoot != -1 && savedBoot != currentBoot
        LockState(
            failedAttempts = id?.let { prefs[Keys.failed(it)] } ?: 0,
            lockoutStartedAt = id?.let { prefs[Keys.lockout(it)] } ?: 0L,
            lockoutStartedElapsed = if (sameBoot) prefs[Keys.lockoutElapsed(id!!)] ?: 0L else 0L,
            rebooted = rebooted,
        )
    }

    suspend fun readLockState(): LockState = lockState.first()

    /** Atomic snapshot of a failed attempt recorded by [beginFailedAttempt] so it can be undone cleanly. */
    data class AttemptSnapshot(
        val vaultId: String,
        val recordedAt: Long,
        val previousLockoutAt: Long?,
        val previousLockoutElapsed: Long?,
        val previousLockoutBoot: Int?,
    )

    /**
     * Atomically capture prior lockout metadata and record a failed attempt in a single DataStore
     * edit, targeting a fixed vault ID so concurrent switches or reboots cannot corrupt rollback.
     */
    suspend fun beginFailedAttempt(now: Long): AttemptSnapshot? {
        var snapshot: AttemptSnapshot? = null
        store.edit {
            val id = it.activeId() ?: return@edit
            snapshot = AttemptSnapshot(
                vaultId = id,
                recordedAt = now,
                previousLockoutAt = it[Keys.lockout(id)],
                previousLockoutElapsed = it[Keys.lockoutElapsed(id)],
                previousLockoutBoot = it[Keys.lockoutBoot(id)],
            )
            val attempts = (it[Keys.failed(id)] ?: 0) + 1
            val elapsed = SystemClock.elapsedRealtime()
            it[Keys.failed(id)] = attempts
            it[Keys.lockout(id)] = now
            it[Keys.lockoutElapsed(id)] = elapsed
            it[Keys.lockoutBoot(id)] = bootCount()
        }
        return snapshot
    }

    /**
     * Undo one failed attempt that turned out not to have checked the password (e.g. a damaged
     * file error), preserving post-reboot lockout protection and newer concurrent failures.
     */
    suspend fun cancelFailedAttempt(snapshot: AttemptSnapshot) {
        store.edit {
            val id = snapshot.vaultId
            val current = it[Keys.failed(id)] ?: 0
            if (current <= 0) return@edit
            val next = (current - 1).coerceAtLeast(0)
            if (next == 0) {
                it.remove(Keys.failed(id))
                it.remove(Keys.lockout(id))
                it.remove(Keys.lockoutElapsed(id))
                it.remove(Keys.lockoutBoot(id))
                return@edit
            }
            it[Keys.failed(id)] = next
            // Only roll back timestamps when no newer concurrent failure overwrote them.
            if (it[Keys.lockout(id)] == snapshot.recordedAt) {
                if (snapshot.previousLockoutAt != null) it[Keys.lockout(id)] = snapshot.previousLockoutAt else it.remove(Keys.lockout(id))
                if (snapshot.previousLockoutElapsed != null) it[Keys.lockoutElapsed(id)] = snapshot.previousLockoutElapsed else it.remove(Keys.lockoutElapsed(id))
                if (snapshot.previousLockoutBoot != null) it[Keys.lockoutBoot(id)] = snapshot.previousLockoutBoot else it.remove(Keys.lockoutBoot(id))
            }
        }
    }

    /** Clear the counter after a successful unlock. */
    suspend fun resetFailedAttempts() {
        store.edit {
            val id = it.activeId() ?: return@edit
            it.remove(Keys.failed(id))
            it.remove(Keys.lockout(id))
            it.remove(Keys.lockoutElapsed(id))
            it.remove(Keys.lockoutBoot(id))
        }
    }

    private companion object {
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BYTES = 16
    }
}
