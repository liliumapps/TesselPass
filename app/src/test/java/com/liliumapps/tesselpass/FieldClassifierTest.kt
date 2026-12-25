package com.liliumapps.tesselpass

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.autofill.FieldClassifier
import com.liliumapps.tesselpass.autofill.FieldInfo
import com.liliumapps.tesselpass.autofill.FieldKind

class FieldClassifierTest {

    private fun kind(info: FieldInfo) = FieldClassifier.classify(info)

    @Test
    fun hintsWinOverEverythingElse() {
        assertEquals(FieldKind.USERNAME, kind(FieldInfo(autofillHints = listOf("emailAddress"), idEntry = "password_box")))
        assertEquals(FieldKind.NEW_PASSWORD, kind(FieldInfo(autofillHints = listOf("newPassword"))))
        assertEquals(FieldKind.OTP, kind(FieldInfo(autofillHints = listOf("smsOTPCode"))))
        assertEquals(FieldKind.CARD_NUMBER, kind(FieldInfo(autofillHints = listOf("creditCardNumber"))))
    }

    @Test
    fun readsHtmlForms() {
        assertEquals(FieldKind.PASSWORD, kind(FieldInfo(htmlTag = "input", htmlAttributes = mapOf("type" to "password", "name" to "pw"))))
        assertEquals(FieldKind.NEW_PASSWORD, kind(FieldInfo(htmlTag = "input", htmlAttributes = mapOf("autocomplete" to "new-password", "type" to "password"))))
        assertEquals(FieldKind.USERNAME, kind(FieldInfo(htmlTag = "input", htmlAttributes = mapOf("type" to "email"))))
        assertEquals(FieldKind.OTP, kind(FieldInfo(htmlTag = "input", htmlAttributes = mapOf("autocomplete" to "one-time-code"))))
        assertEquals(FieldKind.CARD_CVC, kind(FieldInfo(htmlTag = "input", htmlAttributes = mapOf("autocomplete" to "cc-csc"))))
        assertNull(kind(FieldInfo(htmlTag = "input", htmlAttributes = mapOf("type" to "search", "name" to "q"))))
        assertNull(kind(FieldInfo(htmlTag = "input", htmlAttributes = mapOf("type" to "hidden", "name" to "password"))))
    }

    @Test
    fun readsInputTypesAndLabels() {
        val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        assertEquals(FieldKind.PASSWORD, kind(FieldInfo(inputType = password)))
        assertEquals(FieldKind.NEW_PASSWORD, kind(FieldInfo(inputType = password, hint = "Confirm password")))
        assertEquals(FieldKind.PASSWORD, kind(FieldInfo(inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD)))
        assertEquals(FieldKind.USERNAME, kind(FieldInfo(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)))
        assertEquals(FieldKind.USERNAME, kind(FieldInfo(idEntry = "login_field")))
        assertEquals(FieldKind.PASSWORD, kind(FieldInfo(hint = "Passwort")))
        assertEquals(FieldKind.OTP, kind(FieldInfo(hint = "Enter the verification code")))
        assertNull(kind(FieldInfo(hint = "Search contacts")))
        assertNull(kind(FieldInfo(hint = "Your city")))
        assertTrue(FieldClassifier.isPlainText(FieldInfo(inputType = InputType.TYPE_CLASS_TEXT)))
    }

    @Test
    fun oneTimeCodeNamesAndHints() {
        assertEquals(FieldKind.OTP, kind(FieldInfo(autofillHints = listOf("one-time-password"))))
        assertEquals(FieldKind.OTP, kind(FieldInfo(autofillHints = listOf("2faAppOTPCode"))))
        assertEquals(FieldKind.OTP, kind(FieldInfo(hint = "Enter 2FA code")))
        assertEquals(FieldKind.OTP, kind(FieldInfo(idEntry = "input_2FA")))
        assertEquals(FieldKind.OTP, kind(FieldInfo(idEntry = "OTPCode")))
        assertEquals(FieldKind.USERNAME, kind(FieldInfo(htmlTag = "input", htmlAttributes = mapOf("type" to "text", "name" to "userid"))))
        assertEquals(FieldKind.NEW_PASSWORD, kind(FieldInfo(htmlTag = "input", htmlAttributes = mapOf("type" to "password", "name" to "newpassword"))))
        assertEquals(FieldKind.OTP, kind(FieldInfo(htmlTag = "input", htmlAttributes = mapOf("type" to "text", "name" to "mfa"))))
        assertEquals(FieldKind.OTP, kind(FieldInfo(htmlTag = "input", htmlAttributes = mapOf("type" to "tel", "id" to "verification_pin"))))
        // A password field named "code" is still the password.
        assertEquals(FieldKind.PASSWORD, kind(FieldInfo(htmlTag = "input", htmlAttributes = mapOf("type" to "password", "name" to "code"))))
    }

    @Test
    fun phoneAndNumberFieldsCanBeTheUsername() {
        assertEquals(FieldKind.USERNAME, kind(FieldInfo(autofillHints = listOf("login"))))
        assertTrue(FieldClassifier.isPlainText(FieldInfo(autofillHints = listOf("phoneNumber"))))
        assertTrue(FieldClassifier.isPlainText(FieldInfo(inputType = InputType.TYPE_CLASS_PHONE)))
        assertTrue(FieldClassifier.isPlainText(FieldInfo(inputType = InputType.TYPE_CLASS_NUMBER)))
        assertTrue(FieldClassifier.isPlainText(FieldInfo(htmlTag = "input", htmlAttributes = mapOf("type" to "number"))))
    }
}
