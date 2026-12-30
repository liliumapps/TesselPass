package com.liliumapps.tesselpass.ui.screens.auth

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.Limits
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.security.BiometricAuth
import com.liliumapps.tesselpass.security.VaultProfile
import com.liliumapps.tesselpass.security.yubikey.YubiKeySession
import com.liliumapps.tesselpass.ui.asString
import com.liliumapps.tesselpass.ui.design.KeyFileChoice
import com.liliumapps.tesselpass.ui.design.KeyPage
import com.liliumapps.tesselpass.ui.design.KeyPageContent
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.LogoMotion
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.ProBadge
import com.liliumapps.tesselpass.ui.design.ProRequiredDialog
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.design.TesselPassLogo
import com.liliumapps.tesselpass.ui.design.YubiKeyChoice
import com.liliumapps.tesselpass.ui.design.YubiKeyListener
import com.liliumapps.tesselpass.ui.design.YubiKeyStatusLine
import com.liliumapps.tesselpass.ui.design.fileLabel
import com.liliumapps.tesselpass.ui.design.rememberTicker
import com.liliumapps.tesselpass.ui.theme.AccentPalette
import com.liliumapps.tesselpass.ui.theme.ext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where a vault lives, in one short line. */
@Composable
fun VaultProfile.locationLabel(): String =
    if (inAppStorage) stringResource(R.string.unlock_location_phone) else documentName ?: stringResource(R.string.unlock_location_folder)

/**
 * Unlock the selected vault.
 *  - With a single vault: renders the calm, centered plain layout.
 *  - With 2+ vaults: renders expandable accordion vault cards sorted by favorites then recent,
 *    auto-scrolling the expanded card to the top, with long-press quick actions.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun UnlockScreen(
    accent: AccentPalette,
    /** Null hides "Add a vault" (as when unlocking for autofill). */
    onAddVault: (() -> Unit)?,
    /** Null hides the minimal app settings button (as when unlocking for autofill). */
    onSettings: (() -> Unit)? = null,
    /** Replaces "Unlock … to continue", e.g. "Unlock to fill Kite". */
    purpose: String? = null,
    viewModel: AuthViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.clearError() }
    // Tessel Pass's windows already keep autofill out (IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS),
    // and the master password field has no autofill content type. Belt and braces: drop any autofill
    // context when this screen goes away, so no service is ever asked to save the master password.
    val autofill = LocalAutofillManager.current
    DisposableEffect(Unit) { onDispose { autofill?.cancel() } }
    val vaults by viewModel.vaults.collectAsStateWithLifecycle()
    val active by viewModel.activeVault.collectAsStateWithLifecycle()
    val isPro by viewModel.isPro.collectAsStateWithLifecycle()
    val rememberedKeyFile by viewModel.keyFileLocation.collectAsStateWithLifecycle()
    val lockStatus by viewModel.lockStatus.collectAsStateWithLifecycle()
    val fileAccessLost by viewModel.fileAccessLost.collectAsStateWithLifecycle()
    val biometricVaultIds by viewModel.biometricVaultIds.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val passwordFocus = remember { FocusRequester() }

    // Favorites first, keeping each group in stable order so opening a vault doesn't shuffle cards.
    val sortedVaults = remember(vaults) {
        vaults.sortedByDescending { it.favorite }
    }
    val multiVault = sortedVaults.size > 1
    val vaultLimitReached = !isPro && vaults.size >= Limits.Free.vaults

    var password by remember(active?.id) { mutableStateOf("") }
    var quickCode by remember(active?.id, state.quickUnlock) { mutableStateOf("") }
    var useFullPassword by remember(active?.id, state.quickUnlock) { mutableStateOf(false) }
    val quickInfo = state.quickUnlock
    val now = rememberTicker()
    val remainingLockMs = lockStatus.remainingLockMs(now)
    val locked = remainingLockMs > 0L
    val usingQuick = quickInfo != null && !useFullPassword && !locked
    // A key file picked for this unlock, or none (Unlock options); remembered once the vault opens.
    var keyFileOverride by remember(active?.id) { mutableStateOf<Uri?>(null) }
    var withoutKeyFile by remember(active?.id) { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var actionVault by remember { mutableStateOf<VaultProfile?>(null) }
    var removingVault by remember { mutableStateOf<VaultProfile?>(null) }
    var explainingLimit by remember { mutableStateOf(false) }
    // Only auto-open the keyboard when the user explicitly selects a vault — never on initial open
    // (e.g. after locking), on back navigation, or when an error / lockout / file-lost state is shown.
    var userPickedVault by remember { mutableStateOf(false) }

    val pickedName = keyFileOverride?.let { fileLabel(context, it) }
    val parts = UnlockParts.of(active?.yubiKeySlot, rememberedKeyFile?.name, pickedName, withoutKeyFile)
    fun pickedKeyFile(uri: Uri) {
        keyFileOverride = uri
        withoutKeyFile = false
        viewModel.clearError()
    }
    val pickKeyFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pickedKeyFile(uri)
    }
    fun unlock() {
        keyboard?.hide()
        if (usingQuick) {
            viewModel.unlockWithQuickPasscode(quickCode)
            quickCode = ""
        } else {
            viewModel.unlock(password, System.currentTimeMillis(), keyFileOverride, withoutKeyFile = withoutKeyFile && keyFileOverride == null)
        }
    }
    fun requestAddVault() {
        val add = onAddVault ?: return
        if (vaultLimitReached) explainingLimit = true else add()
    }

    val biometricTitle = active?.name?.let { stringResource(R.string.unlock_biometric_title, it) } ?: stringResource(R.string.unlock_biometric_title_default)
    val biometricSubtitle = stringResource(R.string.unlock_biometric_subtitle)

    val keyState by viewModel.yubiKey.state.collectAsStateWithLifecycle()
    // The options sheet reads the key's slots with its own listener.
    YubiKeyListener(viewModel.yubiKey, enabled = parts.yubiKeySlot != null && !options)
    val canUnlock = if (usingQuick) quickCode.isNotEmpty() && !locked else parts.canUnlock(password) && !locked

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.checkFileAccess() }

    fun launchBiometric() {
        val act = activity ?: return
        if (locked || fileAccessLost || !state.biometricAvailable || !BiometricAuth.canAuthenticate(act)) return
        scope.launch {
            val cipher = viewModel.biometricCipher() ?: return@launch
            BiometricAuth.authenticate(
                activity = act,
                cipher = cipher,
                title = biometricTitle,
                subtitle = biometricSubtitle,
                onSuccess = viewModel::unlockWithBiometric,
                onError = {},
            )
        }
    }

    // Auto-prompt biometric whenever the active vault has settled with no blocking issues.
    val vaultSettled = active != null && state.settledVaultId == active?.id
    LaunchedEffect(vaultSettled, state.biometricAvailable, active?.id, fileAccessLost, locked) {
        if (vaultSettled && state.biometricAvailable && !locked && !fileAccessLost) launchBiometric()
    }

    LaunchedEffect(vaultSettled, active?.id, userPickedVault, switching, options, actionVault, state.biometricAvailable, locked, fileAccessLost, state.error) {
        if (vaultSettled && userPickedVault && !switching && !options && actionVault == null && !state.biometricAvailable && !locked && !fileAccessLost && state.error == null && active != null) {
            // Let a dismissing sheet or card expansion settle before requesting IME.
            delay(180)
            userPickedVault = false
            runCatching { passwordFocus.requestFocus() }
            keyboard?.show()
        } else if (vaultSettled && (state.biometricAvailable || locked || fileAccessLost || state.error != null)) {
            userPickedVault = false
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (!multiVault) {
            // ---- Single vault: calm plain centered layout ----
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.fillMaxWidth().height(56.dp)) {
                    Row(
                        modifier = Modifier.align(Alignment.CenterEnd),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (onAddVault != null) {
                            IconButton(onClick = ::requestAddVault) {
                                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.unlock_add_vault), tint = MaterialTheme.ext.textMed)
                            }
                        }
                        if (onSettings != null) {
                            IconButton(onClick = onSettings) {
                                Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title), tint = MaterialTheme.ext.textMed)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Seal(accent, shakeKey = state.rejections)
                Spacer(Modifier.height(24.dp))
                val activeColor = if (isPro) AccentPalette.fromKdbxColor(active?.color) else null
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.ext.card)
                        .combinedClickable(
                            onClick = { switching = true },
                            onLongClick = { active?.let { actionVault = it } },
                        )
                        .padding(start = 18.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (activeColor != null) {
                        val dot = if (MaterialTheme.ext.isDark) activeColor.primaryDark else activeColor.primaryLight
                        Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(active?.name ?: stringResource(R.string.unlock_vault_default), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.ext.textHigh)
                    if (active?.favorite == true) {
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Filled.Star, contentDescription = null, tint = MaterialTheme.ext.warn, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.ExpandMore, contentDescription = stringResource(R.string.unlock_switch_vault), tint = MaterialTheme.ext.textMed)
                }
                purpose?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed, textAlign = TextAlign.Center)
                }
                if (fileAccessLost) {
                    Spacer(Modifier.height(20.dp))
                    FileLinkLost(active?.documentName, onFind = viewModel::relinkVaultFile)
                }
                Spacer(Modifier.height(32.dp))

                if (usingQuick) {
                    val quickLabel = when (quickInfo.kind) {
                        com.liliumapps.tesselpass.security.PasscodeQuickUnlock.Kind.PIN -> stringResource(R.string.unlock_quick_pin_label)
                        com.liliumapps.tesselpass.security.PasscodeQuickUnlock.Kind.LAST_CHARS -> stringResource(R.string.unlock_quick_last_chars_label, quickInfo.length)
                    }
                    QpTextField(
                        value = quickCode,
                        onValueChange = { quickCode = it; viewModel.clearError() },
                        label = quickLabel,
                        secret = true,
                        keyboardType = if (quickInfo.kind == com.liliumapps.tesselpass.security.PasscodeQuickUnlock.Kind.PIN) KeyboardType.NumberPassword else KeyboardType.Password,
                        imeAction = ImeAction.Done,
                        isError = state.error != null,
                        focusRequester = passwordFocus,
                        onImeAction = {
                            if (canUnlock && !state.loading && !state.awaitingKey) unlock()
                        },
                    )
                } else {
                    QpTextField(
                        value = password,
                        onValueChange = { password = it; viewModel.clearError() },
                        label = stringResource(R.string.unlock_master_password),
                        secret = true,
                        imeAction = ImeAction.Done,
                        isError = state.error != null,
                        focusRequester = passwordFocus,
                        onImeAction = {
                            if (canUnlock && !state.loading && !state.awaitingKey) unlock()
                        },
                    )
                }
                if (!usingQuick && !parts.isEmpty) {
                    Spacer(Modifier.height(10.dp))
                    UnlockPartsCard(
                        parts = parts,
                        keyState = keyState,
                        awaitingKey = state.awaitingKey,
                        onChangeKeyFile = { pickKeyFile.launch(arrayOf("*/*")) },
                        onCancelKey = viewModel::cancelKeyWait,
                    )
                }
                AnimatedVisibility(visible = locked) {
                    Text(
                        AuthViewModel.lockoutMessage(remainingLockMs).asString(),
                        color = MaterialTheme.ext.warn,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                }
                AnimatedVisibility(visible = !locked && state.error != null) {
                    Text(
                        state.error?.asString().orEmpty(),
                        color = MaterialTheme.ext.danger,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
                PrimaryButton(
                    text = if (locked) stringResource(R.string.unlock_locked) else stringResource(R.string.action_unlock),
                    onClick = ::unlock,
                    enabled = canUnlock && !state.awaitingKey,
                    loading = state.loading,
                )
                if (quickInfo != null && !locked) {
                    TextButton(
                        onClick = { useFullPassword = !useFullPassword; viewModel.clearError() },
                        enabled = !state.awaitingKey && !state.loading,
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        Text(
                            stringResource(if (usingQuick) R.string.unlock_use_master_password else R.string.unlock_use_quick_unlock),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (!usingQuick) {
                    TextButton(onClick = { options = true }, enabled = !state.awaitingKey && !state.loading, modifier = Modifier.padding(top = 4.dp)) {
                        Text(stringResource(R.string.unlock_options), color = MaterialTheme.ext.textMed)
                    }
                }
                if (!state.biometricAvailable && state.fingerprintSessionEnded && !locked) {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Fingerprint, contentDescription = null, tint = MaterialTheme.ext.textLow, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.unlock_fingerprint_session_ended),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.ext.textMed,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                if (state.biometricAvailable && !locked) {
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier
                            .size(60.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.ext.card)
                            .clickable { launchBiometric() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Fingerprint, contentDescription = stringResource(R.string.unlock_with_fingerprint), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
                    }
                    Text(
                        stringResource(if (state.fingerprintNeedsKey) R.string.unlock_fingerprint_then_yubikey else R.string.unlock_use_fingerprint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.ext.textMed,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Spacer(Modifier.height(32.dp))
            }
        } else {
            // ---- Multi-vault: Option B expandable accordion cards ----
            val listState = rememberLazyListState()
            val dark = MaterialTheme.ext.isDark

            // Smoothly scroll the active/expanded card to the top when switching vaults.
            LaunchedEffect(active?.id) {
                val index = sortedVaults.indexOfFirst { it.id == active?.id }
                if (index >= 0) listState.animateScrollToItem(index)
            }

            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
            ) {
                // Compact top bar: logo + "Vaults" + Add vault + Minimal settings.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TesselPassLogo(size = 34.dp, accent = accent, motion = LogoMotion.Still, shakeKey = state.rejections)
                    Spacer(Modifier.width(12.dp))
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.unlock_vaults_title),
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.ext.textHigh,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (onAddVault != null) {
                        if (vaultLimitReached) {
                            ProBadge()
                            Spacer(Modifier.width(4.dp))
                        }
                        IconButton(onClick = ::requestAddVault) {
                            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.unlock_add_vault), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    if (onSettings != null) {
                        IconButton(onClick = onSettings) {
                            Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title), tint = MaterialTheme.ext.textMed)
                        }
                    }
                }
                purpose?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.ext.textMed,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(sortedVaults, key = { it.id }) { vault ->
                        val isActive = vault.id == active?.id
                        val vColor = if (isPro) AccentPalette.fromKdbxColor(vault.color) else null
                        val tint = if (vColor != null) (if (dark) vColor.primaryDark else vColor.primaryLight) else MaterialTheme.colorScheme.primary
                        val container = if (vColor != null) (if (dark) vColor.primaryContainerDark else vColor.primaryContainerLight) else MaterialTheme.ext.accentSoft
                        val borderColor = if (isActive) tint.copy(alpha = 0.45f) else MaterialTheme.ext.hairline

                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.large)
                                .background(MaterialTheme.ext.card)
                                .border(if (isActive) 1.5.dp else 1.dp, borderColor, MaterialTheme.shapes.large)
                                .animateContentSize(animationSpec = tween(180)),
                        ) {
                            // Card header: tap to expand & scroll to top; long-press for Favorite / Options / Remove.
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = {
                                            if (!isActive) {
                                                userPickedVault = true
                                                viewModel.selectVault(vault.id)
                                            }
                                        },
                                        onLongClick = { actionVault = vault },
                                    )
                                    .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LeadingIcon(
                                    icon = if (vault.inAppStorage) Icons.Filled.Lock else Icons.Filled.Folder,
                                    tint = tint,
                                    background = container,
                                    size = 40.dp,
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            vault.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.ext.textHigh,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (vault.favorite) {
                                            Spacer(Modifier.width(6.dp))
                                            Icon(
                                                Icons.Filled.Star,
                                                contentDescription = null,
                                                tint = MaterialTheme.ext.warn,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        if (vault.keyFileUri != null) stringResource(R.string.unlock_location_with_key_file, vault.locationLabel()) else vault.locationLabel(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.ext.textMed,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (!isActive && vault.id in biometricVaultIds) {
                                    IconButton(
                                        onClick = { viewModel.selectVault(vault.id) },
                                    ) {
                                        Icon(
                                            Icons.Filled.Fingerprint,
                                            contentDescription = stringResource(R.string.unlock_with_fingerprint),
                                            tint = tint,
                                        )
                                    }
                                }
                            }

                            // Expanded login details inside the active card.
                            if (isActive) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    HorizontalDivider(color = MaterialTheme.ext.hairline)
                                    if (fileAccessLost) {
                                        FileLinkLost(active?.documentName, onFind = viewModel::relinkVaultFile)
                                    }
                                    if (usingQuick) {
                                        val quickLabel = when (quickInfo.kind) {
                                            com.liliumapps.tesselpass.security.PasscodeQuickUnlock.Kind.PIN -> stringResource(R.string.unlock_quick_pin_label)
                                            com.liliumapps.tesselpass.security.PasscodeQuickUnlock.Kind.LAST_CHARS -> stringResource(R.string.unlock_quick_last_chars_label, quickInfo.length)
                                        }
                                        QpTextField(
                                            value = quickCode,
                                            onValueChange = { quickCode = it; viewModel.clearError() },
                                            label = quickLabel,
                                            secret = true,
                                            keyboardType = if (quickInfo.kind == com.liliumapps.tesselpass.security.PasscodeQuickUnlock.Kind.PIN) KeyboardType.NumberPassword else KeyboardType.Password,
                                            imeAction = ImeAction.Done,
                                            isError = state.error != null,
                                            focusRequester = passwordFocus,
                                            modifier = Modifier.border(1.dp, MaterialTheme.ext.hairline, MaterialTheme.shapes.large),
                                            onImeAction = {
                                                if (canUnlock && !state.loading && !state.awaitingKey) unlock()
                                            },
                                        )
                                    } else {
                                        QpTextField(
                                            value = password,
                                            onValueChange = { password = it; viewModel.clearError() },
                                            label = stringResource(R.string.unlock_master_password),
                                            secret = true,
                                            imeAction = ImeAction.Done,
                                            isError = state.error != null,
                                            focusRequester = passwordFocus,
                                            modifier = Modifier.border(1.dp, MaterialTheme.ext.hairline, MaterialTheme.shapes.large),
                                            onImeAction = {
                                                if (canUnlock && !state.loading && !state.awaitingKey) unlock()
                                            },
                                        )
                                    }
                                    if (!usingQuick && !parts.isEmpty) {
                                        UnlockPartsCard(
                                            parts = parts,
                                            keyState = keyState,
                                            awaitingKey = state.awaitingKey,
                                            onChangeKeyFile = { pickKeyFile.launch(arrayOf("*/*")) },
                                            onCancelKey = viewModel::cancelKeyWait,
                                        )
                                    }
                                    if (quickInfo != null && !locked) {
                                        TextButton(
                                            onClick = { useFullPassword = !useFullPassword; viewModel.clearError() },
                                            enabled = !state.awaitingKey && !state.loading,
                                        ) {
                                            Text(
                                                stringResource(if (usingQuick) R.string.unlock_use_master_password else R.string.unlock_use_quick_unlock),
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    AnimatedVisibility(visible = locked) {
                                        Text(
                                            AuthViewModel.lockoutMessage(remainingLockMs).asString(),
                                            color = MaterialTheme.ext.warn,
                                            style = MaterialTheme.typography.bodyMedium,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    AnimatedVisibility(visible = !locked && state.error != null) {
                                        Text(
                                            state.error?.asString().orEmpty(),
                                            color = MaterialTheme.ext.danger,
                                            style = MaterialTheme.typography.bodyMedium,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        PrimaryButton(
                                            text = if (locked) stringResource(R.string.unlock_locked) else stringResource(R.string.action_unlock),
                                            onClick = ::unlock,
                                            enabled = canUnlock && !state.awaitingKey,
                                            loading = state.loading,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (state.biometricAvailable && !locked) {
                                            Box(
                                                Modifier
                                                    .size(54.dp)
                                                    .clip(MaterialTheme.shapes.medium)
                                                    .background(MaterialTheme.ext.accentSoft)
                                                    .clickable { launchBiometric() },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    Icons.Filled.Fingerprint,
                                                    contentDescription = stringResource(R.string.unlock_with_fingerprint),
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(28.dp),
                                                )
                                            }
                                        }
                                    }
                                    if (!state.biometricAvailable && state.fingerprintSessionEnded && !locked) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(Icons.Filled.Fingerprint, contentDescription = null, tint = MaterialTheme.ext.textLow, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                stringResource(R.string.unlock_fingerprint_session_ended),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.ext.textMed,
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = { options = true },
                                        enabled = !state.awaitingKey && !state.loading,
                                        modifier = Modifier.align(Alignment.CenterHorizontally),
                                    ) {
                                        Text(stringResource(R.string.unlock_options), color = MaterialTheme.ext.textMed)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (options) {
        UnlockOptionsSheet(
            session = viewModel.yubiKey,
            keyFileName = parts.keyFileName,
            slot = active?.yubiKeySlot,
            onPickKeyFile = ::pickedKeyFile,
            onNoKeyFile = {
                keyFileOverride = null
                withoutKeyFile = true
                viewModel.clearError()
            },
            onYubiKey = { viewModel.setUnlockYubiKey(it) },
            onDismiss = { options = false },
        )
    }

    if (switching) {
        VaultSwitcherSheet(
            vaults = sortedVaults,
            activeId = active?.id,
            isPro = isPro,
            onSelect = { userPickedVault = true; viewModel.selectVault(it); switching = false },
            onToggleFavorite = { viewModel.toggleFavorite(it) },
            onRemove = { viewModel.removeVault(it) },
            onAdd = onAddVault?.let { add -> { switching = false; add() } },
            onDismiss = { switching = false },
        )
    }

    actionVault?.let { vault ->
        VaultActionSheet(
            vault = vault,
            onToggleFavorite = {
                viewModel.toggleFavorite(vault.id)
                actionVault = null
            },
            onUnlockOptions = {
                if (vault.id != active?.id) viewModel.selectVault(vault.id)
                actionVault = null
                options = true
            },
            onRemove = {
                actionVault = null
                removingVault = vault
            },
            onDismiss = { actionVault = null },
        )
    }

    removingVault?.let { vault ->
        RemoveVaultDialog(
            vault = vault,
            onConfirm = {
                removingVault = null
                viewModel.removeVault(vault.id)
            },
            onDismiss = { removingVault = null },
        )
    }

    if (explainingLimit) {
        ProRequiredDialog(
            ProFeature.HIGHER_LIMITS,
            onDismiss = { explainingLimit = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultActionSheet(
    vault: VaultProfile,
    onToggleFavorite: () -> Unit,
    onUnlockOptions: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    QpModalSheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.padding(horizontal = 6.dp)) {
                Text(vault.name, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.ext.textHigh)
                Text(vault.locationLabel(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed)
            }
            QpGroup {
                item {
                    QpRow(
                        title = stringResource(if (vault.favorite) R.string.unlock_favorite_remove else R.string.unlock_favorite_add),
                        leading = {
                            LeadingIcon(
                                if (vault.favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                                tint = if (vault.favorite) MaterialTheme.ext.warn else MaterialTheme.ext.textMed,
                            )
                        },
                        onClick = onToggleFavorite,
                    )
                }
                item {
                    QpRow(
                        title = stringResource(R.string.unlock_options),
                        leading = { LeadingIcon(Icons.Filled.Tune) },
                        onClick = onUnlockOptions,
                    )
                }
                item {
                    QpRow(
                        title = stringResource(R.string.settings_remove_vault),
                        titleColor = MaterialTheme.ext.danger,
                        leading = { LeadingIcon(Icons.Filled.DeleteOutline, tint = MaterialTheme.ext.danger, background = MaterialTheme.ext.dangerSoft) },
                        onClick = onRemove,
                    )
                }
            }
        }
    }
}

@Composable
private fun RemoveVaultDialog(
    vault: VaultProfile,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Same wording as Settings › Remove this vault: deleted if it's kept inside Tessel Pass,
    // forgotten (the file stays) if it's a file in a folder.
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_remove_vault_title, vault.name)) },
        text = {
            Text(stringResource(if (vault.inAppStorage) R.string.settings_remove_vault_phone_text else R.string.settings_remove_vault_folder_text))
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.action_remove), color = MaterialTheme.ext.danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/**
 * The parts besides the password this unlock uses, in one card under the password field: the key
 * file (its name, and "Change" to pick another for this unlock) and the YubiKey (its live status,
 * with the slot).
 */
@Composable
private fun UnlockPartsCard(
    parts: UnlockParts,
    keyState: YubiKeySession.State,
    awaitingKey: Boolean,
    onChangeKeyFile: () -> Unit,
    onCancelKey: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.card)) {
        parts.keyFileName?.let { name ->
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Key, contentDescription = stringResource(R.string.key_file_title), tint = MaterialTheme.ext.textMed, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(12.dp))
                Text(
                    name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.ext.textHigh,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onChangeKeyFile) { Text(stringResource(R.string.action_change)) }
            }
        }
        parts.yubiKeySlot?.let { slot ->
            if (parts.keyFileName != null) HorizontalDivider(Modifier.padding(start = 16.dp), color = MaterialTheme.ext.hairline)
            YubiKeyStatusLine(
                state = keyState,
                slot = slot,
                active = awaitingKey,
                onCancel = if (awaitingKey) onCancelKey else null,
                modifier = Modifier.heightIn(min = 48.dp).padding(start = 16.dp, end = if (awaitingKey) 4.dp else 16.dp, top = 8.dp, bottom = 8.dp),
            )
        }
    }
}

/**
 * "Unlock options": what the vault needs to open besides the password (e.g. a vault made in
 * another app). Only says how to open it; the vault itself doesn't change. A key file picked here
 * (or none) is used for this unlock and remembered once the vault opens; the YubiKey slot (or none)
 * is remembered for the vault when the sheet closes. A key plugged in or tapped here is read for
 * what its slots hold (the only usable one is picked); "Test key" and the ⓘ help open in place of
 * the choices.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UnlockOptionsSheet(
    session: YubiKeySession,
    keyFileName: String?,
    slot: Int?,
    onPickKeyFile: (Uri) -> Unit,
    onNoKeyFile: () -> Unit,
    onYubiKey: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var chosen by rememberSaveable { mutableStateOf(slot) }
    var page by rememberSaveable { mutableStateOf(KeyPage.CHOICES) }
    // The sheet's own listener: reads the key's slots, and answers "Test key".
    YubiKeyListener(session, enabled = chosen != null || page == KeyPage.TEST, readSlots = true)
    fun close() {
        if (chosen != slot) onYubiKey(chosen)
        onDismiss()
    }
    QpModalSheet(onDismiss = ::close) {
        Column(
            Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (page) {
                KeyPage.CHOICES -> {
                    Text(stringResource(R.string.unlock_options), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp))
                    Text(stringResource(R.string.unlock_options_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed, modifier = Modifier.padding(horizontal = 6.dp))
                    KeyFileChoice(
                        selectedName = keyFileName,
                        onNone = onNoKeyFile,
                        onPickExisting = onPickKeyFile,
                        onHelp = { page = KeyPage.KEY_FILE_HELP },
                    )
                    YubiKeyChoice(
                        session,
                        slot = chosen,
                        onSlot = { chosen = it },
                        title = stringResource(R.string.yubikey_title_optional),
                        onHelp = { page = KeyPage.YUBIKEY_HELP },
                        onTest = { page = KeyPage.TEST },
                    )
                    PrimaryButton(text = stringResource(R.string.action_done), onClick = ::close)
                }
                else -> KeyPageContent(page, session, onBack = { page = KeyPage.CHOICES })
            }
        }
    }
}

/** Tessel Pass lost access to the vault's file: say so before the person types the password, and find it again. */
@Composable
private fun FileLinkLost(fileName: String?, onFind: (Uri) -> Unit) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) onFind(uri) }
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.warnSoft).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.LinkOff, contentDescription = null, tint = MaterialTheme.ext.warn, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                fileName?.let { stringResource(R.string.vault_relink_banner, it) } ?: stringResource(R.string.vault_relink_banner_default),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.ext.textHigh,
            )
        }
        TextButton(onClick = { pick.launch(arrayOf("*/*")) }, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.vault_relink_find)) }
    }
}

/** The logo that marks a locked vault. It shakes when [shakeKey] changes. */
@Composable
private fun Seal(accent: AccentPalette, shakeKey: Int) {
    Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
        TesselPassLogo(size = 88.dp, accent = accent, motion = LogoMotion.Still, shakeKey = shakeKey)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultSwitcherSheet(
    vaults: List<VaultProfile>,
    activeId: String?,
    isPro: Boolean,
    onSelect: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onRemove: (String) -> Unit,
    onAdd: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var removing by remember { mutableStateOf<VaultProfile?>(null) }
    var explainingLimit by remember { mutableStateOf(false) }
    val dark = MaterialTheme.ext.isDark
    val vaultLimitReached = !isPro && vaults.size >= Limits.Free.vaults
    QpModalSheet(onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.unlock_vaults_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp))
            QpGroup {
                vaults.forEach { vault ->
                    val vColor = if (isPro) AccentPalette.fromKdbxColor(vault.color) else null
                    item {
                        QpRow(
                            title = vault.name,
                            subtitle = if (vault.keyFileUri != null) stringResource(R.string.unlock_location_with_key_file, vault.locationLabel()) else vault.locationLabel(),
                            leading = {
                                val icon = if (vault.inAppStorage) Icons.Filled.Lock else Icons.Filled.Folder
                                if (vColor != null) {
                                    LeadingIcon(
                                        icon,
                                        tint = if (dark) vColor.primaryDark else vColor.primaryLight,
                                        background = if (dark) vColor.primaryContainerDark else vColor.primaryContainerLight,
                                    )
                                } else {
                                    LeadingIcon(icon)
                                }
                            },
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (vault.id == activeId) {
                                        Icon(Icons.Filled.CheckCircle, contentDescription = stringResource(R.string.action_selected), tint = MaterialTheme.colorScheme.primary)
                                    }
                                    IconButton(onClick = { onToggleFavorite(vault.id) }) {
                                        Icon(
                                            if (vault.favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                                            contentDescription = stringResource(if (vault.favorite) R.string.unlock_favorite_remove else R.string.unlock_favorite_add),
                                            tint = if (vault.favorite) MaterialTheme.ext.warn else MaterialTheme.ext.textMed,
                                        )
                                    }
                                    IconButton(onClick = { removing = vault }) {
                                        Icon(Icons.Filled.DeleteOutline, contentDescription = stringResource(R.string.settings_remove_vault), tint = MaterialTheme.ext.textMed)
                                    }
                                }
                            },
                            onClick = { onSelect(vault.id) },
                        )
                    }
                }
                if (onAdd != null) item {
                    QpRow(
                        title = stringResource(R.string.unlock_add_vault),
                        subtitle = stringResource(R.string.unlock_add_vault_subtitle),
                        titleColor = MaterialTheme.colorScheme.primary,
                        leading = { LeadingIcon(Icons.Filled.Add, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                        trailing = if (vaultLimitReached) ({ ProBadge() }) else null,
                        onClick = { if (vaultLimitReached) explainingLimit = true else onAdd() },
                    )
                }
            }
        }
    }
    if (explainingLimit) {
        ProRequiredDialog(
            ProFeature.HIGHER_LIMITS,
            onDismiss = { explainingLimit = false },
        )
    }
    removing?.let { vault ->
        RemoveVaultDialog(
            vault = vault,
            onConfirm = { removing = null; onRemove(vault.id) },
            onDismiss = { removing = null },
        )
    }
}
