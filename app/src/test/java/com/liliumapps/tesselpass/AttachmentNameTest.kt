package com.liliumapps.tesselpass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.util.AttachmentCache

class AttachmentNameTest {

    @Test
    fun dotNamesBecomeAFileName() {
        assertEquals("attachment", AttachmentCache.safeName("."))
        assertEquals("attachment", AttachmentCache.safeName(".."))
        assertEquals("attachment", AttachmentCache.safeName("  "))
    }

    @Test
    fun separatorsAreReplaced() {
        assertEquals(".._.._etc_passwd", AttachmentCache.safeName("../../etc/passwd"))
    }

    @Test
    fun longNamesAreShortenedKeepingTheExtension() {
        val name = AttachmentCache.safeName("é".repeat(300) + ".pdf")
        assertTrue(name.toByteArray().size <= 200)
        assertTrue(name.endsWith(".pdf"))
    }

    @Test
    fun ordinaryNamesAreKept() {
        assertEquals("passport scan.jpg", AttachmentCache.safeName("passport scan.jpg"))
    }
}
