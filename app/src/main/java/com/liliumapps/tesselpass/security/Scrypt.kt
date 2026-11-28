package com.liliumapps.tesselpass.security

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * scrypt (RFC 7914), for opening encrypted Aegis exports: PBKDF2-HMAC-SHA256 around ROMix,
 * BlockMix and the Salsa20/8 core. The parameters come from the file being opened, so
 * [checkParameters] refuses ones that would take more than [MAX_MEMORY_BYTES] or [MAX_WORK].
 */
object Scrypt {

    /** ROMix keeps 128 · r · N bytes; Aegis uses N = 2^15, r = 8 (32 MiB). */
    const val MAX_MEMORY_BYTES = 64L * 1024 * 1024

    /** N · r · p, roughly the time it takes; Aegis' own parameters are 2^18. */
    const val MAX_WORK = 1L shl 22

    private const val MAX_LENGTH = 1024

    /** Whether N, r and p are valid and cheap enough to run on a phone. */
    fun isAcceptable(n: Int, r: Int, p: Int): Boolean =
        n >= 2 && (n and (n - 1)) == 0 && r in 1..64 && p in 1..64 &&
            128L * r * n <= MAX_MEMORY_BYTES && n.toLong() * r * p <= MAX_WORK

    fun checkParameters(n: Int, r: Int, p: Int) {
        require(isAcceptable(n, r, p)) { "Unsupported scrypt parameters" }
    }

    fun derive(password: ByteArray, salt: ByteArray, n: Int, r: Int, p: Int, length: Int): ByteArray {
        checkParameters(n, r, p)
        require(length in 1..MAX_LENGTH) { "Unsupported scrypt key length" }
        val blockBytes = 128 * r
        val b = Pbkdf2.hmacSha256(password, salt, 1, p * blockBytes)
        val x = IntArray(32 * r)
        val v = IntArray(32 * r * n)
        val y = IntArray(32 * r)
        try {
            for (i in 0 until p) {
                toInts(b, i * blockBytes, x)
                roMix(x, v, y, n, r)
                toBytes(x, b, i * blockBytes)
            }
            return Pbkdf2.hmacSha256(password, b, 1, length)
        } finally {
            b.fill(0)
            x.fill(0)
            v.fill(0)
            y.fill(0)
        }
    }

    private fun roMix(x: IntArray, v: IntArray, y: IntArray, n: Int, r: Int) {
        val size = 32 * r
        for (i in 0 until n) {
            x.copyInto(v, i * size)
            blockMix(x, y, r)
        }
        for (i in 0 until n) {
            // Integerify: the first word of the last 64-byte block, modulo N.
            val j = x[(2 * r - 1) * 16] and (n - 1)
            for (k in 0 until size) x[k] = x[k] xor v[j * size + k]
            blockMix(x, y, r)
        }
    }

    /** scryptBlockMix on [b] (2r 64-byte blocks as words), in place; [y] is scratch. */
    internal fun blockMix(b: IntArray, y: IntArray, r: Int) {
        val t = IntArray(16)
        b.copyInto(t, 0, (2 * r - 1) * 16, 2 * r * 16)
        for (i in 0 until 2 * r) {
            for (k in 0 until 16) t[k] = t[k] xor b[i * 16 + k]
            salsa208(t)
            // Even blocks go to the first half, odd ones to the second.
            val target = (i / 2 + (i % 2) * r) * 16
            t.copyInto(y, target)
        }
        y.copyInto(b)
    }

    /** The Salsa20/8 core on 16 words, in place. */
    internal fun salsa208(b: IntArray) {
        val x = b.copyOf()
        repeat(4) {
            x[4] = x[4] xor (x[0] + x[12]).rotateLeft(7); x[8] = x[8] xor (x[4] + x[0]).rotateLeft(9)
            x[12] = x[12] xor (x[8] + x[4]).rotateLeft(13); x[0] = x[0] xor (x[12] + x[8]).rotateLeft(18)
            x[9] = x[9] xor (x[5] + x[1]).rotateLeft(7); x[13] = x[13] xor (x[9] + x[5]).rotateLeft(9)
            x[1] = x[1] xor (x[13] + x[9]).rotateLeft(13); x[5] = x[5] xor (x[1] + x[13]).rotateLeft(18)
            x[14] = x[14] xor (x[10] + x[6]).rotateLeft(7); x[2] = x[2] xor (x[14] + x[10]).rotateLeft(9)
            x[6] = x[6] xor (x[2] + x[14]).rotateLeft(13); x[10] = x[10] xor (x[6] + x[2]).rotateLeft(18)
            x[3] = x[3] xor (x[15] + x[11]).rotateLeft(7); x[7] = x[7] xor (x[3] + x[15]).rotateLeft(9)
            x[11] = x[11] xor (x[7] + x[3]).rotateLeft(13); x[15] = x[15] xor (x[11] + x[7]).rotateLeft(18)
            x[1] = x[1] xor (x[0] + x[3]).rotateLeft(7); x[2] = x[2] xor (x[1] + x[0]).rotateLeft(9)
            x[3] = x[3] xor (x[2] + x[1]).rotateLeft(13); x[0] = x[0] xor (x[3] + x[2]).rotateLeft(18)
            x[6] = x[6] xor (x[5] + x[4]).rotateLeft(7); x[7] = x[7] xor (x[6] + x[5]).rotateLeft(9)
            x[4] = x[4] xor (x[7] + x[6]).rotateLeft(13); x[5] = x[5] xor (x[4] + x[7]).rotateLeft(18)
            x[11] = x[11] xor (x[10] + x[9]).rotateLeft(7); x[8] = x[8] xor (x[11] + x[10]).rotateLeft(9)
            x[9] = x[9] xor (x[8] + x[11]).rotateLeft(13); x[10] = x[10] xor (x[9] + x[8]).rotateLeft(18)
            x[12] = x[12] xor (x[15] + x[14]).rotateLeft(7); x[13] = x[13] xor (x[12] + x[15]).rotateLeft(9)
            x[14] = x[14] xor (x[13] + x[12]).rotateLeft(13); x[15] = x[15] xor (x[14] + x[13]).rotateLeft(18)
        }
        for (i in 0 until 16) b[i] += x[i]
    }

    /** Little-endian words, as scrypt reads its blocks. */
    internal fun toInts(bytes: ByteArray, offset: Int, out: IntArray) {
        for (i in out.indices) {
            val o = offset + i * 4
            out[i] = (bytes[o].toInt() and 0xFF) or
                ((bytes[o + 1].toInt() and 0xFF) shl 8) or
                ((bytes[o + 2].toInt() and 0xFF) shl 16) or
                ((bytes[o + 3].toInt() and 0xFF) shl 24)
        }
    }

    internal fun toBytes(words: IntArray, out: ByteArray, offset: Int) {
        for (i in words.indices) {
            val o = offset + i * 4
            val w = words[i]
            out[o] = w.toByte()
            out[o + 1] = (w ushr 8).toByte()
            out[o + 2] = (w ushr 16).toByte()
            out[o + 3] = (w ushr 24).toByte()
        }
    }
}

/**
 * PBKDF2-HMAC-SHA256 (RFC 8018) over the JDK's HMAC, on password bytes. Unlike
 * `SecretKeyFactory`, it takes the password as bytes (UTF-8, as Aegis and 2FAS encode it), and
 * accepts an empty one.
 */
object Pbkdf2 {
    fun hmacSha256(password: ByteArray, salt: ByteArray, iterations: Int, length: Int): ByteArray {
        require(iterations >= 1 && length >= 1)
        val mac = Mac.getInstance("HmacSHA256")
        // SecretKeySpec refuses an empty key; HMAC pads short keys with zeros, so 64 zero
        // bytes are the same key.
        mac.init(SecretKeySpec(password.takeIf { it.isNotEmpty() } ?: ByteArray(64), "HmacSHA256"))
        val hLen = mac.macLength
        val out = ByteArray(length)
        var block = 1
        var offset = 0
        while (offset < length) {
            mac.update(salt)
            mac.update(byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte()))
            var u = mac.doFinal()
            val t = u.copyOf()
            for (i in 1 until iterations) {
                u = mac.doFinal(u)
                for (k in t.indices) t[k] = (t[k].toInt() xor u[k].toInt()).toByte()
            }
            val n = minOf(hLen, length - offset)
            t.copyInto(out, offset, 0, n)
            t.fill(0)
            offset += n
            block++
        }
        return out
    }
}
