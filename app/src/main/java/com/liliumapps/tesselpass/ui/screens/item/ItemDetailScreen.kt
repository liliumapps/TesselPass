package com.liliumapps.tesselpass.ui.screens.item

import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Email
import com.liliumapps.tesselpass.domain.FieldKind
import com.liliumapps.tesselpass.util.systemConfirmsCopy
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.fieldLabel
import com.liliumapps.tesselpass.ui.fieldLabelRes
import com.liliumapps.tesselpass.ui.label
import com.liliumapps.tesselpass.ui.labelRes
import com.liliumapps.tesselpass.ui.rememberUiToast
import com.liliumapps.tesselpass.ui.design.sensitiveData
import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.domain.Attachment
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.QrPayloads
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.PasswordStrength
import com.liliumapps.tesselpass.security.Totp
import com.liliumapps.tesselpass.ui.LocalToast
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.design.CountdownRing
import com.liliumapps.tesselpass.ui.design.LimitReachedDialog
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.ItemMark
import com.liliumapps.tesselpass.ui.design.PageColumn
import com.liliumapps.tesselpass.ui.design.QpBadge
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.design.SecretValue
import com.liliumapps.tesselpass.ui.design.SectionHeader
import com.liliumapps.tesselpass.ui.design.StrengthLine
import com.liliumapps.tesselpass.ui.design.formatSize
import com.liliumapps.tesselpass.ui.design.rememberTicker
import com.liliumapps.tesselpass.ui.screens.codes.groupCode
import com.liliumapps.tesselpass.ui.screens.codes.totpConfig
import com.liliumapps.tesselpass.ui.theme.CodeStyle
import com.liliumapps.tesselpass.ui.theme.SecretStyle
import com.liliumapps.tesselpass.ui.theme.ext
import java.text.DateFormat
import java.util.Date

/** An item: tap a value to copy it; the eye reveals a secret. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ItemDetailScreen(
    itemId: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onOpenAttachment: (String) -> Unit,
    onOpenItem: (String) -> Unit = {},
    viewModel: ItemDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val hasTrash by viewModel.hasTrash.collectAsStateWithLifecycle()
    val readOnly by viewModel.readOnly.collectAsStateWithLifecycle()
    val toast = LocalToast.current
    val uiToast = rememberUiToast()
    val context = LocalContext.current
    var confirmTrash by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    var saving by rememberSaveable { mutableStateOf<String?>(null) }
    var qrSheet by remember { mutableStateOf<QrSheetData?>(null) }

    LaunchedEffect(itemId) { viewModel.load(itemId) }
    LaunchedEffect(state.deleted) { if (state.deleted) onBack() }
    LaunchedEffect(state.message) {
        state.message?.let { uiToast(it); viewModel.clearMessage() }
    }
    val pickAttachment = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.addAttachment(uri)
    }
    val saveAttachment = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val name = saving
        if (uri != null && name != null) viewModel.saveAttachment(name, uri)
        saving = null
    }
    val requestNotifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            viewModel.pinQuickCopyNotification()
        } else {
            toast(context.getString(R.string.quick_copy_permission_denied))
        }
    }

    val item = state.item
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val schemaFields = remember(item) {
        item?.type?.schema?.mapNotNull { spec -> item.fields[spec.key]?.takeIf { it.isNotBlank() }?.let { spec to it } }.orEmpty()
    }
    val passkey = remember(item) { item?.let(Passkeys::of) }
    val custom = remember(item, passkey) {
        item?.customFields?.filter { it.value.isNotBlank() && (passkey == null || !Passkeys.isPasskeyField(it.label)) }.orEmpty()
    }
    val secretKeys = remember(schemaFields, custom) {
        buildList {
            schemaFields.forEach { (spec, _) -> if (spec.isSecret) add("schema:${spec.key}") }
            custom.forEachIndexed { index, field -> if (field.secret) add("custom:$index:${field.label}") }
        }
    }
    // Tracks which secret fields are currently revealed so the top bar button is strictly
    // "Show all" (reveals every secret) or "Hide all" (hides every secret), never an inverted toggle.
    var revealedKeys by rememberSaveable(itemId) { mutableStateOf(emptyList<String>()) }
    val allRevealed = secretKeys.isNotEmpty() && secretKeys.all { it in revealedKeys }
    fun toggleSecretKey(key: String) {
        revealedKeys = if (key in revealedKeys) revealedKeys - key else revealedKeys + key
    }
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            QpTopBar(title = item?.title?.ifBlank { stringResource(R.string.item_untitled) }.orEmpty(), onBack = onBack, large = true, scrollBehavior = scroll) {
                if (item != null) {
                    if (!readOnly) {
                        IconButton(onClick = { viewModel.toggleFavorite(System.currentTimeMillis()) }) {
                            Icon(
                                if (item.favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                                contentDescription = stringResource(if (item.favorite) R.string.item_detail_unfavorite else R.string.item_detail_favorite),
                                tint = if (item.favorite) MaterialTheme.ext.warn else MaterialTheme.ext.textMed,
                            )
                        }
                    }
                    if (secretKeys.isNotEmpty()) {
                        IconButton(onClick = { revealedKeys = if (allRevealed) emptyList() else secretKeys }) {
                            Icon(
                                if (allRevealed) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = stringResource(if (allRevealed) R.string.item_detail_hide_all else R.string.item_detail_show_all),
                            )
                        }
                    }
                    if (!readOnly) {
                        IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.action_edit)) }
                    }
                }
            }
        },
    ) { padding ->
        if (item == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (!state.loading) Text(stringResource(R.string.item_detail_gone), color = MaterialTheme.ext.textMed)
            }
            return@Scaffold
        }
        val copy: (String, String, Boolean) -> Unit = { label, value, sensitive ->
            viewModel.copy(value, sensitive)
            if (!systemConfirmsCopy) toast(context.getString(R.string.item_detail_copied, label))
        }
        PageColumn(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            // Header: the title itself is in the top bar, which it shrinks into on scroll.
            Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                ItemMark(item, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Text(
                    listOfNotNull(viewModel.templateName(item.templateId) ?: item.type.label(), viewModel.folderName(item.folderId)).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.ext.textMed,
                )
            }
            val now = if (item.hasTotp || item.expiresAt != null) {
                rememberTicker()
            } else {
                remember(item.updatedAt) { System.currentTimeMillis() }
            }
            item.expiresAt?.let { expiresAt ->
                val expired = item.isExpired(now)
                InfoNote(
                    stringResource(if (expired) R.string.item_detail_expired_on else R.string.item_detail_expires_on, formatDate(expiresAt)),
                    icon = Icons.Filled.EventBusy,
                    tone = if (expired) BadgeTone.Danger else BadgeTone.Warn,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            // Fields + code
            if (schemaFields.isNotEmpty() || item.hasTotp) {
                QpGroup(Modifier.padding(top = 12.dp)) {
                    schemaFields.forEach { (spec, rawValue) ->
                        val key = "schema:${spec.key}"
                        val value = viewModel.resolveValue(item, rawValue, now)
                        val isLinked = value != rawValue
                        val secret = spec.isSecret || viewModel.revealsSecret(item, rawValue)
                        item {
                            FieldRow(
                                revealed = key in revealedKeys,
                                onToggleReveal = { toggleSecretKey(key) },
                                label = item.type.fieldLabel(spec),
                                value = value,
                                secret = secret,
                                mono = spec.monospace || secret,
                                strength = spec.key == "password",
                                isUrl = !secret && (spec.key == "url" || spec.key == "endpoint"),
                                linked = isLinked,
                                onCopy = { copy(context.getString(item.type.fieldLabelRes(spec)), value, secret) },
                                onOpen = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, normalizedUrl(value).toUri())) } },
                            )
                        }
                    }
                    if (item.hasTotp) {
                        item {
                            val config = item.totpConfig()
                            val code = Totp.generate(config, now)
                            Row(
                                Modifier.fillMaxWidth().clickable { copy(context.getString(R.string.item_detail_code), code, true); viewModel.codeUsed() }.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (item.isHotp) {
                                            stringResource(R.string.codes_hotp_counter, item.totpCounter ?: 0L)
                                        } else {
                                            stringResource(R.string.item_detail_one_time_code)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.ext.textLow,
                                    )
                                    Text(groupCode(code), style = CodeStyle.copy(color = MaterialTheme.ext.textHigh), modifier = Modifier.sensitiveData())
                                }
                                if (item.isHotp) {
                                    if (!readOnly) {
                                        IconButton(onClick = { viewModel.advanceHotp(System.currentTimeMillis()) }) {
                                            Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.codes_hotp_next), tint = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                } else {
                                    CountdownRing(Totp.progress(config, now), Totp.secondsRemaining(config, now), size = 36.dp)
                                }
                            }
                        }
                    }
                }
            }

            // Passkey (KeePassXC's fields), then the other custom fields
            passkey?.let { PasskeySection(it, onDelete = viewModel::deletePasskey, readOnly = readOnly) }
            if (custom.isNotEmpty()) {
                val templateKinds = viewModel.templateKinds(item.templateId)
                QpGroup(title = stringResource(R.string.item_detail_more_fields)) {
                    custom.forEachIndexed { index, field ->
                        val key = "custom:$index:${field.label}"
                        // A template's own kind wins for its fields; a hidden field stays hidden.
                        val secret = field.secret || viewModel.revealsSecret(item, field.value)
                        val kind = if (secret) FieldKind.SECRET else templateKinds[field.label]?.takeIf { it != FieldKind.SECRET } ?: field.kind
                        val resolved = viewModel.resolveValue(item, field.value, now)
                        val isLinked = resolved != field.value
                        item {
                            FieldRow(
                                revealed = key in revealedKeys,
                                onToggleReveal = { toggleSecretKey(key) },
                                label = field.label,
                                value = if (kind == FieldKind.DATE) shownDate(resolved) else resolved,
                                secret = secret,
                                mono = secret || kind == FieldKind.NUMBER,
                                linked = isLinked,
                                onCopy = { copy(field.label, resolved, secret) },
                                isUrl = kind == FieldKind.URL,
                                onOpen = when (kind) {
                                    FieldKind.URL -> ({ runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, normalizedUrl(resolved).toUri())) } })
                                    FieldKind.EMAIL -> ({ runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, "mailto:${resolved.trim()}".toUri())) } })
                                    FieldKind.PHONE -> ({ runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, "tel:${resolved.filter { it.isDigit() || it == '+' }}".toUri())) } })
                                    else -> ({})
                                },
                                openIcon = when (kind) {
                                    FieldKind.EMAIL -> Icons.Filled.Email
                                    FieldKind.PHONE -> Icons.Filled.Call
                                    else -> null
                                },
                                openLabel = when (kind) {
                                    FieldKind.EMAIL -> stringResource(R.string.item_detail_send_email)
                                    FieldKind.PHONE -> stringResource(R.string.item_detail_call)
                                    else -> null
                                },
                            )
                        }
                    }
                }
            }

            // Attachments
            if (item.attachments.isNotEmpty() || !readOnly) {
                QpGroup(title = stringResource(R.string.item_detail_attachments)) {
                    item.attachments.forEach { attachment ->
                        item {
                            AttachmentRow(
                                attachment,
                                onOpen = { onOpenAttachment(attachment.name) },
                                onSave = { saving = attachment.name; saveAttachment.launch(attachment.name) },
                                onRemove = if (readOnly) null else ({ removing = attachment.name }),
                            )
                        }
                    }
                    if (!readOnly) {
                        item {
                            QpRow(
                                title = stringResource(if (state.busy) R.string.item_detail_attaching else R.string.item_detail_add_attachment),
                                titleColor = MaterialTheme.colorScheme.primary,
                                leading = { LeadingIcon(Icons.Filled.Add, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                                enabled = !state.busy,
                                onClick = { if (viewModel.canAttach()) pickAttachment.launch(arrayOf("*/*")) },
                            )
                        }
                    }
                }
            }

            // Notes
            if (item.notes.isNotBlank()) {
                // Notes are always readable, so a reference to a secret stays unresolved in them.
                val resolvedNotes = if (viewModel.revealsSecret(item, item.notes)) item.notes else viewModel.resolveValue(item, item.notes, now)
                SectionHeader(stringResource(R.string.item_notes))
                Text(
                    resolvedNotes,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.ext.textHigh,
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.card).padding(16.dp).sensitiveData(),
                )
            }

            // Tags
            if (item.tags.isNotEmpty()) {
                SectionHeader(stringResource(R.string.item_tags))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item.tags.forEach { QpBadge("#$it") }
                }
            }

            // Details & history
            DetailsGroup(
                item,
                state.history,
                state.versions,
                readOnly = readOnly,
                onCopyOld = { copy(context.getString(R.string.item_detail_old_password), it, true) },
                onCopyField = copy,
                onRestore = viewModel::restorePassword,
                onDelete = viewModel::deleteFromHistory,
                onRestoreVersion = viewModel::restoreHistoryVersion,
                onDeleteVersion = viewModel::deleteHistoryVersion,
            )

            val canQuickCopy = !item.fields["username"].isNullOrBlank() ||
                !item.fields["email"].isNullOrBlank() ||
                !item.primarySecret.isNullOrBlank() ||
                item.hasTotp
            val wifiSsid = if (item.type == ItemType.WIFI) {
                item.fields["ssid"]?.takeIf { it.isNotBlank() && !viewModel.revealsSecret(item, it) }?.let { viewModel.resolveValue(item, it, now) }
            } else {
                null
            }
            val totpUri = remember(item) { QrPayloads.otpUri(item) }
            if (canQuickCopy || wifiSsid != null || totpUri != null || !readOnly) {
                Spacer(Modifier.height(16.dp))
                QpGroup {
                    if (canQuickCopy) {
                        item {
                            QpRow(
                                title = stringResource(R.string.quick_copy_action_row),
                                subtitle = stringResource(R.string.quick_copy_action_subtitle),
                                leading = { LeadingIcon(Icons.Filled.Notifications, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                                onClick = {
                                    if (viewModel.hasNotificationPermission()) {
                                        viewModel.pinQuickCopyNotification()
                                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        requestNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                },
                            )
                        }
                    }
                    if (wifiSsid != null) {
                        item {
                            QpRow(
                                title = stringResource(R.string.item_detail_show_wifi_qr),
                                subtitle = stringResource(R.string.item_detail_show_wifi_qr_subtitle),
                                leading = { LeadingIcon(Icons.Filled.QrCode2, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                                onClick = {
                                    val wifiPass = item.fields["password"]?.let { viewModel.resolveValue(item, it, now) }
                                    val wifiSec = item.fields["security"]?.let { viewModel.resolveValue(item, it, now) }
                                    qrSheet = QrSheetData(
                                        title = context.getString(R.string.qr_sheet_wifi_title),
                                        payload = QrPayloads.wifi(wifiSsid, wifiPass, wifiSec),
                                        hint = context.getString(R.string.qr_sheet_wifi_hint, wifiSsid),
                                    )
                                },
                            )
                        }
                    }
                    if (totpUri != null) {
                        item {
                            QpRow(
                                title = stringResource(R.string.item_detail_show_totp_qr),
                                subtitle = stringResource(R.string.item_detail_show_totp_qr_subtitle),
                                leading = { LeadingIcon(Icons.Filled.QrCode2, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                                onClick = {
                                    qrSheet = QrSheetData(
                                        title = context.getString(R.string.qr_sheet_totp_title),
                                        payload = totpUri,
                                        warning = context.getString(R.string.qr_sheet_totp_warning),
                                    )
                                },
                            )
                        }
                    }
                    if (!readOnly) {
                        item {
                            QpRow(
                                title = stringResource(R.string.item_detail_clone),
                                subtitle = stringResource(R.string.item_detail_clone_subtitle),
                                leading = { LeadingIcon(Icons.Filled.ContentCopy) },
                                onClick = { viewModel.duplicateItem(onOpenItem) },
                            )
                        }
                    }
                }
            }

            if (!readOnly) {
                Spacer(Modifier.height(16.dp))
                QpGroup {
                    item {
                        QpRow(
                            title = stringResource(if (hasTrash) R.string.item_detail_trash else R.string.action_delete),
                            titleColor = MaterialTheme.ext.danger,
                            leading = { LeadingIcon(Icons.Filled.Delete, tint = MaterialTheme.ext.danger, background = MaterialTheme.ext.dangerSoft) },
                            onClick = { confirmTrash = true },
                        )
                    }
                }
            }
        }
    }

    if (confirmTrash) {
        AlertDialog(
            onDismissRequest = { confirmTrash = false },
            // Without a trash, moving to it deletes for good, so the dialog says so.
            title = {
                Text(
                    if (hasTrash) {
                        stringResource(R.string.item_detail_trash_title)
                    } else {
                        stringResource(R.string.trash_delete_title, state.item?.title?.ifBlank { null } ?: stringResource(R.string.trash_untitled))
                    },
                )
            },
            text = { Text(stringResource(if (hasTrash) R.string.item_detail_trash_body else R.string.trash_none_delete_text)) },
            confirmButton = {
                TextButton(onClick = { confirmTrash = false; viewModel.moveToTrash(System.currentTimeMillis()) }) {
                    Text(stringResource(if (hasTrash) R.string.item_detail_trash else R.string.action_delete), color = MaterialTheme.ext.danger)
                }
            },
            dismissButton = { TextButton(onClick = { confirmTrash = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    qrSheet?.let { qr ->
        com.liliumapps.tesselpass.ui.design.QrCodeSheet(
            title = qr.title,
            payload = qr.payload,
            hint = qr.hint,
            warning = qr.warning,
            onDismiss = { qrSheet = null },
        )
    }
    state.limitReached?.let { LimitReachedDialog(it, onDismiss = viewModel::dismissLimit) }
    removing?.let { name ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.item_detail_remove_attachment_title)) },
            text = { Text(stringResource(R.string.item_detail_remove_attachment_body, name)) },
            confirmButton = {
                TextButton(onClick = { removing = null; viewModel.removeAttachment(name) }) { Text(stringResource(R.string.action_remove), color = MaterialTheme.ext.danger) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

private data class QrSheetData(
    val title: String,
    val payload: String,
    val hint: String? = null,
    val warning: String? = null,
)

@Composable
private fun FieldRow(
    revealed: Boolean,
    onToggleReveal: () -> Unit,
    label: String,
    value: String,
    secret: Boolean,
    mono: Boolean,
    onCopy: () -> Unit,
    strength: Boolean = false,
    isUrl: Boolean = false,
    linked: Boolean = false,
    onOpen: () -> Unit = {},
    /** An action for the value other than a link's "open": email it or call it. */
    openIcon: ImageVector? = null,
    openLabel: String? = null,
    /** Trailing actions after copy, as the menu on an old password. */
    extra: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(onClick = onCopy).padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.textLow)
                if (linked) QpBadge(stringResource(R.string.item_detail_linked_ref), BadgeTone.Accent)
            }
            if (secret) {
                SecretValue(value, revealed)
            } else {
                Text(
                    value,
                    style = if (mono) SecretStyle.copy(color = MaterialTheme.ext.textHigh) else MaterialTheme.typography.bodyLarge,
                    color = if (isUrl) MaterialTheme.colorScheme.primary else MaterialTheme.ext.textHigh,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (strength && revealed) {
                val evaluation = remember(value) { PasswordStrength.evaluate(value) }
                StrengthLine(evaluation, Modifier.padding(top = 8.dp, end = 12.dp))
            }
        }
        if (secret) {
            IconButton(onClick = onToggleReveal) {
                Icon(if (revealed) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = stringResource(if (revealed) R.string.action_hide else R.string.action_show), tint = MaterialTheme.ext.textMed)
            }
        }
        if (isUrl) {
            IconButton(onClick = onOpen) { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.action_open), tint = MaterialTheme.ext.textMed) }
        } else if (openIcon != null) {
            IconButton(onClick = onOpen) { Icon(openIcon, contentDescription = openLabel, tint = MaterialTheme.ext.textMed) }
        }
        IconButton(onClick = onCopy) { Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.item_detail_copy_field, label), tint = MaterialTheme.ext.textMed) }
        extra?.invoke()
    }
}

private fun attachmentIcon(name: String): ImageVector = when (AttachmentKind.of(name)) {
    AttachmentKind.IMAGE -> Icons.Filled.Image
    AttachmentKind.PDF -> Icons.Filled.PictureAsPdf
    AttachmentKind.TEXT -> Icons.Filled.Description
    AttachmentKind.OTHER -> Icons.Filled.AttachFile
}

@Composable
private fun AttachmentRow(attachment: Attachment, onOpen: () -> Unit, onSave: () -> Unit, onRemove: (() -> Unit)?) {
    var menu by remember { mutableStateOf(false) }
    QpRow(
        title = attachment.name,
        subtitle = "${stringResource(AttachmentKind.of(attachment.name).labelRes())} · ${formatSize(LocalContext.current, attachment.size)}",
        leading = { LeadingIcon(attachmentIcon(attachment.name), size = 40.dp) },
        onClick = onOpen,
        trailing = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.item_detail_attachment_options), tint = MaterialTheme.ext.textMed) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.item_detail_save_to_device)) }, leadingIcon = { Icon(Icons.Filled.Download, null) }, onClick = { menu = false; onSave() })
                    if (onRemove != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_remove), color = MaterialTheme.ext.danger) },
                            leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.ext.danger) },
                            onClick = { menu = false; onRemove() },
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun DetailsGroup(
    item: VaultItem,
    history: List<Pair<String, Long>>,
    versions: List<com.liliumapps.tesselpass.data.kdbx.VaultDocument.EntryHistoryVersion>,
    readOnly: Boolean,
    onCopyOld: (String) -> Unit,
    onCopyField: (label: String, value: String, sensitive: Boolean) -> Unit,
    onRestore: (String) -> Unit,
    onDelete: (String?) -> Unit,
    onRestoreVersion: (com.liliumapps.tesselpass.data.kdbx.VaultDocument.EntryHistoryVersion) -> Unit,
    onDeleteVersion: (com.liliumapps.tesselpass.data.kdbx.VaultDocument.EntryHistoryVersion) -> Unit,
) {
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var showVersions by rememberSaveable { mutableStateOf(false) }
    var inspectingVersion by remember { mutableStateOf<com.liliumapps.tesselpass.data.kdbx.VaultDocument.EntryHistoryVersion?>(null) }
    var restoring by remember { mutableStateOf<Pair<String, Long>?>(null) }
    // An old password to forget, or the whole history (secret null).
    var deleting by remember { mutableStateOf<Pair<String?, Long>?>(null) }
    QpGroup(title = stringResource(R.string.item_detail_details)) {
        item { MetaRow(stringResource(R.string.item_detail_created), formatDate(item.createdAt)) }
        item { MetaRow(stringResource(R.string.item_detail_modified), formatDate(item.updatedAt)) }
        if (item.passwordUpdatedAt > 0 && item.primarySecret != null) item { MetaRow(stringResource(R.string.item_detail_password_changed), formatDate(item.passwordUpdatedAt)) }
        if (item.excludeFromReports) item { MetaRow(stringResource(R.string.item_detail_check), stringResource(R.string.item_detail_check_excluded)) }
        if (history.isNotEmpty()) {
            item {
                QpRow(
                    title = stringResource(R.string.item_detail_password_history),
                    trailing = {
                        Text(
                            if (showHistory) stringResource(R.string.action_hide) else pluralStringResource(R.plurals.item_detail_history_count, history.size, history.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                    onClick = { showHistory = !showHistory },
                )
            }
            if (showHistory) {
                history.forEach { (secret, replacedAt) ->
                    item {
                        var historyRevealed by rememberSaveable(replacedAt) { mutableStateOf(false) }
                        FieldRow(
                            revealed = historyRevealed,
                            onToggleReveal = { historyRevealed = !historyRevealed },
                            label = stringResource(R.string.item_detail_replaced_on, formatDate(replacedAt)),
                            value = secret,
                            secret = true,
                            mono = true,
                            onCopy = { onCopyOld(secret) },
                            // Show and copy stay on the row; restore and delete live in the menu at its end.
                            extra = if (readOnly) null else ({
                                var menu by remember { mutableStateOf(false) }
                                Box {
                                    IconButton(onClick = { menu = true }) {
                                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.item_detail_old_password_actions), tint = MaterialTheme.ext.textMed)
                                    }
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        if (secret != item.primarySecret) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.item_detail_restore_password)) },
                                                leadingIcon = { Icon(Icons.Filled.Restore, contentDescription = null) },
                                                onClick = { menu = false; restoring = secret to replacedAt },
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.item_detail_delete_old_password), color = MaterialTheme.ext.danger) },
                                            leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.ext.danger) },
                                            onClick = { menu = false; deleting = secret to replacedAt },
                                        )
                                    }
                                }
                            }),
                        )
                    }
                }
                if (!readOnly && history.size > 1) {
                    item {
                        QpRow(
                            title = stringResource(R.string.item_detail_clear_history),
                            titleColor = MaterialTheme.ext.danger,
                            onClick = { deleting = null to 0L },
                        )
                    }
                }
            }
        }
        if (versions.isNotEmpty()) {
            item {
                QpRow(
                    title = stringResource(R.string.item_detail_version_history),
                    trailing = {
                        Text(
                            if (showVersions) stringResource(R.string.action_hide) else pluralStringResource(R.plurals.item_detail_version_count, versions.size, versions.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                    onClick = { showVersions = !showVersions },
                )
            }
            if (showVersions) {
                versions.forEach { version ->
                    item {
                        QpRow(
                            title = formatDate(version.modifiedAt),
                            subtitle = listOfNotNull(
                                version.snapshot.title.takeIf { it.isNotBlank() },
                                version.snapshot.subtitle.takeIf { it.isNotBlank() },
                            ).joinToString(" · ").ifBlank { stringResource(R.string.item_untitled) },
                            showChevron = true,
                            onClick = { inspectingVersion = version },
                        )
                    }
                }
            }
        }
    }
    inspectingVersion?.let { version ->
        EntryHistorySheet(
            version = version,
            onCopy = onCopyField,
            onRestore = { inspectingVersion = null; onRestoreVersion(version) },
            onDelete = { inspectingVersion = null; onDeleteVersion(version) },
            onDismiss = { inspectingVersion = null },
            readOnly = readOnly,
        )
    }
    restoring?.let { (secret, replacedAt) ->
        RestorePasswordDialog(replacedAt, onRestore = { restoring = null; onRestore(secret) }, onDismiss = { restoring = null })
    }
    deleting?.let { (secret, replacedAt) ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(if (secret == null) R.string.item_detail_clear_history_title else R.string.item_detail_delete_old_title)) },
            text = {
                Text(
                    if (secret == null) stringResource(R.string.item_detail_clear_history_text)
                    else stringResource(R.string.item_detail_delete_old_text, formatDate(replacedAt)),
                )
            },
            confirmButton = {
                TextButton(onClick = { deleting = null; onDelete(secret) }) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.ext.danger)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun RestorePasswordDialog(replacedAt: Long, onRestore: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.item_detail_restore_title)) },
        text = { Text(stringResource(R.string.item_detail_restore_text, formatDate(replacedAt))) },
        confirmButton = { TextButton(onClick = onRestore) { Text(stringResource(R.string.item_detail_restore)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun MetaRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textHigh)
    }
}

fun formatDate(millis: Long): String =
    if (millis <= 0) "—" else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(millis))

private fun normalizedUrl(value: String): String = if ("://" in value) value else "https://$value"
