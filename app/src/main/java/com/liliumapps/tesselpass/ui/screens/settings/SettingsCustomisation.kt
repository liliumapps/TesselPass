package com.liliumapps.tesselpass.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DashboardCustomize
import androidx.compose.material.icons.filled.FormatColorReset
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.ProBadge
import com.liliumapps.tesselpass.ui.design.ProRequiredDialog
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.labelRes
import com.liliumapps.tesselpass.ui.theme.AccentPalette
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * Settings > Appearance: the accent circles. Pro accents carry a small Pro mark; without Pro,
 * picking one explains Pro instead. A Pro accent chosen earlier stays [chosen] (and selected here)
 * while the app shows the default.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccentPicker(chosen: AccentPalette, isPro: Boolean, onPick: (AccentPalette) -> Unit) {
    var explaining by remember { mutableStateOf(false) }
    Text(
        "${stringResource(R.string.settings_accent)} · ${stringResource(chosen.labelRes())}",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.ext.textMed,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AccentPalette.entries.forEach { accent ->
            val color = if (MaterialTheme.ext.isDark) accent.primaryDark else accent.primaryLight
            val selected = accent == chosen
            val name = stringResource(accent.labelRes())
            val description = if (accent.isPro) stringResource(R.string.accent_pro_description, name) else name
            Box(
                Modifier
                    .size(36.dp)
                    .semantics {
                        contentDescription = description
                        this.selected = selected
                    }
                    .clickable { if (accent.isPro && !isPro) explaining = true else onPick(accent) },
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(color)
                        .then(if (selected) Modifier.border(3.dp, MaterialTheme.ext.card, CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.ext.card, modifier = Modifier.size(18.dp))
                }
                if (accent.isPro) {
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .size(15.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.ext.card)
                            .padding(2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.WorkspacePremium, contentDescription = null, tint = MaterialTheme.ext.textMed, modifier = Modifier.size(11.dp))
                    }
                }
            }
        }
    }
    if (explaining) ProRequiredDialog(ProFeature.EXTRA_THEMES) { explaining = false }
}

/** Settings > Organise: the vault's own item templates (Tessel Pass Pro). */
@Composable
fun TemplatesRow(isPro: Boolean, onClick: () -> Unit) {
    QpRow(
        title = stringResource(R.string.templates_title),
        subtitle = stringResource(R.string.templates_settings_subtitle),
        leading = { LeadingIcon(Icons.Filled.DashboardCustomize) },
        trailing = if (isPro) null else { { ProBadge() } },
        showChevron = true,
        onClick = onClick,
    )
}

/**
 * Settings > Vault: color-code this vault (KDBX `<Meta><Color>`, Tessel Pass Pro).
 * Shifts the app's accent while this vault is selected/unlocked and tints its badge in the vault switcher.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VaultColorRow(chosen: AccentPalette?, isPro: Boolean, onPick: (AccentPalette?) -> Unit, enabled: Boolean = true) {
    var picking by remember { mutableStateOf(false) }
    var explaining by remember { mutableStateOf(false) }
    val dark = MaterialTheme.ext.isDark
    val dotColor = chosen?.let { if (dark) it.primaryDark else it.primaryLight }
    val dotBg = chosen?.let { if (dark) it.primaryContainerDark else it.primaryContainerLight }

    QpRow(
        title = stringResource(R.string.settings_vault_color),
        subtitle = chosen?.let { stringResource(it.labelRes()) } ?: stringResource(R.string.settings_vault_color_default),
        leading = {
            if (isPro && dotColor != null && dotBg != null) {
                LeadingIcon(Icons.Filled.Palette, tint = dotColor, background = dotBg)
            } else {
                LeadingIcon(Icons.Filled.Palette)
            }
        },
        trailing = {
            if (!isPro) {
                ProBadge()
            } else if (dotColor != null) {
                Box(Modifier.size(16.dp).clip(CircleShape).background(dotColor))
            }
        },
        showChevron = enabled,
        enabled = enabled,
        onClick = { if (enabled) { if (isPro) picking = true else explaining = true } },
    )

    if (picking) {
        QpModalSheet(onDismiss = { picking = false }) {
            Column(
                Modifier.padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(stringResource(R.string.settings_vault_color), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.settings_vault_color_subtitle), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Default (clear KDBX <Meta><Color>)
                    val defaultSelected = chosen == null
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .then(if (defaultSelected) Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
                            .clickable { onPick(null); picking = false },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.FormatColorReset,
                            contentDescription = stringResource(R.string.settings_vault_color_default),
                            tint = if (defaultSelected) MaterialTheme.colorScheme.primary else MaterialTheme.ext.textMed,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    AccentPalette.entries.forEach { accent ->
                        val swatch = if (dark) accent.primaryDark else accent.primaryLight
                        val selected = accent == chosen
                        val name = stringResource(accent.labelRes())
                        Box(
                            Modifier
                                .size(40.dp)
                                .semantics {
                                    contentDescription = name
                                    this.selected = selected
                                }
                                .clip(CircleShape)
                                .background(swatch)
                                .then(if (selected) Modifier.border(3.dp, MaterialTheme.ext.card, CircleShape) else Modifier)
                                .clickable { onPick(accent); picking = false },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.ext.card, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
    if (explaining) ProRequiredDialog(ProFeature.EXTRA_THEMES, R.string.settings_vault_color) { explaining = false }
}

/** Settings > Appearance: toggle full-height left-side notebook folder tabs (Tessel Pass Pro). */
@Composable
fun SideFolderRailRow(enabled: Boolean, isPro: Boolean, onToggle: (Boolean) -> Unit) {
    var explaining by remember { mutableStateOf(false) }
    if (isPro) {
        com.liliumapps.tesselpass.ui.design.QpSwitchRow(
            title = stringResource(R.string.settings_side_folders),
            checked = enabled,
            onCheckedChange = onToggle,
            subtitle = stringResource(R.string.settings_side_folders_subtitle),
        )
    } else {
        QpRow(
            title = stringResource(R.string.settings_side_folders),
            subtitle = stringResource(R.string.settings_side_folders_subtitle),
            trailing = { ProBadge() },
            onClick = { explaining = true },
        )
    }
    if (explaining) ProRequiredDialog(ProFeature.EXTRA_THEMES, R.string.settings_side_folders) { explaining = false }
}
