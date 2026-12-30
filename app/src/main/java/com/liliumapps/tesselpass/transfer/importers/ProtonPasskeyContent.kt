package com.liliumapps.tesselpass.transfer.importers

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec
import java.util.Base64

/**
 * Reads the private key in a Proton Pass passkey's `content`: base64 of a MessagePack map
 * `{c: bytes, v: 1}`, whose bytes are another map with the COSE key (proton-pass-common,
 * `passkey/protonpasskey.rs`).
 */
internal object ProtonPasskeyContent {

    private const val FORMAT_VERSION = 1L
    private const val COSE_CURVE = -1L
    private const val COSE_PRIVATE = -4L
    private const val CURVE_P256 = 1
    private const val CURVE_ED25519 = 6
    private const val KEY_BYTES = 32

    /** PKCS#8 header of an Ed25519 key (RFC 8410), before its 32-byte seed. */
    private val ED25519_PKCS8 = byteArrayOf(0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x04, 0x22, 0x04, 0x20)

    /** The key as PKCS#8 PEM; null when it is damaged or of a kind Tessel Pass can't sign with. */
    fun privateKeyPem(content: String): String? = runCatching {
        val outer = MsgPack(Base64.getDecoder().decode(content.trim())).read() as Map<*, *>
        if (outer["v"] != FORMAT_VERSION) return null
        val passkey = MsgPack(bytes(outer["c"]) ?: return null).read() as Map<*, *>
        val key = passkey["key"] as Map<*, *>
        val params = (key["par"] as List<*>).associate { pair ->
            val (label, value) = pair as List<*>
            tagged(label) to tagged(value)
        }
        val secret = bytes(params[COSE_PRIVATE]) ?: return null
        val curve = (params[COSE_CURVE] as? Map<*, *>)?.let { bytes(it["inner"]) }?.let { littleEndian(it) } ?: return null
        if (secret.size != KEY_BYTES) return null
        val pkcs8 = when (tagged(key["kty"]) to curve) {
            "EC2" to CURVE_P256 -> p256Pkcs8(secret)
            "OKP" to CURVE_ED25519 -> ED25519_PKCS8 + secret
            else -> return null
        }
        ImportPasskeys.pem(pkcs8)
    }.getOrNull()

    /** The content of a serde `{t: tag, c: content}` enum. */
    private fun tagged(value: Any?): Any? = (value as Map<*, *>)["c"]

    /** Bytes, which Rust's serde writes as an array of numbers unless told otherwise. */
    private fun bytes(value: Any?): ByteArray? = when (value) {
        is ByteArray -> value
        is List<*> -> ByteArray(value.size) { (value[it] as Long).toByte() }
        else -> null
    }

    private fun littleEndian(bytes: ByteArray): Int = BigInteger(bytes.reversedArray()).toInt()

    private fun p256Pkcs8(scalar: ByteArray): ByteArray {
        val curve = AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
        return KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(1, scalar), curve)).encoded
    }

    /** The parts of MessagePack those maps use; integers come back as [Long]. */
    private class MsgPack(private val data: ByteArray) {
        private var at = 0

        fun read(depth: Int = 0): Any? {
            require(depth < MAX_DEPTH) { "Nested too deeply" }
            val type = unsigned(1).toInt()
            return when (type) {
                in 0x00..0x7f -> type.toLong()
                in 0x80..0x8f -> map(type and 0x0f, depth)
                in 0x90..0x9f -> list(type and 0x0f, depth)
                in 0xa0..0xbf -> text(type and 0x1f)
                0xc0 -> null
                0xc2 -> false
                0xc3 -> true
                0xc4 -> take(length(1))
                0xc5 -> take(length(2))
                0xc6 -> take(length(4))
                0xca -> take(4)
                0xcb -> take(8)
                0xcc -> unsigned(1)
                0xcd -> unsigned(2)
                0xce -> unsigned(4)
                0xcf, 0xd3 -> unsigned(8)
                0xd0 -> unsigned(1).toByte().toLong()
                0xd1 -> unsigned(2).toShort().toLong()
                0xd2 -> unsigned(4).toInt().toLong()
                0xd9 -> text(length(1))
                0xda -> text(length(2))
                0xdb -> text(length(4))
                0xdc -> list(length(2), depth)
                0xdd -> list(length(4), depth)
                0xde -> map(length(2), depth)
                0xdf -> map(length(4), depth)
                in 0xe0..0xff -> type.toByte().toLong()
                else -> throw IllegalArgumentException("Unsupported MessagePack type")
            }
        }

        private fun unsigned(size: Int): Long = take(size).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xff) }

        /** A length or count; each element takes at least a byte, so it can't exceed what's left. */
        private fun length(size: Int): Int = unsigned(size).also { require(it in 0..(data.size - at).toLong()) { "Truncated" } }.toInt()

        private fun take(size: Int): ByteArray {
            require(size <= data.size - at) { "Truncated" }
            return data.copyOfRange(at, at + size).also { at += size }
        }

        private fun text(size: Int): String = take(size).toString(Charsets.UTF_8)
        private fun list(size: Int, depth: Int): List<Any?> = List(size) { read(depth + 1) }
        private fun map(size: Int, depth: Int): Map<Any?, Any?> = buildMap { repeat(size) { put(read(depth + 1), read(depth + 1)) } }
    }

    private const val MAX_DEPTH = 16
}
