package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.autofill.AutofillViewModel
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.FieldReferences
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.SecurityAnalyzer
import com.liliumapps.tesselpass.domain.VaultItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldReferencesTest {

    private val ssoId = "01020304-0506-0708-090a-0b0c0d0e0f10"
    private val sso = VaultItem(
        id = ssoId,
        type = ItemType.LOGIN,
        title = "Corporate SSO",
        fields = mapOf(
            "username" to "alice@corp.example",
            "password" to "correct-horse-battery-staple",
            "url" to "https://sso.corp.example",
        ),
        customFields = listOf(CustomField("Tenant", "acme-eu")),
        notes = "Main work account",
    )

    @Test
    fun resolvesUuidTitleUrlAndCustomFieldReferences() {
        val child = VaultItem(
            id = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            type = ItemType.LOGIN,
            title = "Jira",
            fields = mapOf(
                "username" to "{REF:U@I:0102030405060708090A0B0C0D0E0F10}",
                "password" to "{REF:P@T:Corporate SSO}",
                "url" to "https://jira.{S:Domain}",
            ),
            customFields = listOf(
                CustomField("Domain", "corp.example"),
                CustomField("Info", "{TITLE} ({USERNAME})"),
            ),
        )
        val all = listOf(sso, child)

        assertTrue(FieldReferences.isPureReference(child.fields["password"]!!))
        assertEquals("alice@corp.example", FieldReferences.resolve(child.fields["username"]!!, child, all))
        assertEquals("correct-horse-battery-staple", FieldReferences.resolve(child.fields["password"]!!, child, all))
        assertEquals("https://jira.corp.example", FieldReferences.resolve(child.fields["url"]!!, child, all))
        assertEquals("Jira (alice@corp.example)", FieldReferences.resolve(child.customFields[1].value, child, all))
        assertEquals("0102030405060708090A0B0C0D0E0F10", FieldReferences.resolve("{REF:I@O:acme-eu}", child, all))
    }

    @Test
    fun breaksCyclesSafelyWithoutStackOverflow() {
        val a = VaultItem(id = "11111111-1111-1111-1111-111111111111", title = "A", fields = mapOf("password" to "{REF:P@T:B}"))
        val b = VaultItem(id = "22222222-2222-2222-2222-222222222222", title = "B", fields = mapOf("password" to "{REF:P@T:A}"))
        val resolved = FieldReferences.resolve(a.fields["password"]!!, a, listOf(a, b))
        assertEquals("{REF:P@T:B}", resolved)
    }

    @Test
    fun resolvesTotpPlaceholderWhenTimeIsProvided() {
        val item = VaultItem(
            title = "VPN",
            fields = mapOf("password" to "prefix-{TOTP}"),
            totpSecret = "JBSWY3DPEHPK3PXP",
        )
        val resolved = FieldReferences.resolve(item.fields["password"]!!, item, listOf(item), nowMillis = 59_000L)
        assertTrue(resolved.startsWith("prefix-"))
        assertEquals("prefix-".length + 6, resolved.length)
        assertFalse("{TOTP}" in resolved)
    }

    @Test
    fun resolvesTotpPlaceholderForHotpItemsUsingCounter() {
        // RFC 4226 Appendix D test vector: secret "12345678901234567890" (Base32: GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ), counter 1 -> 287082
        val item = VaultItem(
            title = "Hardware Token",
            fields = mapOf("password" to "pin-{TOTP}"),
            totpSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",
            totpCounter = 1L,
        )
        val resolved = FieldReferences.resolve(item.fields["password"]!!, item, listOf(item), nowMillis = 59_000L)
        assertEquals("pin-287082", resolved)
    }

    @Test
    fun securityAnalyzerSkipsPureReferencePasswords() {
        val child1 = VaultItem(title = "App 1", fields = mapOf("password" to "{REF:P@I:0102030405060708090A0B0C0D0E0F10}"))
        val child2 = VaultItem(title = "App 2", fields = mapOf("password" to "{REF:P@I:0102030405060708090A0B0C0D0E0F10}"))
        val report = SecurityAnalyzer.analyze(listOf(sso, child1, child2), now = 1_000_000L)
        assertEquals(1, report.total)
        assertTrue(report.reused.isEmpty())
        assertTrue(report.weak.isEmpty())
    }

    @Test
    fun secretsReachedThroughReferencesAreRecognised() {
        val item = VaultItem(
            id = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            type = ItemType.LOGIN,
            title = "Site",
            fields = mapOf("username" to "bob", "password" to "pw", "url" to "https://site.example/?p={PASSWORD}"),
            customFields = listOf(CustomField("PIN", "1234", secret = true), CustomField("Tenant", "acme"), CustomField("Via", "{S:PIN}")),
            totpSecret = "JBSWY3DPEHPK3PXP",
        )
        val all = listOf(sso, item)
        listOf("{REF:P@T:Corporate SSO}", "{PASSWORD}", "{TOTP}", "{S:PIN}", "x {S:Via}", "{URL}", "{REF:A@I:${item.id}}").forEach {
            assertTrue(it, FieldReferences.revealsSecret(it, item, all))
            assertEquals("", FieldReferences.resolvePlain(it, item, all))
        }
        listOf("plain", "{USERNAME}", "{S:Tenant}", "{REF:U@T:Corporate SSO}", "{REF:P@T:Nobody}").forEach {
            assertFalse(it, FieldReferences.revealsSecret(it, item, all))
        }
        assertEquals("alice@corp.example", FieldReferences.resolvePlain("{REF:U@T:Corporate SSO}", item, all))
    }

    @Test
    fun savingANewPasswordChangesTheReferencedLoginAndKeepsTheReferences() {
        val child = VaultItem(
            id = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            type = ItemType.LOGIN,
            title = "Jira",
            fields = mapOf("username" to "{REF:U@T:Corporate SSO}", "password" to "{REF:P@T:Corporate SSO}"),
        )
        val all = listOf(sso, child)
        val (same, owner) = AutofillViewModel.updatedLogin(child, "alice@corp.example", "new-password", all, 9L)
        assertEquals(child, same)
        assertEquals(sso.id, owner!!.id)
        assertEquals("new-password", owner.fields["password"])

        val (plain, none) = AutofillViewModel.updatedLogin(sso, "alice@corp.example", "new-password", all, 9L)
        assertEquals("new-password", plain.fields["password"])
        assertEquals(null, none)

        val broken = child.copy(fields = mapOf("username" to "bob", "password" to "{REF:P@T:Nobody}"))
        assertEquals("new-password", AutofillViewModel.updatedLogin(broken, "bob", "new-password", all, 9L).first.fields["password"])
    }
}
