package com.liliumapps.tesselpass.ui.screens.item

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.FieldKind
import com.liliumapps.tesselpass.domain.ItemIcon
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.TemplateField
import com.liliumapps.tesselpass.ui.design.ItemMark
import com.liliumapps.tesselpass.ui.design.QpEditRow
import com.liliumapps.tesselpass.ui.theme.ext

/** The editor's item tile; with [onIcon], tapping it chooses the icon (a small pencil says so). */
@Composable
internal fun EditableMark(title: String, type: ItemType, icon: ItemIcon?, onIcon: (() -> Unit)?) {
    val size = 56.dp
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.3f))
            .then(
                if (onIcon != null) {
                    Modifier.clickable(onClickLabel = stringResource(R.string.item_icon_change), role = Role.Button, onClick = onIcon)
                } else {
                    Modifier
                },
            ),
    ) {
        ItemMark(title, type, icon, size)
        if (onIcon != null) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.ext.card)
                    .padding(3.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Edit, contentDescription = null, tint = MaterialTheme.ext.textMed, modifier = Modifier.size(12.dp))
            }
        }
    }
}

/** A template's field in the item editor, edited as its kind says. */
@Composable
internal fun TemplateFieldRow(field: TemplateField, value: String, onChange: (String) -> Unit) {
    val multiline = field.kind == FieldKind.MULTILINE
    QpEditRow(
        label = field.label,
        value = value,
        onValueChange = onChange,
        placeholder = if (field.kind == FieldKind.DATE) stringResource(R.string.item_edit_date_placeholder) else stringResource(R.string.item_edit_placeholder_add, field.label),
        secret = field.isSecret,
        mono = field.monospace || field.isSecret,
        singleLine = !multiline,
        minLines = if (multiline) 3 else 1,
        keyboardType = field.kind.keyboard(),
        trailing = if (field.kind == FieldKind.DATE) ({ DateFieldButton(value, onChange) }) else null,
        capitalization = when (field.kind) {
            FieldKind.MULTILINE -> KeyboardCapitalization.Sentences
            FieldKind.TEXT -> if (field.monospace) KeyboardCapitalization.None else KeyboardCapitalization.Words
            else -> KeyboardCapitalization.None
        },
    )
}
