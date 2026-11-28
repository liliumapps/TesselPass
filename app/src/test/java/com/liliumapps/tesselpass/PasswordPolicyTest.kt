package com.liliumapps.tesselpass

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.security.PasswordGenerator
import com.liliumapps.tesselpass.security.PasswordPolicy

class PasswordPolicyTest {

    @Test
    fun acceptsSixOrMoreCharactersUpToMaxLength() {
        assertFalse(PasswordPolicy.isAcceptable(""))
        assertFalse(PasswordPolicy.isAcceptable("12345"))
        assertTrue(PasswordPolicy.isAcceptable("123456"))
        assertTrue(PasswordPolicy.isAcceptable("Sh0rt!"))
        assertFalse(PasswordPolicy.isAcceptable("A1!".repeat(100)))
    }

    @Test
    fun flagsShortAndCommonPasswordsAsNotStrong() {
        assertFalse(PasswordPolicy.isStrong("Sh0rt!"))
        assertFalse(PasswordPolicy.isStrong("passwordpassword"))
    }

    @Test
    fun flagsPasswordsThatOnlyLookComplexAsNotStrong() {
        // Common words, years, keyboard walks and repeats dressed up with symbols.
        assertFalse(PasswordPolicy.isStrong("Password2024!!"))
        assertFalse(PasswordPolicy.isStrong("Qwerty!234567"))
        assertFalse(PasswordPolicy.isStrong("P@ssw0rd!P@ssw0rd!"))
    }

    @Test
    fun considersMemorablePassphrasesStrong() {
        assertTrue(PasswordPolicy.isStrong("correct horse battery staple"))
        assertTrue(PasswordPolicy.isStrong("Smoke-Test-Granite-4821"))
    }

    @Test
    fun flagsTwoWordPhrasesAsNotStrong() {
        assertFalse(PasswordPolicy.isStrong("Sunshine-Basketball"))
    }

    @Test
    fun considersRandomCharacterPasswordsStrong() {
        assertTrue(PasswordPolicy.isStrong("A7!mQ2#vL9\$x"))
        assertTrue(PasswordPolicy.isStrong("Xk9#mP2vL7@nQ4wR"))
    }

    @Test
    fun considersTheSuggestedFourWordPassphraseStrong() {
        repeat(200) {
            val phrase = PasswordGenerator.generatePassphrase(
                PasswordGenerator.PassphraseOptions(wordCount = 4, includeNumber = true),
            )
            assertTrue(phrase, PasswordPolicy.isStrong(phrase))
        }
    }

    @Test
    fun flagsTwelveCharacterWeakPasswordAsNotStrong() {
        assertFalse(PasswordPolicy.isStrong("abcdefghijkl"))
    }

    @Test
    fun rejectsUnboundedInput() {
        assertFalse(PasswordPolicy.isAcceptable("A1!".repeat(100)))
        assertFalse(PasswordPolicy.isStrong("A1!".repeat(100)))
    }
}
