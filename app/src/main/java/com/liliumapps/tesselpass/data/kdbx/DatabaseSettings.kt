package com.liliumapps.tesselpass.data.kdbx

import app.keemobile.kotpass.cryptography.format.BaseCiphers
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.header.DatabaseHeader
import app.keemobile.kotpass.database.header.KdfParameters
import app.keemobile.kotpass.database.modifiers.modifyContent
import okio.ByteString.Companion.toByteString
import java.security.SecureRandom
import java.time.Instant

enum class DatabaseCipher { AES_256, CHACHA20 }

enum class DatabaseKdfKind { ARGON2ID, ARGON2D, AES_KDF }

/** Editable KDBX header & metadata settings for the open vault. */
data class DatabaseSettingsSnapshot(
    val formatVersion: String,
    val isVer4: Boolean,
    val cipher: DatabaseCipher,
    val kdfKind: DatabaseKdfKind,
    val argon2MemoryMib: Int,
    val argon2Iterations: Long,
    val argon2Parallelism: Int,
    val aesRounds: Long,
    val compressed: Boolean,
    val recycleBinEnabled: Boolean,
    val historyMaxItems: Int,
    val historyMaxSizeMb: Int,
    val defaultUsername: String,
    val description: String,
)

/** Reads and applies KDBX cipher, KDF, compression, recycle bin, history, and metadata settings. */
object DatabaseSettings {

    private const val MB = 1024 * 1024

    /** The most whole MB a KDBX file can hold here (a 32-bit byte count). */
    const val MAX_HISTORY_MB = Int.MAX_VALUE / MB

    private const val AES_ROUNDS_FLOOR = 1_000_000L

    fun read(database: KeePassDatabase): DatabaseSettingsSnapshot {
        val header = database.header
        val meta = database.content.meta
        val version = "KDBX ${header.version.major}.${header.version.minor}"
        val cipher = if (header.cipherId == BaseCiphers.ChaCha20.uuid) DatabaseCipher.CHACHA20 else DatabaseCipher.AES_256
        val compressed = header.compression == DatabaseHeader.Compression.GZip
        val isVer4 = database is KeePassDatabase.Ver4x
        var kdfKind = DatabaseKdfKind.ARGON2ID
        var memMib = 64
        var iters = 3L
        var parallel = 2
        var aesRounds = AES_ROUNDS_FLOOR

        if (database is KeePassDatabase.Ver4x) {
            when (val kdf = database.header.kdfParameters) {
                is KdfParameters.Argon2 -> {
                    kdfKind = if (kdf.variant == KdfParameters.Argon2.Variant.Argon2d) DatabaseKdfKind.ARGON2D else DatabaseKdfKind.ARGON2ID
                    memMib = (kdf.memory / MB.toULong()).toInt().coerceAtLeast(1)
                    iters = kdf.iterations.toLong().coerceAtLeast(1L)
                    parallel = kdf.parallelism.toInt().coerceAtLeast(1)
                }
                is KdfParameters.Aes -> {
                    kdfKind = DatabaseKdfKind.AES_KDF
                    aesRounds = kdf.rounds.toLong().coerceAtLeast(1L)
                }
            }
        } else if (database is KeePassDatabase.Ver3x) {
            kdfKind = DatabaseKdfKind.AES_KDF
            aesRounds = database.header.transformRounds.toLong().coerceAtLeast(1L)
        }

        val maxSizeMb = if (meta.historyMaxSize < 0) -1 else meta.historyMaxSize / MB
        return DatabaseSettingsSnapshot(
            formatVersion = version,
            isVer4 = isVer4,
            cipher = cipher,
            kdfKind = kdfKind,
            argon2MemoryMib = memMib,
            argon2Iterations = iters,
            argon2Parallelism = parallel,
            aesRounds = aesRounds,
            compressed = compressed,
            recycleBinEnabled = meta.recycleBinEnabled,
            historyMaxItems = meta.historyMaxItems,
            historyMaxSizeMb = maxSizeMb,
            defaultUsername = meta.defaultUser,
            description = meta.description,
        )
    }

    /**
     * Build a [KdfParameters] from [snapshot]; throws [UnsupportedKdfException] for values this
     * device can't use. Values are never adjusted quietly: what was typed is what is saved.
     */
    fun buildKdf(snapshot: DatabaseSettingsSnapshot, random: SecureRandom = SecureRandom()): KdfParameters {
        val salt = ByteArray(32).also(random::nextBytes).toByteString()
        val params = when (snapshot.kdfKind) {
            DatabaseKdfKind.ARGON2ID, DatabaseKdfKind.ARGON2D -> KdfParameters.Argon2(
                variant = if (snapshot.kdfKind == DatabaseKdfKind.ARGON2D) {
                    KdfParameters.Argon2.Variant.Argon2d
                } else {
                    KdfParameters.Argon2.Variant.Argon2id
                },
                salt = salt,
                parallelism = snapshot.argon2Parallelism.coerceAtLeast(0).toUInt(),
                memory = (snapshot.argon2MemoryMib.coerceAtLeast(0).toLong() * MB).toULong(),
                iterations = snapshot.argon2Iterations.coerceAtLeast(0L).toULong(),
                version = 0x13u,
                secretKey = null,
                associatedData = null,
            )
            DatabaseKdfKind.AES_KDF -> KdfParameters.Aes(
                rounds = snapshot.aesRounds.coerceAtLeast(0L).toULong(),
                seed = salt,
            )
        }
        KdbxKdf.checkSupported(params)
        return params
    }

    /** Whether [edited] asks for another key derivation than [original]. */
    fun kdfChanged(original: DatabaseSettingsSnapshot, edited: DatabaseSettingsSnapshot): Boolean =
        original.kdfKind != edited.kdfKind || when (edited.kdfKind) {
            DatabaseKdfKind.AES_KDF -> original.aesRounds != edited.aesRounds
            DatabaseKdfKind.ARGON2ID, DatabaseKdfKind.ARGON2D ->
                original.argon2MemoryMib != edited.argon2MemoryMib ||
                    original.argon2Iterations != edited.argon2Iterations ||
                    original.argon2Parallelism != edited.argon2Parallelism
        }

    /** Whether [snapshot]'s key derivation costs an attacker less than what new vaults get. */
    fun isWeak(snapshot: DatabaseSettingsSnapshot): Boolean = when (snapshot.kdfKind) {
        DatabaseKdfKind.AES_KDF -> snapshot.aesRounds < AES_ROUNDS_FLOOR
        DatabaseKdfKind.ARGON2ID, DatabaseKdfKind.ARGON2D ->
            snapshot.argon2MemoryMib.toLong() * MB < KdbxKdf.MEMORY_BYTES || snapshot.argon2Iterations < KdbxKdf.MIN_ITERATIONS
    }

    /** Measure how many milliseconds [snapshot]'s KDF takes on this device. */
    fun benchmarkMillis(snapshot: DatabaseSettingsSnapshot): Long {
        val params = buildKdf(snapshot)
        val probeKey = ByteArray(32).also(SecureRandom()::nextBytes)
        return try {
            val start = System.nanoTime()
            KdbxKdf.transformKey(params, probeKey).fill(0)
            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        } finally {
            probeKey.fill(0)
        }
    }

    fun apply(
        database: KeePassDatabase,
        snapshot: DatabaseSettingsSnapshot,
        allowKdfChange: Boolean,
        now: Instant,
    ): KeePassDatabase {
        val cipherUuid = if (snapshot.cipher == DatabaseCipher.CHACHA20) BaseCiphers.ChaCha20.uuid else BaseCiphers.Aes.uuid
        val compression = if (snapshot.compressed) DatabaseHeader.Compression.GZip else DatabaseHeader.Compression.None
        val historyMaxItems = snapshot.historyMaxItems.coerceAtLeast(-1)
        // Shown in whole MB: an untouched limit (below 1 MB, or not a whole number) stays as it is.
        val historyMaxSize = when {
            snapshot.historyMaxSizeMb == read(database).historyMaxSizeMb -> database.content.meta.historyMaxSize
            snapshot.historyMaxSizeMb < 0 -> -1
            else -> snapshot.historyMaxSizeMb.coerceAtMost(MAX_HISTORY_MB) * MB
        }
        val defaultUser = snapshot.defaultUsername.trim()
        val description = snapshot.description.trim()

        var updated = database.modifyContent {
            copy(
                meta = meta.copy(
                    recycleBinEnabled = snapshot.recycleBinEnabled,
                    recycleBinChanged = if (meta.recycleBinEnabled != snapshot.recycleBinEnabled) now else meta.recycleBinChanged,
                    historyMaxItems = historyMaxItems,
                    historyMaxSize = historyMaxSize,
                    defaultUser = defaultUser,
                    defaultUserChanged = if (meta.defaultUser != defaultUser) now else meta.defaultUserChanged,
                    description = description,
                    descriptionChanged = if (meta.description != description) now else meta.descriptionChanged,
                    settingsChanged = now,
                ),
            )
        }
        if (updated is KeePassDatabase.Ver4x) {
            // Untouched settings keep the file's exact parameters, whatever app wrote them.
            val nextKdf = if (allowKdfChange && kdfChanged(read(database), snapshot)) buildKdf(snapshot) else updated.header.kdfParameters
            updated = updated.copy(
                header = updated.header.copy(
                    cipherId = cipherUuid,
                    compression = compression,
                    kdfParameters = nextKdf,
                ),
            )
        }
        return updated
    }
}
