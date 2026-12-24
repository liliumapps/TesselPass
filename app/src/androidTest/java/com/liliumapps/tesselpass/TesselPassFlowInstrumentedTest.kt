package com.liliumapps.tesselpass

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class TesselPassFlowInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun createItemLockUnlockAndKeepTheVaultEncrypted() {
        val masterPassword = "Xk9#mP2vL7@nQ4wR"
        val title = "UiAuditLogin"
        val username = "ui-audit-user"
        val itemPassword = "UiAuditSecret2026!"

        // A fresh install opens with "How Tessel Pass works" first (once).
        composeRule.waitUntil(30_000) {
            listOf("Skip", "Create my vault").any { composeRule.onAllNodes(hasText(it)).fetchSemanticsNodes().isNotEmpty() }
        }
        if (composeRule.onAllNodes(hasText("Skip")).fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onNodeWithText("Skip").performClick()
        }
        waitForText("Create my vault")
        composeRule.onNodeWithText("Create my vault").performClick()
        waitForText("New vault")
        // Fields: vault name, master password, confirm.
        composeRule.onAllNodes(hasSetTextAction())[1].performTextInput(masterPassword)
        composeRule.onAllNodes(hasSetTextAction())[2].performTextInput(masterPassword)
        composeRule.onNodeWithText("Create vault").performScrollTo().performClick()

        waitForText("Nothing here yet", timeoutMillis = 120_000)
        composeRule.onNodeWithContentDescription("New item").performClick()
        waitForText("New item")
        composeRule.onNodeWithText("Login").performClick()
        waitForText("One-time code")
        // Fields: title, username, password, website, app ID, TOTP, notes, tag.
        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput(title)
        composeRule.onAllNodes(hasSetTextAction())[1].performTextInput(username)
        composeRule.onAllNodes(hasSetTextAction())[2].performTextInput(itemPassword)
        composeRule.onNodeWithText("Save").performClick()

        waitForText(title)
        composeRule.onNodeWithContentDescription("Lock vault").performClick()
        waitForText("Master password")

        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput(masterPassword)
        composeRule.onNodeWithText("Unlock").performClick()
        waitForText(title, timeoutMillis = 120_000)

        assertVaultFilesExclude(title, username, itemPassword, masterPassword)
    }

    private fun waitForText(text: String, timeoutMillis: Long = 30_000) {
        composeRule.waitUntil(timeoutMillis) {
            composeRule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun assertVaultFilesExclude(vararg secrets: String) {
        // The KDBX vaults plus the DataStore files beside them.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val files = context.filesDir.walkTopDown().filter(File::isFile).toList()
        check(files.any { it.extension == "kdbx" }) { "No vault file found" }

        files.forEach { file ->
            val bytes = file.readBytes()
            secrets.forEach { secret ->
                assertFalse(
                    "${file.name} contains plaintext test secret",
                    bytes.containsSubsequence(secret.toByteArray(Charsets.UTF_8)),
                )
            }
        }
    }

    private fun ByteArray.containsSubsequence(needle: ByteArray): Boolean {
        if (needle.isEmpty() || needle.size > size) return false
        return indices
            .take(size - needle.size + 1)
            .any { offset ->
                needle.indices.all { index -> this[offset + index] == needle[index] }
            }
    }
}
