package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.security.FingerprintPolicy
import com.liliumapps.tesselpass.security.KeyMaterial
import com.liliumapps.tesselpass.security.QuickUnlockSession
import com.liliumapps.tesselpass.security.VaultProfile
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fingerprint unlock of a vault with a YubiKey (quick unlock, as KeePassXC's): the session's key
 * material is sealed in memory only, ends on each listed event, and fingerprint is offered only
 * within it; vaults without a YubiKey are unchanged. Test keys only.
 */
class QuickUnlockTest {

    private val passwordKey = ByteArray(32) { 1 }
    private val fileKey = ByteArray(32) { 2 }
    private val result = ByteArray(32) { 3 }
    private val seedDigest = ByteArray(32) { 4 }

    /** Stands in for the Keystore's public-key seal; keeps what it returned so tests can see it zeroed. */
    private class FakeSeal {
        val sealedOutputs = mutableListOf<ByteArray>()
        var available = true
        fun seal(vaultId: String, material: ByteArray): ByteArray {
            check(available) { "No quick-unlock key" }
            return ByteArray(material.size) { (material[it].toInt() xor 0x5A).toByte() }.also { sealedOutputs += it }
        }
    }

    private fun session(seal: FakeSeal = FakeSeal()) = QuickUnlockSession(seal::seal)

    private fun material() = KeyMaterial.join(passwordKey, fileKey, result)

    @Test
    fun onlySealedMaterialIsHeld() {
        val seal = FakeSeal()
        val quick = session(seal)
        val material = material()
        assertTrue(quick.start("a", material, seedDigest))
        val (sealed, digest) = quick.sealed("a")!!
        // The session holds what the seal made, never the material itself.
        assertFalse(sealed.contentEquals(material))
        assertArrayEquals(seal.sealedOutputs.single(), sealed)
        assertArrayEquals(seedDigest, digest)
        // Copies are handed out: zeroing one leaves the session intact.
        sealed.fill(0)
        assertFalse(quick.sealed("a")!!.first.all { it == 0.toByte() })
        assertNull(quick.sealed("b"))
    }

    @Test
    fun noKey_noSession() {
        val seal = FakeSeal().apply { available = false }
        val quick = session(seal)
        assertFalse(quick.start("a", material(), seedDigest))
        assertFalse(quick.isActive("a"))
    }

    @Test
    fun endsOnEachEvent_andZeroesWhatItHeld() {
        for (reason in QuickUnlockSession.End.entries) {
            val seal = FakeSeal()
            val quick = session(seal)
            quick.start("a", material(), seedDigest)
            assertTrue(quick.isActive("a"))
            quick.end(reason)
            assertFalse(reason.name, quick.isActive("a"))
            assertEquals(reason, quick.lastEnd)
            assertTrue(reason.name, seal.sealedOutputs.single().all { it == 0.toByte() })
        }
    }

    @Test
    fun switchingVaults_endsIt_reselectingDoesNot() {
        val quick = session()
        quick.start("a", material(), seedDigest)
        quick.select("a")
        assertTrue(quick.isActive("a"))
        quick.select("b")
        assertFalse(quick.isActive("a"))
        assertEquals(QuickUnlockSession.End.VAULT_SWITCHED, quick.lastEnd)
    }

    @Test
    fun endingAnotherVault_leavesThisOne() {
        val quick = session()
        quick.start("a", material(), seedDigest)
        quick.end("b", QuickUnlockSession.End.VAULT_REMOVED)
        assertTrue(quick.isActive("a"))
        quick.end("a", QuickUnlockSession.End.VAULT_REMOVED)
        assertFalse(quick.isActive("a"))
    }

    @Test
    fun aNewFullUnlock_renewsTheSession() {
        val seal = FakeSeal()
        val quick = session(seal)
        quick.start("a", material(), seedDigest)
        quick.start("a", material(), null)
        assertTrue(seal.sealedOutputs[0].all { it == 0.toByte() })
        assertNull(quick.sealed("a")!!.second)
        // Only one vault has a session.
        quick.start("b", material(), seedDigest)
        assertFalse(quick.isActive("a"))
        assertTrue(quick.isActive("b"))
    }

    @Test
    fun fingerprintIsOffered_onlyWithinASession_forAYubiKeyVault() {
        // A vault with a YubiKey: only during a session.
        assertTrue(FingerprintPolicy.offered(usesYubiKey = true, enabled = true, inSession = true))
        assertFalse(FingerprintPolicy.offered(usesYubiKey = true, enabled = true, inSession = false))
        assertTrue(FingerprintPolicy.sessionEnded(usesYubiKey = true, enabled = true, inSession = false))
        assertFalse(FingerprintPolicy.sessionEnded(usesYubiKey = true, enabled = true, inSession = true))
        assertFalse(FingerprintPolicy.offered(usesYubiKey = true, enabled = false, inSession = true))
        assertFalse(FingerprintPolicy.sessionEnded(usesYubiKey = true, enabled = false, inSession = false))
        // A vault without one: unchanged, whenever it's on.
        assertTrue(FingerprintPolicy.offered(usesYubiKey = false, enabled = true, inSession = false))
        assertFalse(FingerprintPolicy.offered(usesYubiKey = false, enabled = false, inSession = false))
        assertFalse(FingerprintPolicy.sessionEnded(usesYubiKey = false, enabled = true, inSession = false))
    }

    @Test
    fun persistentMaterial_neverHoldsAYubiKeyResult() {
        val persistent = KeyMaterial.persistent(passwordKey, fileKey)!!
        assertFalse(KeyMaterial.holdsYubiKey(persistent))
        assertEquals(1 + 2 * 32, persistent.size)
        assertNull(KeyMaterial.persistent(null, null))
        // An older install's wrap with a result is recognised (and dropped at the next unlock).
        assertTrue(KeyMaterial.holdsYubiKey(material()))
        val (p, f, r) = KeyMaterial.split(material())
        assertArrayEquals(passwordKey, p)
        assertArrayEquals(fileKey, f)
        assertArrayEquals(result, r)
        val (p2, f2, r2) = KeyMaterial.split(KeyMaterial.join(null, null, result))
        assertNull(p2)
        assertNull(f2)
        assertArrayEquals(result, r2)
        assertTrue(runCatching { KeyMaterial.split(byteArrayOf(8)) }.isFailure)
        assertTrue(runCatching { KeyMaterial.split(byteArrayOf(1, 2, 3)) }.isFailure)
    }

    @Test
    fun vaultProfile_storesNoFingerprintMaterial_andDropsTheOldSetting() {
        val old = JSONObject().apply {
            put("id", "a")
            put("name", "Vault")
            put("lastOpenedAt", 1L)
            put("yubiKeySlot", 2)
            put("yubiKeyAlways", true)
        }
        val profile = VaultProfile.fromJson(old)
        assertEquals(2, profile.yubiKeySlot)
        val written = profile.toJson()
        assertEquals(setOf("id", "name", "lastOpenedAt", "yubiKeySlot"), written.keys().asSequence().toSet())
    }
}
