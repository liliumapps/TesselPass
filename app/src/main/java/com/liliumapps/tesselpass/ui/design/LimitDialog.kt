package com.liliumapps.tesselpass.ui.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.asString
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * [ProRequiredDialog] for [ProFeature.HIGHER_LIMITS], led by [reason]: the free limit that was
 * reached, e.g. "Free vaults can have up to 10 folders."
 */
@Composable
fun LimitReachedDialog(reason: UiText, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pro_required_title, stringResource(ProFeature.HIGHER_LIMITS.labelRes()))) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(reason.asString(), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.ext.textHigh)
                Text(stringResource(R.string.pro_required_text))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                openProPlayStore(context, "pro_limit_dialog")
                onDismiss()
            }) {
                Text(stringResource(R.string.pro_action_get))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}

/** The quiet mark on a folder or tag past the free limits: it's kept, but can't take more. */
@Composable
fun ReadOnlyMark(modifier: Modifier = Modifier) {
    Icon(
        Icons.Outlined.Lock,
        contentDescription = stringResource(R.string.limits_read_only),
        tint = MaterialTheme.ext.textLow,
        modifier = modifier.size(16.dp),
    )
}
