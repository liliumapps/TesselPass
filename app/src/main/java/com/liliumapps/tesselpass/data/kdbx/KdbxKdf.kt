package com.liliumapps.tesselpass.data.kdbx

import app.keemobile.kotpass.cryptography.format.KdfProvider
import app.keemobile.kotpass.database.header.KdfParameters
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.uiText
import okio.ByteString.Companion.toByteString
import java.security.SecureRandom

/** The database's key-derivation settings are outside what this device can safely run. [text] is shown to the person. */
class UnsupportedKdfException(val text: UiText, message: String) : Exception(message)

/**
 * Key derivation for KDBX files: kotpass's Argon2 / AES-KDF behind limits, so a hostile or
 * desktop-tuned database can't exhaust memory or overflow the engine before the key is checked.
 *
 * New vaults follow KeePassXC's KDBX 4 defaults (Argon2, 2 lanes) with the iteration count
 * calibrated on this device to roughly one second, like KeePassXC's "decryption time"
 * benchmark — but never below a fixed floor, so a slow phone can't produce a vault that is
 * cheaper to attack: 64 MiB and 3 iterations, or 128 MiB where the app's heap allows it.
 * Argon2id is used rather than Argon2d because it resists side channels on shared hardware;
 * KeePassXC reads and writes both.
 */
object KdbxKdf : KdfProvider {

    const val MEMORY_BYTES = 64L * 1024 * 1024
    const val LARGE_MEMORY_BYTES = 128L * 1024 * 1024
    const val PARALLELISM = 2
    const val TARGET_MILLIS = 1_000L
    const val MIN_ITERATIONS = 3L
    const val MAX_DEFAULT_ITERATIONS = 100L

    /** Heap needed before using [LARGE_MEMORY_BYTES]: the KDF's block plus room for the app. */
    private const val LARGE_MEMORY_HEAP = 512L * 1024 * 1024

    private const val ARGON2_VERSION_13 = 0x13
    private const val ARGON2_VERSION_10 = 0x10
    private const val SALT_BYTES = 32
    private const val MAX_ARGON2_MEMORY = 1024L * 1024 * 1024
    private const val MAX_ARGON2_ITERATIONS = 500L
    /** Cap total Argon2 work (memory × iterations <= 8 GiB-passes) against CPU DoS. */
    private const val MAX_ARGON2_WORK_BYTES = 8L * 1024 * 1024 * 1024
    private const val MAX_ARGON2_PARALLELISM = 64
    private const val MAX_AES_ROUNDS = 100_000_000L

    override fun transformKey(kdfParameters: KdfParameters, compositeKey: ByteArray): ByteArray {
        checkSupported(kdfParameters)
        return KotpassInternals.BASE_KDF.transformKey(kdfParameters, compositeKey)
    }

    /** Reject parameters that would overflow kotpass or exceed this process's memory or CPU budget. */
    fun checkSupported(params: KdfParameters) {
        when (params) {
            is KdfParameters.Argon2 -> {
                val memoryLimit = minOf(MAX_ARGON2_MEMORY, Runtime.getRuntime().maxMemory() / 2)
                val memory = params.memory.toLong()
                if (params.memory > MAX_ARGON2_MEMORY.toULong() || memory > memoryLimit) {
                    val neededMib = (params.memory / (1024UL * 1024UL)).toLong()
                    val allowedMib = memoryLimit / (1024 * 1024)
                    throw UnsupportedKdfException(
                        uiText(R.string.kdbx_error_argon2_memory_too_high, neededMib, allowedMib),
                        "Argon2 needs $neededMib MiB, device allows $allowedMib MiB",
                    )
                }
                if (memory < 8L * 1024 * params.parallelism.toLong()) {
                    throw UnsupportedKdfException(uiText(R.string.kdbx_error_argon2_memory_invalid), "Invalid Argon2 memory setting")
                }
                if (params.iterations !in 1UL..MAX_ARGON2_ITERATIONS.toULong()) {
                    throw UnsupportedKdfException(uiText(R.string.kdbx_error_argon2_iterations), "Unsupported Argon2 iteration count")
                }
                if (memory > 0L && params.iterations.toLong() > MAX_ARGON2_WORK_BYTES / memory) {
                    throw UnsupportedKdfException(uiText(R.string.kdbx_error_argon2_iterations), "Argon2 work factor too high")
                }
                if (params.parallelism !in 1U..MAX_ARGON2_PARALLELISM.toUInt()) {
                    throw UnsupportedKdfException(uiText(R.string.kdbx_error_argon2_parallelism), "Unsupported Argon2 parallelism")
                }
                if (params.version.toInt() != ARGON2_VERSION_13 && params.version.toInt() != ARGON2_VERSION_10) {
                    throw UnsupportedKdfException(uiText(R.string.kdbx_error_argon2_version), "Unsupported Argon2 version")
                }
            }
            is KdfParameters.Aes -> {
                if (params.rounds !in 1UL..MAX_AES_ROUNDS.toULong()) {
                    throw UnsupportedKdfException(uiText(R.string.kdbx_error_aes_rounds), "Unsupported AES-KDF round count")
                }
            }
        }
    }

    fun argon2id(
        iterations: Long,
        memoryBytes: Long = MEMORY_BYTES,
        parallelism: Int = PARALLELISM,
        random: SecureRandom = SecureRandom(),
    ): KdfParameters.Argon2 = KdfParameters.Argon2(
        variant = KdfParameters.Argon2.Variant.Argon2id,
        salt = ByteArray(SALT_BYTES).also(random::nextBytes).toByteString(),
        parallelism = parallelism.toUInt(),
        memory = memoryBytes.toULong(),
        iterations = iterations.toULong(),
        version = ARGON2_VERSION_13.toUInt(),
        secretKey = null,
        associatedData = null,
    )

    /** [params] with a new random seed (Argon2 salt or AES-KDF seed) and the same cost. */
    fun withFreshSeed(params: KdfParameters, random: SecureRandom = SecureRandom()): KdfParameters {
        val seed = ByteArray(SALT_BYTES).also(random::nextBytes).toByteString()
        return when (params) {
            is KdfParameters.Argon2 -> params.copy(salt = seed)
            is KdfParameters.Aes -> params.copy(seed = seed)
        }
    }

    /** 128 MiB when this process may use at least 512 MiB of heap, else 64 MiB. */
    fun defaultMemoryBytes(maxHeapBytes: Long = Runtime.getRuntime().maxMemory()): Long =
        if (maxHeapBytes >= LARGE_MEMORY_HEAP) LARGE_MEMORY_BYTES else MEMORY_BYTES

    /** Whether [params] cost at least the floor new vaults get (Argon2, 64 MiB, 3 iterations). */
    fun meetsFloor(params: KdfParameters): Boolean =
        params is KdfParameters.Argon2 &&
            params.memory >= MEMORY_BYTES.toULong() &&
            params.iterations >= MIN_ITERATIONS.toULong()

    internal fun calibratedIterations(elapsedMs: Long, memoryBytes: Long): Long {
        val maxForBudget = minOf(MAX_DEFAULT_ITERATIONS, (MAX_ARGON2_WORK_BYTES / memoryBytes).coerceAtLeast(MIN_ITERATIONS))
        return (TARGET_MILLIS / elapsedMs.coerceAtLeast(1L)).coerceIn(MIN_ITERATIONS, maxForBudget)
    }

    /**
     * Argon2id at [defaultMemoryBytes], with iterations tuned to [TARGET_MILLIS] on this device
     * and never fewer than [MIN_ITERATIONS] or above the supported work-factor budget.
     */
    fun calibrated(random: SecureRandom = SecureRandom()): KdfParameters.Argon2 {
        val memory = defaultMemoryBytes()
        val probe = argon2id(iterations = 1, memoryBytes = memory, random = random)
        val key = ByteArray(32).also(random::nextBytes)
        val started = System.nanoTime()
        transformKey(probe, key).fill(0)
        val elapsedMs = ((System.nanoTime() - started) / 1_000_000).coerceAtLeast(1)
        key.fill(0)
        val iterations = calibratedIterations(elapsedMs, memory)
        return argon2id(iterations = iterations, memoryBytes = memory, random = random)
    }
}
