package com.liliumapps.tesselpass.ui.screens.templates

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.outlined.DashboardCustomize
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.ShowErrors
import com.liliumapps.tesselpass.domain.FieldKind
import com.liliumapps.tesselpass.domain.ItemTemplate
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.domain.TemplateField
import com.liliumapps.tesselpass.ui.design.EmptyState
import com.liliumapps.tesselpass.ui.design.ItemMark
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.PageColumn
import com.liliumapps.tesselpass.ui.design.ProBadge
import com.liliumapps.tesselpass.ui.design.ProRequiredDialog
import com.liliumapps.tesselpass.ui.design.QpEditRow
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpSwitchRow
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.design.QpValueRow
import com.liliumapps.tesselpass.ui.screens.item.ItemIconSheet
import com.liliumapps.tesselpass.ui.screens.item.ItemTitleHeader
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * Settings > Item templates (Tessel Pass Pro): kinds of item of the person's own. Without Pro the
 * list still shows, and templates can be deleted, but adding and editing explain Pro instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplatesScreen(onBack: () -> Unit, viewModel: TemplatesViewModel = hiltViewModel()) {
    ShowErrors(viewModel.errors)
    val templates by viewModel.templates.collectAsStateWithLifecycle()
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    val isPro by viewModel.isPro.collectAsStateWithLifecycle()
    val readOnly by viewModel.readOnly.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<ItemTemplate?>(null) }
    var deleting by remember { mutableStateOf<ItemTemplate?>(null) }
    var explaining by remember { mutableStateOf(false) }
    val open: (ItemTemplate) -> Unit = { if (readOnly) Unit else if (viewModel.canEdit()) editing = it else explaining = true }

    editing?.let { template ->
        TemplateEditor(
            initial = template,
            isNew = templates.none { it.id == template.id },
            onSave = { viewModel.save(it); editing = null },
            onClose = { editing = null },
        )
        return
    }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            QpTopBar(title = stringResource(R.string.templates_title), onBack = onBack) {
                if (!isPro) Box(Modifier.padding(end = 4.dp)) { ProBadge() }
                if (!readOnly) {
                    IconButton(onClick = { open(ItemTemplate(name = "")) }) { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.templates_new)) }
                }
            }
        },
    ) { padding ->
        PageColumn(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            if (templates.isEmpty()) {
                EmptyState(
                    Icons.Outlined.DashboardCustomize,
                    stringResource(R.string.templates_empty_title),
                    stringResource(R.string.templates_empty_text),
                    action = if (!readOnly) {
                        { TextButton(onClick = { open(ItemTemplate(name = "")) }) { Text(stringResource(R.string.templates_new)) } }
                    } else null,
                )
            } else {
                QpGroup(footer = stringResource(R.string.templates_footer)) {
                    templates.forEach { template ->
                        item {
                            val fields = pluralStringResource(R.plurals.templates_field_count, template.fields.size, template.fields.size)
                            val used = usage[template.id] ?: 0
                            QpRow(
                                title = template.name,
                                subtitle = if (used == 0) fields else "$fields · ${pluralStringResource(R.plurals.templates_item_count, used, used)}",
                                leading = { ItemMark(template.name, ItemType.NOTE, template.icon, size = 34.dp) },
                                trailing = if (!readOnly) {
                                    {
                                        IconButton(onClick = { deleting = template }) {
                                            Icon(Icons.Filled.DeleteOutline, contentDescription = stringResource(R.string.templates_delete_named, template.name), tint = MaterialTheme.ext.textMed)
                                        }
                                    }
                                } else null,
                                onClick = if (!readOnly) { { open(template) } } else null,
                            )
                        }
                    }
                }
            }
        }
    }

    deleting?.let { template ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.templates_delete_title, template.name)) },
            text = { Text(stringResource(R.string.templates_delete_text)) },
            confirmButton = { TextButton(onClick = { viewModel.delete(template.id); deleting = null }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.ext.danger) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (explaining) ProRequiredDialog(ProFeature.ITEM_TEMPLATES) { explaining = false }
}

/** A template's name, icon and fields, edited like an item. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TemplateEditor(initial: ItemTemplate, isNew: Boolean, onSave: (ItemTemplate) -> Unit, onClose: () -> Unit) {
    var draft by remember(initial.id) { mutableStateOf(initial) }
    var nameError by remember { mutableStateOf(false) }
    var pickingIcon by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)
    fun setField(index: Int, field: TemplateField) {
        draft = draft.copy(fields = draft.fields.toMutableList().also { it[index] = field })
    }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            QpTopBar(title = stringResource(if (isNew) R.string.templates_new else R.string.templates_edit), onBack = onClose) {
                TextButton(onClick = { if (draft.name.isBlank()) nameError = true else onSave(draft) }) { Text(stringResource(R.string.action_save)) }
            }
        },
    ) { padding ->
        PageColumn(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().verticalScroll(rememberScrollState())) {
            ItemTitleHeader(
                title = draft.name,
                type = ItemType.NOTE,
                canChangeType = false,
                titleError = nameError,
                onTitle = { draft = draft.copy(name = it); nameError = false },
                onType = {},
                icon = draft.icon,
                typeLabel = stringResource(R.string.templates_kind_label),
                onIcon = { pickingIcon = true },
            )
            draft.fields.forEachIndexed { index, field ->
                QpGroup(Modifier.padding(top = 12.dp)) {
                    item {
                        QpEditRow(
                            label = stringResource(R.string.item_edit_field_name),
                            value = field.label,
                            onValueChange = { setField(index, field.copy(label = it)) },
                            placeholder = stringResource(R.string.templates_field_name_placeholder),
                            capitalization = KeyboardCapitalization.Sentences,
                            trailing = {
                                if (index > 0) {
                                    IconButton(onClick = {
                                        draft = draft.copy(fields = draft.fields.toMutableList().also { it.add(index - 1, it.removeAt(index)) })
                                    }) { Icon(Icons.Filled.ArrowUpward, contentDescription = stringResource(R.string.templates_move_up), tint = MaterialTheme.ext.textMed) }
                                }
                                IconButton(onClick = { draft = draft.copy(fields = draft.fields.filterIndexed { i, _ -> i != index }) }) {
                                    Icon(Icons.Filled.DeleteOutline, contentDescription = stringResource(R.string.item_edit_remove_field), tint = MaterialTheme.ext.textMed)
                                }
                            },
                        )
                    }
                    item { KindRow(field.kind) { setField(index, field.copy(kind = it)) } }
                    item {
                        QpSwitchRow(
                            title = stringResource(R.string.templates_field_monospace),
                            subtitle = stringResource(R.string.templates_field_monospace_subtitle),
                            checked = field.monospace,
                            onCheckedChange = { setField(index, field.copy(monospace = it)) },
                        )
                    }
                }
            }
            QpGroup(Modifier.padding(top = 12.dp)) {
                item {
                    QpRow(
                        title = stringResource(R.string.item_edit_add_field),
                        titleColor = MaterialTheme.colorScheme.primary,
                        leading = { LeadingIcon(Icons.Filled.Add, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                        onClick = { draft = draft.copy(fields = draft.fields + TemplateField("")) },
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (pickingIcon) {
        ItemIconSheet(
            title = draft.name,
            type = ItemType.NOTE,
            current = draft.icon,
            onPick = { draft = draft.copy(icon = it); pickingIcon = false },
            onDismiss = { pickingIcon = false },
        )
    }
}

@Composable
private fun KindRow(kind: FieldKind, onKind: (FieldKind) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        QpValueRow(title = stringResource(R.string.templates_field_kind), value = stringResource(kind.labelRes())) { menu = true }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            FieldKind.entries.forEach { option ->
                DropdownMenuItem(text = { Text(stringResource(option.labelRes())) }, onClick = { onKind(option); menu = false })
            }
        }
    }
}

@StringRes
internal fun FieldKind.labelRes(): Int = when (this) {
    FieldKind.TEXT -> R.string.templates_kind_text
    FieldKind.SECRET -> R.string.templates_kind_secret
    FieldKind.URL -> R.string.templates_kind_url
    FieldKind.MULTILINE -> R.string.templates_kind_multiline
    FieldKind.NUMBER -> R.string.templates_kind_number
    FieldKind.EMAIL -> R.string.templates_kind_email
    FieldKind.DATE -> R.string.templates_kind_date
    FieldKind.PHONE -> R.string.templates_kind_phone
}
