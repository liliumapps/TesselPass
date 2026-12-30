package com.liliumapps.tesselpass.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.QuickUnlockMode
import com.liliumapps.tesselpass.security.PasscodeQuickUnlock
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.theme.ext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickUnlockSheet(
    mode: QuickUnlockMode,
    lastCharsLength: Int,
    pinSessionActive: Boolean,
    onSelectMode: (QuickUnlockMode) -> Unit,
    onSelectLength: (Int) -> Unit,
    onActivatePin: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var chosenMode by remember(mode) { mutableStateOf(mode) }

    QpModalSheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.settings_quick_unlock),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.ext.textHigh,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            Text(
                stringResource(R.string.settings_quick_unlock_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.ext.textMed,
                modifier = Modifier.padding(horizontal = 6.dp),
            )

            QpGroup {
                item {
                    QpRow(
                        title = stringResource(R.string.action_off),
                        trailing = {
                            if (chosenMode == QuickUnlockMode.OFF) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = stringResource(R.string.action_selected), tint = MaterialTheme.colorScheme.primary)
                            }
                        },
                        onClick = {
                            chosenMode = QuickUnlockMode.OFF
                            onSelectMode(QuickUnlockMode.OFF)
                            onDismiss()
                        },
                    )
                }
                item {
                    QpRow(
                        title = stringResource(R.string.settings_quick_unlock_last_chars, lastCharsLength),
                        subtitle = stringResource(R.string.settings_quick_unlock_last_chars_desc),
                        trailing = {
                            if (chosenMode == QuickUnlockMode.LAST_CHARS) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = stringResource(R.string.action_selected), tint = MaterialTheme.colorScheme.primary)
                            }
                        },
                        onClick = {
                            chosenMode = QuickUnlockMode.LAST_CHARS
                            onSelectMode(QuickUnlockMode.LAST_CHARS)
                        },
                    )
                }
                item {
                    QpRow(
                        title = stringResource(if (pinSessionActive) R.string.settings_quick_unlock_pin_active else R.string.settings_quick_unlock_pin),
                        subtitle = stringResource(R.string.settings_quick_unlock_pin_desc),
                        trailing = {
                            if (chosenMode == QuickUnlockMode.PIN) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = stringResource(R.string.action_selected), tint = MaterialTheme.colorScheme.primary)
                            }
                        },
                        onClick = { chosenMode = QuickUnlockMode.PIN },
                    )
                }
            }

            if (chosenMode == QuickUnlockMode.LAST_CHARS) {
                Text(
                    stringResource(R.string.settings_quick_unlock_length),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.ext.textMed,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 6.dp)) {
                    (PasscodeQuickUnlock.MIN_LAST_CHARS..PasscodeQuickUnlock.MAX_LAST_CHARS).forEach { count ->
                        FilterChip(
                            selected = lastCharsLength == count,
                            onClick = { onSelectLength(count) },
                            label = { Text("$count") },
                        )
                    }
                }
            }

            if (chosenMode == QuickUnlockMode.PIN) {
                QpTextField(
                    value = pin,
                    onValueChange = { next ->
                        if (next.length <= PasscodeQuickUnlock.MAX_PIN_LENGTH && next.all(Char::isDigit)) {
                            pin = next
                        }
                    },
                    label = stringResource(R.string.settings_quick_unlock_pin_label),
                    secret = true,
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done,
                    onImeAction = {
                        if (PasscodeQuickUnlock.isValidPin(pin)) {
                            onActivatePin(pin)
                            onDismiss()
                        }
                    },
                )
                PrimaryButton(
                    text = stringResource(R.string.settings_quick_unlock_pin_activate),
                    enabled = PasscodeQuickUnlock.isValidPin(pin),
                    onClick = {
                        onActivatePin(pin)
                        onDismiss()
                    },
                )
            }

            Spacer(Modifier.height(4.dp))
        }
    }
}
