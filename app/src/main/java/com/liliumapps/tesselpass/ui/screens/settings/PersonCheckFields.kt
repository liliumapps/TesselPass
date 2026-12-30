package com.liliumapps.tesselpass.ui.screens.settings

import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.fragment.app.FragmentActivity
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.security.BiometricAuth
import com.liliumapps.tesselpass.security.PersonCheck
import com.liliumapps.tesselpass.ui.LocalToast
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.design.SecondaryButton
import com.liliumapps.tesselpass.ui.theme.ext
import kotlinx.coroutines.launch
import javax.crypto.Cipher

/**
 * Asks the person holding an unlocked phone to show it's them, before something that weakens or
 * exposes the vault: whichever of [checks] they choose. Goes inside a dialog's column; the dialog
 * keeps [password] and offers its own button for it. [reason] is shown on the fingerprint prompt.
 */
@Composable
internal fun PersonCheckFields(
    checks: List<PersonCheck>,
    failed: PersonCheck?,
    busy: Boolean,
    reason: String,
    password: String,
    onPasswordChange: (String) -> Unit,
    onPassword: () -> Unit,
    onKeyFile: (Uri) -> Unit,
    fingerprintCipher: suspend () -> Cipher?,
    onFingerprint: (Cipher) -> Unit,
) {
    val activity = LocalActivity.current as? FragmentActivity
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val confirmTitle = stringResource(R.string.unlock_biometric_subtitle)
    val cancelLabel = stringResource(R.string.action_cancel)
    val fingerprintFailed = stringResource(R.string.settings_fingerprint_failed)
    val pickKeyFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) onKeyFile(uri) }
    Text(confirmTitle, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.ext.textMed)
    if (PersonCheck.PASSWORD in checks) {
        QpTextField(
            value = password,
            onValueChange = onPasswordChange,
            label = stringResource(R.string.unlock_master_password),
            secret = true,
            enabled = !busy,
            imeAction = ImeAction.Done,
            isError = failed == PersonCheck.PASSWORD,
            supportingText = if (failed == PersonCheck.PASSWORD) stringResource(R.string.unlock_error_wrong_password) else null,
            onImeAction = onPassword,
        )
    }
    if (PersonCheck.KEY_FILE in checks) {
        SecondaryButton(
            text = stringResource(R.string.vault_security_confirm_key_file),
            icon = Icons.Filled.FolderOpen,
            enabled = !busy,
            onClick = { pickKeyFile.launch(arrayOf("*/*")) },
        )
        if (failed == PersonCheck.KEY_FILE) {
            Text(stringResource(R.string.vault_security_wrong_key_file), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.danger)
        }
    }
    if (PersonCheck.FINGERPRINT in checks && activity != null) {
        SecondaryButton(
            text = stringResource(R.string.unlock_use_fingerprint),
            icon = Icons.Filled.Fingerprint,
            enabled = !busy,
            onClick = {
                scope.launch {
                    val cipher = fingerprintCipher()
                    if (cipher == null) {
                        toast(fingerprintFailed)
                        return@launch
                    }
                    BiometricAuth.authenticate(
                        activity = activity,
                        cipher = cipher,
                        title = confirmTitle,
                        subtitle = reason,
                        onSuccess = onFingerprint,
                        onError = { toast(it) },
                        negativeButtonText = cancelLabel,
                        confirmationRequired = true,
                    )
                }
            },
        )
    }
}
