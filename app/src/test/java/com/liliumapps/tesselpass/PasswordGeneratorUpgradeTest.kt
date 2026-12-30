package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.security.GeneratorHistory
import com.liliumapps.tesselpass.security.PasswordGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordGeneratorUpgradeTest {

    @Test
    fun `excluded characters never appear in generated passwords`() {
        val excluded = "aeiouAEIOU01234!@#"
        repeat(25) {
            val pw = PasswordGenerator.generate(
                PasswordGenerator.Options(
                    length = 32,
                    excludedChars = excluded,
                ),
            )
            assertEquals(32, pw.length)
            assertTrue("Excluded char appeared in $pw", pw.none { it in excluded })
        }
    }

    @Test
    fun `custom symbols replace default symbol pool`() {
        repeat(25) {
            val pw = PasswordGenerator.generate(
                PasswordGenerator.Options(
                    length = 20,
                    useLower = false,
                    useUpper = false,
                    useDigits = false,
                    useSymbols = true,
                    customSymbols = "_+-",
                ),
            )
            assertEquals(20, pw.length)
            assertTrue("Unexpected symbol in $pw", pw.all { it in "_+-" })
        }
    }

    @Test
    fun `pattern generator honours classes, escapes, and literals`() {
        val out = PasswordGenerator.generatePattern(
            pattern = "uu-dd-ll-ss-\\d\\u-hh-HH",
            customSymbols = "!?",
        )
        val parts = out.split("-")
        assertEquals(7, parts.size)
        assertTrue(parts[0].length == 2 && parts[0].all { it in 'A'..'Z' })
        assertTrue(parts[1].length == 2 && parts[1].all { it in '0'..'9' })
        assertTrue(parts[2].length == 2 && parts[2].all { it in 'a'..'z' })
        assertTrue(parts[3].length == 2 && parts[3].all { it in "!?" })
        assertEquals("du", parts[4])
        assertTrue(parts[5].length == 2 && parts[5].all { it in "0123456789abcdef" })
        assertTrue(parts[6].length == 2 && parts[6].all { it in "0123456789ABCDEF" })
    }

    @Test
    fun `session history deduplicates, caps at 15, and clears`() {
        val history = GeneratorHistory()
        for (i in 1..20) {
            history.record("pw-$i", nowMillis = i.toLong())
        }
        assertEquals(GeneratorHistory.MAX_ENTRIES, history.entries.value.size)
        assertEquals("pw-20", history.entries.value.first().value)
        assertFalse(history.entries.value.any { it.value == "pw-1" })

        history.record("pw-15", nowMillis = 99L)
        assertEquals("pw-15", history.entries.value.first().value)
        assertEquals(1, history.entries.value.count { it.value == "pw-15" })

        history.clear()
        assertTrue(history.entries.value.isEmpty())
    }

    @Test
    fun `a pattern never falls back to excluded characters`() {
        assertEquals("", PasswordGenerator.generatePattern("ll-dd", excludedChars = "0123456789"))
        assertEquals("", PasswordGenerator.generatePattern("s", excludedChars = "_-", customSymbols = "_-"))
        repeat(20) { assertTrue(PasswordGenerator.generatePattern("aaaa", excludedChars = "0123456789").none(Char::isDigit)) }
    }
}
