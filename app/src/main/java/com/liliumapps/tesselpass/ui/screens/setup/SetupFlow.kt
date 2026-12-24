package com.liliumapps.tesselpass.ui.screens.setup

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.outlined.Info
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.BuildConfig
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.asString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.security.PasswordPolicy
import com.liliumapps.tesselpass.security.PasswordStrength
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.KeyFileChoice
import com.liliumapps.tesselpass.ui.design.KeyPage
import com.liliumapps.tesselpass.ui.design.KeyPageSheet
import com.liliumapps.tesselpass.ui.design.PassphraseSuggestButton
import com.liliumapps.tesselpass.ui.design.YubiKeyChoice
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.design.LogoMotion
import com.liliumapps.tesselpass.ui.design.QpBadge
import com.liliumapps.tesselpass.ui.design.TesselPassLogo
import com.liliumapps.tesselpass.ui.design.YubiKeyListener
import com.liliumapps.tesselpass.ui.design.YubiKeyPrompt
import com.liliumapps.tesselpass.security.yubikey.YubiKeySession
import com.liliumapps.tesselpass.ui.design.StrengthLine
import com.liliumapps.tesselpass.ui.design.fileLabel
import com.liliumapps.tesselpass.ui.design.folderLabel
import com.liliumapps.tesselpass.ui.screens.auth.AuthViewModel
import com.liliumapps.tesselpass.ui.theme.AccentPalette
import com.liliumapps.tesselpass.ui.theme.ext

enum class SetupStep { INTRO, WELCOME, CREATE, OPEN }

/**
 * First run, or adding another vault: welcome, then create a vault or open a KeePass database.
 * With [showIntro] (a fresh install, see [Onboarding]) "How Tessel Pass works" comes first, and
 * [onIntroSeen] remembers that it was finished or skipped. The welcome screen opens it again.
 * With [onCancel], the flow can be closed back to the unlock screen.
 */
@Composable
fun SetupFlow(
    accent: AccentPalette,
    onCancel: (() -> Unit)?,
    showIntro: Boolean = false,
    onIntroSeen: () -> Unit = {},
    step: SetupStep? = null,
    onStepChange: (SetupStep) -> Unit = {},
    openFileUri: Uri? = null,
    onPickOpenFile: () -> Unit = {},
    onSettings: (() -> Unit)? = null,
) {
    val currentStep = step ?: if (showIntro) SetupStep.INTRO else SetupStep.WELCOME
    fun leaveIntro() {
        if (showIntro) onIntroSeen()
        onStepChange(SetupStep.WELCOME)
    }
    BackHandler(enabled = currentStep != SetupStep.WELCOME || onCancel != null) {
        when (currentStep) {
            SetupStep.INTRO -> leaveIntro()
            SetupStep.WELCOME -> onCancel?.invoke()
            else -> onStepChange(SetupStep.WELCOME)
        }
    }
    Box(Modifier.fillMaxSize()) {
    AnimatedContent(targetState = currentStep, label = "setup") { current ->
        when (current) {
            SetupStep.INTRO -> HowItWorksIntro(onDone = ::leaveIntro)
            SetupStep.WELCOME -> WelcomeScreen(
                accent = accent,
                adding = onCancel != null,
                onCreate = { onStepChange(SetupStep.CREATE) },
                onOpen = {
                    onStepChange(SetupStep.OPEN)
                    onPickOpenFile()
                },
                onHowItWorks = { onStepChange(SetupStep.INTRO) },
                onCancel = onCancel,
                onSettings = onSettings,
            )
            SetupStep.CREATE -> CreateVaultScreen(
                firstVault = onCancel == null,
                onBack = { onStepChange(SetupStep.WELCOME) },
                onSettings = onSettings,
            )
            SetupStep.OPEN -> OpenVaultScreen(
                file = openFileUri,
                onPickFile = onPickOpenFile,
                onBack = { onStepChange(SetupStep.WELCOME) },
            )
        }
    }
    // While working, the app's UnlockCover is drawn above this screen.
    }
}

/**
 * The first screen of setup: one clear way forward ("Create my vault"), and a quiet one for people
 * who already have a KeePass file. Adding another vault says so, and creates "a new vault".
 */
@Composable
private fun WelcomeScreen(
    accent: AccentPalette,
    adding: Boolean,
    onCreate: () -> Unit,
    onOpen: () -> Unit,
    onHowItWorks: () -> Unit,
    onCancel: (() -> Unit)?,
    onSettings: (() -> Unit)?,
) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(56.dp)) {
            if (onCancel != null) {
                IconButton(onClick = onCancel, modifier = Modifier.align(Alignment.CenterStart)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                }
            }
            if (onSettings != null) {
                IconButton(onClick = onSettings, modifier = Modifier.align(Alignment.CenterEnd)) {
                    Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title), tint = MaterialTheme.ext.textMed)
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            TesselPassLogo(size = 72.dp, accent = accent, motion = if (adding) LogoMotion.Still else LogoMotion.Breathe)
            if (BuildConfig.EARLY_ACCESS && !adding) {
                Spacer(Modifier.height(20.dp))
                QpBadge(stringResource(R.string.early_access), BadgeTone.Accent)
                Spacer(Modifier.height(16.dp))
            } else {
                Spacer(Modifier.height(28.dp))
            }
            Text(
                if (adding) stringResource(R.string.unlock_add_vault) else stringResource(R.string.setup_welcome_title),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.ext.textHigh,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(if (adding) R.string.setup_welcome_adding_body else R.string.setup_welcome_body_plain),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.ext.textMed,
            )
            TextButton(onClick = onHowItWorks, modifier = Modifier.padding(top = 12.dp)) {
                Icon(Icons.AutoMirrored.Outlined.HelpOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.how_it_works))
            }
        }
        PrimaryButton(text = stringResource(if (adding) R.string.setup_create_new else R.string.setup_create_mine), onClick = onCreate)
        TextButton(
            onClick = onOpen,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 16.dp),
        ) {
            Text(stringResource(R.string.setup_have_keepass_file), color = MaterialTheme.ext.textMed)
        }
    }
}

// ---- Create -------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateVaultScreen(
    firstVault: Boolean,
    onBack: () -> Unit,
    onSettings: (() -> Unit)? = null,
    viewModel: AuthViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.clearError() }
    val context = LocalContext.current
    val defaultName = stringResource(R.string.setup_default_vault_name)
    var name by rememberSaveable { mutableStateOf(if (firstVault) defaultName else "") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    // A suggested password is shown in both fields, so it can be written down.
    var passwordShown by rememberSaveable { mutableStateOf(false) }
    var confirmShown by rememberSaveable { mutableStateOf(false) }
    var folder by rememberSaveable { mutableStateOf<Uri?>(null) }
    var keyFileUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var keyFileIsNew by rememberSaveable { mutableStateOf(false) }
    val keyFile = remember(keyFileUri, keyFileIsNew) {
        keyFileUri?.let { if (keyFileIsNew) VaultCrypto.KeyFileSource.New(it) else VaultCrypto.KeyFileSource.Existing(it) }
    }
    val keyFileName = remember(keyFile) { keyFile?.let { fileLabel(context, it.uri) } }
    var yubiKeySlot by rememberSaveable { mutableStateOf<Int?>(null) }
    val extra = ExtraProtection(keyFileName = keyFileName, yubiKeySlot = yubiKeySlot)
    var extraOpen by rememberSaveable { mutableStateOf(extra.startsOpen) }
    // The ⓘ help and "Test key" open in place of the tile's choices; back returns to them.
    var page by rememberSaveable { mutableStateOf(KeyPage.CHOICES) }
    val keyState by viewModel.yubiKey.state.collectAsStateWithLifecycle()
    // Reads the key's slots while choosing; the challenge itself comes when the vault is created.
    YubiKeyListener(viewModel.yubiKey, enabled = yubiKeySlot != null || page == KeyPage.TEST, readSlots = !state.awaitingKey && !state.loading)
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if (it != null) folder = it }
    fun useSuggestion(suggestion: String) {
        password = suggestion
        confirm = suggestion
        passwordShown = true
        confirmShown = true
        viewModel.onPasswordChanged(suggestion)
    }

    val acceptable = PasswordPolicy.isAcceptable(password)
    val strong = PasswordPolicy.isStrong(password)
    val matches = password.isNotEmpty() && password == confirm
    val canCreate = name.isNotBlank() && acceptable && matches && !state.loading
    // Why Create is off, said above the button rather than left to guess.
    val blocker = when {
        name.isBlank() -> stringResource(R.string.setup_blocker_name)
        password.isEmpty() -> stringResource(R.string.setup_blocker_password)
        password.length < PasswordPolicy.MIN_LENGTH -> pluralStringResource(R.plurals.setup_blocker_too_short, PasswordPolicy.MIN_LENGTH, PasswordPolicy.MIN_LENGTH)
        confirm.isEmpty() -> stringResource(R.string.setup_blocker_confirm)
        !matches -> stringResource(R.string.setup_blocker_mismatch)
        else -> null
    }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            QpTopBar(title = stringResource(R.string.setup_new_vault_title), onBack = onBack) {
                if (onSettings != null) {
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title), tint = MaterialTheme.ext.textMed)
                    }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            QpTextField(value = name, onValueChange = { name = it }, label = stringResource(R.string.setup_vault_name), placeholder = stringResource(R.string.setup_vault_name_placeholder))
            QpTextField(
                value = password,
                onValueChange = {
                    if (it.length <= PasswordPolicy.MAX_LENGTH) {
                        password = it
                        viewModel.onPasswordChanged(it)
                    }
                },
                label = stringResource(R.string.unlock_master_password),
                secret = true,
                trailing = { PassphraseSuggestButton(onUse = ::useSuggestion) },
                revealed = passwordShown,
                onRevealedChange = { passwordShown = it },
            )
            if (password.isNotEmpty()) {
                StrengthLine(
                    state.strength,
                    modifier = Modifier.padding(horizontal = 4.dp),
                    detail = if (password.length < PasswordPolicy.MIN_LENGTH) {
                        pluralStringResource(R.plurals.setup_strength_min_length, PasswordPolicy.MIN_LENGTH, PasswordPolicy.MIN_LENGTH)
                    } else {
                        null
                    },
                )
            }
            if (acceptable && !strong) {
                InfoNote(
                    stringResource(if (folder != null) R.string.setup_password_weak_storage_warning else R.string.setup_password_weak_warning),
                    tone = BadgeTone.Warn,
                )
            }
            QpTextField(
                value = confirm,
                onValueChange = { if (it.length <= PasswordPolicy.MAX_LENGTH) confirm = it },
                label = stringResource(R.string.setup_confirm_password),
                secret = true,
                imeAction = ImeAction.Done,
                isError = confirm.isNotEmpty() && !matches,
                supportingText = if (confirm.isNotEmpty() && !matches) stringResource(R.string.setup_passwords_mismatch) else null,
                revealed = confirmShown,
                onRevealedChange = { confirmShown = it },
                onImeAction = {
                    if (canCreate && !state.awaitingKey) viewModel.createVault(name, password, folder, keyFile, yubiKeySlot)
                },
            )
            // The one word on what forgetting it means, said once and calmly.
            InfoNote(stringResource(R.string.setup_password_note), icon = Icons.Outlined.Info)
            QpGroup {
                item {
                    QpRow(
                        title = stringResource(R.string.setup_saved_in),
                        subtitle = folder?.let { stringResource(R.string.setup_saved_in_folder, folderLabel(it)) } ?: stringResource(R.string.setup_saved_in_phone),
                        leading = { LeadingIcon(if (folder == null) Icons.Filled.Lock else Icons.Filled.Folder) },
                        trailing = {
                            TextButton(onClick = { if (folder == null) pickFolder.launch(null) else folder = null }) {
                                Text(if (folder == null) stringResource(R.string.setup_choose_folder) else stringResource(R.string.setup_use_phone))
                            }
                        },
                    )
                }
            }
            ExtraProtectionTile(
                open = extraOpen,
                onOpen = { extraOpen = it; page = KeyPage.CHOICES },
                summary = extra.summary(
                    keyFileText = { file -> file?.let { stringResource(R.string.setup_extra_key_file, it) } ?: stringResource(R.string.setup_extra_key_file_none) },
                    yubiKeyText = { slot -> slot?.let { stringResource(R.string.setup_extra_yubikey, it) } ?: stringResource(R.string.setup_extra_yubikey_none) },
                ),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        // The labels say what's recommended; details live in each ⓘ.
                        InfoNote(stringResource(R.string.setup_extra_warning), tone = BadgeTone.Warn)
                        KeyFileChoice(
                            selectedName = keyFileName,
                            onNone = { keyFileUri = null; keyFileIsNew = false },
                            onPickExisting = { keyFileUri = it; keyFileIsNew = false },
                            onCreateNew = { keyFileUri = it; keyFileIsNew = true },
                            createdNew = keyFile is VaultCrypto.KeyFileSource.New,
                            onHelp = { page = KeyPage.KEY_FILE_HELP },
                            enabled = !state.loading && !state.awaitingKey,
                        )
                        YubiKeyChoice(
                            viewModel.yubiKey,
                            slot = yubiKeySlot,
                            onSlot = { yubiKeySlot = it },
                            title = stringResource(R.string.yubikey_title_optional),
                            onHelp = { page = KeyPage.YUBIKEY_HELP },
                            onTest = { page = KeyPage.TEST },
                            enabled = !state.loading && !state.awaitingKey,
                        )
                }
            }
            // Help and "Test key" open over the screen, so the choices stay put.
            KeyPageSheet(page, viewModel.yubiKey, onDismiss = { page = KeyPage.CHOICES })
            // A failure also shows under the slot toggle, unless the tile is closed.
            if (yubiKeySlot != null && (state.awaitingKey || (!extraOpen && keyState is YubiKeySession.State.Failed))) {
                YubiKeyPrompt(keyState, active = state.awaitingKey, onCancel = if (state.awaitingKey) viewModel::cancelKeyWait else null)
            }
            state.error?.let { InfoNote(it.asString(), tone = BadgeTone.Danger) }
            if (!canCreate && !state.loading && blocker != null) {
                Text(
                    blocker,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.ext.textMed,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
            PrimaryButton(
                text = stringResource(R.string.setup_create_vault),
                onClick = { viewModel.createVault(name, password, folder, keyFile, yubiKeySlot) },
                enabled = canCreate && !state.awaitingKey,
                loading = state.loading,
            )
        }
    }
}

// ---- Open existing ------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpenVaultScreen(
    file: Uri?,
    onPickFile: () -> Unit,
    onBack: () -> Unit,
    viewModel: AuthViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.clearError() }
    val context = LocalContext.current
    var password by remember { mutableStateOf("") }
    var keyFile by rememberSaveable { mutableStateOf<Uri?>(null) }
    var keepInPlace by rememberSaveable { mutableStateOf(true) }
    // Opening a database that needs a YubiKey is free: nobody is kept from their data.
    var yubiKeySlot by rememberSaveable { mutableStateOf<Int?>(null) }
    // The ⓘ help and "Test key" open in place of the key choices, as in Unlock options.
    var page by rememberSaveable { mutableStateOf(KeyPage.CHOICES) }
    val keyState by viewModel.yubiKey.state.collectAsStateWithLifecycle()
    // Reads the key's slots while choosing; the challenge itself comes when the database opens.
    YubiKeyListener(viewModel.yubiKey, enabled = yubiKeySlot != null || page == KeyPage.TEST, readSlots = !state.awaitingKey && !state.loading)

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = { QpTopBar(title = stringResource(R.string.setup_open_title), onBack = onBack) },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            QpGroup {
                item {
                    QpRow(
                        title = file?.let { fileLabel(context, it) } ?: stringResource(R.string.setup_choose_kdbx),
                        subtitle = if (file != null) stringResource(R.string.setup_keepass_database) else null,
                        leading = {
                            Box(
                                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.ext.accentSoft),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                        },
                        trailing = { TextButton(onClick = onPickFile) { Text(stringResource(R.string.action_change)) } },
                    )
                }
            }
            QpTextField(
                value = password,
                onValueChange = { password = it; viewModel.clearError() },
                label = stringResource(R.string.setup_database_password),
                secret = true,
                imeAction = ImeAction.Done,
                isError = state.error != null,
                onImeAction = {
                    if (file != null && (password.isNotEmpty() || keyFile != null || yubiKeySlot != null) && !state.awaitingKey && !state.loading) {
                        viewModel.openExisting(file, password, keepInPlace, keyFile, yubiKeySlot)
                    }
                },
            )
            run {
                    KeyFileChoice(
                        selectedName = remember(keyFile) { keyFile?.let { fileLabel(context, it) } },
                        onNone = { keyFile = null },
                        onPickExisting = { keyFile = it },
                        title = stringResource(R.string.key_file_title),
                        existingSubtitle = stringResource(R.string.setup_key_file_if_used),
                        onHelp = { page = KeyPage.KEY_FILE_HELP },
                        enabled = !state.loading && !state.awaitingKey,
                    )
                    YubiKeyChoice(
                        viewModel.yubiKey,
                        slot = yubiKeySlot,
                        onSlot = { yubiKeySlot = it },
                        title = stringResource(R.string.setup_yubikey_if_used),
                        onHelp = { page = KeyPage.YUBIKEY_HELP },
                        onTest = { page = KeyPage.TEST },
                        enabled = !state.loading && !state.awaitingKey,
                    )
            }
            // Help and "Test key" open over the screen, so the choices stay put.
            KeyPageSheet(page, viewModel.yubiKey, onDismiss = { page = KeyPage.CHOICES })
            QpGroup(title = stringResource(R.string.setup_after_opening)) {
                item {
                    ChoiceRow(
                        selected = keepInPlace,
                        title = stringResource(R.string.setup_keep_in_place),
                        detail = stringResource(R.string.setup_keep_in_place_detail),
                        onSelect = { keepInPlace = true },
                    )
                }
                item {
                    ChoiceRow(
                        selected = !keepInPlace,
                        title = stringResource(R.string.setup_copy_to_phone),
                        detail = stringResource(R.string.setup_copy_to_phone_detail),
                        onSelect = { keepInPlace = false },
                    )
                }
            }
            Text(
                stringResource(R.string.setup_open_note_keys),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.ext.textLow,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            // A failure shows under the slot toggle.
            if (yubiKeySlot != null && state.awaitingKey) {
                YubiKeyPrompt(keyState, active = true, onCancel = viewModel::cancelKeyWait)
            }
            state.error?.let { InfoNote(it.asString(), tone = BadgeTone.Danger) }
            PrimaryButton(
                text = stringResource(R.string.action_open),
                onClick = { file?.let { viewModel.openExisting(it, password, keepInPlace, keyFile, yubiKeySlot) } },
                enabled = file != null && (password.isNotEmpty() || keyFile != null || yubiKeySlot != null) && !state.awaitingKey,
                loading = state.loading,
            )
        }
    }
}

/**
 * "Extra protection" on the new-vault screen: one tile that opens and closes the key file and
 * YubiKey choices ([content]). Closed, [summary] says what's chosen ("Key file: none · YubiKey: none").
 */
@Composable
private fun ExtraProtectionTile(open: Boolean, onOpen: (Boolean) -> Unit, summary: String, content: @Composable () -> Unit) {
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "extra")
    QpGroup {
        item {
            QpRow(
                title = stringResource(R.string.setup_extra_title),
                subtitle = summary,
                leading = { LeadingIcon(Icons.Filled.Shield) },
                trailing = {
                    Icon(
                        Icons.Filled.ExpandMore,
                        contentDescription = stringResource(if (open) R.string.setup_extra_close else R.string.setup_extra_open),
                        tint = MaterialTheme.ext.textMed,
                        modifier = Modifier.rotate(turn),
                    )
                },
                onClick = { onOpen(!open) },
            )
        }
    }
    // Drops down from the title (not out of a corner) and folds back up into it.
    AnimatedVisibility(
        visible = open,
        enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
        exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
    ) {
        Column(Modifier.padding(top = 4.dp)) { content() }
    }
}

@Composable
private fun ChoiceRow(selected: Boolean, title: String, detail: String, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onSelect).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Column(Modifier.padding(top = 12.dp, end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.ext.textHigh)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed)
        }
    }
}
