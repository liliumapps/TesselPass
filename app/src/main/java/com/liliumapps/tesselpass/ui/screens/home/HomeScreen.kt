package com.liliumapps.tesselpass.ui.screens.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.security.Totp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.LocalToast
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.ui.design.paperDotGrid
import com.liliumapps.tesselpass.ui.navigation.HomeTab
import com.liliumapps.tesselpass.ui.scan.QrScanDialog
import com.liliumapps.tesselpass.ui.screens.codes.CodesScreen
import com.liliumapps.tesselpass.ui.screens.generator.GeneratorSheet
import com.liliumapps.tesselpass.ui.screens.vault.VaultScreen
import com.liliumapps.tesselpass.ui.theme.ext
import com.liliumapps.tesselpass.util.ScanHandoff
import com.liliumapps.tesselpass.util.ShortcutAction
import javax.inject.Inject

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val scanHandoff: ScanHandoff,
    settingsRepository: SettingsRepository,
    repository: com.liliumapps.tesselpass.data.repository.VaultRepository,
) : ViewModel() {
    val sideFolderRail: StateFlow<Boolean> = settingsRepository.settings
        .map { it.sideFolderRail }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val readOnly: StateFlow<Boolean> = repository.readOnly
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), repository.isReadOnly)

    fun handOffOtp(uri: String) = scanHandoff.putOtp(uri)
}

/** How much room the floating bar takes at the bottom, for lists to leave clear. */
val HomeBarClearance = 96.dp

/**
 * An unlocked vault: the Vault and Codes tabs, with the two actions on either side of them,
 * New on the left and Lock on the right. Content scrolls under the floating bar.
 */
@Composable
fun HomeScreen(
    onItem: (String) -> Unit,
    onAdd: (ItemType?, String?) -> Unit,
    onSettings: () -> Unit,
    onLockNow: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
    onAddFromTemplate: (templateId: String, folder: String?) -> Unit = { _, _ -> },
    onManageTemplates: () -> Unit = {},
    onImportExport: () -> Unit = {},
    shortcutAction: StateFlow<ShortcutAction?> = kotlinx.coroutines.flow.MutableStateFlow(null),
    onShortcutConsumed: () -> Unit = {},
) {
    var tab by rememberSaveable { mutableStateOf(HomeTab.VAULT) }
    var newItem by rememberSaveable { mutableStateOf(false) }
    var scanningCode by rememberSaveable { mutableStateOf(false) }
    var showGenerator by rememberSaveable { mutableStateOf(false) }
    var focusSearchTrigger by remember { mutableIntStateOf(0) }
    val pendingShortcut by shortcutAction.collectAsStateWithLifecycle()
    LaunchedEffect(pendingShortcut) {
        when (pendingShortcut) {
            ShortcutAction.SEARCH -> {
                tab = HomeTab.VAULT
                focusSearchTrigger++
                onShortcutConsumed()
            }
            ShortcutAction.CODES -> {
                tab = HomeTab.CODES
                onShortcutConsumed()
            }
            ShortcutAction.GENERATOR -> {
                showGenerator = true
                onShortcutConsumed()
            }
            ShortcutAction.LOCK -> {
                onShortcutConsumed()
                onLockNow()
            }
            null -> Unit
        }
    }
    // While items are selected in the vault, its own action bar replaces this one.
    var selecting by remember { mutableStateOf(false) }
    val sideFolderRail by viewModel.sideFolderRail.collectAsStateWithLifecycle()
    val readOnly by viewModel.readOnly.collectAsStateWithLifecycle()
    val useSideRail = tab == HomeTab.VAULT && sideFolderRail
    val toast = LocalToast.current
    val codeRead = stringResource(R.string.home_scan_code_read)

    Box(Modifier.fillMaxSize()) {
        when (tab) {
            HomeTab.VAULT -> VaultScreen(
                onItem = onItem,
                onAdd = onAdd,
                onSettings = onSettings,
                showNewItem = newItem,
                onNewItemClosed = { newItem = false },
                onAddFromTemplate = onAddFromTemplate,
                onManageTemplates = onManageTemplates,
                onImportExport = onImportExport,
                onSelectingChange = { selecting = it },
                sideFolderRail = sideFolderRail,
                focusSearchTrigger = focusSearchTrigger,
            )
            HomeTab.CODES -> CodesScreen(onItem = onItem, onSettings = onSettings, onAddCode = { scanningCode = true })
        }

        if (selecting) return@Box
        // The list fades into the page under the bar, so rows never butt up against it.
        val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val page = MaterialTheme.ext.appBackground
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(start = if (useSideRail) 40.dp else 0.dp)
                .height(HomeBarClearance + navBar)
                .background(Brush.verticalGradient(0f to page.copy(alpha = 0f), 0.45f to page.copy(alpha = 0.92f), 1f to page)),
        )
        if (useSideRail) {
            // Single unified rounded bar in side-folder-rail mode so buttons never crowd each other;
            // Lock keeps its distinct accent background circle on the right.
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 52.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                UnifiedHomeBar(
                    tab = tab,
                    onTab = { tab = it },
                    onNewItem = if (readOnly) null else ({ newItem = true }),
                    onLockNow = onLockNow,
                )
            }
        } else {
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (readOnly) {
                    Spacer(Modifier.size(BarHeight))
                } else {
                    when (tab) {
                        HomeTab.VAULT -> ActionCircle(Icons.Filled.Add, stringResource(R.string.home_new_item), tint = barColors().accent) { newItem = true }
                        HomeTab.CODES -> ActionCircle(Icons.Filled.QrCodeScanner, stringResource(R.string.home_scan_code), tint = barColors().accent) { scanningCode = true }
                    }
                }
                TabPill(tab = tab, onTab = { tab = it })
                ActionCircle(
                    Icons.Filled.Lock,
                    stringResource(R.string.home_lock_vault),
                    tint = MaterialTheme.colorScheme.onPrimary,
                    background = MaterialTheme.colorScheme.primary,
                    onClick = onLockNow,
                )
            }
        }
    }

    if (showGenerator) {
        GeneratorSheet(
            onUse = null,
            onDismiss = { showGenerator = false },
        )
    }

    if (scanningCode) {
        QrScanDialog(
            accept = { Totp.parseUri(it) != null },
            rejectMessage = stringResource(R.string.home_scan_reject),
            onResult = { uri ->
                scanningCode = false
                viewModel.handOffOtp(uri)
                toast(codeRead)
                onAdd(ItemType.LOGIN, null)
            },
            onDismiss = { scanningCode = false },
        )
    }
}

/** Every piece of the bar is this tall, so the circles and the tab oval line up. */
private val BarHeight = 56.dp

/**
 * The bar's colours: a plain bar background for + and the tabs (the fade behind keeps rows off
 * them), the theme colour for the active tab and the + icon, and a filled theme-colour Lock.
 */
private data class BarColors(val fill: Color, val idle: Color, val accent: Color, val activeBg: Color)

@Composable
private fun barColors(): BarColors = BarColors(
    fill = MaterialTheme.colorScheme.surfaceContainerHigh,
    idle = MaterialTheme.ext.textMed,
    accent = MaterialTheme.colorScheme.primary,
    activeBg = MaterialTheme.ext.accentSoft,
)

/** A circle holding one action. */
@Composable
private fun ActionCircle(icon: ImageVector, label: String, tint: Color, background: Color? = null, onClick: () -> Unit) {
    val colors = barColors()
    Box(
        Modifier
            .size(BarHeight)
            .clip(CircleShape)
            .background(background ?: colors.fill)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = tint)
    }
}

/** Single unified rounded bar for side-folder-rail mode: [+] [Vault | Codes] [Lock]. */
@Composable
private fun UnifiedHomeBar(
    tab: HomeTab,
    onTab: (HomeTab) -> Unit,
    onNewItem: (() -> Unit)?,
    onLockNow: () -> Unit,
) {
    val colors = barColors()
    Row(
        Modifier
            .height(BarHeight)
            .clip(CircleShape)
            .background(colors.fill)
            .padding(5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (onNewItem != null) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.home_new_item), onClick = onNewItem),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.home_new_item), tint = colors.accent)
            }
        }
        HomeTab.entries.forEach { entry ->
            val selected = entry == tab
            val bg by animateColorAsState(if (selected) colors.activeBg else colors.activeBg.copy(alpha = 0f), label = "utab")
            val fg by animateColorAsState(if (selected) colors.accent else colors.idle, label = "utab-fg")
            Column(
                Modifier
                    .width(72.dp)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(bg)
                    .semantics { this.selected = selected }
                    .clickable(role = Role.Tab) { onTab(entry) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    when (entry) {
                        HomeTab.VAULT -> if (selected) Icons.Filled.Inventory2 else Icons.Outlined.Inventory2
                        HomeTab.CODES -> if (selected) Icons.Filled.Timer else Icons.Outlined.Timer
                    },
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(19.dp),
                )
                Text(stringResource(entry.label), style = MaterialTheme.typography.labelSmall, color = fg)
            }
        }
        Box(
            Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.home_lock_vault), onClick = onLockNow),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.Lock,
                contentDescription = stringResource(R.string.home_lock_vault),
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** The two tabs, in one oval; the current one is tinted with the theme colour. */
@Composable
private fun TabPill(tab: HomeTab, onTab: (HomeTab) -> Unit) {
    val colors = barColors()
    Row(
        Modifier
            .height(BarHeight)
            .clip(CircleShape)
            .background(colors.fill)
            .padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        HomeTab.entries.forEach { entry ->
            val selected = entry == tab
            val bg by animateColorAsState(if (selected) colors.activeBg else colors.activeBg.copy(alpha = 0f), label = "tab")
            val fg by animateColorAsState(if (selected) colors.accent else colors.idle, label = "tab-fg")
            Column(
                Modifier
                    .width(84.dp)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(bg)
                    .semantics { this.selected = selected }
                    .clickable(role = Role.Tab) { onTab(entry) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    when (entry) {
                        HomeTab.VAULT -> if (selected) Icons.Filled.Inventory2 else Icons.Outlined.Inventory2
                        HomeTab.CODES -> if (selected) Icons.Filled.Timer else Icons.Outlined.Timer
                    },
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(20.dp),
                )
                Text(stringResource(entry.label), style = MaterialTheme.typography.labelMedium, color = fg)
            }
        }
    }
}
