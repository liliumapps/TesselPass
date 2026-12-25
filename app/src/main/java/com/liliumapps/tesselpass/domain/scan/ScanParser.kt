package com.liliumapps.tesselpass.domain.scan

import androidx.annotation.StringRes
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.ItemType
import java.time.LocalDate
import java.time.YearMonth

/**
 * Turns text read off a card or document into field suggestions for an item. Numbers are only
 * suggested when their check digits work out (Luhn for cards, Verhoeff for Aadhaar, mod-97 for
 * IBAN, the MRZ check digits for passports), so OCR misreads don't fill in plausible nonsense.
 */
object ScanParser {

    /** A value for one field; [key] is a schema field key, or [TITLE] / [NOTES]. [label] is its shown name. */
    data class Suggestion(val key: String, @param:StringRes val label: Int, val value: String)

    const val TITLE = "title"
    const val NOTES = "notes"

    /** The item's expiry date (KDBX expiry), as an ISO date "2031-04-15". */
    const val EXPIRES = "expires"

    /** A date of birth (ISO date); there's no such field, so it goes into a custom field. */
    const val BIRTH_DATE = "birthDate"

    private const val CUSTOM_PREFIX = "custom:"

    /** The key that fills custom field [label] (made if the item has none of that name). */
    fun customKey(label: String): String = CUSTOM_PREFIX + label

    /** The custom field label [key] fills, or null for other keys. */
    fun customLabel(key: String): String? = key.takeIf { it.startsWith(CUSTOM_PREFIX) }?.removePrefix(CUSTOM_PREFIX)

    /**
     * The day a scanned or typed date names, for the item's expiry: an ISO date, a day/month/year
     * date ("15/04/2031", "15.04.31") or a card's month and year ("04/31", the month's last day).
     */
    fun parseDate(text: String): LocalDate? {
        val t = text.trim()
        runCatching { LocalDate.parse(t) }.getOrNull()?.let { return it }
        Regex("^(\\d{1,2})[./\\- ](\\d{1,2})[./\\- ](\\d{2}|\\d{4})$").find(t)?.let { m ->
            val (d, mo, y) = m.destructured
            return runCatching { LocalDate.of(fullYear(y), mo.toInt(), d.toInt()) }.getOrNull()
        }
        Regex("^(0?[1-9]|1[0-2])\\s?/\\s?(\\d{2}|20\\d{2})$").find(t)?.let { m ->
            val (mo, y) = m.destructured
            return runCatching { YearMonth.of(fullYear(y), mo.toInt()).atEndOfMonth() }.getOrNull()
        }
        return null
    }

    /** "31" is 2031, as on cards and documents still in use; four digits stay as they are. */
    private fun fullYear(y: String): Int = if (y.length == 4) y.toInt() else 2000 + y.toInt()

    fun suggest(type: ItemType, text: String): List<Suggestion> {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val found = linkedMapOf<String, Suggestion>()
        fun add(key: String, @StringRes label: Int, value: String?) {
            val v = value?.trim()
            if (!v.isNullOrEmpty() && key !in found) found[key] = Suggestion(key, label, v)
        }
        when (type) {
            ItemType.CARD -> {
                val number = cardNumber(lines)
                add("number", R.string.scan_label_card_number, number?.chunked(4)?.joinToString(" "))
                add("brand", R.string.scan_label_brand, number?.let(::cardBrand))
                add("expiry", R.string.scan_label_expiry, expiry(lines))
                add("cardholder", R.string.scan_label_cardholder, cardholder(lines))
                add(TITLE, R.string.scan_label_title, issuer(lines))
            }
            ItemType.IDENTITY -> {
                val mrz = passportMrz(lines)
                add("fullName", R.string.scan_label_full_name, mrz?.name)
                add("passport", R.string.scan_label_passport_no, mrz?.number ?: passportNumber(lines))
                add("ssn", R.string.scan_label_national_id, aadhaar(lines) ?: pan(lines))
                add("email", R.string.scan_label_email, email(lines))
                add("phone", R.string.scan_label_phone, phone(lines))
                add(EXPIRES, R.string.scan_label_item_expires, mrz?.expiryDate?.toString())
                add(BIRTH_DATE, R.string.scan_label_birth_date, mrz?.birthDate?.toString())
                if (mrz != null) add(TITLE, R.string.scan_label_title, "Passport")
            }
            ItemType.BANK -> {
                add("bank", R.string.scan_label_bank, issuer(lines))
                add("account", R.string.scan_label_account_number, accountNumber(lines))
                add("routing", R.string.scan_label_ifsc_swift, ifsc(lines) ?: swift(lines))
                add("iban", R.string.scan_label_iban, iban(lines))
                add("holder", R.string.scan_label_account_holder, labelled(lines, "name", "account holder", "a/c holder"))
            }
            ItemType.WIFI -> {
                add("ssid", R.string.scan_label_network_name, labelled(lines, "ssid", "network name", "network", "wi-fi name", "wifi name"))
                add("password", R.string.scan_label_password, labelled(lines, "wpa key", "wpa2 key", "wifi key", "wi-fi key", "network key", "password", "passphrase", "key"))
            }
            ItemType.LOGIN -> {
                add("username", R.string.scan_label_username, labelled(lines, "username", "user name", "user id", "login") ?: email(lines))
                add("password", R.string.scan_label_password, labelled(lines, "password", "pass"))
                add("url", R.string.scan_label_website, url(lines))
            }
            else -> {
                add("username", R.string.scan_label_username, labelled(lines, "username", "user name", "user id"))
                add("password", R.string.scan_label_password, labelled(lines, "password"))
            }
        }
        if (lines.isNotEmpty()) add(NOTES, R.string.scan_label_all_text, lines.joinToString("\n"))
        return found.values.toList()
    }

    /**
     * Which of [lines] a suggested [value] was read from, so it can be marked on the photo.
     * Numbers may be split over neighbouring lines (a card number printed in two rows).
     */
    fun sourceLines(value: String, lines: List<String>): List<Int> {
        val digits = value.filter(Char::isDigit)
        if (digits.length >= 6 && digits.length * 2 >= value.count { !it.isWhitespace() }) {
            val lineDigits = lines.map { fixDigits(it).filter(Char::isDigit) }
            lineDigits.indexOfFirst { digits in it }.takeIf { it >= 0 }?.let { return listOf(it) }
            for (start in lines.indices) {
                var joined = ""
                for (end in start until minOf(lines.size, start + 4)) {
                    joined += lineDigits[end]
                    if (digits in joined) return (start..end).filter { lineDigits[it].isNotEmpty() }
                    if (!digits.startsWith(joined)) break
                }
            }
            return emptyList()
        }
        val wanted = value.filterNot(Char::isWhitespace).lowercase()
        if (wanted.isEmpty()) return emptyList()
        return lines.indices.filter { i ->
            val have = lines[i].filterNot(Char::isWhitespace).lowercase()
            have.isNotEmpty() && (wanted in have || (have.length >= 4 && have in wanted))
        }.take(3)
    }

    // ---- Cards ----------------------------------------------------------------------

    private val cardCandidate = Regex("(?<!\\d)(?:\\d[ -]?){12,18}\\d(?!\\d)")

    fun cardNumber(lines: List<String>): String? =
        lines.asSequence()
            .flatMap { line -> cardCandidate.findAll(fixDigits(line)).map { it.value.filter(Char::isDigit) } }
            .firstOrNull { it.length in 13..19 && luhn(it) }

    fun luhn(number: String): Boolean {
        if (number.isEmpty() || !number.all { it in '0'..'9' }) return false
        var sum = 0
        number.reversed().forEachIndexed { i, c ->
            var d = c - '0'
            if (i % 2 == 1) { d *= 2; if (d > 9) d -= 9 }
            sum += d
        }
        return sum % 10 == 0
    }

    fun cardBrand(number: String): String? {
        val two = number.take(2).toIntOrNull() ?: return null
        val four = number.take(4).toIntOrNull() ?: 0
        return when {
            number.startsWith("4") -> "Visa"
            two in 51..55 || four in 2221..2720 -> "Mastercard"
            two == 34 || two == 37 -> "American Express"
            number.startsWith("6011") || two == 65 && number.length == 16 && !number.startsWith("6521") && !number.startsWith("6522") -> "Discover"
            two == 60 || two == 81 || two == 82 || number.startsWith("508") || number.startsWith("6521") || number.startsWith("6522") -> "RuPay"
            two == 35 -> "JCB"
            two == 36 || two == 38 || two == 30 -> "Diners Club"
            else -> null
        }
    }

    private val expiryPattern = Regex("(?<![\\d/])(0[1-9]|1[0-2])\\s?/\\s?(\\d{2}|20\\d{2})(?![\\d/])")

    /** "MM/YY", preferring a date near "valid thru" / "exp" over "valid from". */
    fun expiry(lines: List<String>): String? {
        val keyword = Regex("(?i)(thru|through|exp\\w*|upto|until|end)\\W*$")
        val all = lines.flatMap { line ->
            var previousEnd = 0
            expiryPattern.findAll(line).map { m ->
                val labelled = keyword.containsMatchIn(line.substring(previousEnd, m.range.first))
                previousEnd = m.range.last + 1
                Triple(m.groupValues[1], m.groupValues[2].takeLast(2), labelled)
            }.toList()
        }
        val preferred = all.firstOrNull { it.third } ?: all.maxByOrNull { (mm, yy) -> yy + mm }
        return preferred?.let { (mm, yy) -> "$mm/$yy" }
    }

    private val notNames = setOf(
        "BANK", "DEBIT", "CREDIT", "CARD", "VISA", "MASTERCARD", "RUPAY", "PLATINUM", "GOLD", "CLASSIC",
        "SIGNATURE", "INFINITE", "WORLD", "BUSINESS", "VALID", "THRU", "FROM", "MONTH", "YEAR", "ELECTRONIC",
        "USE", "ONLY", "INTERNATIONAL", "MEMBER", "SINCE", "AMERICAN", "EXPRESS", "PREPAID", "CONTACTLESS",
    )

    /** A line of two to four letter-only words in capitals that isn't card branding. */
    fun cardholder(lines: List<String>): String? =
        lines.firstOrNull { line ->
            val words = line.split(Regex("\\s+"))
            words.size in 2..4 &&
                words.all { w -> w.length >= 1 && w.all { it.isLetter() || it == '.' } && w == w.uppercase() } &&
                words.none { it.trimEnd('.') in notNames }
        }

    /** The issuing bank, from a line naming one. */
    fun issuer(lines: List<String>): String? =
        lines.firstOrNull { Regex("(?i)\\bbank\\b").containsMatchIn(it) && it.length <= 40 }
            ?.split(Regex("\\s+"))
            ?.joinToString(" ") { w ->
                when {
                    w.uppercase() in smallWords -> w.lowercase()
                    // Short capitals that aren't words are initials: HSBC, ICBC, ANZ.
                    w.length <= 5 && w.all(Char::isUpperCase) && w !in plainWords -> w
                    else -> w.lowercase().replaceFirstChar(Char::uppercase)
                }
            }

    private val smallWords = setOf("OF", "THE", "AND", "&")
    private val plainWords = setOf("BANK", "STATE", "TRUST", "UNION", "FIRST", "BANCO", "CO.", "LTD", "LTD.", "CITY")

    // ---- Identity -------------------------------------------------------------------

    /** What a passport's MRZ holds; a date is null when its check digit fails. */
    data class Mrz(
        val name: String,
        val number: String,
        val birthDate: LocalDate? = null,
        val expiryDate: LocalDate? = null,
    )

    /** The two 44-character lines of a passport's machine-readable zone (ICAO 9303 TD3). */
    fun passportMrz(lines: List<String>): Mrz? {
        val cleaned = lines.map { it.replace(" ", "").uppercase() }
        val first = cleaned.indexOfFirst { it.startsWith("P") && it.length >= 40 && it.count { c -> c == '<' } >= 5 }
        if (first < 0 || first + 1 >= cleaned.size) return null
        val l1 = cleaned[first].padEnd(44, '<').take(44)
        val l2 = cleaned[first + 1].padEnd(44, '<').take(44)
        val number = l2.substring(0, 9)
        if (mrzCheck(number) != l2[9]) return null
        val trimmedNumber = number.trimEnd('<')
        if (trimmedNumber.isEmpty() || !trimmedNumber.any(Char::isLetterOrDigit)) return null
        val names = l1.substring(5).split("<<", limit = 2)
        val surname = names[0].replace('<', ' ').trim()
        val given = names.getOrNull(1)?.replace('<', ' ')?.trim().orEmpty()
        val name = listOf(given, surname).filter { it.isNotEmpty() }.joinToString(" ")
            .split(' ').filter { it.isNotEmpty() }
            .joinToString(" ") { it.lowercase().replaceFirstChar(Char::uppercase) }
        // Date of birth at 13–18 and expiry at 21–26 (YYMMDD), each followed by its check digit.
        val birth = l2.substring(13, 19).takeIf { mrzCheck(it) == l2[19] }?.let { mrzDate(it, birth = true) }
        val expiry = l2.substring(21, 27).takeIf { mrzCheck(it) == l2[27] }?.let { mrzDate(it, birth = false) }
        return Mrz(name, trimmedNumber, birth, expiry)
    }

    /**
     * A YYMMDD date. Two-digit years are ambiguous: a birth year can't be in the future, and a
     * passport is valid for at most a few decades, so its expiry is taken to be after 2000.
     */
    internal fun mrzDate(yymmdd: String, birth: Boolean, today: LocalDate = LocalDate.now()): LocalDate? {
        if (yymmdd.length != 6 || !yymmdd.all(Char::isDigit)) return null
        val yy = yymmdd.substring(0, 2).toInt()
        val month = yymmdd.substring(2, 4).toInt()
        val day = yymmdd.substring(4, 6).toInt()
        val year = if (birth) {
            val thisCentury = 2000 + yy
            val afterToday = thisCentury > today.year ||
                (thisCentury == today.year && (month > today.monthValue || (month == today.monthValue && day > today.dayOfMonth)))
            if (afterToday) 1900 + yy else thisCentury
        } else {
            2000 + yy
        }
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    fun mrzCheck(field: String): Char {
        val weights = intArrayOf(7, 3, 1)
        val sum = field.mapIndexed { i, c ->
            val v = when (c) {
                in '0'..'9' -> c - '0'
                in 'A'..'Z' -> c - 'A' + 10
                else -> 0
            }
            v * weights[i % 3]
        }.sum()
        return '0' + sum % 10
    }

    fun passportNumber(lines: List<String>): String? =
        lines.asSequence().mapNotNull { Regex("\\b[A-Z][0-9]{7}\\b").find(it.uppercase())?.value }.firstOrNull()

    /** An Indian PAN: five letters, four digits, a letter (fourth letter is the holder type). */
    fun pan(lines: List<String>): String? =
        lines.asSequence().mapNotNull { Regex("\\b[A-Z]{3}[ABCFGHLJPT][A-Z][0-9]{4}[A-Z]\\b").find(it.uppercase())?.value }.firstOrNull()

    /** A 12-digit Aadhaar number that passes its Verhoeff check digit. */
    fun aadhaar(lines: List<String>): String? =
        lines.asSequence()
            .flatMap { Regex("(?<!\\d)[2-9]\\d{3}\\s?\\d{4}\\s?\\d{4}(?!\\d)").findAll(fixDigits(it)).map { m -> m.value.filter(Char::isDigit) } }
            .firstOrNull(::verhoeff)
            ?.chunked(4)?.joinToString(" ")

    private val verhoeffD = arrayOf(
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9), intArrayOf(1, 2, 3, 4, 0, 6, 7, 8, 9, 5),
        intArrayOf(2, 3, 4, 0, 1, 7, 8, 9, 5, 6), intArrayOf(3, 4, 0, 1, 2, 8, 9, 5, 6, 7),
        intArrayOf(4, 0, 1, 2, 3, 9, 5, 6, 7, 8), intArrayOf(5, 9, 8, 7, 6, 0, 4, 3, 2, 1),
        intArrayOf(6, 5, 9, 8, 7, 1, 0, 4, 3, 2), intArrayOf(7, 6, 5, 9, 8, 2, 1, 0, 4, 3),
        intArrayOf(8, 7, 6, 5, 9, 3, 2, 1, 0, 4), intArrayOf(9, 8, 7, 6, 5, 4, 3, 2, 1, 0),
    )
    private val verhoeffP = arrayOf(
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9), intArrayOf(1, 5, 7, 6, 2, 8, 3, 0, 9, 4),
        intArrayOf(5, 8, 0, 3, 7, 9, 6, 1, 4, 2), intArrayOf(8, 9, 1, 6, 0, 4, 3, 5, 2, 7),
        intArrayOf(9, 4, 5, 3, 1, 2, 6, 8, 7, 0), intArrayOf(4, 2, 8, 6, 5, 7, 3, 9, 0, 1),
        intArrayOf(2, 7, 9, 3, 8, 0, 6, 4, 1, 5), intArrayOf(7, 0, 4, 6, 9, 1, 3, 2, 5, 8),
    )

    fun verhoeff(number: String): Boolean {
        if (number.isEmpty() || !number.all { it in '0'..'9' }) return false
        var c = 0
        number.reversed().forEachIndexed { i, ch -> c = verhoeffD[c][verhoeffP[i % 8][ch - '0']] }
        return c == 0
    }

    fun email(lines: List<String>): String? =
        lines.asSequence().mapNotNull { Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}").find(it)?.value }.firstOrNull()

    fun phone(lines: List<String>): String? =
        lines.asSequence().mapNotNull { Regex("(?<![\\d])(?:\\+\\d{1,3}[ -]?)?\\d{3,5}[ -]?\\d{3,4}[ -]?\\d{3,4}(?![\\d])").find(it)?.value }
            .firstOrNull { it.count(Char::isDigit) in 10..13 }

    fun url(lines: List<String>): String? =
        lines.asSequence().mapNotNull { Regex("(?i)\\b(?:https?://)?(?:www\\.)?[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.(?:com|in|org|net|io|co|app|dev|gov|edu)(?:/\\S*)?").find(it)?.value }
            .firstOrNull { "@" !in it }

    // ---- Bank -----------------------------------------------------------------------

    fun ifsc(lines: List<String>): String? =
        lines.asSequence().mapNotNull { fixIfsc(it.uppercase()) }.firstOrNull()

    private fun fixIfsc(line: String): String? =
        Regex("\\b([A-Z]{4})([0O])([A-Z0-9]{6})\\b")
            .findAll(line)
            .firstOrNull { it.groupValues[2] == "0" || it.groupValues[3].any(Char::isDigit) }
            ?.let { "${it.groupValues[1]}0${it.groupValues[3]}" }

    fun swift(lines: List<String>): String? =
        lines.firstOrNull { Regex("(?i)swift|bic").containsMatchIn(it) }
            ?.let { Regex("\\b[A-Z]{6}[A-Z0-9]{2}(?:[A-Z0-9]{3})?\\b").find(it.uppercase().substringAfter(":"))?.value }

    fun iban(lines: List<String>): String? =
        lines.asSequence()
            .mapNotNull { Regex("\\b[A-Z]{2}\\d{2}(?: ?[A-Z0-9]){11,30}\\b").find(it.uppercase())?.value?.replace(" ", "") }
            .firstOrNull(::ibanValid)
            ?.chunked(4)?.joinToString(" ")

    fun ibanValid(iban: String): Boolean {
        if (iban.length !in 15..34) return false
        val rearranged = iban.drop(4) + iban.take(4)
        var remainder = 0
        for (c in rearranged) {
            val digits = if (c.isDigit()) "$c" else if (c in 'A'..'Z') "${c - 'A' + 10}" else return false
            for (d in digits) remainder = (remainder * 10 + (d - '0')) % 97
        }
        return remainder == 1
    }

    fun accountNumber(lines: List<String>): String? {
        val labelled = lines.firstOrNull { Regex("(?i)a/?c|account|acct").containsMatchIn(it) }
        val search = listOfNotNull(labelled) + lines
        return search.asSequence()
            .mapNotNull { Regex("(?<!\\d)\\d{9,18}(?!\\d)").find(fixDigits(it).replace(" ", ""))?.value }
            .firstOrNull()
    }

    // ---- Labels ---------------------------------------------------------------------

    /** The value after "label:" (or on the next line), for the first label found. */
    fun labelled(lines: List<String>, vararg labels: String): String? {
        for (label in labels) {
            val pattern = Regex("^\\s*${Regex.escape(label)}\\s*(?:[:=\\-]|\\s)\\s*(.+)$", RegexOption.IGNORE_CASE)
            lines.forEachIndexed { i, line ->
                pattern.find(line)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && !it.endsWith(":") }?.let { return it }
                if (line.trim().trimEnd(':').equals(label, ignoreCase = true)) lines.getOrNull(i + 1)?.let { return it.trim() }
            }
        }
        return null
    }

    /** OCR often reads digits in number fields as look-alike letters. */
    private fun fixDigits(line: String): String =
        Regex("[0-9OoIlSB ]{12,}").replace(line) { m ->
            m.value.map { c -> when (c) { 'O', 'o' -> '0'; 'I', 'l' -> '1'; 'S' -> '5'; 'B' -> '8'; else -> c } }.joinToString("")
        }
}
