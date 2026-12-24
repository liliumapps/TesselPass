package com.liliumapps.tesselpass.ui.design

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.data.repository.ProUnlocker
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.ui.screens.settings.utmTagged
import com.liliumapps.tesselpass.ui.theme.ext

/** The small "Pro" mark beside a feature that needs Tessel Pass Pro. */
@Composable
fun ProBadge() {
    QpBadge(stringResource(R.string.pro_badge), BadgeTone.Accent)
}

/**
 * Clean checklist of what Tessel Pass Pro unlocks, plus a brief note on the offline unlocker
 * and how it helps maintain the app. Shared by [ProRequiredDialog] and [LimitReachedDialog].
 */
@Composable
fun ProBenefitsBody(leadingReason: String? = null) {
    val benefits = listOf(
        R.string.pro_benefit_limits,
        R.string.pro_benefit_backups,
        R.string.pro_benefit_scan,
        R.string.pro_benefit_templates,
        R.string.pro_benefit_themes,
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!leadingReason.isNullOrBlank()) {
            Text(leadingReason, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.ext.textHigh)
        }
        Text(
            stringResource(R.string.pro_unlocks_heading),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.ext.textHigh,
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            benefits.forEach { res ->
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(res),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.ext.textHigh,
                    )
                }
            }
        }
        Text(
            stringResource(R.string.pro_required_text),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.ext.textMed,
        )
    }
}

/**
 * Explains that [feature] is part of Tessel Pass Pro and links to the separate offline Pro
 * unlocker app on Google Play.
 */
@Composable
fun ProRequiredDialog(
    feature: ProFeature,
    @StringRes featureLabelRes: Int = feature.labelRes(),
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pro_required_title, stringResource(featureLabelRes))) },
        text = { ProBenefitsBody() },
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

/** Shows the checklist of everything Tessel Pass Pro unlocks, from the Pro card in Settings. */
@Composable
fun ProUnlocksDialog(isPro: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pro_name)) },
        text = { ProBenefitsBody() },
        confirmButton = {
            if (!isPro) {
                TextButton(onClick = {
                    openProPlayStore(context, "pro_unlocks_dialog")
                    onDismiss()
                }) {
                    Text(stringResource(R.string.pro_action_get))
                }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
            }
        },
        dismissButton = if (!isPro) {
            { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } }
        } else {
            null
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
