package com.liliumapps.tesselpass.ui.screens.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.autofill.AutofillSettingsActivity
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpBadge
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * Calm first-run checklist shown when a vault has no items yet: import from another manager,
 * view offline per-app export steps, turn on Autofill & Passkeys, or set up device sync.
 */
@Composable
fun EmptyVaultChecklist(
    onImportExport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var autofillOn by remember { mutableStateOf(AutofillSettingsActivity.isEnabled(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        autofillOn = AutofillSettingsActivity.isEnabled(context)
    }
    var showMigrationGuide by remember { mutableStateOf(false) }
    var showSyncGuide by remember { mutableStateOf(false) }

    Column(
        modifier.fillMaxWidth().padding(bottom = 12.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                stringResource(R.string.vault_empty_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.ext.textHigh,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(R.string.vault_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.ext.textMed,
                textAlign = TextAlign.Center,
            )
        }
        QpGroup(title = stringResource(R.string.onboarding_checklist_title)) {
            item {
                QpRow(
                    title = stringResource(R.string.onboarding_import_title),
                    subtitle = stringResource(R.string.onboarding_import_subtitle),
                    leading = { LeadingIcon(Icons.Filled.FileUpload, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                    showChevron = true,
                    onClick = onImportExport,
                )
            }
            item {
                QpRow(
                    title = stringResource(R.string.onboarding_guides_title),
                    subtitle = stringResource(R.string.onboarding_guides_subtitle),
                    leading = { LeadingIcon(Icons.AutoMirrored.Outlined.HelpOutline) },
                    showChevron = true,
                    onClick = { showMigrationGuide = true },
                )
            }
            item {
                QpRow(
                    title = stringResource(R.string.onboarding_autofill_title),
                    subtitle = stringResource(if (autofillOn) R.string.settings_autofill_on else R.string.onboarding_autofill_subtitle),
                    leading = { LeadingIcon(Icons.Filled.Password) },
                    trailing = {
                        if (autofillOn) QpBadge(stringResource(R.string.action_on), BadgeTone.Accent)
                    },
                    showChevron = true,
                    onClick = { context.startActivity(AutofillSettingsActivity.intent(context)) },
                )
            }
            item {
                QpRow(
                    title = stringResource(R.string.onboarding_sync_title),
                    subtitle = stringResource(R.string.onboarding_sync_subtitle),
                    leading = { LeadingIcon(Icons.Filled.Sync) },
                    showChevron = true,
                    onClick = { showSyncGuide = true },
                )
            }
        }
    }

    if (showMigrationGuide) {
        MigrationGuideSheet(
            onOpenImport = { showMigrationGuide = false; onImportExport() },
            onDismiss = { showMigrationGuide = false },
        )
    }
    if (showSyncGuide) {
        SyncGuideSheet(onDismiss = { showSyncGuide = false })
    }
}

/** Offline step-by-step export instructions for major password managers and browsers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MigrationGuideSheet(
    onOpenImport: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    QpModalSheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                stringResource(R.string.guide_migration_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            GuideSection(stringResource(R.string.guide_app_chrome), stringResource(R.string.guide_app_chrome_steps))
            GuideSection(stringResource(R.string.guide_app_bitwarden), stringResource(R.string.guide_app_bitwarden_steps))
            GuideSection(stringResource(R.string.guide_app_1password), stringResource(R.string.guide_app_1password_steps))
            GuideSection(stringResource(R.string.guide_app_apple), stringResource(R.string.guide_app_apple_steps))
            GuideSection(stringResource(R.string.guide_app_keepass), stringResource(R.string.guide_app_keepass_steps))
            GuideSection(stringResource(R.string.guide_chrome_autofill_title), stringResource(R.string.guide_chrome_autofill_steps))
            if (onOpenImport != null) {
                Spacer(Modifier.height(16.dp))
                PrimaryButton(text = stringResource(R.string.onboarding_import_title), onClick = onOpenImport)
            }
        }
    }
}

/** Offline guide explaining zero-network sync via Syncthing, Nextcloud, Drive/SAF, and KeePassXC. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncGuideSheet(onDismiss: () -> Unit) {
    QpModalSheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                stringResource(R.string.guide_sync_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            Spacer(Modifier.height(12.dp))
            InfoNote(stringResource(R.string.guide_sync_offline_note), icon = Icons.Filled.CloudOff)
            GuideSection(stringResource(R.string.guide_sync_syncthing), stringResource(R.string.guide_sync_syncthing_steps))
            GuideSection(stringResource(R.string.guide_sync_cloud), stringResource(R.string.guide_sync_cloud_steps))
            GuideSection(stringResource(R.string.guide_sync_desktop), stringResource(R.string.guide_sync_desktop_steps))
        }
    }
}

private val LEADING_BULLET_REGEX = Regex("^(?:\\d+[.)]|[-•])\\s+")

@Composable
private fun GuideSection(title: String, body: String) {
    val points = remember(body) {
        body.lineSequence()
            .map { it.trim().replaceFirst(LEADING_BULLET_REGEX, "") }
            .filter { it.isNotEmpty() }
            .toList()
    }
    QpGroup(title = title) {
        item {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                points.forEach { point ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            Modifier
                                .padding(top = 7.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                        Text(
                            point,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.ext.textHigh,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}
