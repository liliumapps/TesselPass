package com.liliumapps.tesselpass.security

import java.security.SecureRandom
import kotlin.math.ln

/**
 * Cryptographically-strong password & passphrase generator.
 */
object PasswordGenerator {

    private val random = SecureRandom()

    private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
    private const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val DIGITS = "0123456789"
    private const val HEX_LOWER = "0123456789abcdef"
    private const val HEX_UPPER = "0123456789ABCDEF"
    private const val SYMBOLS = "!@#$%^&*()-_=+[]{};:,.?/"
    // Characters that look alike; excluded when "avoid ambiguous" is on.
    private const val AMBIGUOUS = "Il1O0o|`'\";:.,{}[]()/\\"

    const val DEFAULT_PATTERN = "aaaa-aaaa-aaaa-ss"

    data class Options(
        val length: Int = 20,
        val useLower: Boolean = true,
        val useUpper: Boolean = true,
        val useDigits: Boolean = true,
        val useSymbols: Boolean = true,
        val avoidAmbiguous: Boolean = false,
        val excludedChars: String = "",
        val customSymbols: String? = null,
    )

    fun generate(options: Options): String {
        val symbolPool = options.customSymbols
            ?.takeIf { it.isNotEmpty() }
            ?.toList()?.distinct()?.joinToString("")
            ?: SYMBOLS
        val pools = buildList {
            if (options.useLower) add(filter(LOWER, options.avoidAmbiguous, options.excludedChars))
            if (options.useUpper) add(filter(UPPER, options.avoidAmbiguous, options.excludedChars))
            if (options.useDigits) add(filter(DIGITS, options.avoidAmbiguous, options.excludedChars))
            if (options.useSymbols) add(filter(symbolPool, options.avoidAmbiguous, options.excludedChars))
        }.filter { it.isNotEmpty() }

        if (pools.isEmpty()) return ""
        val length = options.length.coerceAtLeast(pools.size)

        val chars = CharArray(length)
        // Guarantee at least one char from each selected pool.
        for (i in pools.indices) chars[i] = pools[i][random.nextInt(pools[i].length)]
        val all = pools.joinToString("")
        for (i in pools.size until length) chars[i] = all[random.nextInt(all.length)]

        // Fisher–Yates shuffle so the guaranteed chars aren't stuck at the front.
        for (i in chars.indices.reversed()) {
            val j = random.nextInt(i + 1)
            val tmp = chars[i]; chars[i] = chars[j]; chars[j] = tmp
        }
        return String(chars)
    }

    /**
     * Generate a password matching [pattern]:
     * - `d` = digit, `l` = lowercase, `u` = uppercase, `a` = alphanumeric,
     * - `s` = symbol, `A` = any class, `h`/`H` = hex lower/upper,
     * - `\<c>` = literal `<c>`, any other char = literal.
     *
     * Empty when [excludedChars] leaves nothing for a class the pattern asks for: an excluded
     * character is never used after all, and a character is never left out quietly.
     */
    fun generatePattern(
        pattern: String,
        excludedChars: String = "",
        customSymbols: String? = null,
        avoidAmbiguous: Boolean = false,
    ): String {
        if (pattern.isEmpty()) return ""
        val symBase = customSymbols?.takeIf { it.isNotEmpty() }?.toList()?.distinct()?.joinToString("") ?: SYMBOLS
        fun pick(base: String): Char? {
            val pool = filter(base, avoidAmbiguous, excludedChars).ifEmpty { return null }
            return pool[random.nextInt(pool.length)]
        }
        val out = StringBuilder(pattern.length)
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i++]
            if (ch == '\\') {
                if (i < pattern.length) out.append(pattern[i++])
                continue
            }
            when (ch) {
                'd' -> out.append(pick(DIGITS) ?: return "")
                'l' -> out.append(pick(LOWER) ?: return "")
                'u' -> out.append(pick(UPPER) ?: return "")
                'a' -> out.append(pick(LOWER + UPPER + DIGITS) ?: return "")
                's' -> out.append(pick(symBase) ?: return "")
                'A' -> out.append(pick(LOWER + UPPER + DIGITS + symBase) ?: return "")
                'h' -> out.append(pick(HEX_LOWER) ?: return "")
                'H' -> out.append(pick(HEX_UPPER) ?: return "")
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    private fun filter(pool: String, avoidAmbiguous: Boolean, excludedChars: String = ""): String =
        pool.filter { ch ->
            (!avoidAmbiguous || ch !in AMBIGUOUS) && ch !in excludedChars
        }

    // ---- Passphrase (diceware-style) ------------------------------------------------
    // Four words and a number (~60 bits) comfortably clear the 45-bit master-password minimum
    // while staying easy to remember; six words (~77 bits) suit secrets that are stored, not typed.

    data class PassphraseOptions(
        val wordCount: Int = 6,
        val separator: String = "-",
        val capitalize: Boolean = true,
        val includeNumber: Boolean = true,
    )

    fun generatePassphrase(options: PassphraseOptions): String {
        val words = (0 until options.wordCount.coerceIn(2, 12)).map {
            val w = WORDLIST[random.nextInt(WORDLIST.size)]
            if (options.capitalize) w.replaceFirstChar { c -> c.uppercase() } else w
        }.toMutableList()
        if (options.includeNumber && words.isNotEmpty()) {
            val idx = random.nextInt(words.size)
            words[idx] = words[idx] + (10 + random.nextInt(90))
        }
        return words.joinToString(options.separator)
    }

    fun passphraseEntropyBits(options: PassphraseOptions): Double {
        val wordCount = options.wordCount.coerceIn(2, 12)
        val wordEntropy = wordCount * (ln(WORDLIST.size.toDouble()) / ln(2.0))
        val numberEntropy = if (options.includeNumber) {
            ln((wordCount * 90).toDouble()) / ln(2.0)
        } else {
            0.0
        }
        return wordEntropy + numberEntropy
    }

    /**
     * The EFF large wordlist (7,776 words, ~12.9 bits each), designed for dice-style passphrases:
     * words are distinct, memorable and free of shared prefixes. Six words carry ~77 bits.
     * Wordlist by the Electronic Frontier Foundation, CC BY 3.0.
     */
    internal val wordlist: List<String> get() = WORDLIST

    // Absolute, so it still resolves after R8 renames this class.
    private const val WORDLIST_RESOURCE = "/com/liliumapps/tesselpass/security/eff_large_wordlist.txt"

    private val WORDLIST: List<String> by lazy {
        val stream = requireNotNull(PasswordGenerator::class.java.getResourceAsStream(WORDLIST_RESOURCE)) {
            "missing passphrase wordlist"
        }
        stream.bufferedReader().useLines { lines -> lines.map(String::trim).filter(String::isNotEmpty).toList() }
            .also { check(it.size == 7_776) { "unexpected wordlist size" } }
    }
}
