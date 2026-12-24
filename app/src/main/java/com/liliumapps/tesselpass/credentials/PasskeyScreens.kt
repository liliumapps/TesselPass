package com.liliumapps.tesselpass.credentials

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.PageColumn
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * Trust on first use for a native app's passkey request: who is asking, for which site and
 * account, and a warning that Tessel Pass can't check offline that the app belongs to the site.
 * [savedTo] names the existing item a new passkey goes on (null: a new login).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasskeyConfirmScreen(
    title: String,
    packageName: String,
    appLabel: String?,
    rpId: String,
    username: String,
    note: String,
    confirm: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    savedTo: String? = null,
) {
    var submitted by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val icon = remember(packageName) {
        runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(96, 96).asImageBitmap() }.getOrNull()
    }
    Scaffold(
        containerColor = MaterialTheme.ext.appBackground,
        topBar = { QpTopBar(title = title, onBack = onCancel) },
    ) { padding ->
        PageColumn(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            QpGroup {
                item {
                    QpRow(
                        title = appLabel ?: packageName,
                        subtitle = if (appLabel != null) packageName else stringResource(R.string.autofill_asker_app),
                        leading = {
                            if (icon != null) {
                                Image(icon, contentDescription = null, modifier = Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)))
                            } else {
                                LeadingIcon(Icons.Filled.Apps)
                            }
                        },
                    )
                }
                item { QpRow(title = rpId, subtitle = stringResource(R.string.passkeys_field_site), leading = { LeadingIcon(Icons.Filled.Language) }) }
                if (username.isNotBlank()) {
                    item { QpRow(title = username, subtitle = stringResource(R.string.field_login_username), leading = { LeadingIcon(Icons.Filled.Person) }) }
                }
            }
            InfoNote(note, icon = Icons.Filled.Warning, tone = BadgeTone.Warn, modifier = Modifier.padding(top = 12.dp))
            if (savedTo != null) {
                Text(
                    stringResource(R.string.passkeys_saved_to, savedTo),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.ext.textMed,
                    modifier = Modifier.padding(start = 6.dp, top = 12.dp),
                )
            }
            Spacer(Modifier.height(20.dp))
            PrimaryButton(
                text = confirm,
                enabled = !submitted,
                onClick = {
                    if (!submitted) {
                        submitted = true
                        onConfirm()
                    }
                },
            )
            TextButton(onClick = onCancel, enabled = !submitted, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) { Text(stringResource(R.string.action_cancel)) }
        }
    }
}
