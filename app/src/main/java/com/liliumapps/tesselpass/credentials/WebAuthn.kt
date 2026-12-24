package com.liliumapps.tesselpass.credentials

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.UUID

/**
 * The WebAuthn pieces a passkey provider builds itself (Web Authentication Level 3): request
 * parsing, authenticator data, COSE keys, the `none` attestation object, client data and the
 * response JSON Credential Manager hands back to the app or browser. Plain JDK and `org.json`,
 * so it's unit-tested on the JVM.
 */
object WebAuthn {

    /**
     * Tessel Pass's AAGUID, generated once (a random UUID, 2026-11-01) and fixed for good: sites
     * use it to name the provider a passkey lives in ("Tessel Pass" rather than "unknown").
     * Register it with the passkey-provider AAGUID lists when Tessel Pass is published.
     */
    val AAGUID: UUID = UUID.fromString("d2a9b18b-337a-4dba-8c83-4e9a9db707d3")

    /** COSE algorithm ES256 (ECDSA P-256 with SHA-256), the only one Tessel Pass creates. */
    const val ES256 = -7
    const val RS256 = -257
    const val EDDSA = -8

    // Authenticator data flags.
    const val FLAG_UP = 0x01
    const val FLAG_UV = 0x04
    const val FLAG_BE = 0x08
    const val FLAG_BS = 0x10
    const val FLAG_AT = 0x40

    const val PUBLIC_KEY = "public-key"
    private const val CREDENTIAL_ID_BYTES = 32

    /** Placeholder base64url `clientDataJSON` sent when a privileged browser supplies `clientDataHash`. */
    val CLIENT_DATA_PLACEHOLDER: String = Base64.getUrlEncoder().withoutPadding().encodeToString("<placeholder>".toByteArray(Charsets.UTF_8))

    /** Raised for a request Tessel Pass refuses; [reason] says which WebAuthn error it maps to. */
    class Refused(val reason: Reason, message: String) : Exception(message)

    enum class Reason {
        /** `NotSupportedError`: no algorithm we can create (ES256) is allowed. */
        NOT_SUPPORTED,
        /** `InvalidStateError`: a passkey from `excludeCredentials` is already here. */
        EXCLUDED,
        /** `SecurityError`: the RP ID doesn't belong to the caller's origin. */
        SECURITY,
        /** The request is malformed. */
        INVALID,
    }

    // ---- Requests -------------------------------------------------------------------------

    /** `PublicKeyCredentialCreationOptionsJSON`, as much of it as Tessel Pass uses. */
    data class CreateOptions(
        val rpId: String?,
        val rpName: String,
        /** `user.id`, base64url without padding. */
        val userId: String,
        val userName: String,
        val userDisplayName: String,
        /** The challenge, base64url without padding. */
        val challenge: String,
        /** `pubKeyCredParams` algorithms; empty means the WebAuthn default unless [hasExplicitAlgorithms]. */
        val algorithms: List<Int>,
        val excludeCredentials: List<ByteArray>,
        val residentKey: String?,
        val userVerification: String,
        val credProps: Boolean,
        /** True when `pubKeyCredParams` was present and non-empty in JSON (prevents failing open). */
        val hasExplicitAlgorithms: Boolean = false,
    ) {
        /** ES256 is allowed: listed, or no algorithm list was given. */
        val allowsEs256: Boolean get() = (!hasExplicitAlgorithms && algorithms.isEmpty()) || ES256 in algorithms
    }

    /** `PublicKeyCredentialRequestOptionsJSON`, as much of it as Tessel Pass uses. */
    data class GetOptions(
        val rpId: String?,
        val challenge: String,
        val allowCredentials: List<ByteArray>,
        val userVerification: String,
        /** True when `allowCredentials` was present and non-empty in JSON (prevents failing open). */
        val hasAllowCredentials: Boolean = false,
    )

    /** AOSP-safe `optString`: returns null instead of literal `"null"` when the JSON value is `null`. */
    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key)

    fun parseCreate(json: String): CreateOptions {
        val root = JSONObject(json)
        val rp = root.optJSONObject("rp") ?: throw Refused(Reason.INVALID, "No rp")
        val user = root.optJSONObject("user") ?: throw Refused(Reason.INVALID, "No user")
        val userId = b64decode(user.optStringOrNull("id")) ?: throw Refused(Reason.INVALID, "No user.id")
        if (userId.size !in 1..64) throw Refused(Reason.INVALID, "user.id must be 1 to 64 bytes")
        val challenge = b64decode(root.optStringOrNull("challenge")) ?: throw Refused(Reason.INVALID, "No challenge")
        val rawParams = root.optJSONArray("pubKeyCredParams")
        val hasExplicitAlgorithms = rawParams != null && rawParams.length() > 0
        val algorithms = rawParams.objects()
            .filter { (it.optStringOrNull("type") ?: PUBLIC_KEY) == PUBLIC_KEY && it.has("alg") && !it.isNull("alg") }
            .map { it.optInt("alg") }
        val selection = root.optJSONObject("authenticatorSelection")
        val residentKey = selection?.optStringOrNull("residentKey")?.takeIf { it.isNotEmpty() }
            ?: if (selection?.optBoolean("requireResidentKey") == true) "required" else null
        val rpId = rp.optStringOrNull("id")?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()
        val rpName = rp.optStringOrNull("name")?.takeIf { it.isNotBlank() } ?: rpId.orEmpty()
        return CreateOptions(
            rpId = rpId,
            rpName = rpName,
            userId = b64(userId),
            userName = user.optStringOrNull("name").orEmpty(),
            userDisplayName = user.optStringOrNull("displayName").orEmpty(),
            challenge = b64(challenge),
            algorithms = algorithms,
            excludeCredentials = credentialIds(root.optJSONArray("excludeCredentials")),
            residentKey = residentKey,
            userVerification = selection?.optStringOrNull("userVerification")?.takeIf { it.isNotEmpty() } ?: "preferred",
            credProps = root.optJSONObject("extensions")?.optBoolean("credProps") == true,
            hasExplicitAlgorithms = hasExplicitAlgorithms,
        )
    }

    fun parseGet(json: String): GetOptions {
        val root = JSONObject(json)
        val challenge = b64decode(root.optStringOrNull("challenge")) ?: throw Refused(Reason.INVALID, "No challenge")
        val rawAllow = root.optJSONArray("allowCredentials")
        return GetOptions(
            rpId = root.optStringOrNull("rpId")?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(),
            challenge = b64(challenge),
            allowCredentials = credentialIds(rawAllow),
            userVerification = root.optStringOrNull("userVerification")?.takeIf { it.isNotEmpty() } ?: "preferred",
            hasAllowCredentials = rawAllow != null && rawAllow.length() > 0,
        )
    }

    /** The IDs of `public-key` descriptors in [list]. */
    private fun credentialIds(list: JSONArray?): List<ByteArray> =
        list.objects()
            .filter { (it.optStringOrNull("type") ?: PUBLIC_KEY) == PUBLIC_KEY }
            .mapNotNull { b64decode(it.optStringOrNull("id")) }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    // ---- Authenticator data -----------------------------------------------------------------

    /** `rpIdHash || flags || signCount` and, when given, the attested credential data. */
    fun authenticatorData(rpId: String, flags: Int, signCount: Int = 0, attestedCredentialData: ByteArray? = null): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(sha256(rpId.toByteArray(Charsets.UTF_8)))
        out.write(flags or (if (attestedCredentialData != null) FLAG_AT else 0))
        out.write(ByteBuffer.allocate(4).putInt(signCount).array())
        attestedCredentialData?.let(out::write)
        return out.toByteArray()
    }

    /** `aaguid || credentialIdLength (2 bytes) || credentialId || credentialPublicKey (COSE)`. */
    fun attestedCredentialData(credentialId: ByteArray, coseKey: ByteArray, aaguid: UUID = AAGUID): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(ByteBuffer.allocate(16).putLong(aaguid.mostSignificantBits).putLong(aaguid.leastSignificantBits).array())
        out.write(credentialId.size shr 8)
        out.write(credentialId.size and 0xff)
        out.write(credentialId)
        out.write(coseKey)
        return out.toByteArray()
    }

    /** The COSE_Key of a P-256 public key: kty EC2, alg ES256, crv P-256, x, y. */
    fun coseKey(key: ECPublicKey): ByteArray = Cbor.encode(
        mapOf(
            1 to 2,
            3 to ES256,
            -1 to 1,
            -2 to fixed32(key.w.affineX),
            -3 to fixed32(key.w.affineY),
        ),
    )

    /** A `none` attestation object: `{fmt: "none", attStmt: {}, authData}`. */
    fun attestationObject(authenticatorData: ByteArray): ByteArray =
        Cbor.encode(mapOf("fmt" to "none", "attStmt" to emptyMap<String, Any>(), "authData" to authenticatorData))

    // ---- Client data ------------------------------------------------------------------------

    /**
     * `clientDataJSON` in the spec's serialisation order. [packageName] is added for native apps,
     * as Android's own providers do.
     */
    fun clientDataJson(type: String, challenge: String, origin: String, packageName: String? = null): ByteArray {
        val json = buildString {
            append("{\"type\":").append(quote(type))
            append(",\"challenge\":").append(quote(challenge))
            append(",\"origin\":").append(quote(origin))
            append(",\"crossOrigin\":false")
            if (packageName != null) append(",\"androidPackageName\":").append(quote(packageName))
            append('}')
        }
        return json.toByteArray(Charsets.UTF_8)
    }

    private fun quote(value: String): String = buildString {
        append('"')
        for (c in value) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c < ' ' -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
        }
        append('"')
    }

    // ---- Registration and assertion ---------------------------------------------------------

    /** A new passkey: what is stored, and the response for the caller. */
    data class Registration(
        val credentialId: ByteArray,
        val privateKeyPem: String,
        val responseJson: String,
    )

    /**
     * Refuses a creation Tessel Pass can't do: no ES256 in `pubKeyCredParams`, or a credential
     * from `excludeCredentials` already stored here ([excluded]). `residentKey` and
     * `userVerification` need no check: every Tessel Pass passkey is discoverable and every use
     * verifies the user.
     */
    fun checkCreate(options: CreateOptions, excluded: (ByteArray) -> Boolean) {
        if (!options.allowsEs256) throw Refused(Reason.NOT_SUPPORTED, "Tessel Pass creates ES256 passkeys only")
        if (options.excludeCredentials.any(excluded)) throw Refused(Reason.EXCLUDED, "A passkey for this account is already in Tessel Pass")
    }

    /**
     * Creates an ES256 passkey for [options] at [rpId] (after [checkCreate]). [clientDataHash]
     * is a privileged browser's own hash of its client data: then the browser supplies
     * `clientDataJSON` and the response leaves it out, as Android's provider guide describes.
     */
    fun register(
        options: CreateOptions,
        rpId: String,
        origin: String,
        packageName: String?,
        clientDataHash: ByteArray?,
        random: SecureRandom = SecureRandom(),
        userVerified: Boolean = true,
    ): Registration {
        if (!options.allowsEs256) throw Refused(Reason.NOT_SUPPORTED, "Tessel Pass creates ES256 passkeys only")
        val keyPair = generateKeyPair(random)
        val credentialId = ByteArray(CREDENTIAL_ID_BYTES).also(random::nextBytes)
        val publicKey = keyPair.public as ECPublicKey
        val flags = FLAG_UP or (if (userVerified) FLAG_UV else 0) or FLAG_BE or FLAG_BS
        val authData = authenticatorData(
            rpId,
            flags,
            attestedCredentialData = attestedCredentialData(credentialId, coseKey(publicKey)),
        )
        val clientData = if (clientDataHash == null) clientDataJson("webauthn.create", options.challenge, origin, packageName) else null
        val response = JSONObject()
            .put("clientDataJSON", clientData?.let(::b64) ?: CLIENT_DATA_PLACEHOLDER)
            .put("attestationObject", b64(attestationObject(authData)))
            .put("transports", JSONArray().put("internal").put("hybrid"))
            .put("authenticatorData", b64(authData))
            .put("publicKey", b64(publicKey.encoded))
            .put("publicKeyAlgorithm", ES256)
        val extensions = JSONObject().apply { if (options.credProps) put("credProps", JSONObject().put("rk", true)) }
        val json = JSONObject()
            .put("id", b64(credentialId))
            .put("rawId", b64(credentialId))
            .put("type", PUBLIC_KEY)
            .put("authenticatorAttachment", "platform")
            .put("response", response)
            .put("clientExtensionResults", extensions)
        return Registration(credentialId, privateKeyPem(keyPair.private), json.toString())
    }

    /**
     * Signs in with a stored passkey: authenticator data with UP (and UV only when [userVerified]),
     * valid WebAuthn L3 backup flags (`BS = BE && backupState`), and the signature over
     * `authData || clientDataHash`.
     */
    fun assert(
        options: GetOptions,
        rpId: String,
        origin: String,
        packageName: String?,
        clientDataHash: ByteArray?,
        credentialId: ByteArray,
        userHandle: ByteArray,
        privateKeyPem: String,
        backupEligible: Boolean = true,
        backupState: Boolean = true,
        userVerified: Boolean = true,
    ): String {
        val key = PrivateKeys.fromPem(privateKeyPem) ?: throw Refused(Reason.INVALID, "Unreadable passkey")
        val effectiveBs = backupEligible && backupState
        val flags = FLAG_UP or (if (userVerified) FLAG_UV else 0) or (if (backupEligible) FLAG_BE else 0) or (if (effectiveBs) FLAG_BS else 0)
        val authData = authenticatorData(rpId, flags)
        val clientData = if (clientDataHash == null) clientDataJson("webauthn.get", options.challenge, origin, packageName) else null
        val hash = clientDataHash ?: sha256(clientData!!)
        val signature = PrivateKeys.sign(key, authData + hash)
        val response = JSONObject()
            .put("clientDataJSON", clientData?.let(::b64) ?: CLIENT_DATA_PLACEHOLDER)
            .put("authenticatorData", b64(authData))
            .put("signature", b64(signature))
            .apply { if (userHandle.isNotEmpty()) put("userHandle", b64(userHandle)) }
        return JSONObject()
            .put("id", b64(credentialId))
            .put("rawId", b64(credentialId))
            .put("type", PUBLIC_KEY)
            .put("authenticatorAttachment", "platform")
            .put("response", response)
            .put("clientExtensionResults", JSONObject())
            .toString()
    }

    // ---- Keys -----------------------------------------------------------------------------

    fun generateKeyPair(random: SecureRandom = SecureRandom()): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()

    /** PKCS#8 PEM with 64-column lines and a final newline, as KeePassXC (Botan) writes it. */
    fun privateKeyPem(key: PrivateKey): String =
        "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(key.encoded) + "\n-----END PRIVATE KEY-----\n"

    /** Private keys as KeePassXC stores them: ES256 (P-256), RS256 or EdDSA, in PKCS#8 PEM. */
    object PrivateKeys {
        fun fromPem(pem: String): PrivateKey? {
            val body = pem.trim().takeIf { it.startsWith("-----BEGIN PRIVATE KEY-----") } ?: return null
            val der = runCatching {
                Base64.getMimeDecoder().decode(body.removePrefix("-----BEGIN PRIVATE KEY-----").substringBefore("-----END"))
            }.getOrNull() ?: return null
            return listOf("EC", "RSA", "Ed25519").firstNotNullOfOrNull { algorithm ->
                runCatching { KeyFactory.getInstance(algorithm).generatePrivate(PKCS8EncodedKeySpec(der)) }.getOrNull()
            }
        }

        /** A DER ECDSA signature matched to the EC curve size (ES256/ES384/ES512), RS256 for RSA, or Ed25519. */
        fun sign(key: PrivateKey, data: ByteArray): ByteArray {
            val algorithm = when (key) {
                is ECPrivateKey -> when {
                    key.params.curve.field.fieldSize <= 256 -> "SHA256withECDSA"
                    key.params.curve.field.fieldSize <= 384 -> "SHA384withECDSA"
                    else -> "SHA512withECDSA"
                }
                else -> when (key.algorithm) {
                    "EC" -> "SHA256withECDSA"
                    "RSA" -> "SHA256withRSA"
                    else -> "Ed25519"
                }
            }
            return Signature.getInstance(algorithm).run { initSign(key); update(data); sign() }
        }
    }

    // ---- Encoding ---------------------------------------------------------------------------

    fun b64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** Base64url, with or without padding (standard-alphabet input is accepted too). */
    fun b64decode(value: String?): ByteArray? {
        val clean = value?.trim()?.trimEnd('=')?.replace('+', '-')?.replace('/', '_')?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { Base64.getUrlDecoder().decode(clean) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    /** An unsigned coordinate as exactly 32 big-endian bytes. */
    private fun fixed32(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        return when {
            raw.size == 32 -> raw
            raw.size > 32 -> raw.copyOfRange(raw.size - 32, raw.size)
            else -> ByteArray(32 - raw.size) + raw
        }
    }
}

/**
 * A minimal CBOR encoder (RFC 8949) for WebAuthn: integers, byte and text strings, arrays, maps
 * and booleans, with definite lengths. Map keys are written in CTAP2's canonical order (shorter
 * encoded key first, then bytewise), so the same value always encodes to the same bytes.
 */
object Cbor {

    fun encode(value: Any?): ByteArray = ByteArrayOutputStream().also { write(it, value) }.toByteArray()

    private fun write(out: ByteArrayOutputStream, value: Any?) {
        when (value) {
            null -> out.write(0xf6)
            is Boolean -> out.write(if (value) 0xf5 else 0xf4)
            is Int -> writeInteger(out, value.toLong())
            is Long -> writeInteger(out, value)
            is ByteArray -> { head(out, 2, value.size.toLong()); out.write(value) }
            is String -> value.toByteArray(Charsets.UTF_8).let { head(out, 3, it.size.toLong()); out.write(it) }
            is List<*> -> { head(out, 4, value.size.toLong()); value.forEach { write(out, it) } }
            is Map<*, *> -> {
                head(out, 5, value.size.toLong())
                value.entries
                    .map { encode(it.key) to it.value }
                    .sortedWith { a, b -> compareKeys(a.first, b.first) }
                    .forEach { (key, item) -> out.write(key); write(out, item) }
            }
            else -> throw IllegalArgumentException("CBOR can't encode ${value::class.java.simpleName}")
        }
    }

    private fun writeInteger(out: ByteArrayOutputStream, value: Long) {
        if (value >= 0) head(out, 0, value) else head(out, 1, -1 - value)
    }

    /** The initial byte (major type and length) and any length bytes. */
    private fun head(out: ByteArrayOutputStream, major: Int, length: Long) {
        val type = major shl 5
        when {
            length < 24 -> out.write(type or length.toInt())
            length < 0x100 -> { out.write(type or 24); out.write(length.toInt()) }
            length < 0x10000 -> { out.write(type or 25); out.write(ByteBuffer.allocate(2).putShort(length.toInt().toShort()).array()) }
            length < 0x100000000L -> { out.write(type or 26); out.write(ByteBuffer.allocate(4).putInt(length.toInt()).array()) }
            else -> { out.write(type or 27); out.write(ByteBuffer.allocate(8).putLong(length).array()) }
        }
    }

    private fun compareKeys(a: ByteArray, b: ByteArray): Int {
        if (a.size != b.size) return a.size - b.size
        for (i in a.indices) {
            val diff = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
            if (diff != 0) return diff
        }
        return 0
    }
}
