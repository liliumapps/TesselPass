package com.liliumapps.tesselpass.ui.design

import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.security.PasswordGenerator
import com.liliumapps.tesselpass.security.PasswordStrength
import com.liliumapps.tesselpass.ui.theme.SecretStyle
import com.liliumapps.tesselpass.ui.theme.ext

/** The master password Tessel Pass suggests: four EFF words plus a number, strong and memorable. */
object MasterPassphrase {
    /** ~60 bits, well above the 45-bit vault minimum. */
    val OPTIONS = PasswordGenerator.PassphraseOptions(
        wordCount = 4,
        separator = "-",
        capitalize = true,
        includeNumber = true,
    )

    /** A fresh suggestion, e.g. "Lantern-Otter42-Cobalt-Meadow". */
    fun suggest(): String = PasswordGenerator.generatePassphrase(OPTIONS)

    /** How strong every suggestion is: its exact entropy, as it's random. */
    val strength: PasswordStrength.Result get() = PasswordStrength.fromKnownEntropy(PasswordGenerator.passphraseEntropyBits(OPTIONS))
}

/**
 * Recommends a random-word master password and can generate one, shown in full so the user
 * can write it down before using it.
 */
@Composable
fun PassphraseSuggestion(onUse: (String) -> Unit, modifier: Modifier = Modifier) {
    var suggestion by remember { mutableStateOf<String?>(null) }
    Column(
        modifier.fillMaxWidth().background(MaterialTheme.ext.accentSoft, MaterialTheme.shapes.medium).padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Casino, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.passphrase_suggestion_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f),
            )
        }
        suggestion?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, style = SecretStyle.copy(color = MaterialTheme.ext.textHigh), modifier = Modifier.sensitiveData())
            Text(stringResource(R.string.passphrase_write_down), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.textMed)
        }
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { suggestion = MasterPassphrase.suggest() }) {
                Text(stringResource(if (suggestion == null) R.string.passphrase_suggest else R.string.passphrase_another))
            }
            suggestion?.let { phrase -> TextButton(onClick = { onUse(phrase) }) { Text(stringResource(R.string.passphrase_use)) } }
        }
    }
}

/**
 * The dice in a master password field, beside show/hide: opens [PassphraseSheet] with a suggestion.
 * [onUse] gets the one chosen.
 */
@Composable
fun PassphraseSuggestButton(onUse: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        Icon(Icons.Filled.Casino, contentDescription = stringResource(R.string.passphrase_suggest_action), tint = MaterialTheme.colorScheme.primary)
    }
    if (open) PassphraseSheet(onUse = { open = false; onUse(it) }, onDismiss = { open = false })
}

/**
 * A suggested master password in a sheet: four random words and a number, shown in full (so it can
 * be written down) with another one a tap away, why it's a good one, and "Use this password".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PassphraseSheet(onUse: (String) -> Unit, onDismiss: () -> Unit) {
    var suggestion by remember { mutableStateOf(MasterPassphrase.suggest()) }
    QpModalSheet(onDismiss = onDismiss) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.passphrase_sheet_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp))
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.card).padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    suggestion,
                    style = SecretStyle.copy(fontSize = 19.sp, lineHeight = 26.sp, color = MaterialTheme.ext.textHigh),
                    modifier = Modifier.weight(1f).sensitiveData(),
                )
                IconButton(onClick = { suggestion = MasterPassphrase.suggest() }) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.generator_regenerate))
                }
            }
            StrengthLine(MasterPassphrase.strength, Modifier.padding(horizontal = 4.dp))
            Column(Modifier.padding(horizontal = 6.dp)) {
                Text(stringResource(R.string.passphrase_suggestion_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed)
                Text(stringResource(R.string.passphrase_write_down), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed)
            }
            Spacer(Modifier.height(4.dp))
            PrimaryButton(text = stringResource(R.string.passphrase_use_password), onClick = { onUse(suggestion) })
            SecondaryButton(text = stringResource(R.string.action_close), onClick = onDismiss)
        }
    }
}
