package com.liliumapps.tesselpass.autofill

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.asString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.security.BiometricAuth
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.design.LogoMotion
import com.liliumapps.tesselpass.ui.design.TesselPassLogo
import com.liliumapps.tesselpass.ui.design.YubiKeyListener
import com.liliumapps.tesselpass.ui.screens.auth.UnlockParts
import com.liliumapps.tesselpass.ui.design.YubiKeyPrompt
import com.liliumapps.tesselpass.ui.design.rememberTicker
import com.liliumapps.tesselpass.ui.screens.auth.AuthViewModel
import com.liliumapps.tesselpass.ui.theme.AccentPalette
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * A bottom sheet over the app being filled (the window behind is see-through), so filling never
 * looks like leaving the app. Tapping above the sheet cancels. [tall] sheets take most of the
 * screen (the picker, the save form); others wrap their content (unlock).
 */
@Composable
fun AutofillSheet(tall: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxSheet = maxHeight * 0.9f
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.32f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        )
        AnimatedVisibility(
            visible = shown,
            enter = slideInVertically(tween(260)) { it } + fadeIn(tween(160)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(if (tall) Modifier.height(maxSheet) else Modifier.heightIn(max = maxSheet))
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(MaterialTheme.ext.appBackground)
                    // Swallow taps so they don't reach the scrim.
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    // The sheet isn't under the status bar.
                    .consumeWindowInsets(WindowInsets.statusBars),
            ) {
                Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(MaterialTheme.ext.hairline))
                }
                content()
            }
        }
    }
}

/** Unlock right in the sheet: the vault's password (or fingerprint), then the flow carries on. */
@Composable
fun SheetUnlock(activity: FragmentActivity, accent: AccentPalette, purpose: String, onCancel: () -> Unit, viewModel: AuthViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val active by viewModel.activeVault.collectAsStateWithLifecycle()
    val lockStatus by viewModel.lockStatus.collectAsStateWithLifecycle()
    val now = rememberTicker()
    val remainingLockMs = lockStatus.remainingLockMs(now)
    val locked = remainingLockMs > 0L
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    var password by rememberSaveable { mutableStateOf("") }
    val unlockTitle = active?.name?.let { stringResource(R.string.autofill_unlock_title, it) } ?: stringResource(R.string.autofill_unlock_title_app)
    // The same parts as the unlock screen: the remembered key file and the YubiKey, if the vault has them.
    val rememberedKeyFile by viewModel.keyFileLocation.collectAsStateWithLifecycle()
    val parts = UnlockParts.of(active?.yubiKeySlot, rememberedKeyFile?.name)
    val usesYubiKey = parts.yubiKeySlot != null
    val keyState by viewModel.yubiKey.state.collectAsStateWithLifecycle()
    YubiKeyListener(viewModel.yubiKey, enabled = usesYubiKey)
    val canUnlock = parts.canUnlock(password) && !locked

    fun unlock() {
        if (!canUnlock || state.loading || state.awaitingKey) return
        keyboard?.hide()
        viewModel.unlock(password, System.currentTimeMillis(), null)
    }
    fun biometric() {
        if (locked || !state.biometricAvailable || !BiometricAuth.canAuthenticate(activity)) return
        scope.launch {
            val cipher = viewModel.biometricCipher() ?: return@launch
            BiometricAuth.authenticate(
                activity = activity,
                cipher = cipher,
                title = unlockTitle,
                subtitle = purpose,
                onSuccess = viewModel::unlockWithBiometric,
                onError = {},
            )
        }
    }
    LaunchedEffect(state.biometricAvailable) { if (state.biometricAvailable) biometric() }

    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TesselPassLogo(size = 36.dp, accent = accent, motion = LogoMotion.Still)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(unlockTitle, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.ext.textHigh)
                Text(purpose, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.textMed)
            }
            IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_cancel), tint = MaterialTheme.ext.textMed) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            QpTextField(
                value = password,
                onValueChange = { password = it; viewModel.clearError() },
                label = stringResource(R.string.autofill_unlock_master_password),
                secret = true,
                imeAction = ImeAction.Done,
                isError = state.error != null,
                onImeAction = ::unlock,
                modifier = Modifier.weight(1f),
            )
            if (state.biometricAvailable && !locked) {
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = ::biometric, modifier = Modifier.size(52.dp)) {
                    Icon(Icons.Filled.Fingerprint, contentDescription = stringResource(R.string.autofill_unlock_fingerprint), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
                }
            }
        }
        if (usesYubiKey) {
            YubiKeyPrompt(state = keyState, active = state.awaitingKey, onCancel = if (state.awaitingKey) viewModel::cancelKeyWait else null)
        }
        val message = when {
            locked -> AuthViewModel.lockoutMessage(remainingLockMs).asString()
            state.loading -> state.step?.asString() ?: stringResource(R.string.autofill_unlock_unlocking)
            else -> state.error?.asString()
        }
        if (message != null) {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.loading) MaterialTheme.ext.textMed else if (locked) MaterialTheme.ext.warn else MaterialTheme.ext.danger,
            )
        }
        PrimaryButton(text = stringResource(if (locked) R.string.autofill_unlock_locked else R.string.autofill_unlock_and_fill), onClick = ::unlock, enabled = canUnlock && !state.awaitingKey, loading = state.loading)
    }
}
