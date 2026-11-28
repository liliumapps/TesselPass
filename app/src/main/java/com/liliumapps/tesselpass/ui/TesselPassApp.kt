package com.liliumapps.tesselpass.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.R
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.domain.ThemeMode
import com.liliumapps.tesselpass.ui.design.TesselPassLogo
import com.liliumapps.tesselpass.ui.design.UnlockCover
import com.liliumapps.tesselpass.ui.design.paperDotGrid
import com.liliumapps.tesselpass.ui.design.rememberAnimationsOff
import com.liliumapps.tesselpass.ui.design.rememberUnlockCoverState
import com.liliumapps.tesselpass.ui.screens.auth.AuthViewModel
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import com.liliumapps.tesselpass.ui.navigation.TesselPassNavHost
import com.liliumapps.tesselpass.ui.screens.auth.UnlockScreen
import com.liliumapps.tesselpass.ui.screens.auth.VaultRecoveryScreen
import com.liliumapps.tesselpass.ui.screens.setup.Onboarding
import com.liliumapps.tesselpass.ui.screens.setup.SetupFlow
import com.liliumapps.tesselpass.ui.theme.AccentPalette
import com.liliumapps.tesselpass.ui.theme.TesselPassTheme
import com.liliumapps.tesselpass.ui.theme.ext

/** Shows a short message at the bottom of the screen. */
val LocalToast = staticCompositionLocalOf<(String) -> Unit> { {} }

/**
 * Root composable: resolves the theme, chooses the screen for the current [AppPhase], and
 * hosts the post-unlock navigation graph. Exposes [onSecureFlagChange] so the Activity can
 * toggle FLAG_SECURE.
 */
@Composable
fun TesselPassApp(
    onSecureFlagChange: (Boolean) -> Unit,
    onSystemBarAppearanceChange: (Boolean) -> Unit,
    appViewModel: AppViewModel = hiltViewModel(),
) {
    val uiState by appViewModel.uiState.collectAsStateWithLifecycle()
    val settings = uiState.settings
    val isPro by appViewModel.isPro.collectAsStateWithLifecycle()
    val activeVaultColor by appViewModel.activeVaultColor.collectAsStateWithLifecycle()
    val effectiveAccent = if (isPro) AccentPalette.fromKdbxColor(activeVaultColor) ?: settings.accent else settings.accent
    val context = LocalContext.current

    val darkTheme = when (settings.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    LaunchedEffect(settings.screenshotBlocking) { onSecureFlagChange(settings.screenshotBlocking) }
    LaunchedEffect(darkTheme) { onSystemBarAppearanceChange(!darkTheme) }

    TesselPassTheme(darkTheme = darkTheme, accent = effectiveAccent, amoled = settings.amoled) {
        val snackbarHost = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        val toast: (String) -> Unit = { msg ->
            scope.launch {
                snackbarHost.currentSnackbarData?.dismiss()
                snackbarHost.showSnackbar(msg)
            }
        }

        val openingName by appViewModel.activeVaultName.collectAsStateWithLifecycle()
        // One loader from the first key turn to the opened vault: the unlock and setup screens share
        // this AuthViewModel, and the loader stays above them while the phase changes underneath.
        val auth: AuthViewModel = hiltViewModel()
        val authState by auth.state.collectAsStateWithLifecycle()
        val cover = rememberUnlockCoverState()
        val opening = uiState.phase == AppPhase.LOADING && uiState.opening
        val step = when {
            authState.loading -> authState.step?.asString()
                ?: stringResource(if (uiState.phase == AppPhase.SETUP) R.string.unlock_step_working else R.string.unlock_step_unlocking)
            opening -> openingName?.let { stringResource(R.string.unlock_step_opening, it) } ?: stringResource(R.string.unlock_step_opening_default)
            else -> null
        }
        val animate = !rememberAnimationsOff()
        LaunchedEffect(authState.loading, opening, uiState.phase, authState.error, step) {
            cover.update(
                busy = authState.loading || opening,
                unlocked = uiState.phase == AppPhase.UNLOCKED,
                failed = authState.error != null,
                step = step,
                animate = animate,
            )
        }
        // Registered at the app root so picking a .kdbx file still lands on OpenVaultScreen even
        // if Android recreates the activity while the system file picker is open.
        val pickOpenVaultFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            appViewModel.onOpenVaultFilePicked(uri)
        }
        CompositionLocalProvider(LocalToast provides toast) {
            Box(Modifier.fillMaxSize().paperDotGrid()) {
                AnimatedContent(
                    targetState = uiState.phase,
                    // Under the loader, screens change at once; it does the moving.
                    transitionSpec = { if (cover.visible) EnterTransition.None togetherWith ExitTransition.None else fadeIn() togetherWith fadeOut() },
                    label = "phase",
                ) { phase ->
                    when (phase) {
                        // While a vault opens, the loader above covers this.
                        AppPhase.LOADING -> if (uiState.opening) {
                            Box(Modifier.fillMaxSize())
                        } else {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                TesselPassLogo(size = 80.dp, accent = effectiveAccent)
                            }
                        }
                        AppPhase.RECOVERY -> VaultRecoveryScreen(
                            onReset = appViewModel::resetDamagedVault,
                            linkLost = uiState.linkLost,
                            onFindFile = { uri -> appViewModel.relinkVault(uri) { toast(context.resources.resolve(it)) } },
                            onRetry = appViewModel::retryVaultFile,
                        )
                        AppPhase.SETUP -> SetupFlow(
                            accent = settings.accent,
                            onCancel = if (uiState.addingVault) appViewModel::cancelAddVault else null,
                            showIntro = Onboarding.startsWithIntro(settings.onboardingComplete, uiState.addingVault),
                            onIntroSeen = appViewModel::completeOnboarding,
                            step = uiState.setupStep,
                            onStepChange = appViewModel::setSetupStep,
                            openFileUri = uiState.openFileUri,
                            onPickOpenFile = { pickOpenVaultFile.launch(arrayOf("*/*")) },
                        )
                        AppPhase.LOCKED -> UnlockScreen(
                            accent = effectiveAccent,
                            onAddVault = appViewModel::addVault,
                        )
                        AppPhase.UNLOCKED -> TesselPassNavHost(
                            onLockNow = {
                                appViewModel.lockNow()
                                // Optionally leave the app too; it opens on the unlock screen next time.
                                if (settings.closeOnLock) {
                                    appViewModel.endQuickUnlock()
                                    (context as? Activity)?.finishAndRemoveTask()
                                }
                            },
                        )
                    }
                }
                UnlockCover(cover, accent = effectiveAccent)
                // A KDBX 3.1 vault becomes KDBX 4 when saved; say so once it's open, before any edit.
                val formatNotice by appViewModel.formatNotice.collectAsStateWithLifecycle()
                if (formatNotice && uiState.phase == AppPhase.UNLOCKED && !cover.visible) {
                    AlertDialog(
                        onDismissRequest = appViewModel::dismissFormatNotice,
                        title = { Text(stringResource(R.string.vault_format_upgrade_title)) },
                        text = { Text(stringResource(R.string.vault_format_upgrade_text)) },
                        confirmButton = {
                            TextButton(onClick = appViewModel::dismissFormatNotice) { Text(stringResource(R.string.vault_format_upgrade_ok)) }
                        },
                    )
                }
                SnackbarHost(snackbarHost, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}
