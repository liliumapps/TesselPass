package com.liliumapps.tesselpass.ui.screens.item

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.credentials.Passkey
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.theme.ext

/** An item's passkey (stored as KeePassXC's `KPEX_PASSKEY_*` fields): its site and username, and "Delete passkey". */
@Composable
fun PasskeySection(passkey: Passkey, onDelete: () -> Unit, readOnly: Boolean = false) {
    var confirm by remember { mutableStateOf(false) }
    QpGroup(title = stringResource(R.string.passkeys_detail_title), footer = stringResource(R.string.passkey_explainer)) {
        item {
            QpRow(
                title = passkey.rpId,
                subtitle = passkey.username.ifBlank { null },
                leading = {
                    Box(
                        Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.ext.accentSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(R.drawable.ic_passkey), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(19.dp))
                    }
                },
            )
        }
        if (!readOnly) {
            item {
                QpRow(
                    title = stringResource(R.string.passkey_delete),
                    titleColor = MaterialTheme.ext.danger,
                    leading = { LeadingIcon(Icons.Filled.Delete, tint = MaterialTheme.ext.danger, background = MaterialTheme.ext.dangerSoft) },
                    onClick = { confirm = true },
                )
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.passkeys_delete_title)) },
            text = { Text(stringResource(R.string.passkeys_delete_body, passkey.rpId)) },
            confirmButton = {
                TextButton(onClick = { confirm = false; onDelete() }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.ext.danger) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}
