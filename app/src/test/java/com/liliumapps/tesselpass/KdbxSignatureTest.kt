package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.data.kdbx.Kdbx
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** Finding a vault file again only accepts KeePass databases. */
class KdbxSignatureTest {
    @Test
    fun aVaultLooksLikeKdbx() {
        val bytes = ByteArrayOutputStream().also { Kdbx.encode(KdbxTestSupport.newDatabase(), it) }.toByteArray()
        assertTrue(Kdbx.looksLikeKdbx(bytes))
    }

    @Test
    fun otherFilesDoNot() {
        assertFalse(Kdbx.looksLikeKdbx(ByteArray(0)))
        assertFalse(Kdbx.looksLikeKdbx(byteArrayOf(0x03, 0xD9.toByte(), 0xA2.toByte())))
        assertFalse(Kdbx.looksLikeKdbx("%PDF-1.7 not a vault".toByteArray()))
        // KeePass 1 (.kdb): same first word, different second one.
        assertFalse(Kdbx.looksLikeKdbx(byteArrayOf(0x03, 0xD9.toByte(), 0xA2.toByte(), 0x9A.toByte(), 0x65, 0xFB.toByte(), 0x4B, 0xB5.toByte())))
    }
}
