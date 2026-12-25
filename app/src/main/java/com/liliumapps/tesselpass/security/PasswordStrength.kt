package com.liliumapps.tesselpass.security

import com.nulabinc.zxcvbn.Feedback
import com.nulabinc.zxcvbn.Pattern
import com.nulabinc.zxcvbn.StandardDictionaries
import com.nulabinc.zxcvbn.StandardKeyboards
import com.nulabinc.zxcvbn.ZxcvbnBuilder
import com.nulabinc.zxcvbn.matchers.Dictionary
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.uiText
import java.util.Collections
import java.util.Enumeration
import java.util.Locale
import java.util.ResourceBundle
import kotlin.math.log2
import kotlin.math.min

/**
 * Password strength from zxcvbn (Dropbox's estimator, via zxcvbn4j): it models how a cracker
 * actually guesses — dictionaries, common passwords, names, keyboard patterns, dates, repeats,
 * l33t substitutions — and reports the guesses needed. [Result.entropyBits] is log2 of that
 * guess count, so it means "bits an attacker has to search", not character-class entropy.
 *
 * Two additions to stock zxcvbn:
 *  - The EFF wordlist the generator draws passphrases from is one of its dictionaries, so a
 *    passphrase is priced as words an attacker would enumerate, not as random letters.
 *  - zxcvbn prices characters it can't match to any pattern at 10 guesses each, which rates a
 *    random 16-character password at ~53 bits. Unmatched runs that mix at least three character
 *    classes — what random output looks like — are credited at the size of the character set
 *    instead. Anything built from words, names, dates, keyboard walks or repeats keeps zxcvbn's
 *    estimate.
 */
object PasswordStrength {

    /**
     * Minimum estimated bits for anything that protects an offline-encrypted vault or export.
     * Set for memorability (four random words and a number clear it) and safe because every
     * guess costs a full Argon2id run of at least 64 MiB × 3 passes (see KdbxKdf): ~2^45
     * guesses then take thousands of GPU-years.
     */
    const val MIN_VAULT_BITS = 45.0

    /** Where the meter reads "Strong". */
    private const val STRONG_BITS = 70.0

    /** zxcvbn's cost grows with length; beyond this the estimate only gets stronger. */
    private const val MAX_EVALUATED_CHARS = 100

    /** [label] is English, for logs and reports; the meter shows [com.liliumapps.tesselpass.ui.labelRes]. */
    enum class Level(val label: String) {
        Empty(""),
        Critical("Very weak"),
        Weak("Weak"),
        Fair("Fair"),
        Good("Good"),
        Strong("Strong"),
    }

    data class Result(
        val level: Level,
        /** 0f..1f for progress bars. */
        val fraction: Float,
        val entropyBits: Double,
        val suggestions: List<UiText>,
    )

    private val zxcvbn by lazy {
        // Include hyphen-stripped forms of hyphenated EFF words (e.g. "t-shirt" -> "tshirt")
        // so stripping passphrase separators doesn't inflate their score.
        val effWords = PasswordGenerator.wordlist
            .flatMap { w -> if ('-' in w) listOf(w, w.replace("-", "")) else listOf(w) }
            .distinct()
        ZxcvbnBuilder()
            .dictionaries(StandardDictionaries.loadAllDictionaries())
            .dictionary(Dictionary("eff_large_wordlist", effWords))
            .keyboards(StandardKeyboards.loadAllKeyboards())
            .build()
    }

    fun evaluate(password: String): Result {
        if (password.isEmpty()) {
            return Result(Level.Empty, 0f, 0.0, listOf(uiText(R.string.strength_enter_password)))
        }
        val candidate = password.take(MAX_EVALUATED_CHARS)
        val strength = synchronized(zxcvbn) { zxcvbn.measure(candidate) }
        var bits = bitsOf(strength)
        // zxcvbn charges for every separator and capital in "Word-Word-Word", inflating a
        // passphrase by ~25 bits. An attacker tries the common separators and casings
        // cheaply, so also score the bare lowercase words and keep the lower estimate.
        val words = candidate.split(SEPARATORS).filter { it.isNotEmpty() }
        if (words.size >= 2 && words.all { it.isWordLike() || it.all(Char::isLetter) || it.all(Char::isDigit) } && words.count { it.isWordLike() } >= 2) {
            val bare = synchronized(zxcvbn) { zxcvbn.measure(words.joinToString("").lowercase()) }
            bits = minOf(bits, bitsOf(bare) + SEPARATOR_AND_CASE_BITS)
        }

        val suggestions = if (bits >= MIN_VAULT_BITS) {
            listOf(uiText(R.string.strength_hard_to_guess))
        } else {
            // zxcvbn's feedback comes back as its message keys, shown through our own strings.
            val feedback = strength.feedback.withResourceBundle(MessageKeys)
            buildList {
                feedback.warning?.takeIf { it.isNotBlank() }?.let { add(feedbackText(it)) }
                feedback.suggestions.filter { it.isNotBlank() }.forEach { add(feedbackText(it)) }
                add(PASSPHRASE_TIP)
            }.distinct()
        }

        return Result(levelFor(bits), fractionFor(bits), bits, suggestions)
    }

    /** For generated secrets, where the true entropy is known exactly. */
    fun fromKnownEntropy(entropyBits: Double): Result {
        val level = levelFor(entropyBits)
        val suggestions = if (entropyBits >= MIN_VAULT_BITS) {
            listOf(uiText(R.string.strength_generated_strong))
        } else {
            listOf(uiText(R.string.strength_generated_more_words))
        }
        return Result(level, fractionFor(entropyBits), entropyBits, suggestions)
    }

    val PASSPHRASE_TIP: UiText = uiText(R.string.strength_passphrase_tip)

    /** Answers every lookup with the key itself, so zxcvbn's feedback yields its message keys. */
    private object MessageKeys : ResourceBundle() {
        override fun handleGetObject(key: String): Any = key
        override fun getKeys(): Enumeration<String> = Collections.emptyEnumeration()
    }

    /** One of zxcvbn's message keys as our string; a key added in a newer zxcvbn shows its English. */
    private fun feedbackText(key: String): UiText =
        FEEDBACK[key]?.let { uiText(it) } ?: UiText.Raw(if (englishFeedback.containsKey(key)) englishFeedback.getString(key) else key)

    private val englishFeedback by lazy { ResourceBundle.getBundle("com/nulabinc/zxcvbn/messages", Locale.ROOT) }

    private val FEEDBACK: Map<String, Int> = mapOf(
        Feedback.EXTRA_SUGGESTIONS_ADD_ANOTHER_WORD to R.string.strength_zx_add_another_word,
        Feedback.DEFAULT_SUGGESTIONS_USE_FEW_WORDS to R.string.strength_zx_use_few_words,
        Feedback.DEFAULT_SUGGESTIONS_NO_NEED_SYMBOLS to R.string.strength_zx_no_need_symbols,
        Feedback.DICTIONARY_WARNING_PASSWORDS_TOP10 to R.string.strength_zx_top10,
        Feedback.DICTIONARY_WARNING_PASSWORDS_TOP100 to R.string.strength_zx_top100,
        Feedback.DICTIONARY_WARNING_PASSWORDS_VERY_COMMON to R.string.strength_zx_very_common,
        Feedback.DICTIONARY_WARNING_PASSWORDS_SIMILAR to R.string.strength_zx_similar,
        Feedback.DICTIONARY_WARNING_ENGLISH_WIKIPEDIA_ITSELF to R.string.strength_zx_word_itself,
        Feedback.DICTIONARY_WARNING_ETC_NAMES_THEMSELVES to R.string.strength_zx_names_themselves,
        Feedback.DICTIONARY_WARNING_ETC_NAMES_COMMON to R.string.strength_zx_names_common,
        Feedback.DICTIONARY_SUGGESTIONS_CAPITALIZATION to R.string.strength_zx_capitalization,
        Feedback.DICTIONARY_SUGGESTIONS_ALL_UPPERCASE to R.string.strength_zx_all_uppercase,
        Feedback.DICTIONARY_SUGGESTIONS_REVERSED to R.string.strength_zx_reversed,
        Feedback.DICTIONARY_SUGGESTIONS_L33T to R.string.strength_zx_l33t,
        Feedback.SPATIAL_WARNING_STRAIGHT_ROWS_OF_KEYS to R.string.strength_zx_straight_rows,
        Feedback.SPATIAL_WARNING_SHORT_KEYBOARD_PATTERNS to R.string.strength_zx_short_keyboard,
        Feedback.SPATIAL_SUGGESTIONS_USE_LONGER_KEYBOARD_PATTERN to R.string.strength_zx_longer_keyboard,
        Feedback.REPEAT_WARNING_LIKE_AAA to R.string.strength_zx_repeat_aaa,
        Feedback.REPEAT_WARNING_LIKE_ABCABCABC to R.string.strength_zx_repeat_abc,
        Feedback.REPEAT_SUGGESTIONS_AVOID_REPEATED_WORDS to R.string.strength_zx_avoid_repeats,
        Feedback.SEQUENCE_WARNING_LIKE_ABCOR6543 to R.string.strength_zx_sequences,
        Feedback.SEQUENCE_SUGGESTIONS_AVOID_SEQUENCES to R.string.strength_zx_avoid_sequences,
        Feedback.REGEX_WARNING_RECENT_YEARS to R.string.strength_zx_recent_years,
        Feedback.REGEX_SUGGESTIONS_AVOID_RECENT_YEARS to R.string.strength_zx_avoid_recent_years,
        Feedback.DATE_WARNING_DATES to R.string.strength_zx_dates,
        Feedback.DATE_SUGGESTIONS_AVOID_DATES to R.string.strength_zx_avoid_dates,
    )

    private fun characterClasses(token: CharSequence): Int = listOf(
        token.any { it in 'a'..'z' },
        token.any { it in 'A'..'Z' },
        token.any { it in '0'..'9' },
        token.any { !it.isLetterOrDigit() },
    ).count { it }

    private val SEPARATORS = Regex("[\\s\\-_.,+]+")
    private const val SEPARATOR_AND_CASE_BITS = 3.0

    /** Mostly letters, allowing a short number on the end ("Rants42"). */
    private fun String.isWordLike(): Boolean = length >= 3 && count(Char::isLetter) >= length - 2

    private fun bitsOf(strength: com.nulabinc.zxcvbn.Strength): Double {
        val unmatchedCredit = strength.sequence
            .filter { it.pattern == Pattern.Bruteforce && characterClasses(it.token) >= 3 }
            .sumOf { match -> match.token.length * (log2(alphabetSize(match.token)) - log2(10.0)).coerceAtLeast(0.0) }
        return log2(strength.guesses.coerceAtLeast(1.0)) + unmatchedCredit
    }

    /** Symbols an attacker must try per character for a run like [token]. */
    private fun alphabetSize(token: CharSequence): Double {
        var size = 0
        if (token.any { it in 'a'..'z' }) size += 26
        if (token.any { it in 'A'..'Z' }) size += 26
        if (token.any { it in '0'..'9' }) size += 10
        if (token.any { !it.isLetterOrDigit() }) size += 33
        if (token.any { it.code > 127 && it.isLetterOrDigit() }) size += 100
        return size.coerceAtLeast(10).toDouble()
    }

    private fun levelFor(bits: Double): Level = when {
        bits < 28 -> Level.Critical
        bits < 38 -> Level.Weak
        bits < MIN_VAULT_BITS -> Level.Fair
        bits < STRONG_BITS -> Level.Good
        else -> Level.Strong
    }

    private fun fractionFor(bits: Double): Float = min(1f, (bits / 110.0).toFloat())
}
