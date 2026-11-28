package com.liliumapps.tesselpass.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyOff
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.KeyHelp
import com.liliumapps.tesselpass.ui.design.KeyHelpButton
import com.liliumapps.tesselpass.ui.design.KeyHelpContent
import com.liliumapps.tesselpass.ui.design.KeyHelpSheet
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.ProBadge
import com.liliumapps.tesselpass.ui.design.ProRequiredDialog
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.SheetPageHeader
import com.liliumapps.tesselpass.ui.design.YubiKeyChoice
import com.liliumapps.tesselpass.ui.design.YubiKeyListener
import com.liliumapps.tesselpass.ui.design.YubiKeyPrompt
import com.liliumapps.tesselpass.ui.design.YubiKeyTestPage
import com.liliumapps.tesselpass.ui.rememberUiToast
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * Settings › Vault security › YubiKey: the row, with its ⓘ help, and the sheet it opens. In the
 * sheet, "Use a YubiKey" shows the slot toggle and "Test key" right under it; then add it,
 * change the key or its slot, or, with "No YubiKey", remove it ([onRemove] asks the
 * person to confirm first, and it's offered only when [canRemove], i.e. not the vault's only key).
 * Testing uses a throwaway challenge, nothing from the vault. Adding and changing re-key the
 * vault with a response read from the key; the key's slot is set up elsewhere (Yubico
 * Authenticator / YubiKey Manager).
 */
@Composable
fun YubiKeySettingsRow(viewModel: SettingsViewModel, canRemove: Boolean, onRemove: () -> Unit) {
    val vault by viewModel.vault.collectAsStateWithLifecycle()
    val slot = vault?.yubiKeySlot
    var sheet by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }

    QpRow(
        title = stringResource(R.string.yubikey_title_optional),
        subtitle = slot?.let { stringResource(R.string.yubikey_slot, it) } ?: stringResource(R.string.vault_security_not_used_optional),
        leading = { LeadingIcon(Icons.Filled.VpnKey) },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KeyHelpButton(KeyHelp.YUBIKEY) { help = true }
            }
        },
        showChevron = true,
        onClick = { sheet = true },
    )

    if (sheet) {
        YubiKeySheet(
            viewModel,
            canRemove = canRemove,
            onRemove = { sheet = false; onRemove() },
            onDismiss = { sheet = false },
        )
    }
    if (help) KeyHelpSheet(KeyHelp.YUBIKEY, onDismiss = { help = false })
}

/** What the YubiKey sheet shows: the choice, or one of its inner pages (with a back arrow). */
private enum class YubiKeyPage { CHOICE, TEST, HELP }

/**
 * The YubiKey sheet: the choice (as when creating a vault), and what it would change. The sheet
 * reads the key with its own listener; while the vault is re-keyed it shows the key's prompt.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun YubiKeySheet(viewModel: SettingsViewModel, canRemove: Boolean, onRemove: () -> Unit, onDismiss: () -> Unit) {
    val vault by viewModel.vault.collectAsStateWithLifecycle()
    val busy by viewModel.yubiKeyBusy.collectAsStateWithLifecycle()
    val keyState by viewModel.yubiKey.state.collectAsStateWithLifecycle()
    val status by viewModel.yubiKey.slotStatus.collectAsStateWithLifecycle()
    val slot = vault?.yubiKeySlot
    var chosen by rememberSaveable { mutableStateOf(slot) }
    var page by rememberSaveable { mutableStateOf(YubiKeyPage.CHOICE) }
    val uiToast = rememberUiToast()
    YubiKeyListener(viewModel.yubiKey, readSlots = !busy)
    // Leaving stops waiting for the key, and forgets what was read from it.
    val keying by rememberUpdatedState(busy)
    DisposableEffect(Unit) { onDispose { if (keying) viewModel.cancelYubiKey() else viewModel.yubiKey.reset() } }

    fun keyVault(newSlot: Int) {
        viewModel.setYubiKey(newSlot) { message, ok ->
            uiToast(message)
            if (ok) onDismiss()
        }
    }

    QpModalSheet(onDismiss = onDismiss) {
        Column(
            Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val back = { page = YubiKeyPage.CHOICE }
            when (page) {
                YubiKeyPage.CHOICE -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.yubikey_title_optional),
                            style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.padding(horizontal = 6.dp).weight(1f),
                        )
                        KeyHelpButton(KeyHelp.YUBIKEY) { page = YubiKeyPage.HELP }
                    }
                    Text(stringResource(R.string.key_help_who), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed, modifier = Modifier.padding(horizontal = 6.dp))
                    if (busy) {
                        YubiKeyPrompt(state = keyState, active = true, onCancel = viewModel::cancelYubiKey)
                    } else {
                        YubiKeyChoice(
                            viewModel.yubiKey,
                            slot = chosen,
                            onSlot = { chosen = it },
                            onTest = { page = YubiKeyPage.TEST },
                        )
                        val next = chosen
                        when {
                            next != null -> {
                                InfoNote(stringResource(R.string.yubikey_backup_warning), tone = BadgeTone.Warn)
                                Text(stringResource(R.string.vault_security_old_copies), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.textMed, modifier = Modifier.padding(horizontal = 6.dp))
                                // A key that can't answer is explained (with how to set it up) before it's challenged.
                                PrimaryButton(
                                    text = stringResource(if (slot == null) R.string.settings_yubikey_add else R.string.settings_yubikey_change),
                                    onClick = { keyVault(next) },
                                    enabled = status?.noneCanAnswer != true,
                                )
                            }
                            slot != null -> QpGroup {
                                item {
                                    QpRow(
                                        title = stringResource(R.string.settings_yubikey_remove),
                                        subtitle = stringResource(if (canRemove) R.string.vault_security_remove_confirm_first else R.string.vault_error_yubikey_only_key),
                                        titleColor = MaterialTheme.ext.danger,
                                        leading = { LeadingIcon(Icons.Filled.KeyOff, tint = MaterialTheme.ext.danger, background = MaterialTheme.ext.dangerSoft) },
                                        enabled = canRemove,
                                        onClick = onRemove,
                                    )
                                }
                            }
                        }
                    }
                }
                YubiKeyPage.TEST -> YubiKeyTestPage(viewModel.yubiKey, onBack = back)
                YubiKeyPage.HELP -> {
                    SheetPageHeader(stringResource(KeyHelp.YUBIKEY.title), onBack = back)
                    KeyHelpContent(KeyHelp.YUBIKEY)
                }
            }
        }
    }
}
