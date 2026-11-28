package com.liliumapps.tesselpass.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.FieldSpec
import com.liliumapps.tesselpass.domain.IssueKind
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.SortOrder
import com.liliumapps.tesselpass.domain.ThemeMode
import com.liliumapps.tesselpass.security.PasswordStrength
import com.liliumapps.tesselpass.ui.screens.item.AttachmentKind
import com.liliumapps.tesselpass.ui.theme.AccentPalette

// Localized names for model enums. The models keep English labels for the vault file and
// exports (KDBX attribute names, CXF field titles); anything shown on the phone goes through these.

@StringRes
fun ItemType.labelRes(): Int =
    when (this) {
        ItemType.LOGIN -> R.string.type_login
        ItemType.NOTE -> R.string.type_note
        ItemType.CARD -> R.string.type_card
        ItemType.IDENTITY -> R.string.type_identity
        ItemType.WIFI -> R.string.type_wifi
        ItemType.CRYPTO -> R.string.type_crypto
        ItemType.SERVER -> R.string.type_server
        ItemType.DATABASE -> R.string.type_database
        ItemType.API_KEY -> R.string.type_api_key
        ItemType.BANK -> R.string.type_bank
    }

/** The shown name of [field], one of this type's [ItemType.schema] fields. */
@StringRes
fun ItemType.fieldLabelRes(field: FieldSpec): Int =
    when (this) {
        ItemType.LOGIN -> when (field.key) {
            "username" -> R.string.field_login_username
            "password" -> R.string.field_login_password
            "url" -> R.string.field_login_url
            "appId" -> R.string.field_login_app_id
            else -> null
        }
        ItemType.NOTE -> null
        ItemType.CARD -> when (field.key) {
            "cardholder" -> R.string.field_card_cardholder
            "number" -> R.string.field_card_number
            "brand" -> R.string.field_card_brand
            "expiry" -> R.string.field_card_expiry
            "cvv" -> R.string.field_card_cvv
            "pin" -> R.string.field_card_pin
            else -> null
        }
        ItemType.IDENTITY -> when (field.key) {
            "fullName" -> R.string.field_identity_full_name
            "email" -> R.string.field_identity_email
            "phone" -> R.string.field_identity_phone
            "address" -> R.string.field_identity_address
            "company" -> R.string.field_identity_company
            "passport" -> R.string.field_identity_passport
            "ssn" -> R.string.field_identity_ssn
            else -> null
        }
        ItemType.WIFI -> when (field.key) {
            "ssid" -> R.string.field_wifi_ssid
            "password" -> R.string.field_wifi_password
            "security" -> R.string.field_wifi_security
            else -> null
        }
        ItemType.CRYPTO -> when (field.key) {
            "coin" -> R.string.field_crypto_coin
            "address" -> R.string.field_crypto_address
            "seed" -> R.string.field_crypto_seed
            "privateKey" -> R.string.field_crypto_private_key
            "password" -> R.string.field_crypto_password
            else -> null
        }
        ItemType.SERVER -> when (field.key) {
            "host" -> R.string.field_server_host
            "port" -> R.string.field_server_port
            "username" -> R.string.field_server_username
            "password" -> R.string.field_server_password
            "privateKey" -> R.string.field_server_private_key
            else -> null
        }
        ItemType.DATABASE -> when (field.key) {
            "engine" -> R.string.field_database_engine
            "host" -> R.string.field_database_host
            "port" -> R.string.field_database_port
            "database" -> R.string.field_database_database
            "username" -> R.string.field_database_username
            "password" -> R.string.field_database_password
            else -> null
        }
        ItemType.API_KEY -> when (field.key) {
            "service" -> R.string.field_api_key_service
            "key" -> R.string.field_api_key_key
            "secret" -> R.string.field_api_key_secret
            "endpoint" -> R.string.field_api_key_endpoint
            else -> null
        }
        ItemType.BANK -> when (field.key) {
            "bank" -> R.string.field_bank_bank
            "holder" -> R.string.field_bank_holder
            "account" -> R.string.field_bank_account
            "routing" -> R.string.field_bank_routing
            "iban" -> R.string.field_bank_iban
            "pin" -> R.string.field_bank_pin
            else -> null
        }
    } ?: error("${field.key} is not a $this field")

@StringRes
fun SortOrder.labelRes(): Int =
    when (this) {
        SortOrder.TITLE_ASC -> R.string.sort_title_asc
        SortOrder.TITLE_DESC -> R.string.sort_title_desc
        SortOrder.RECENT -> R.string.sort_recent
        SortOrder.CREATED -> R.string.sort_created
        SortOrder.TYPE -> R.string.sort_type
    }

@StringRes
fun ThemeMode.labelRes(): Int =
    when (this) {
        ThemeMode.SYSTEM -> R.string.theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
    }

@StringRes
fun AccentPalette.labelRes(): Int =
    when (this) {
        AccentPalette.Teal -> R.string.accent_teal
        AccentPalette.Lilium -> R.string.accent_lilium
        AccentPalette.Ocean -> R.string.accent_ocean
        AccentPalette.Amber -> R.string.accent_amber
        AccentPalette.Rose -> R.string.accent_rose
        AccentPalette.Graphite -> R.string.accent_graphite
        AccentPalette.Forest -> R.string.accent_forest
        AccentPalette.Lagoon -> R.string.accent_lagoon
        AccentPalette.Indigo -> R.string.accent_indigo
        AccentPalette.Orchid -> R.string.accent_orchid
        AccentPalette.Copper -> R.string.accent_copper
        AccentPalette.Mocha -> R.string.accent_mocha
    }

/** The meter's word for [this] level; null for an empty password, which shows none. */
@StringRes
fun PasswordStrength.Level.labelRes(): Int? =
    when (this) {
        PasswordStrength.Level.Empty -> null
        PasswordStrength.Level.Critical -> R.string.strength_critical
        PasswordStrength.Level.Weak -> R.string.strength_weak
        PasswordStrength.Level.Fair -> R.string.strength_fair
        PasswordStrength.Level.Good -> R.string.strength_good
        PasswordStrength.Level.Strong -> R.string.strength_strong
    }

@StringRes
fun IssueKind.labelRes(): Int =
    when (this) {
        IssueKind.WEAK -> R.string.issue_weak
        IssueKind.REUSED -> R.string.issue_reused
        IssueKind.OLD -> R.string.issue_old
        IssueKind.SHORT -> R.string.issue_short
        IssueKind.EXPIRED -> R.string.issue_expired
        IssueKind.EXPIRING_SOON -> R.string.issue_expiring_soon
        IssueKind.DUPLICATE -> R.string.issue_duplicate
    }

@StringRes
fun AttachmentKind.labelRes(): Int =
    when (this) {
        AttachmentKind.IMAGE -> R.string.attachment_kind_image
        AttachmentKind.PDF -> R.string.attachment_kind_pdf
        AttachmentKind.TEXT -> R.string.attachment_kind_text
        AttachmentKind.OTHER -> R.string.attachment_kind_other
    }

@Composable
@ReadOnlyComposable
fun ItemType.label(): String = stringResource(labelRes())

@Composable
@ReadOnlyComposable
fun ItemType.fieldLabel(field: FieldSpec): String = stringResource(fieldLabelRes(field))
