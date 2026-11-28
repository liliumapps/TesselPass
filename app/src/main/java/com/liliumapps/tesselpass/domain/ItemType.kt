package com.liliumapps.tesselpass.domain

/**
 * The kinds of secret a Tessel Pass vault can hold. Each type declares a [schema] of fields the
 * editor renders dynamically. The type itself is stored in the KDBX entry's custom data.
 */
enum class ItemType(
    val displayName: String,
    val schema: List<FieldSpec>,
) {
    LOGIN(
        "Login",
        listOf(
            FieldSpec("username", "Username", FieldKind.TEXT, attribute = KdbxField.USER_NAME),
            FieldSpec("password", "Password", FieldKind.SECRET, attribute = KdbxField.PASSWORD),
            FieldSpec("url", "Website", FieldKind.URL, attribute = KdbxField.URL),
            FieldSpec("appId", "Android app ID", FieldKind.TEXT, attribute = "AndroidApp"),
        ),
    ),
    // A secure note is a KeePass entry whose body is the standard Notes field.
    NOTE("Secure Note", emptyList()),
    CARD(
        "Payment Card",
        listOf(
            FieldSpec("cardholder", "Cardholder Name", FieldKind.TEXT, attribute = "Cardholder"),
            FieldSpec("number", "Card Number", FieldKind.SECRET, monospace = true, attribute = "Card Number"),
            FieldSpec("brand", "Brand", FieldKind.TEXT, attribute = "Brand"),
            FieldSpec("expiry", "Expiry (MM/YY)", FieldKind.TEXT, attribute = "Expiry"),
            FieldSpec("cvv", "CVV/CVC", FieldKind.SECRET, monospace = true, attribute = "CVV"),
            FieldSpec("pin", "PIN", FieldKind.SECRET, monospace = true, attribute = "PIN"),
        ),
    ),
    IDENTITY(
        "Identity",
        listOf(
            FieldSpec("fullName", "Full Name", FieldKind.TEXT, attribute = "Full Name"),
            FieldSpec("email", "Email", FieldKind.EMAIL, attribute = "Email"),
            FieldSpec("phone", "Phone", FieldKind.TEXT, attribute = "Phone"),
            FieldSpec("address", "Address", FieldKind.MULTILINE, attribute = "Address"),
            FieldSpec("company", "Company", FieldKind.TEXT, attribute = "Company"),
            FieldSpec("passport", "Passport No.", FieldKind.SECRET, attribute = "Passport"),
            FieldSpec("ssn", "National ID / SSN", FieldKind.SECRET, attribute = "National ID"),
        ),
    ),
    WIFI(
        "Wi-Fi Network",
        listOf(
            FieldSpec("ssid", "Network Name (SSID)", FieldKind.TEXT, attribute = "SSID"),
            FieldSpec("password", "Password", FieldKind.SECRET, attribute = KdbxField.PASSWORD),
            FieldSpec("security", "Security", FieldKind.TEXT, attribute = "Security"),
        ),
    ),
    CRYPTO(
        "Crypto Wallet",
        listOf(
            FieldSpec("coin", "Coin / Chain", FieldKind.TEXT, attribute = "Coin"),
            FieldSpec("address", "Public Address", FieldKind.TEXT, monospace = true, attribute = "Public Address"),
            FieldSpec("seed", "Recovery Phrase", FieldKind.SECRET, multilineSecret = true, attribute = "Recovery Phrase"),
            FieldSpec("privateKey", "Private Key", FieldKind.SECRET, monospace = true, attribute = "Private Key"),
            FieldSpec("password", "Wallet Password", FieldKind.SECRET, attribute = KdbxField.PASSWORD),
        ),
    ),
    SERVER(
        "Server / SSH",
        listOf(
            FieldSpec("host", "Host / IP", FieldKind.TEXT, monospace = true, attribute = "Host"),
            FieldSpec("port", "Port", FieldKind.NUMBER, attribute = "Port"),
            FieldSpec("username", "Username", FieldKind.TEXT, attribute = KdbxField.USER_NAME),
            FieldSpec("password", "Password", FieldKind.SECRET, attribute = KdbxField.PASSWORD),
            FieldSpec("privateKey", "Private Key", FieldKind.SECRET, multilineSecret = true, attribute = "Private Key"),
        ),
    ),
    DATABASE(
        "Database",
        listOf(
            FieldSpec("engine", "Engine", FieldKind.TEXT, attribute = "Engine"),
            FieldSpec("host", "Host", FieldKind.TEXT, monospace = true, attribute = "Host"),
            FieldSpec("port", "Port", FieldKind.NUMBER, attribute = "Port"),
            FieldSpec("database", "Database", FieldKind.TEXT, attribute = "Database"),
            FieldSpec("username", "Username", FieldKind.TEXT, attribute = KdbxField.USER_NAME),
            FieldSpec("password", "Password", FieldKind.SECRET, attribute = KdbxField.PASSWORD),
        ),
    ),
    API_KEY(
        "API Key",
        listOf(
            FieldSpec("service", "Service", FieldKind.TEXT, attribute = "Service"),
            FieldSpec("key", "API Key", FieldKind.SECRET, monospace = true, attribute = "API Key"),
            FieldSpec("secret", "API Secret", FieldKind.SECRET, monospace = true, attribute = "API Secret"),
            FieldSpec("endpoint", "Endpoint", FieldKind.URL, attribute = KdbxField.URL),
        ),
    ),
    BANK(
        "Bank Account",
        listOf(
            FieldSpec("bank", "Bank Name", FieldKind.TEXT, attribute = "Bank"),
            FieldSpec("holder", "Account Holder", FieldKind.TEXT, attribute = "Account Holder"),
            FieldSpec("account", "Account Number", FieldKind.SECRET, monospace = true, attribute = "Account Number"),
            FieldSpec("routing", "Routing / IFSC / SWIFT", FieldKind.SECRET, monospace = true, attribute = "Routing"),
            FieldSpec("iban", "IBAN", FieldKind.SECRET, monospace = true, attribute = "IBAN"),
            FieldSpec("pin", "PIN", FieldKind.SECRET, monospace = true, attribute = "PIN"),
        ),
    );

    companion object {
        fun fromName(name: String?): ItemType =
            entries.firstOrNull { it.name == name } ?: LOGIN
    }
}

enum class FieldKind {
    TEXT, SECRET, MULTILINE, EMAIL, URL, NUMBER,
    /** A day, stored as an ISO date ("2031-04-15") so every KeePass app reads it the same. */
    DATE,
    PHONE,
}

/** The standard KeePass entry fields every KDBX entry carries. */
object KdbxField {
    const val TITLE = "Title"
    const val USER_NAME = "UserName"
    const val PASSWORD = "Password"
    const val URL = "URL"
    const val NOTES = "Notes"

    val standard = setOf(TITLE, USER_NAME, PASSWORD, URL, NOTES)
}

/**
 * Declarative description of a single field within an item type's schema.
 * [attribute] is the KeePass entry field the value is stored under, so the vault reads
 * naturally in KeePassXC and other KDBX clients.
 */
data class FieldSpec(
    val key: String,
    val label: String,
    val kind: FieldKind,
    val monospace: Boolean = false,
    /** SECRET fields that should render as a masked multi-line box (seed phrases, keys). */
    val multilineSecret: Boolean = false,
    val attribute: String,
) {
    val isSecret: Boolean get() = kind == FieldKind.SECRET
}
