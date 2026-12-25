package com.liliumapps.tesselpass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.scan.ScanParser
import java.time.LocalDate

/** All numbers here are published test or specimen values. */
class ScanParserTest {

    private fun values(type: ItemType, text: String) =
        ScanParser.suggest(type, text).associate { it.key to it.value }

    @Test
    fun readsTheFrontOfACard() {
        val v = values(
            ItemType.CARD,
            """
            PACIFIC BANK
            PLATINUM DEBIT
            4111 1111 1111 1111
            VALID FROM 01/22  VALID THRU 09/28
            ALEX M MORGAN
            VISA
            """.trimIndent(),
        )
        assertEquals("4111 1111 1111 1111", v["number"])
        assertEquals("Visa", v["brand"])
        assertEquals("09/28", v["expiry"])
        assertEquals("ALEX M MORGAN", v["cardholder"])
        assertEquals("Pacific Bank", v[ScanParser.TITLE])
    }

    @Test
    fun skipsNumbersThatFailLuhnAndFixesLookalikes() {
        assertNull(ScanParser.cardNumber(listOf("4111 1111 1111 1112")))
        assertEquals("5555555555554444", ScanParser.cardNumber(listOf("5555 5555 5555 4444")))
        assertEquals("4111111111111111", ScanParser.cardNumber(listOf("4111 1111 l111 1111")))
        assertEquals("Mastercard", ScanParser.cardBrand("5555555555554444"))
        assertEquals("American Express", ScanParser.cardBrand("378282246310005"))
        assertEquals("12/30", ScanParser.expiry(listOf("EXP 12/2030")))
    }

    @Test
    fun readsAPassportMrz() {
        val v = values(
            ItemType.IDENTITY,
            """
            PASSPORT
            P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<
            L898902C36UTO7408122F1204159ZE184226B<<<<<10
            """.trimIndent(),
        )
        assertEquals("Anna Maria Eriksson", v["fullName"])
        assertEquals("L898902C3", v["passport"])
        assertEquals("Passport", v[ScanParser.TITLE])
        assertEquals("1974-08-12", v[ScanParser.BIRTH_DATE])
        assertEquals("2012-04-15", v[ScanParser.EXPIRES])
    }

    @Test
    fun dropsAnMrzDateWithABadCheckDigit() {
        // The date of birth's check digit (position 19) changed from 2 to 3.
        val mrz = ScanParser.passportMrz(
            listOf("P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<", "L898902C36UTO7408123F1204159ZE184226B<<<<<10"),
        )
        assertEquals("L898902C3", mrz?.number)
        assertNull(mrz?.birthDate)
        assertEquals(LocalDate.of(2012, 4, 15), mrz?.expiryDate)
    }

    @Test
    fun readsTwoDigitMrzYears() {
        val today = LocalDate.of(2026, 11, 6)
        assertEquals(LocalDate.of(1974, 8, 12), ScanParser.mrzDate("740812", birth = true, today = today))
        assertEquals(LocalDate.of(2005, 1, 2), ScanParser.mrzDate("050102", birth = true, today = today))
        assertEquals(LocalDate.of(1926, 12, 1), ScanParser.mrzDate("261201", birth = true, today = today))
        assertEquals(LocalDate.of(2026, 1, 15), ScanParser.mrzDate("260115", birth = true, today = today))
        assertEquals(LocalDate.of(2034, 3, 31), ScanParser.mrzDate("340331", birth = false, today = today))
        assertNull(ScanParser.mrzDate("741332", birth = true, today = today))
    }

    @Test
    fun parsesDatesForTheItemExpiry() {
        assertEquals(LocalDate.of(2031, 4, 15), ScanParser.parseDate("2031-04-15"))
        assertEquals(LocalDate.of(2031, 4, 15), ScanParser.parseDate("15/04/2031"))
        assertEquals(LocalDate.of(2031, 4, 15), ScanParser.parseDate("15.04.31"))
        assertEquals(LocalDate.of(2028, 9, 30), ScanParser.parseDate("09/28"))
        assertNull(ScanParser.parseDate("31/02/2030"))
        assertNull(ScanParser.parseDate("soon"))
    }

    @Test
    fun customFieldKeysRoundTrip() {
        val key = ScanParser.customKey("Member no.")
        assertEquals("Member no.", ScanParser.customLabel(key))
        assertNull(ScanParser.customLabel("number"))
    }

    @Test
    fun ignoresAnMrzWithABadCheckDigit() {
        assertNull(
            ScanParser.passportMrz(
                listOf("P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<", "L898902C35UTO7408122F1204159ZE184226B<<<<<10"),
            ),
        )
    }

    @Test
    fun readsIndianIds() {
        val base = "23456789012"
        val aadhaar = base + (0..9).first { ScanParser.verhoeff(base + it) }
        assertFalse(ScanParser.verhoeff(base + ((aadhaar.last() - '0' + 1) % 10)))
        assertEquals(aadhaar.chunked(4).joinToString(" "), ScanParser.aadhaar(listOf(aadhaar.chunked(4).joinToString(" "))))
        assertEquals("ABCPE1234F", ScanParser.pan(listOf("Permanent Account Number", "ABCPE1234F")))
    }

    @Test
    fun readsBankDetails() {
        val v = values(
            ItemType.BANK,
            """
            STATE BANK OF INDIA
            A/C No: 123456789012
            IFSC: SBIN0001234
            IBAN GB82 WEST 1234 5698 7654 32
            """.trimIndent(),
        )
        assertEquals("123456789012", v["account"])
        assertEquals("SBIN0001234", v["routing"])
        assertEquals("GB82 WEST 1234 5698 7654 32", v["iban"])
        assertTrue(ScanParser.ibanValid("GB82WEST12345698765432"))
        assertFalse(ScanParser.ibanValid("GB83WEST12345698765432"))
    }

    @Test
    fun readsARouterSticker() {
        val v = values(
            ItemType.WIFI,
            """
            Model: AX1800
            SSID: Fjord-5G
            Wireless Password/PIN
            WPA Key: river-otter-42
            """.trimIndent(),
        )
        assertEquals("Fjord-5G", v["ssid"])
        assertEquals("river-otter-42", v["password"])
    }

    @Test
    fun alwaysOffersTheWholeTextAsNotes() {
        assertEquals("hello\nworld", values(ItemType.NOTE, "hello\n\nworld")[ScanParser.NOTES])
        assertTrue(ScanParser.suggest(ItemType.CARD, "  ").isEmpty())
    }

    @Test
    fun rejectsMalformedCheckDigitsEmptyMrzAndWordIfscFalsePositives() {
        assertFalse(ScanParser.luhn("4111-1111"))
        assertFalse(ScanParser.verhoeff("1234ABCD5678"))
        assertNull(ScanParser.ifsc(listOf("NATIONALITY", "INFORMATION")))
        assertEquals("SBIN0001234", ScanParser.ifsc(listOf("IFSC: SBINO001234")))
        assertEquals("YESB0CMSNOC", ScanParser.ifsc(listOf("IFSC: YESB0CMSNOC")))
        assertNull(
            ScanParser.passportMrz(
                listOf("P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<", "<<<<<<<<<0UTO7408122F1204159ZE184226B<<<<<10"),
            ),
        )
    }

    @Test
    fun findsTheLinesAValueCameFrom() {
        val lines = listOf("SPECIMEN BANK", "4111 1111", "1111 1111", "VALID THRU 09/28", "ALEX M MORGAN")
        assertEquals(listOf(1, 2), ScanParser.sourceLines("4111 1111 1111 1111", lines))
        assertEquals(listOf(3), ScanParser.sourceLines("09/28", lines))
        assertEquals(listOf(4), ScanParser.sourceLines("ALEX M MORGAN", lines))
        assertEquals(emptyList<Int>(), ScanParser.sourceLines("5555 5555 5555 4444", lines))
    }
}
