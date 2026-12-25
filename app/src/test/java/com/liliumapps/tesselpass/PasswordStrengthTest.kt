package com.liliumapps.tesselpass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.security.PasswordGenerator
import com.liliumapps.tesselpass.security.PasswordStrength
import com.liliumapps.tesselpass.ui.UiText

class PasswordStrengthTest {

    @Test
    fun emptyPassword_isEmptyLevel() {
        assertEquals(PasswordStrength.Level.Empty, PasswordStrength.evaluate("").level)
    }

    @Test
    fun commonPassword_isWeak() {
        val r = PasswordStrength.evaluate("password123")
        assertTrue(r.level <= PasswordStrength.Level.Weak)
    }

    @Test
    fun longRandom_isStrong() {
        val r = PasswordStrength.evaluate("Tq7\$vX2!mZ9&pL4@wR8#")
        assertTrue(r.level >= PasswordStrength.Level.Good)
    }

    @Test
    fun generator_respectsLengthAndPools() {
        val pw = PasswordGenerator.generate(
            PasswordGenerator.Options(length = 24, useLower = true, useUpper = true, useDigits = true, useSymbols = true),
        )
        assertEquals(24, pw.length)
        assertTrue(pw.any { it.isDigit() })
        assertTrue(pw.any { it.isUpperCase() })
        assertTrue(pw.any { it.isLowerCase() })
    }

    @Test
    fun passphrase_hasRequestedWordCount() {
        val phrase = PasswordGenerator.generatePassphrase(
            PasswordGenerator.PassphraseOptions(wordCount = 5, separator = "-", capitalize = true, includeNumber = false),
        )
        // Split only between capitalised words so hyphenated EFF words (e.g. "T-shirt") stay intact.
        assertEquals(phrase, 5, phrase.split(Regex("-(?=[A-Z])")).size)
    }

    @Test
    fun defaultPassphrase_clearsTheVaultMinimum() {
        assertTrue(
            PasswordGenerator.passphraseEntropyBits(PasswordGenerator.PassphraseOptions()) >= PasswordStrength.MIN_VAULT_BITS,
        )
    }

    @Test
    fun passphrasesAreScoredAsWordsNotLetters() {
        // Hyphenated EFF words like "T-shirt" or "Yo-yo" must still score as words, not random chars.
        assertTrue(PasswordStrength.evaluate("Dove-T-shirt").entropyBits < PasswordStrength.MIN_VAULT_BITS)
        assertTrue(PasswordStrength.evaluate("Yo-yo-Drop-down").entropyBits < PasswordStrength.MIN_VAULT_BITS)
        // Two EFF words carry ~26 bits; separators and capitals mustn't inflate that.
        repeat(100) {
            val phrase = PasswordGenerator.generatePassphrase(
                PasswordGenerator.PassphraseOptions(wordCount = 2, includeNumber = false),
            )
            assertTrue(phrase, PasswordStrength.evaluate(phrase).entropyBits < PasswordStrength.MIN_VAULT_BITS)
        }
    }

    @Test
    fun randomPasswords_areCreditedForTheirCharacterSet() {
        // Stock zxcvbn rates a random 16-character password at ~53 bits.
        val bits = (1..100).map {
            PasswordStrength.evaluate(PasswordGenerator.generate(PasswordGenerator.Options(length = 20))).entropyBits
        }
        assertTrue(bits.sorted()[50] >= 100.0)
    }

    @Test
    fun weakPasswords_comeWithFeedback() {
        val result = PasswordStrength.evaluate("Summer2024!")
        assertTrue(result.suggestions.contains(PasswordStrength.PASSPHRASE_TIP))
        // zxcvbn's own advice is shown through the app's strings, not its English bundle.
        assertTrue(result.suggestions.size > 1)
        assertTrue(result.suggestions.none { it is UiText.Raw })
    }
}
