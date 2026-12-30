package com.liliumapps.tesselpass.ui.screens.item

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.ShortText
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AssistChip
import com.liliumapps.tesselpass.ui.screens.templates.labelRes
import com.liliumapps.tesselpass.util.systemConfirmsCopy
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.asString
import com.liliumapps.tesselpass.ui.fieldLabel
import com.liliumapps.tesselpass.ui.label
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.FieldKind
import com.liliumapps.tesselpass.domain.FieldSpec
import com.liliumapps.tesselpass.domain.ItemIcon
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.security.Totp
import com.liliumapps.tesselpass.ui.LocalToast
import com.liliumapps.tesselpass.ui.rememberUiToast
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.LimitReachedDialog
import com.liliumapps.tesselpass.ui.design.Monogram
import com.liliumapps.tesselpass.ui.design.PageColumn
import com.liliumapps.tesselpass.ui.design.ProRequiredDialog
import com.liliumapps.tesselpass.ui.design.QpEditRow
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpSwitchRow
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.design.QpValueRow
import com.liliumapps.tesselpass.ui.design.SectionHeader
import com.liliumapps.tesselpass.ui.design.icon
import com.liliumapps.tesselpass.ui.design.rememberTicker
import com.liliumapps.tesselpass.ui.scan.PhotoScanDialog
import com.liliumapps.tesselpass.ui.scan.QrScanDialog
import com.liliumapps.tesselpass.ui.screens.codes.groupCode
import com.liliumapps.tesselpass.ui.screens.generator.GeneratorSheet
import com.liliumapps.tesselpass.ui.theme.ext
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Create or edit an item. It's laid out like the item's own page, with each value edited where
 * it sits: details, the one-time code, more fields, notes, tags, then options.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemEditScreen(
    itemId: String?,
    presetType: ItemType?,
    presetFolder: String?,
    onClose: () -> Unit,
    presetTemplate: String? = null,
    viewModel: ItemEditViewModel = hiltViewModel(),
) {
    LaunchedEffect(itemId) { viewModel.start(itemId, presetType, presetFolder, presetTemplate) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.saved, state.missing) { if (state.saved || state.missing) onClose() }
    val toast = LocalToast.current
    val uiToast = rememberUiToast()
    LaunchedEffect(state.saveError) {
        state.saveError?.let { uiToast(it); viewModel.clearSaveError() }
    }
    val copied = stringResource(R.string.action_copied)
    val otpAdded = stringResource(R.string.item_edit_otp_added)
    // Field names from this vault first, then common ones in the phone's language.
    val commonFieldNames = stringArrayResource(R.array.item_edit_common_field_names)
    val fieldNames = remember(state.knownFieldNames, commonFieldNames) {
        (state.knownFieldNames + commonFieldNames).distinctBy { it.lowercase() }
    }
    var generatorFor by remember { mutableStateOf<String?>(null) }
    var pickingDate by remember { mutableStateOf(false) }
    var scanningPhoto by remember { mutableStateOf(false) }
    var scanningQr by remember { mutableStateOf(false) }
    var pickingFolder by remember { mutableStateOf(false) }
    var pickingIcon by remember { mutableStateOf(false) }
    var explainingIcons by remember { mutableStateOf(false) }
    var explainingScan by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            QpTopBar(title = stringResource(if (state.isNew) R.string.new_item_title else R.string.action_edit), onBack = onClose) {
                IconButton(onClick = { if (viewModel.canScanToFill()) scanningPhoto = true else explainingScan = true }) { Icon(Icons.Filled.DocumentScanner, contentDescription = stringResource(R.string.item_edit_scan)) }
                TextButton(
                    onClick = { viewModel.save(System.currentTimeMillis()) },
                    enabled = state.totpError == null,
                ) { Text(stringResource(R.string.action_save)) }
            }
        },
    ) { padding ->
        PageColumn(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().verticalScroll(rememberScrollState())) {
            ItemTitleHeader(
                title = state.title,
                type = state.type,
                canChangeType = state.isNew && state.template == null,
                titleError = state.titleError,
                onTitle = viewModel::setTitle,
                onType = viewModel::setType,
                icon = state.icon,
                typeLabel = state.template?.name,
                onIcon = { if (viewModel.canChooseIcon()) pickingIcon = true else explainingIcons = true },
            )
            val templateFields = state.template?.bind(state.customFields).orEmpty()

            QpGroup(Modifier.padding(top = 12.dp)) {
                state.type.schema.forEach { spec ->
                    item {
                        SchemaRow(
                            type = state.type,
                            spec = spec,
                            value = state.fields[spec.key].orEmpty(),
                            onChange = { viewModel.setField(spec.key, it) },
                            onGenerate = { generatorFor = spec.key },
                        )
                    }
                    if (state.type == ItemType.LOGIN && spec.key == "url") {
                        state.customFields.forEachIndexed { idx, field ->
                            if (com.liliumapps.tesselpass.domain.VaultItem.EXTRA_URL_FIELD.matches(field.label)) {
                                item {
                                    QpEditRow(
                                        label = stringResource(R.string.item_edit_extra_url),
                                        value = field.value,
                                        onValueChange = { viewModel.updateCustomField(idx, field.copy(value = it, kind = FieldKind.URL)) },
                                        placeholder = "https://", // l10n-ok: URL scheme
                                        keyboardType = KeyboardType.Uri,
                                        trailing = {
                                            IconButton(onClick = { viewModel.removeCustomField(idx) }) {
                                                Icon(Icons.Filled.DeleteOutline, contentDescription = stringResource(R.string.action_remove), tint = MaterialTheme.ext.textMed)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        item {
                            QpRow(
                                title = stringResource(R.string.item_edit_add_url),
                                titleColor = MaterialTheme.colorScheme.primary,
                                leading = { LeadingIcon(Icons.Filled.Add, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                                onClick = viewModel::addExtraUrl,
                            )
                        }
                    }
                }
                templateFields.forEach { (field, index) ->
                    item {
                        TemplateFieldRow(
                            field = field,
                            value = index?.let { state.customFields[it].value }.orEmpty(),
                            onChange = { viewModel.setTemplateField(field, index, it) },
                        )
                    }
                }
                item {
                    OneTimeCodeRow(
                        secret = state.totpSecret,
                        digits = state.totpDigits,
                        period = state.totpPeriod,
                        algorithm = state.totpAlgorithm,
                        steam = state.totpSteam,
                        error = state.totpError,
                        onChange = viewModel::setTotpFromInput,
                        onScan = { scanningQr = true },
                    )
                }
            }

            SectionHeader(stringResource(R.string.item_detail_more_fields))
            QpGroup {
                val bound = templateFields.mapNotNullTo(mutableSetOf()) { it.second }
                state.customFields.forEachIndexed { index, field ->
                    val handledAsExtraUrl = state.type == ItemType.LOGIN && com.liliumapps.tesselpass.domain.VaultItem.EXTRA_URL_FIELD.matches(field.label)
                    // Passkey attributes stay preserved on save without exposing raw KPEX_PASSKEY_* fields.
                    if (index !in bound && !handledAsExtraUrl && !Passkeys.isPasskeyField(field.label)) item {
                        CustomFieldRow(
                            field = field,
                            suggestions = fieldNames.filter { name ->
                                state.customFields.none { it.label.equals(name, ignoreCase = true) }
                            },
                            onChange = { viewModel.updateCustomField(index, it) },
                            onRemove = { viewModel.removeCustomField(index) },
                        )
                    }
                }
                item {
                    QpRow(
                        title = stringResource(R.string.item_edit_add_field),
                        titleColor = MaterialTheme.colorScheme.primary,
                        leading = { LeadingIcon(Icons.Filled.Add, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                        onClick = { viewModel.addCustomField(CustomField(label = "", value = "")) },
                    )
                }
            }

            SectionHeader(stringResource(R.string.item_notes))
            QpGroup {
                item {
                    QpEditRow(
                        label = stringResource(R.string.item_notes),
                        value = state.notes,
                        onValueChange = viewModel::setNotes,
                        placeholder = stringResource(R.string.item_edit_notes_placeholder),
                        sensitive = true,
                        singleLine = false,
                        minLines = 3,
                        capitalization = KeyboardCapitalization.Sentences,
                    )
                }
            }

            SectionHeader(stringResource(R.string.item_tags))
            TagField(tags = state.tags, knownTags = state.knownTags, onAdd = viewModel::addTag, onRemove = viewModel::removeTag, readOnlyTagKeys = state.readOnlyTagKeys)

            QpGroup(title = stringResource(R.string.item_edit_options)) {
                item {
                    QpValueRow(
                        title = stringResource(R.string.folder_title),
                        value = (state.folders + listOfNotNull(state.newFolder)).firstOrNull { it.id == state.folderId }?.path ?: stringResource(R.string.item_edit_folder_none),
                        onClick = { pickingFolder = true },
                    )
                }
                item {
                    QpSwitchRow(
                        title = stringResource(R.string.item_edit_expires),
                        subtitle = state.expiresAt?.let { stringResource(R.string.item_edit_expires_on, formatDate(it)) } ?: stringResource(R.string.action_never),
                        checked = state.expiresAt != null,
                        onCheckedChange = { on -> if (on) pickingDate = true else viewModel.setExpiresAt(null) },
                    )
                }
                item {
                    QpSwitchRow(
                        title = stringResource(R.string.item_edit_include_in_check),
                        subtitle = stringResource(R.string.item_edit_include_in_check_subtitle),
                        checked = !state.excludeFromReports,
                        onCheckedChange = { viewModel.setExcludeFromReports(!it) },
                    )
                }
                item { QpSwitchRow(title = stringResource(R.string.item_edit_favorite), checked = state.favorite, onCheckedChange = viewModel::setFavorite) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    generatorFor?.let { key ->
        GeneratorSheet(onUse = { viewModel.setField(key, it) }, onDismiss = { generatorFor = null })
    }
    if (pickingFolder) {
        FolderPickerSheet(
            folders = state.folders,
            newFolder = state.newFolder,
            selectedId = state.folderId,
            onSelect = viewModel::setFolder,
            onCreate = viewModel::createFolder,
            onDismiss = { pickingFolder = false },
            readOnlyIds = state.readOnlyFolderIds,
        )
    }
    state.limitReached?.let { LimitReachedDialog(it, onDismiss = viewModel::dismissLimit) }
    if (pickingIcon) {
        ItemIconSheet(
            title = state.title,
            type = state.type,
            current = state.icon,
            onPick = { viewModel.setIcon(it); pickingIcon = false },
            onDismiss = { pickingIcon = false },
        )
    }
    if (explainingIcons) ProRequiredDialog(ProFeature.ITEM_ICONS) { explainingIcons = false }
    if (explainingScan) ProRequiredDialog(ProFeature.SCAN_TO_FILL) { explainingScan = false }
    if (pickingDate) {
        ExpiryPicker(
            initial = state.expiresAt,
            onPick = { viewModel.setExpiresAt(it); pickingDate = false },
            onDismiss = { pickingDate = false },
        )
    }
    if (scanningPhoto) {
        PhotoScanDialog(
            type = state.type,
            onFill = { scanningPhoto = false; viewModel.applyScan(it) },
            onCopy = { viewModel.copy(it); if (!systemConfirmsCopy) toast(copied) },
            onDismiss = { scanningPhoto = false },
            filled = remember { viewModel.filledScanKeys() },
            customLabels = remember { viewModel.scanCustomLabels() },
        )
    }
    if (scanningQr) {
        QrScanDialog(
            accept = { Totp.parseUri(it) != null },
            rejectMessage = stringResource(R.string.item_edit_qr_not_otp),
            onResult = { scanningQr = false; viewModel.applyOtpUri(it); toast(otpAdded) },
            onDismiss = { scanningQr = false },
        )
    }
}

/** The item's mark and name, edited in place; a new item's type can still be changed here (also used by the autofill save sheet). */
@Composable
fun ItemTitleHeader(
    title: String,
    type: ItemType,
    canChangeType: Boolean,
    titleError: Boolean,
    onTitle: (String) -> Unit,
    onType: (ItemType) -> Unit,
    icon: ItemIcon? = null,
    /** Shown instead of the type's name, e.g. the item's template. */
    typeLabel: String? = null,
    /** Choose the item's icon; null when it can't be changed here. */
    onIcon: (() -> Unit)? = null,
) {
    var typeMenu by remember { mutableStateOf(false) }
    Row(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        EditableMark(title.ifBlank { typeLabel ?: type.label() }, type, icon, onIcon)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            val style = MaterialTheme.typography.headlineSmall.copy(color = MaterialTheme.ext.textHigh)
            BasicTextField(
                value = title,
                onValueChange = onTitle,
                singleLine = true,
                textStyle = style,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    Box {
                        if (title.isEmpty()) Text(stringResource(R.string.item_edit_title_placeholder), style = style.copy(color = if (titleError) MaterialTheme.ext.danger else MaterialTheme.ext.textLow))
                        inner()
                    }
                },
            )
            Box {
                Row(
                    Modifier
                        .then(if (canChangeType) Modifier.clickable { typeMenu = true } else Modifier)
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (titleError) stringResource(R.string.item_edit_title_required) else typeLabel ?: type.label(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (titleError) MaterialTheme.ext.danger else if (canChangeType) MaterialTheme.colorScheme.primary else MaterialTheme.ext.textMed,
                    )
                    if (canChangeType && !titleError) {
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.item_edit_change_type), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    }
                }
                DropdownMenu(expanded = typeMenu, onDismissRequest = { typeMenu = false }) {
                    ItemType.entries.forEach { t ->
                        DropdownMenuItem(
                            text = { Text(t.label()) },
                            leadingIcon = { Icon(t.icon(), contentDescription = null) },
                            onClick = { onType(t); typeMenu = false },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SchemaRow(type: ItemType, spec: FieldSpec, value: String, onChange: (String) -> Unit, onGenerate: () -> Unit) {
    val multiline = spec.kind == FieldKind.MULTILINE || spec.multilineSecret
    val generatable = spec.isSecret && spec.key in setOf("password", "key", "secret", "pin")
    QpEditRow(
        label = type.fieldLabel(spec),
        value = value,
        onValueChange = onChange,
        placeholder = PLACEHOLDERS[spec.key]?.let { stringResource(it) } ?: EXAMPLES[spec.key]
            ?: stringResource(R.string.item_edit_placeholder_add, type.fieldLabel(spec).substringBefore(" (")),
        secret = spec.isSecret,
        masked = spec.isSecret && !spec.multilineSecret,
        mono = spec.monospace || spec.isSecret,
        singleLine = !multiline,
        minLines = if (multiline) 3 else 1,
        keyboardType = when (spec.kind) {
            FieldKind.EMAIL -> KeyboardType.Email
            FieldKind.URL -> KeyboardType.Uri
            FieldKind.NUMBER -> KeyboardType.Number
            else -> KeyboardType.Text
        },
        capitalization = if (spec.kind == FieldKind.TEXT && !spec.monospace && spec.key != "username") KeyboardCapitalization.Words else KeyboardCapitalization.None,
        trailing = if (generatable) {
            { IconButton(onClick = onGenerate) { Icon(Icons.Filled.Casino, contentDescription = stringResource(R.string.item_edit_generate), tint = MaterialTheme.ext.textMed) } }
        } else {
            null
        },
    )
}

/** Hints for empty fields, by schema key; others say "Add <label>". */
private val PLACEHOLDERS = mapOf(
    "username" to R.string.item_edit_placeholder_username,
    "password" to R.string.item_edit_placeholder_password,
    "host" to R.string.item_edit_placeholder_host,
)

/** Example values shown as they are in every language. */
private val EXAMPLES = mapOf(
    "url" to "example.com",
    "appId" to "com.example.app",
    "email" to "name@example.com",
    "number" to "1234 5678 9012 3456",
    "expiry" to "MM/YY",
    "endpoint" to "https://api.example.com",
    "port" to "22",
)

/** The setup key for one-time codes, scannable from a QR code; shows the live code once set. */
@Composable
private fun OneTimeCodeRow(
    secret: String,
    digits: Int,
    period: Int,
    algorithm: String,
    steam: Boolean,
    error: UiText?,
    onChange: (String) -> Unit,
    onScan: () -> Unit,
) {
    val now = rememberTicker()
    val config = if (secret.isNotBlank() && error == null) {
        Totp.Config(secretBase32 = secret, digits = digits, periodSeconds = period, algorithm = algorithm, steam = steam)
    } else {
        null
    }
    val live = config?.let { runCatching { groupCode(Totp.generate(it, now)) to Totp.secondsRemaining(it, now) }.getOrNull() }
    QpEditRow(
        label = stringResource(R.string.item_detail_one_time_code),
        value = secret,
        onValueChange = onChange,
        placeholder = stringResource(R.string.item_edit_totp_placeholder),
        secret = true,
        isError = error != null,
        supporting = error?.asString() ?: live?.let { (code, seconds) -> stringResource(R.string.item_edit_code_now, code, seconds) },
        supportingColor = if (live != null) MaterialTheme.colorScheme.primary else null,
        supportingSensitive = live != null,
        trailing = { IconButton(onClick = onScan) { Icon(Icons.Filled.QrCodeScanner, contentDescription = stringResource(R.string.item_edit_scan_qr), tint = MaterialTheme.colorScheme.primary) } },
    )
}

/** A field of the user's own: its name (with names used elsewhere offered) over its value, then its kind. */
@Composable
private fun CustomFieldRow(
    field: CustomField,
    suggestions: List<String>,
    onChange: (CustomField) -> Unit,
    onRemove: () -> Unit,
) {
    var naming by remember { mutableStateOf(false) }
    val query = field.label.trim()
    val matches = if (query.isEmpty()) {
        suggestions.take(6)
    } else {
        suggestions.filter { it.contains(query, ignoreCase = true) && !it.equals(query, ignoreCase = true) }.take(6)
    }
    Column {
        QpEditRow(
            label = stringResource(R.string.item_edit_field_name),
            value = field.value,
            onValueChange = { onChange(field.copy(value = it)) },
            secret = field.secret,
            singleLine = field.kind != FieldKind.MULTILINE,
            minLines = if (field.kind == FieldKind.MULTILINE) 3 else 1,
            keyboardType = field.kind.keyboard(),
            capitalization = if (field.kind == FieldKind.MULTILINE) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
            labelContent = {
                val style = MaterialTheme.typography.labelMedium.copy(color = if (naming) MaterialTheme.colorScheme.primary else MaterialTheme.ext.textMed)
                BasicTextField(
                    value = field.label,
                    onValueChange = { onChange(field.copy(label = it)) },
                    singleLine = true,
                    textStyle = style,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { naming = it.isFocused },
                    decorationBox = { inner ->
                        Box {
                            if (field.label.isEmpty()) Text(stringResource(R.string.item_edit_field_name), style = style.copy(color = MaterialTheme.ext.textLow))
                            inner()
                        }
                    },
                )
            },
            placeholder = if (field.kind == FieldKind.DATE) stringResource(R.string.item_edit_date_placeholder) else stringResource(R.string.item_edit_field_value),
            trailing = {
                if (field.kind == FieldKind.DATE) DateFieldButton(field.value) { onChange(field.copy(value = it)) }
                IconButton(onClick = onRemove) { Icon(Icons.Filled.DeleteOutline, contentDescription = stringResource(R.string.item_edit_remove_field), tint = MaterialTheme.ext.textMed) }
            },
        )
        // The field's kind, under its value: how it's typed and shown (Hidden is protected).
        Box(Modifier.padding(start = 12.dp, bottom = 6.dp)) {
            var choosing by remember { mutableStateOf(false) }
            val kindName = stringResource(field.kind.labelRes())
            AssistChip(
                onClick = { choosing = true },
                label = { Text(stringResource(R.string.item_edit_field_kind, kindName)) },
                leadingIcon = { Icon(field.kind.icon(), contentDescription = null, modifier = Modifier.size(16.dp)) },
                trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp)) },
                shape = CircleShape,
            )
            DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                FieldKind.entries.forEach { kind ->
                    DropdownMenuItem(
                        text = { Text(stringResource(kind.labelRes())) },
                        leadingIcon = { Icon(kind.icon(), contentDescription = null) },
                        trailingIcon = if (kind == field.kind) ({ Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.action_selected), tint = MaterialTheme.colorScheme.primary) }) else null,
                        onClick = { choosing = false; onChange(field.withKind(kind)) },
                    )
                }
            }
        }
        if (naming && matches.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(matches) { name ->
                    SuggestionChip(onClick = { onChange(field.copy(label = name)) }, label = { Text(name) }, shape = CircleShape)
                }
            }
        }
    }
}

/** Pick an expiry day; the item expires at the end of that day, local time. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpiryPicker(initial: Long?, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    val zone = ZoneId.systemDefault()
    val start = initial ?: (System.currentTimeMillis() + 90L * 24 * 60 * 60 * 1000)
    val localDate = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
    // The picker works in UTC midnights.
    val pickerState = rememberDatePickerState(initialSelectedDateMillis = localDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                pickerState.selectedDateMillis?.let { utc ->
                    val date = Instant.ofEpochMilli(utc).atZone(ZoneOffset.UTC).toLocalDate()
                    onPick(date.atTime(23, 59, 59).atZone(zone).toInstant().toEpochMilli())
                } ?: onDismiss()
            }) { Text(stringResource(R.string.item_edit_expiry_set)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    ) {
        DatePicker(state = pickerState)
    }
}
