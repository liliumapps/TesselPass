package com.liliumapps.tesselpass.ui.design

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.data.repository.ProUnlocker
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.ui.screens.settings.utmTagged

/** The small "Pro" mark beside a feature that needs Tessel Pass Pro. */
@Composable
fun ProBadge() {
    QpBadge(stringResource(R.string.pro_badge), BadgeTone.Accent)
}

/**
 * Explains that [feature] is part of Tessel Pass Pro and links to the separate offline Pro
 * unlocker app on Google Play.
 */
@Composable
fun ProRequiredDialog(feature: ProFeature, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pro_required_title, stringResource(feature.labelRes()))) },
        text = { Text(stringResource(R.string.pro_required_text)) },
        confirmButton = {
            TextButton(onClick = {
                openProPlayStore(context, "pro_dialog")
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

/** Opens the separate Tessel Pass Pro unlocker app on Google Play. */
fun openProPlayStore(context: Context, campaign: String = "pro_upgrade") {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, utmTagged(ProUnlocker.MARKET_URI, campaign).toUri()))
    } catch (_: ActivityNotFoundException) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, utmTagged(ProUnlocker.PLAY_STORE_URL, campaign).toUri()))
        }
    }
}

@StringRes
fun ProFeature.labelRes(): Int =
    when (this) {
        ProFeature.AUTOMATIC_BACKUPS -> R.string.pro_feature_backups
        ProFeature.ITEM_TEMPLATES -> R.string.pro_feature_templates
        ProFeature.ITEM_ICONS -> R.string.pro_feature_icons
        ProFeature.EXTRA_THEMES -> R.string.pro_feature_themes
        ProFeature.HIGHER_LIMITS -> R.string.pro_feature_limits
        ProFeature.SCAN_TO_FILL -> R.string.pro_feature_scan
    }
