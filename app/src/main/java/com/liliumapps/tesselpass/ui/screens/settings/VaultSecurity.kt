package com.liliumapps.tesselpass.ui.screens.settings

import android.icu.text.ListFormatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Password
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.security.BiometricAuth
import com.liliumapps.tesselpass.security.KeyPart
import com.liliumapps.tesselpass.security.PersonCheck
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.security.VaultKeyParts
import com.liliumapps.tesselpass.ui.LocalToast
import com.liliumapps.tesselpass.ui.design.KeyFileRow
import com.liliumapps.tesselpass.ui.design.KeyHelp
import com.liliumapps.tesselpass.ui.design.KeyHelpSheet
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpSwitchRow
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.design.SecondaryButton
import com.liliumapps.tesselpass.ui.design.SectionHeader
import com.liliumapps.tesselpass.ui.rememberUiToast
import com.liliumapps.tesselpass.ui.theme.ext
import kotlinx.coroutines.launch

/**
 * Settings › Vault security: what the vault's KeePass composite key is made of, in one group. A
 * line says what it unlocks with; then the master password (change), the key file (add, change,
 * remove), the YubiKey (add, change, test, remove) and fingerprint unlock. The key file and
 * YubiKey say they're optional, for advanced users, and have ⓘ help. Removing a part asks the
 * person to confirm it's them first ([RemoveKeyPartDialog]), and the last part is never offered.
 */
@Composable
fun VaultSecurityGroup(viewModel: SettingsViewModel, onChangeMaster: () -> Unit) {
    val parts by viewModel.keyParts.collectAsStateWithLifecycle()
    val keyFile by viewModel.keyFileLocation.collectAsStateWithLifecycle()
    val vault by viewModel.vault.collectAsStateWithLifecycle()
    val biometric by viewModel.biometric.collectAsStateWithLifecycle()
    val removal by viewModel.removal.collectAsStateWithLifecycle()
    var keyFileHelp by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val toast = LocalToast.current
    val uiToast = rememberUiToast()
    val scope = rememberCoroutineScope()
    val fingerprintSetUpFirst = stringResource(R.string.settings_fingerprint_set_up_first)
    val fingerprintTurnOn = stringResource(R.string.settings_fingerprint_turn_on)
    val fingerprintFailed = stringResource(R.string.settings_fingerprint_failed)
    // The master password is changed on its own screen (another ViewModel): read the parts again.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshKeyParts() }

    fun startRemoval(part: KeyPart) {
        viewModel.startRemoval(part, deviceBiometricAvailable = activity != null && BiometricAuth.canAuthenticate(activity))
    }

    // Turning fingerprint unlock on wraps the vault's key material behind a new keystore key.
    fun enrollFingerprint() {
        if (activity == null || !BiometricAuth.canAuthenticate(activity)) {
            toast(fingerprintSetUpFirst)
            return
        }
        // A vault with a YubiKey uses quick unlock: sealed in memory, nothing to wrap now.
        if (vault?.usesYubiKey == true) {
            viewModel.enableQuickUnlock { ok -> if (!ok) toast(fingerprintFailed) }
            return
        }
        scope.launch {
            val cipher = runCatching { viewModel.biometricEnrollCipher() }.getOrNull() ?: return@launch
            BiometricAuth.authenticate(
                activity = activity,
                cipher = cipher,
                title = fingerprintTurnOn,
                subtitle = vault?.name ?: "",
                onSuccess = { auth -> viewModel.confirmBiometric(auth) { ok -> if (!ok) toast(fingerprintFailed) } },
                onError = { toast(it) },
            )
        }
    }

    SectionHeader(stringResource(R.string.settings_group_vault_security))
    parts?.let {
        Text(
            stringResource(R.string.vault_security_unlocks_with, keyPartsList(it.parts, joined = true)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.ext.textMed,
            modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp),
        )
    }
    val vaultReadOnly = vault?.readOnly == true
    QpGroup {
        item {
            QpRow(
                stringResource(R.string.settings_master_password),
                subtitle = if (parts?.password == false) stringResource(R.string.yubikey_not_used) else null,
                leading = { LeadingIcon(Icons.Filled.Password) },
                enabled = !vaultReadOnly,
                trailing = {
                    if (!vaultReadOnly) {
                        Text(stringResource(R.string.action_change), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                },
                onClick = onChangeMaster,
            )
        }
        item {
            KeyFileRow(
                selectedName = keyFile?.name.takeIf { parts?.keyFile != false },
                allowCreate = true,
                emptyLabel = stringResource(R.string.vault_security_not_used_recommended),
                onPickExisting = { viewModel.setKeyFile(VaultCrypto.KeyFileSource.Existing(it), uiToast) },
                onCreateNew = { viewModel.setKeyFile(VaultCrypto.KeyFileSource.New(it), uiToast) },
                onClear = if (parts?.canRemove(KeyPart.KEY_FILE) == true) { { startRemoval(KeyPart.KEY_FILE) } } else null,
                clearTitle = stringResource(R.string.vault_security_remove_key_file),
                clearSubtitle = stringResource(R.string.vault_security_remove_confirm_first),
                note = stringResource(R.string.vault_security_old_copies),
                onHelp = { keyFileHelp = true },
                enabled = !vaultReadOnly,
            )
        }
        item {
            YubiKeySettingsRow(
                viewModel,
                canRemove = parts?.canRemove(KeyPart.YUBIKEY) == true,
                onRemove = { startRemoval(KeyPart.YUBIKEY) },
                enabled = !vaultReadOnly,
            )
        }
        item {
            QpSwitchRow(
                title = stringResource(R.string.settings_fingerprint_unlock),
                subtitle = stringResource(if (vault?.usesYubiKey == true) R.string.settings_fingerprint_yubikey_subtitle else R.string.settings_fingerprint_unlock_subtitle),
                checked = biometric,
                leading = { LeadingIcon(Icons.Filled.Fingerprint) },
                onCheckedChange = { on -> if (!on) viewModel.disableBiometric() else enrollFingerprint() },
            )
        }
    }

    if (keyFileHelp) KeyHelpSheet(KeyHelp.KEY_FILE, onDismiss = { keyFileHelp = false })
    removal?.let { RemoveKeyPartDialog(it, vaultName = vault?.name ?: stringResource(R.string.settings_vault_default_name), viewModel = viewModel) }
}

/** A key part's name inside a sentence ("password", "key file", "YubiKey"). */
@Composable
private fun KeyPart.label(): String = stringResource(
    when (this) {
        KeyPart.PASSWORD -> R.string.vault_security_part_password
        KeyPart.KEY_FILE -> R.string.vault_security_part_key_file
        KeyPart.YUBIKEY -> R.string.yubikey_title
    },
)

/**
 * [parts] in a line: joined with "+" for the summary ("password + key file + YubiKey"), or as the
 * language lists things ("password and YubiKey") inside a sentence.
 */
@Composable
private fun keyPartsList(parts: List<KeyPart>, joined: Boolean): String {
    val labels = parts.map { it.label() }
    if (joined) return VaultKeyParts.summary(labels)
    val locale = LocalConfiguration.current.locales[0]
    return remember(labels, locale) { ListFormatter.getInstance(locale).format(labels) }
}

/**
 * Confirm removing part of the vault's key. Says what happens (what the vault opens with after,
 * that copies and backups made before still need the part, that the key file itself isn't
 * deleted, and whether fingerprint unlock turns off), then asks the person: the master password
 * (the key file for a vault without one) or a fresh fingerprint. Only then is the vault re-keyed.
 */
@Composable
private fun RemoveKeyPartDialog(removal: KeyPartRemoval, vaultName: String, viewModel: SettingsViewModel) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val toast = LocalToast.current
    val uiToast = rememberUiToast()
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    val busy = removal.busy
    val title = stringResource(if (removal.part == KeyPart.KEY_FILE) R.string.vault_security_remove_key_file else R.string.settings_yubikey_remove)
    val confirmTitle = stringResource(R.string.unlock_biometric_subtitle)
    val cancelLabel = stringResource(R.string.action_cancel)
    val fingerprintFailed = stringResource(R.string.settings_fingerprint_failed)
    val pickKeyFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.confirmRemovalWithKeyFile(uri, uiToast)
    }
    fun confirmPassword() {
        if (password.isNotEmpty() && !busy) viewModel.confirmRemovalWithPassword(password, uiToast)
    }
    AlertDialog(
        onDismissRequest = viewModel::cancelRemoval,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.vault_security_remove_opens_with, vaultName, keyPartsList(removal.after.parts, joined = false)))
                Text(
                    stringResource(if (removal.part == KeyPart.KEY_FILE) R.string.vault_security_remove_key_file_copies else R.string.vault_security_remove_yubikey_copies),
                    color = MaterialTheme.ext.textMed,
                )
                if (removal.turnsFingerprintOff) Text(stringResource(R.string.vault_security_fingerprint_turns_off), color = MaterialTheme.ext.textMed)
                Text(confirmTitle, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.ext.textMed)
                if (PersonCheck.PASSWORD in removal.checks) {
                    QpTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = stringResource(R.string.unlock_master_password),
                        secret = true,
                        enabled = !busy,
                        imeAction = ImeAction.Done,
                        isError = removal.failed == PersonCheck.PASSWORD,
                        supportingText = if (removal.failed == PersonCheck.PASSWORD) stringResource(R.string.unlock_error_wrong_password) else null,
                        onImeAction = ::confirmPassword,
                    )
                }
                if (PersonCheck.KEY_FILE in removal.checks) {
                    SecondaryButton(
                        text = stringResource(R.string.vault_security_confirm_key_file),
                        icon = Icons.Filled.FolderOpen,
                        enabled = !busy,
                        onClick = { pickKeyFile.launch(arrayOf("*/*")) },
                    )
                    if (removal.failed == PersonCheck.KEY_FILE) {
                        Text(stringResource(R.string.vault_security_wrong_key_file), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.danger)
                    }
                }
                if (PersonCheck.FINGERPRINT in removal.checks && activity != null) {
                    SecondaryButton(
                        text = stringResource(R.string.unlock_use_fingerprint),
                        icon = Icons.Filled.Fingerprint,
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                val cipher = viewModel.biometricConfirmCipher()
                                if (cipher == null) {
                                    toast(fingerprintFailed)
                                    return@launch
                                }
                                BiometricAuth.authenticate(
                                    activity = activity,
                                    cipher = cipher,
                                    title = confirmTitle,
                                    subtitle = title,
                                    onSuccess = { authCipher -> viewModel.confirmRemovalWithFingerprint(authCipher, uiToast) },
                                    onError = { toast(it) },
                                    negativeButtonText = cancelLabel,
                                    confirmationRequired = true,
                                )
                            }
                        },
                    )
                }
                if (busy) CircularProgressIndicator(Modifier.size(24.dp).align(Alignment.CenterHorizontally), strokeWidth = 2.dp)
            }
        },
        confirmButton = {
            if (PersonCheck.PASSWORD in removal.checks) {
                TextButton(onClick = ::confirmPassword, enabled = password.isNotEmpty() && !busy) {
                    Text(stringResource(R.string.action_remove), color = if (password.isNotEmpty() && !busy) MaterialTheme.ext.danger else MaterialTheme.ext.textLow)
                }
            }
        },
        dismissButton = { TextButton(onClick = viewModel::cancelRemoval, enabled = !busy) { Text(stringResource(R.string.action_cancel)) } },
    )
}
