package com.liliumapps.tesselpass.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.liliumapps.tesselpass.security.PasswordPolicy
import com.liliumapps.tesselpass.security.PasswordStrength
import com.liliumapps.tesselpass.ui.LocalToast
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.PassphraseSuggestion
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.design.StrengthLine
import com.liliumapps.tesselpass.ui.theme.ext
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.security.yubikey.YubiKeySession
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.asString
import com.liliumapps.tesselpass.ui.design.YubiKeyListener
import com.liliumapps.tesselpass.ui.design.YubiKeyPrompt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangeMasterScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val toast = LocalToast.current
    val changed = stringResource(R.string.change_master_done)
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var wrongCurrent by rememberSaveable { mutableStateOf(false) }
    val loading by viewModel.passwordChangeBusy.collectAsStateWithLifecycle()
    val passwordChangeResult by viewModel.passwordChangeResult.collectAsStateWithLifecycle()
    var failure by remember { mutableStateOf<UiText?>(null) }
    LaunchedEffect(passwordChangeResult) {
        val result = passwordChangeResult ?: return@LaunchedEffect
        viewModel.consumePasswordChangeResult()
        when (result) {
            VaultCrypto.PasswordChange.Done -> {
                toast(changed)
                onBack()
            }
            VaultCrypto.PasswordChange.WrongCurrent -> wrongCurrent = true
            is VaultCrypto.PasswordChange.Failed -> failure = result.text
        }
    }
    // A vault with a YubiKey asks it for the new password's fresh key derivation seed.
    val usesYubiKey = remember { viewModel.usesYubiKey }
    val keyState by viewModel.yubiKey.state.collectAsStateWithLifecycle()
    YubiKeyListener(viewModel.yubiKey, enabled = usesYubiKey)
    val strength = PasswordStrength.evaluate(next)
    val acceptable = PasswordPolicy.isAcceptable(next)
    val strong = PasswordPolicy.isStrong(next)
    val matches = next.isNotEmpty() && next == confirm

    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = { QpTopBar(title = stringResource(R.string.settings_master_password), onBack = onBack) }) { padding ->
        Column(
            Modifier.padding(padding).consumeWindowInsets(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InfoNote(
                stringResource(R.string.change_master_note),
            )
            if (usesYubiKey) InfoNote(stringResource(R.string.change_master_yubikey_note))
            QpTextField(value = current, onValueChange = { current = it; wrongCurrent = false }, label = stringResource(R.string.change_master_current), secret = true, isError = wrongCurrent)
            QpTextField(value = next, onValueChange = { if (it.length <= PasswordPolicy.MAX_LENGTH) next = it }, label = stringResource(R.string.change_master_new), secret = true)
            if (next.isNotEmpty()) {
                StrengthLine(
                    strength,
                    Modifier.padding(horizontal = 4.dp),
                    detail = if (!acceptable) androidx.compose.ui.res.pluralStringResource(R.plurals.setup_strength_min_length, PasswordPolicy.MIN_LENGTH, PasswordPolicy.MIN_LENGTH) else null,
                )
            }
            if (acceptable && !strong) {
                InfoNote(stringResource(R.string.setup_password_weak_warning), tone = BadgeTone.Warn)
            }
            PassphraseSuggestion(onUse = { next = it; confirm = it })
            QpTextField(
                value = confirm,
                onValueChange = { if (it.length <= PasswordPolicy.MAX_LENGTH) confirm = it },
                label = stringResource(R.string.change_master_confirm),
                secret = true,
                imeAction = ImeAction.Done,
                isError = confirm.isNotEmpty() && !matches,
                supportingText = if (confirm.isNotEmpty() && !matches) stringResource(R.string.change_master_mismatch) else null,
                onImeAction = {
                    if (acceptable && matches && !loading) {
                        failure = null
                        wrongCurrent = false
                        viewModel.changeMasterPassword(current, next)
                    }
                },
            )
            if (wrongCurrent) InfoNote(stringResource(R.string.change_master_wrong_current), tone = BadgeTone.Danger)
            failure?.let { InfoNote(it.asString(), tone = BadgeTone.Danger) }
            if (usesYubiKey && loading && keyState !is YubiKeySession.State.Idle) {
                val waiting = keyState is YubiKeySession.State.Waiting || keyState is YubiKeySession.State.Touch
                YubiKeyPrompt(
                    state = keyState,
                    active = waiting,
                    onCancel = if (waiting) viewModel::cancelYubiKey else null,
                )
            }
            PrimaryButton(
                text = stringResource(R.string.change_master_button),
                loading = loading,
                enabled = acceptable && matches,
                onClick = {
                    failure = null
                    wrongCurrent = false
                    viewModel.changeMasterPassword(current, next)
                },
            )
            Text(
                stringResource(R.string.change_master_no_reset),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.ext.textLow,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
    }
}
