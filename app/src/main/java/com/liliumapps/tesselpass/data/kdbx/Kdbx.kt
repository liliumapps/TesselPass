package com.liliumapps.tesselpass.data.kdbx

import app.keemobile.kotpass.cryptography.EncryptedValue
import app.keemobile.kotpass.cryptography.format.BaseCiphers
import app.keemobile.kotpass.cryptography.format.KdfProvider
import app.keemobile.kotpass.database.Credentials
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.decode
import app.keemobile.kotpass.database.encode
import app.keemobile.kotpass.database.modifiers.modifyContent
import app.keemobile.kotpass.database.header.DatabaseHeader
import app.keemobile.kotpass.database.header.DatabaseInnerHeader
import app.keemobile.kotpass.database.header.KdfParameters
import app.keemobile.kotpass.database.modifiers.binaries
import app.keemobile.kotpass.database.modifiers.regenerateVectors
import app.keemobile.kotpass.models.FormatVersion
import app.keemobile.kotpass.errors.CryptoError
import app.keemobile.kotpass.errors.FormatError
import app.keemobile.kotpass.models.Meta
import app.keemobile.kotpass.models.TimeData
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.LocalizedException
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.uiText
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant

/**
 * Reads and writes KeePass KDBX databases the way KeePassXC does.
 *
 * The master key is the KeePass composite key: `SHA-256(passwordKey || keyFileKey)`, where the
 * password key is `SHA-256(UTF-8(password))` and the key file part is present only when the
 * database uses a key file. The vault keeps these 32-byte keys as its credential, never the
 * password itself, so biometric unlock and re-keying work without it.
 *
 * A YubiKey (HMAC-SHA1 challenge-response, see [KdbxChallenge]) adds its 32-byte challenge result
 * after them, as KeePassXC does for KDBX 4: `SHA-256(passwordKey || keyFileKey || result)`.
 */
object Kdbx {

    const val MAX_PASSWORD_CHARS = 1_024
    const val MAX_FILE_BYTES = 128 * 1024 * 1024
    const val PASSWORD_KEY_BYTES = 32

    private const val GENERATOR = "Tessel Pass"
    private const val DATABASE_NAME = "Tessel Pass"

    sealed interface OpenResult {
        data class Success(val database: KeePassDatabase) : OpenResult
        data object WrongPassword : OpenResult
        /** Not a readable KDBX file, or its integrity checks failed before the key was tried. */
        data class Damaged(val text: UiText) : OpenResult
        data class Unsupported(val text: UiText) : OpenResult
    }

    /** The KeePass password key, SHA-256 of the UTF-8 password. */
    fun passwordKey(password: CharArray): ByteArray {
        require(password.isNotEmpty() && password.size <= MAX_PASSWORD_CHARS) { "invalid password length" }
        val encoded = Charsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(password))
        val bytes = ByteArray(encoded.remaining())
        encoded.get(bytes)
        if (encoded.hasArray()) encoded.array().fill(0)
        return try {
            MessageDigest.getInstance("SHA-256").digest(bytes)
        } finally {
            bytes.fill(0)
        }
    }

    /**
     * Credentials from the password key and, if the database uses one, the key file's key.
     * kotpass only builds password-plus-key-file credentials from the raw password, which we
     * don't keep, so its private constructor is used directly; KdbxKeyFileTest checks the result
     * matches kotpass's own `Credentials.from(password, keyFile)`.
     */
    fun credentials(passwordKey: ByteArray?, keyFileKey: ByteArray? = null, challengeResult: ByteArray? = null): Credentials {
        require(passwordKey != null || keyFileKey != null || challengeResult != null) { "no credentials" }
        require(passwordKey == null || passwordKey.size == PASSWORD_KEY_BYTES) { "invalid password key" }
        require(keyFileKey == null || keyFileKey.size == PASSWORD_KEY_BYTES) { "invalid key file key" }
        require(challengeResult == null || challengeResult.size == KdbxChallenge.RESULT_BYTES) { "invalid challenge result" }
        // kotpass hashes passphrase || key, so a challenge result appended to the key part lands
        // where KeePassXC's CompositeKey::rawKey puts it: after the password and key file.
        val keyPart = when {
            challengeResult == null -> keyFileKey?.copyOf()
            keyFileKey == null -> challengeResult.copyOf()
            else -> keyFileKey + challengeResult
        }
        return try {
            credentialsConstructor.newInstance(
                passwordKey?.let { EncryptedValue.fromBinary(it.copyOf()) },
                keyPart?.let { EncryptedValue.fromBinary(it.copyOf()) },
            )
        } finally {
            keyPart?.fill(0)
        }
    }

    /**
     * The password key, or null for an empty password when a key file is given: KeePass leaves
     * the password out of the composite key entirely in that case (a key-file-only database).
     */
    fun passwordKeyOrNull(password: CharArray, hasKeyFile: Boolean): ByteArray? =
        if (password.isEmpty() && hasKeyFile) null else passwordKey(password)

    private val credentialsConstructor by lazy {
        Credentials::class.java
            .getDeclaredConstructor(EncryptedValue::class.java, EncryptedValue::class.java)
            .apply { isAccessible = true }
    }

    /** The password key held by [credentials], or null for a key-file-only database. */
    fun passwordKeyOf(credentials: Credentials): ByteArray? = credentials.passphrase?.getBinary()

    /**
     * The key file's key held by [credentials], or null for a password-only database. With
     * [withChallenge] (the credentials were built with a challenge result), the result is left out.
     */
    fun keyFileKeyOf(credentials: Credentials, withChallenge: Boolean = false): ByteArray? {
        val key = credentials.key?.getBinary() ?: return null
        if (!withChallenge) return key
        return try {
            if (key.size == PASSWORD_KEY_BYTES + KdbxChallenge.RESULT_BYTES) key.copyOf(PASSWORD_KEY_BYTES) else null
        } finally {
            key.fill(0)
        }
    }

    /** The challenge result held by [credentials] that were built with one. */
    fun challengeResultOf(credentials: Credentials): ByteArray? {
        val key = credentials.key?.getBinary() ?: return null
        return try {
            if (key.size >= KdbxChallenge.RESULT_BYTES) key.copyOfRange(key.size - KdbxChallenge.RESULT_BYTES, key.size) else null
        } finally {
            key.fill(0)
        }
    }

    /**
     * The 32-byte key a key file contributes, parsed as KeePass does: an XML key file (v1 or
     * the KeePassXC .keyx v2 format), 32 raw bytes, 64 hex characters, or else the SHA-256 of
     * the whole file.
     */
    fun keyFileKey(keyFile: ByteArray): ByteArray {
        val copy = keyFile.copyOf()
        return try {
            requireNotNull(Credentials.from(copy).key).getBinary()
        } finally {
            copy.fill(0)
        }
    }

    /** A new KeePassXC-style XML v2 key file (.keyx) holding 32 random bytes. */
    fun newKeyFile(random: java.security.SecureRandom = java.security.SecureRandom()): ByteArray {
        val key = ByteArray(PASSWORD_KEY_BYTES).also(random::nextBytes)
        return try {
            Credentials.createKeyfile(key).toByteArray(Charsets.UTF_8)
        } finally {
            key.fill(0)
        }
    }

    /**
     * An empty KDBX 4.1 database: AES-256, GZip, ChaCha20 inner stream, the given KDF. Tessel Pass
     * keeps no scroll state, so LastTopVisibleGroup is the root, as the KDBX spec asks.
     */
    fun newDatabase(credentials: Credentials, kdf: KdfParameters, now: Instant = Instant.now()): KeePassDatabase {
        val meta = Meta(
            generator = GENERATOR,
            name = DATABASE_NAME,
            nameChanged = now,
            settingsChanged = now,
            descriptionChanged = now,
            defaultUserChanged = now,
            masterKeyChanged = now,
            recycleBinEnabled = true,
        )
        val created = KeePassDatabase.Ver4x.create(DATABASE_NAME, meta, credentials)
        return created.copy(header = created.header.copy(kdfParameters = kdf))
            .modifyContent { copy(meta = this.meta.copy(lastTopVisibleGroup = group.uuid)) }
    }

    /**
     * Raise a KDBX 4 database's key derivation to [KdbxKdf.calibrated] if it is below the floor.
     * KDBX 3.1 files only support AES-KDF and are left as they are.
     */
    fun withKdfFloor(database: KeePassDatabase, now: Instant = Instant.now()): KeePassDatabase =
        if (database is KeePassDatabase.Ver4x && !KdbxKdf.meetsFloor(database.header.kdfParameters)) {
            withKdf(database, KdbxKdf.calibrated(), now)
        } else {
            database
        }

    /** [database] using [kdf]; a change is a settings change, so SettingsChanged becomes [now]. */
    fun withKdf(database: KeePassDatabase.Ver4x, kdf: KdfParameters, now: Instant): KeePassDatabase.Ver4x {
        if (database.header.kdfParameters == kdf) return database
        return database.copy(
            header = database.header.copy(kdfParameters = kdf),
            content = database.content.copy(meta = database.content.meta.copy(settingsChanged = now)),
        )
    }

    /** KDBX 4.1, the version Tessel Pass writes. */
    val LATEST_VERSION = FormatVersion(4, 1)

    /** Whether [database] is a KDBX 3.1 file, which becomes KDBX 4 when saved (the person is told first). */
    fun isLegacyFormat(database: KeePassDatabase): Boolean = database is KeePassDatabase.Ver3x

    /**
     * [database] as KDBX 4.1, keeping all its content (groups, entries and their history,
     * attachments, custom data and icons, deleted objects, meta). A KDBX 3.1 database gets a new
     * KDBX 4 header like [newDatabase]'s (AES-256, GZip, ChaCha20 inner stream) with [kdf]
     * (Argon2id, see [KdbxKdf.calibrated]); its attachments move from Meta into the inner header,
     * and SettingsChanged becomes [now]. A KDBX 4.0 database only gets the newer version number,
     * so 4.1 data such as PreviousParentGroup and QualityCheck is written. Others are unchanged.
     */
    fun withLatestFormat(
        database: KeePassDatabase,
        now: Instant,
        kdf: () -> KdfParameters = KdbxKdf::calibrated,
    ): KeePassDatabase = when (database) {
        is KeePassDatabase.Ver3x -> {
            val random = SecureRandom()
            val binaries = database.binaries
            KeePassDatabase.Ver4x(
                credentials = database.credentials,
                header = DatabaseHeader.Ver4x.create(random).copy(version = LATEST_VERSION, kdfParameters = kdf()),
                content = database.content.copy(
                    meta = database.content.meta.copy(binaries = emptyMap(), headerHash = null, settingsChanged = now),
                ),
                innerHeader = DatabaseInnerHeader.create(random).copy(binaries = binaries),
            )
        }
        is KeePassDatabase.Ver4x -> if (isBeforeLatest(database.header.version)) {
            database.copy(header = database.header.copy(version = LATEST_VERSION))
        } else {
            database
        }
    }

    private fun isBeforeLatest(version: FormatVersion): Boolean =
        version.major < LATEST_VERSION.major ||
            (version.major == LATEST_VERSION.major && version.minor < LATEST_VERSION.minor)

    /**
     * The database with its KDBX name (shown by KeePassXC) and root group named [name], recording
     * the change in NameChanged and the root group's LastModificationTime.
     */
    fun withDatabaseName(database: KeePassDatabase, name: String, now: Instant = Instant.now()): KeePassDatabase =
        database.modifyContent {
            copy(
                meta = meta.copy(name = name, nameChanged = now),
                group = group.copy(
                    name = name,
                    times = (group.times ?: TimeData.create(now)).copy(lastModificationTime = now),
                ),
            )
        }

    fun withCredentials(database: KeePassDatabase, credentials: Credentials, now: Instant): KeePassDatabase {
        val meta = database.content.meta.copy(masterKeyChanged = now)
        val content = database.content.copy(meta = meta)
        return when (database) {
            is KeePassDatabase.Ver3x -> database.copy(credentials = credentials, content = content)
            is KeePassDatabase.Ver4x -> database.copy(credentials = credentials, content = content)
        }
    }

    fun open(input: InputStream, credentials: Credentials): OpenResult = decodeWith(input, credentials, KdbxKdf)

    private fun decodeWith(input: InputStream, credentials: Credentials, kdf: KdfProvider): OpenResult = try {
        OpenResult.Success(KeePassDatabase.decode(input, credentials, kdfProvider = kdf))
    } catch (_: CryptoError.InvalidKey) {
        OpenResult.WrongPassword
    } catch (e: UnsupportedKdfException) {
        OpenResult.Unsupported(e.text)
    } catch (_: FormatError.UnknownFormat) {
        OpenResult.Damaged(uiText(R.string.kdbx_error_not_keepass))
    } catch (_: FormatError.UnsupportedVersion) {
        OpenResult.Unsupported(uiText(R.string.kdbx_error_unsupported_version))
    } catch (_: OutOfMemoryError) {
        OpenResult.Unsupported(uiText(R.string.kdbx_error_too_large_to_open))
    } catch (_: StackOverflowError) {
        // Nesting deep enough to exhaust the stack: a crafted file, not a vault.
        OpenResult.Damaged(uiText(R.string.kdbx_error_damaged))
    } catch (_: Exception) {
        OpenResult.Damaged(uiText(R.string.kdbx_error_damaged))
    }

    fun open(bytes: ByteArray, credentials: Credentials): OpenResult =
        open(bytes.inputStream(), credentials)

    /**
     * Open a database protected by a hardware key whose response to the file's seed
     * ([KdbxChallenge.seedOf]) gave [challengeResult]: in the composite key for KDBX 4, in the
     * final key for KDBX 3.1. A KDBX 3.1 result is returned with credentials that don't hold it.
     */
    fun open(bytes: ByteArray, passwordKey: ByteArray?, keyFileKey: ByteArray?, challengeResult: ByteArray?): OpenResult {
        if (challengeResult == null) return open(bytes, credentials(passwordKey, keyFileKey))
        val legacy = try {
            KdbxChallenge.seedOf(bytes).legacy
        } catch (_: KdbxChallenge.InvalidHeaderException) {
            return OpenResult.Damaged(uiText(R.string.kdbx_error_not_keepass))
        }
        if (!legacy) return open(bytes, credentials(passwordKey, keyFileKey, challengeResult))
        // KeePassXC's KDBX 3.1 composite key never holds the response, so it needs another key part.
        if (passwordKey == null && keyFileKey == null) return OpenResult.Unsupported(uiText(R.string.kdbx_error_legacy_yubikey_only))
        return decodeWith(bytes.inputStream(), credentials(passwordKey, keyFileKey), KdbxChallenge.LegacyKdf(challengeResult))
    }

    /**
     * Encode with fresh seeds, IV and KDF salt (as KeePassXC does on every save), after the
     * save-time [maintenance].
     *
     * With [keepKdfSeed] (a KDBX 4 vault protected by a YubiKey), the master seed, IV and inner
     * stream key are still fresh but the KDF seed is kept. The hardware key is challenged with that
     * seed, so keeping it keeps the response held in memory valid: Tessel Pass saves after every
     * change and would otherwise need the key each time. (KeePassXC changes the seed on every save
     * and challenges the key again; either way the file opens in both.) Anything that changes the
     * key derivation re-keys the vault with a new response instead (see VaultCrypto).
     */
    fun encode(database: KeePassDatabase, now: Instant = Instant.now(), keepKdfSeed: Boolean = false): ByteArray {
        val output = ByteArrayOutputStream()
        encode(database, output, now, keepKdfSeed)
        return output.toByteArray()
    }

    fun encode(database: KeePassDatabase, output: OutputStream, now: Instant = Instant.now(), keepKdfSeed: Boolean = false) {
        val maintained = maintenance(database, now)
        if (!keepKdfSeed) {
            maintained.encode(output, kdfProvider = KdbxKdf)
            return
        }
        check(maintained is KeePassDatabase.Ver4x) { "Only a KDBX 4 vault keeps its KDF seed" }
        val fresh = maintained.regenerateVectors(SecureRandom(), BaseCiphers.entries) as KeePassDatabase.Ver4x
        val kept = fresh.copy(header = fresh.header.copy(kdfParameters = maintained.header.kdfParameters))
        KotpassInternals.encodeAsIs(kept, output, KdbxKdf)
    }

    /**
     * Tidying applied whenever the vault is written: DeletedObjects older than Meta's
     * MaintenanceHistoryDays are dropped (the spec asks for deletion records to be cleaned up;
     * 0 keeps them all, since dropping every record would let other copies bring deleted items
     * back), and a missing LastTopVisibleGroup points to the root. History isn't pruned by age.
     */
    fun maintenance(database: KeePassDatabase, now: Instant): KeePassDatabase {
        // KDBX 4.0 is written as 4.1; 3.1 is converted earlier, when the vault is saved (VaultCrypto).
        if (database is KeePassDatabase.Ver4x && isBeforeLatest(database.header.version)) {
            return maintenance(withLatestFormat(database, now), now)
        }
        val content = database.content
        val days = content.meta.maintenanceHistoryDays.toLong()
        // Clamped, so a huge value (such as -1 read as unsigned) can't overflow.
        val cutoff = if (days > 0) now.minus(Duration.ofDays(days.coerceAtMost(MAX_MAINTENANCE_DAYS))) else null
        val kept = if (cutoff == null) content.deletedObjects else content.deletedObjects.filter { !it.deletionTime.isBefore(cutoff) }
        val needsTop = content.meta.lastTopVisibleGroup == null
        if (kept.size == content.deletedObjects.size && !needsTop) return database
        return database.modifyContent {
            copy(
                deletedObjects = kept,
                meta = if (needsTop) meta.copy(lastTopVisibleGroup = group.uuid) else meta,
            )
        }
    }

    /** About 100 years; longer ages are treated as this. */
    private const val MAX_MAINTENANCE_DAYS = 36_500L

    /** Whether [bytes] start like a KeePass 2 (KDBX) file: the two signature words, little-endian. */
    fun looksLikeKdbx(bytes: ByteArray): Boolean =
        bytes.size >= KDBX_SIGNATURE.size && KDBX_SIGNATURE.indices.all { bytes[it] == KDBX_SIGNATURE[it] }

    private val KDBX_SIGNATURE = byteArrayOf(0x03, 0xD9.toByte(), 0xA2.toByte(), 0x9A.toByte(), 0x67, 0xFB.toByte(), 0x4B, 0xB5.toByte())

    /** Read at most [MAX_FILE_BYTES] from [input]. */
    fun readLimited(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_FILE_BYTES) throw LocalizedException(uiText(R.string.kdbx_error_file_too_large), "The database file is too large")
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }
}
