package com.liliumapps.tesselpass.ui.screens.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.liliumapps.tesselpass.R
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.ui.design.EmptyState
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * Shown when the selected vault's file is damaged or can't be reached. When it's a file in a
 * folder that lost its link ([linkLost], which happens with Google Drive and other storage apps
 * now and then), the person can find it again or try again before removing anything.
 */
@Composable
fun VaultRecoveryScreen(
    onReset: () -> Unit,
    linkLost: Boolean = false,
    onFindFile: (Uri) -> Unit = {},
    onRetry: () -> Unit = {},
) {
    var confirm by remember { mutableStateOf(false) }
    val findFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) onFindFile(uri) }
    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (linkLost) {
            EmptyState(
                icon = Icons.Filled.LinkOff,
                title = stringResource(R.string.vault_relink_title),
                body = stringResource(R.string.vault_relink_body),
            )
            Spacer(Modifier.height(8.dp))
            PrimaryButton(text = stringResource(R.string.vault_relink_find), onClick = { findFile.launch(arrayOf("*/*")) })
            TextButton(onClick = onRetry) { Text(stringResource(R.string.vault_relink_retry)) }
            TextButton(onClick = { confirm = true }) { Text(stringResource(R.string.recovery_remove), color = MaterialTheme.ext.danger) }
        } else {
            EmptyState(
                icon = Icons.Filled.WarningAmber,
                title = stringResource(R.string.recovery_title),
                body = stringResource(R.string.recovery_body),
            )
            Spacer(Modifier.height(8.dp))
            PrimaryButton(text = stringResource(R.string.recovery_remove), onClick = { confirm = true })
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.recovery_remove_confirm_title)) },
            text = {
                Text(
                    stringResource(R.string.recovery_remove_confirm_body),
                    textAlign = TextAlign.Start,
                )
            },
            confirmButton = {
                TextButton(onClick = { confirm = false; onReset() }) { Text(stringResource(R.string.action_remove), color = MaterialTheme.ext.danger) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}
