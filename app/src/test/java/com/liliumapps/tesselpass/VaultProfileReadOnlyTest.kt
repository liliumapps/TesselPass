package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.security.VaultProfile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultProfileReadOnlyTest {

    @Test
    fun legacyProfileJsonDefaultsReadOnlyToFalse() {
        val legacy = JSONObject("""{"id":"v1","name":"Personal","lastOpenedAt":100}""")
        val profile = VaultProfile.fromJson(legacy)
        assertEquals("Personal", profile.name)
        assertFalse(profile.readOnly)
    }

    @Test
    fun readOnlyFlagRoundTripsThroughJson() {
        val original = VaultProfile(id = "v2", name = "Shared", readOnly = true)
        val roundTripped = VaultProfile.fromJson(original.toJson())
        assertTrue(roundTripped.readOnly)
        assertEquals("Shared", roundTripped.name)
    }
}
