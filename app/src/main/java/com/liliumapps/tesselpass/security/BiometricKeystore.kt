package com.liliumapps.tesselpass.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages the AndroidKeyStore key used to wrap the KeePass password key for biometric unlock.
 *
 * The key requires user authentication (biometric) for every use, so the OS only
 * releases it after a successful [androidx.biometric.BiometricPrompt] backed by a
 * [Cipher] CryptoObject. We therefore hand out an *initialized but unauthenticated*
 * Cipher; the prompt authorizes it, then we finish the crypto op.
 *
 * A vault with a YubiKey uses a second, asymmetric key instead (quick unlock, see
 * [QuickUnlockSession]): an RSA key pair whose public half seals the session's key material
 * without a prompt right after a full unlock, and whose private half, also released only by a
 * BiometricPrompt, opens it. What it seals is kept in memory only.
 */
@Singleton
class BiometricKeystore @Inject constructor() {

    companion object {
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALIAS_PREFIX = "TesselPass_Bio_"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val QUICK_PREFIX = "TesselPass_Quick_"
        private const val QUICK_TRANSFORMATION = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"

        /** OAEP with SHA-256; MGF1 with SHA-1, the only MGF1 digest every Android Keystore accepts. */
        private val OAEP = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)
    }

    private val keyStore: KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    // One key per vault, so enrolling or removing biometrics for one vault leaves the others alone.
    private fun alias(vaultId: String) = ALIAS_PREFIX + vaultId

    fun hasKey(vaultId: String): Boolean = keyStore.containsAlias(alias(vaultId))

    fun deleteKey(vaultId: String) {
        if (keyStore.containsAlias(alias(vaultId))) keyStore.deleteEntry(alias(vaultId))
    }

    /** (Re)create the biometric-gated key. Any existing key (and thus wrapped blobs) is invalidated. */
    fun createKey(vaultId: String) {
        deleteKey(vaultId)
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias(vaultId),
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            // Invalidate the key if new biometrics are enrolled — forces re-setup, prevents
            // an attacker enrolling a fingerprint to bypass the vault.
            .setInvalidatedByBiometricEnrollment(true)
            .build()
        generator.init(spec)
        generator.generateKey()
    }

    private fun getKey(vaultId: String): SecretKey = keyStore.getKey(alias(vaultId), null) as SecretKey

    /** Cipher for encrypting (wrapping) the password key — used right after enabling biometrics. */
    fun encryptCipher(vaultId: String): Cipher = Cipher.getInstance(TRANSFORMATION).apply {
        init(Cipher.ENCRYPT_MODE, getKey(vaultId))
    }

    /** Cipher for decrypting (unwrapping) the password key — must be initialized with the stored IV. */
    fun decryptCipher(vaultId: String, iv: ByteArray): Cipher = Cipher.getInstance(TRANSFORMATION).apply {
        init(Cipher.DECRYPT_MODE, getKey(vaultId), GCMParameterSpec(TAG_BITS, iv))
    }

    // ---- Quick unlock (vaults with a YubiKey) ---------------------------------------

    private fun quickAlias(vaultId: String) = QUICK_PREFIX + vaultId

    fun hasQuickKey(vaultId: String): Boolean = keyStore.containsAlias(quickAlias(vaultId))

    fun deleteQuickKey(vaultId: String) {
        if (keyStore.containsAlias(quickAlias(vaultId))) keyStore.deleteEntry(quickAlias(vaultId))
    }

    /** (Re)create the quick-unlock key pair: decrypting needs a biometric, every time. */
    fun createQuickKey(vaultId: String) {
        deleteQuickKey(vaultId)
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(quickAlias(vaultId), KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(2048)
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .build()
        generator.initialize(spec)
        generator.generateKeyPair()
    }

    /** Seal [data] with the quick-unlock public key (no prompt: the public half needs none). */
    fun sealQuick(vaultId: String, data: ByteArray): ByteArray {
        val certificate = keyStore.getCertificate(quickAlias(vaultId)) ?: error("No quick-unlock key")
        // A plain copy of the public key, so the platform provider (not the Keystore) encrypts.
        val publicKey = KeyFactory.getInstance(certificate.publicKey.algorithm).generatePublic(X509EncodedKeySpec(certificate.publicKey.encoded))
        return Cipher.getInstance(QUICK_TRANSFORMATION).run {
            init(Cipher.ENCRYPT_MODE, publicKey, OAEP)
            doFinal(data)
        }
    }

    /** The cipher BiometricPrompt must authorize to open what [sealQuick] sealed. */
    fun quickDecryptCipher(vaultId: String): Cipher = Cipher.getInstance(QUICK_TRANSFORMATION).apply {
        init(Cipher.DECRYPT_MODE, keyStore.getKey(quickAlias(vaultId), null) as PrivateKey, OAEP)
    }
}
