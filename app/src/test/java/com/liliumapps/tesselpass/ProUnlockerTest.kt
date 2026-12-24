package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.data.repository.ProUnlocker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProUnlockerTest {
    private val sampleDigest = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90"
    private val otherDigest = "00112233445566778899AABBCCDDEEFF00112233445566778899AABBCCDDEEFF"

    @Test
    fun matchesConfiguredSha256() {
        assertTrue(
            ProUnlocker.verifySignerDigests(
                actualSha256Hex = setOf(sampleDigest),
                allowedSha256Csv = sampleDigest,
                sameSignature = false,
            ),
        )
    }

    @Test
    fun normalizesColonsAndLowercase() {
        val colonLower = sampleDigest.chunked(2).joinToString(":").lowercase()
        assertTrue(
            ProUnlocker.verifySignerDigests(
                actualSha256Hex = setOf(sampleDigest),
                allowedSha256Csv = "  $colonLower  ",
                sameSignature = false,
            ),
        )
    }

    @Test
    fun supportsMultipleAllowedDigests() {
        assertTrue(
            ProUnlocker.verifySignerDigests(
                actualSha256Hex = setOf(otherDigest),
                allowedSha256Csv = "$sampleDigest,$otherDigest",
                sameSignature = false,
            ),
        )
    }

    @Test
    fun rejectsUnknownDigestWhenDifferentSignature() {
        assertFalse(
            ProUnlocker.verifySignerDigests(
                actualSha256Hex = setOf(otherDigest),
                allowedSha256Csv = sampleDigest,
                sameSignature = false,
            ),
        )
    }

    @Test
    fun rejectsEmptyAllowedListWhenDifferentSignature() {
        assertFalse(
            ProUnlocker.verifySignerDigests(
                actualSha256Hex = setOf(sampleDigest),
                allowedSha256Csv = "",
                sameSignature = false,
            ),
        )
    }

    @Test
    fun acceptsSameSignatureWithoutConfiguredDigest() {
        assertTrue(
            ProUnlocker.verifySignerDigests(
                actualSha256Hex = setOf(sampleDigest),
                allowedSha256Csv = "",
                sameSignature = true,
            ),
        )
    }

    @Test
    fun rejectsEmptySignersEvenIfSameSignature() {
        assertFalse(
            ProUnlocker.verifySignerDigests(
                actualSha256Hex = emptySet(),
                allowedSha256Csv = sampleDigest,
                sameSignature = true,
            ),
        )
    }

    @Test
    fun parseAllowedDigestsIgnoresMalformedEntries() {
        val parsed = ProUnlocker.parseAllowedDigests("not-a-digest, $sampleDigest, 1234")
        assertEquals(setOf(sampleDigest), parsed)
    }

    @Test
    fun proAccessUnlocksWhenUnlockerInstalled() {
        assertTrue(ProAccess.isPro(debugPro = false, unlockerInstalled = true))
    }

    @Test
    fun releaseBuildConfigPinsProCertAndBlocksDebugToggle() {
        val pinned = ProUnlocker.parseAllowedDigests(BuildConfig.PRO_SIGNING_CERT_SHA256)
        assertTrue("Expected non-empty pinned Pro signing cert SHA-256", pinned.isNotEmpty())
        assertEquals(BuildConfig.DEV_CHANNEL, ProAccess.isPro(debugPro = true, unlockerInstalled = false))
    }
}
