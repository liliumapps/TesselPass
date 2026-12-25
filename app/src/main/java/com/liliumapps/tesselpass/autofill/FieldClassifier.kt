package com.liliumapps.tesselpass.autofill

import android.text.InputType

/** What a form field asks for, as far as filling it goes. */
enum class FieldKind {
    USERNAME,
    PASSWORD,
    NEW_PASSWORD,
    OTP,
    CARD_NUMBER,
    CARD_EXPIRY,
    CARD_EXPIRY_MONTH,
    CARD_EXPIRY_YEAR,
    CARD_CVC,
    CARD_HOLDER,
    ;

    val isLogin: Boolean get() = this == USERNAME || this == PASSWORD || this == NEW_PASSWORD || this == OTP
    val isCard: Boolean get() = name.startsWith("CARD_")
}

/**
 * The signals a field gives about itself, copied out of an `AssistStructure.ViewNode` so the
 * classification below is plain Kotlin and testable.
 */
data class FieldInfo(
    val autofillHints: List<String> = emptyList(),
    /** HTML attributes for WebView and browser fields (`type`, `name`, `id`, `autocomplete`…). */
    val htmlAttributes: Map<String, String> = emptyMap(),
    val htmlTag: String? = null,
    val inputType: Int = 0,
    val idEntry: String? = null,
    val hint: String? = null,
    val contentDescription: String? = null,
)

/**
 * Decides what a field is, from the strongest signal down: explicit autofill hints, the HTML
 * `autocomplete` and `type` attributes, the Android input type, then words in the field's id,
 * hint or label (in a few languages). Returns null for fields to leave alone, like search boxes.
 */
object FieldClassifier {

    fun classify(field: FieldInfo): FieldKind? {
        fromHints(field.autofillHints)?.let { return it }
        val attrs = field.htmlAttributes.mapKeys { it.key.lowercase() }
        fromAutocomplete(attrs["autocomplete"])?.let { return it }

        val rawParts = listOfNotNull(field.idEntry, field.hint, field.contentDescription, attrs["name"], attrs["id"], attrs["placeholder"], attrs["aria-label"], attrs["label"])
        val words = rawParts.joinToString(" ").lowercase()
        val tokens = tokenize(rawParts)
        if (SEARCH.any { it in words } || attrs["type"]?.lowercase() == "search") return null

        when (attrs["type"]?.lowercase()) {
            "password" -> return if (matchesNewPassword(words, tokens)) FieldKind.NEW_PASSWORD else FieldKind.PASSWORD
            "email" -> return FieldKind.USERNAME
            "hidden", "submit", "button", "checkbox", "radio", "file", "image", "reset" -> return null
        }
        // Web code fields named for what they hold (`name="mfa"`, `id="totp"`, `name="code"`…).
        if (field.htmlTag != null && listOfNotNull(attrs["name"], attrs["id"]).any { it.lowercase() in OTP_FIELD_NAMES }) {
            return FieldKind.OTP
        }

        if (isPasswordInput(field.inputType)) {
            return if (matchesNewPassword(words, tokens)) FieldKind.NEW_PASSWORD else FieldKind.PASSWORD
        }
        val variation = field.inputType and InputType.TYPE_MASK_VARIATION
        val textClass = field.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT
        if (textClass && (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)) {
            return FieldKind.USERNAME
        }

        return when {
            OTP.any { it in words } || OTP_TOKENS.any { it in tokens } -> FieldKind.OTP
            CARD_NUMBER.any { it in words } -> FieldKind.CARD_NUMBER
            CARD_CVC.any { it in words } -> FieldKind.CARD_CVC
            CARD_EXPIRY.any { it in words } -> FieldKind.CARD_EXPIRY
            PASSWORD.any { it in words } || PASSWORD_TOKENS.any { it in tokens } ->
                if (matchesNewPassword(words, tokens)) FieldKind.NEW_PASSWORD else FieldKind.PASSWORD
            USERNAME.any { it in words } || USERNAME_TOKENS.any { it in tokens } -> FieldKind.USERNAME
            else -> null
        }
    }

    private fun matchesNewPassword(words: String, tokens: Set<String>): Boolean =
        NEW_PASSWORD.any { it in words } || NEW_PASSWORD_TOKENS.any { it in tokens }

    /** Split identifiers and labels on punctuation and camelCase/acronym boundaries for exact-word matching. */
    private fun tokenize(parts: List<String>): Set<String> = buildSet {
        for (part in parts) {
            val splitCamel = part
                .replace(ACRONYM_BOUNDARY, "$1 $2")
                .replace(CAMEL_BOUNDARY, "$1 $2")
            for (token in splitCamel.split(NON_WORD)) {
                if (token.isNotEmpty()) add(token.lowercase())
            }
        }
    }

    /**
     * A text, phone or plain number field nothing else claimed; the one just before a password is
     * taken as the username. Phone fields count because many apps sign in with a phone number
     * ("Phone or User ID"); they only become the username next to a password, so a phone field on
     * an address form is left alone.
     */
    fun isPlainText(field: FieldInfo): Boolean {
        if (field.autofillHints.any { it.lowercase().let { h -> h.startsWith("phone") || h == "tel" || h.startsWith("tel-") } }) return true
        val type = field.htmlAttributes.entries.firstOrNull { it.key.equals("type", true) }?.value?.lowercase()
        if (field.htmlTag != null) return type == null || type == "text" || type == "tel" || type == "number"
        val cls = field.inputType and InputType.TYPE_MASK_CLASS
        val variation = field.inputType and InputType.TYPE_MASK_VARIATION
        return cls == InputType.TYPE_CLASS_TEXT || cls == InputType.TYPE_CLASS_PHONE ||
            (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_NORMAL)
    }

    private fun isPasswordInput(inputType: Int): Boolean {
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return (cls == InputType.TYPE_CLASS_TEXT && variation in TEXT_PASSWORD_VARIATIONS) ||
            (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    private fun fromHints(hints: List<String>): FieldKind? {
        for (raw in hints) {
            val hint = raw.lowercase()
            when {
                hint == "newpassword" || hint == "new-password" -> return FieldKind.NEW_PASSWORD
                // Before "password": `one-time-password` is a code, not the password.
                hint.contains("otp") || hint.startsWith("one-time") || hint == "2facode" -> return FieldKind.OTP
                hint.contains("password") -> return FieldKind.PASSWORD
                hint == "username" || hint == "newusername" || hint == "login" || hint.contains("email") -> return FieldKind.USERNAME
                hint == "creditcardnumber" -> return FieldKind.CARD_NUMBER
                hint == "creditcardexpirationdate" -> return FieldKind.CARD_EXPIRY
                hint == "creditcardexpirationmonth" -> return FieldKind.CARD_EXPIRY_MONTH
                hint == "creditcardexpirationyear" -> return FieldKind.CARD_EXPIRY_YEAR
                hint == "creditcardsecuritycode" -> return FieldKind.CARD_CVC
            }
            fromAutocomplete(hint)?.let { return it }
        }
        return null
    }

    private fun fromAutocomplete(value: String?): FieldKind? {
        val tokens = value?.lowercase()?.split(' ')?.filter { it.isNotBlank() } ?: return null
        for (token in tokens) {
            when (token) {
                "username", "email" -> return FieldKind.USERNAME
                "current-password" -> return FieldKind.PASSWORD
                "new-password" -> return FieldKind.NEW_PASSWORD
                "one-time-code" -> return FieldKind.OTP
                "cc-number" -> return FieldKind.CARD_NUMBER
                "cc-exp" -> return FieldKind.CARD_EXPIRY
                "cc-exp-month" -> return FieldKind.CARD_EXPIRY_MONTH
                "cc-exp-year" -> return FieldKind.CARD_EXPIRY_YEAR
                "cc-csc" -> return FieldKind.CARD_CVC
                "cc-name" -> return FieldKind.CARD_HOLDER
                "off" -> {}
            }
        }
        return null
    }

    private val TEXT_PASSWORD_VARIATIONS = setOf(
        InputType.TYPE_TEXT_VARIATION_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
    )

    private val ACRONYM_BOUNDARY = Regex("([A-Z]+)([A-Z][a-z])")
    private val CAMEL_BOUNDARY = Regex("([a-z])([A-Z])")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

    private val SEARCH = listOf("search", "query", "suche", "buscar", "recherche")
    private val PASSWORD = listOf(
        "password", "passwd", "passcode", "passwort", "kennwort", "contraseña", "contrasena",
        "mot de passe", "motdepasse", "senha", "wachtwoord", "lösenord", "пароль", "パスワード", "密码", "密碼",
        "비밀번호", "पासवर्ड", "कूटशब्द", "şifre", "hasło", "haslo",
    )
    private val PASSWORD_TOKENS = setOf("pass", "pwd")
    private val NEW_PASSWORD = listOf("confirm", "repeat", "retype", "newpassword", "neue", "nouveau", "nuevo", "novo")
    private val NEW_PASSWORD_TOKENS = setOf("new")
    private val USERNAME = listOf(
        "login", "email", "e-mail", "account", "identifier", "username", "userid", "benutzer",
        "usuario", "utilisateur", "nom d'utilisateur", "correo", "логин", "почта", "ユーザー", "用户名", "아이디", "उपयोगकर्ता",
    )
    private val USERNAME_TOKENS = setOf("user", "mail")
    private val OTP = listOf("one-time", "onetime", "totp", "otpcode", "2facode", "verification code", "verificationcode", "auth code", "authcode", "security code")
    private val OTP_TOKENS = setOf("otp", "2fa")
    /** Exact web field names and ids used for one-time codes (from KeePassDX's list and common sites). */
    private val OTP_FIELD_NAMES = setOf(
        "2fa", "2fpin", "app_otp", "app_totp", "auth", "authcode", "challenge", "code", "idvpin", "mfa", "mfacode",
        "otp", "otpcode", "otp_code", "token", "totp", "totppin", "totp_code", "two-factor", "twofa", "twofactor",
        "verification_code", "verification_pin", "verificationcode",
    )
    private val CARD_NUMBER = listOf("cardnumber", "card number", "card_number", "cc-number", "ccnumber", "card-number")
    private val CARD_CVC = listOf("cvv", "cvc", "csc", "cvn", "securitycode")
    private val CARD_EXPIRY = listOf("expiry", "expiration", "exp-date", "expdate", "cc-exp", "valid thru", "mm/yy")
}
