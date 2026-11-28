package com.liliumapps.tesselpass

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.security.PasswordGenerator
import com.liliumapps.tesselpass.security.PasswordPolicy

class PasswordPolicyTest {

    @Test
    fun rejectsShortAndCommonPasswords() {
        assertFalse(PasswordPolicy.isAcceptable("Sh0rt!"))
        assertFalse(PasswordPolicy.isAcceptable("passwordpassword"))
    }

    @Test
    fun rejectsPasswordsThatOnlyLookComplex() {
        // Common words, years, keyboard walks and repeats dressed up with symbols.
        assertFalse(PasswordPolicy.isAcceptable("Password2024!!"))
        assertFalse(PasswordPolicy.isAcceptable("Qwerty!234567"))
        assertFalse(PasswordPolicy.isAcceptable("P@ssw0rd!P@ssw0rd!"))
    }

    @Test
    fun acceptsMemorablePassphrases() {
        assertTrue(PasswordPolicy.isAcceptable("correct horse battery staple"))
        assertTrue(PasswordPolicy.isAcceptable("Smoke-Test-Granite-4821"))
    }

    @Test
    fun rejectsTwoWordPhrases() {
        assertFalse(PasswordPolicy.isAcceptable("Sunshine-Basketball"))
    }

    @Test
    fun acceptsRandomCharacterPasswords() {
        assertTrue(PasswordPolicy.isAcceptable("A7!mQ2#vL9\$x"))
        assertTrue(PasswordPolicy.isAcceptable("Xk9#mP2vL7@nQ4wR"))
    }

    @Test
    fun acceptsTheSuggestedFourWordPassphrase() {
        repeat(200) {
            val phrase = PasswordGenerator.generatePassphrase(
                PasswordGenerator.PassphraseOptions(wordCount = 4, includeNumber = true),
            )
            assertTrue(phrase, PasswordPolicy.isAcceptable(phrase))
        }
    }

    @Test
    fun rejectsTwelveCharacterWeakPassword() {
        assertFalse(PasswordPolicy.isAcceptable("abcdefghijkl"))
    }

    @Test
    fun rejectsUnboundedInput() {
        assertFalse(PasswordPolicy.isAcceptable("A1!".repeat(100)))
    }
}
