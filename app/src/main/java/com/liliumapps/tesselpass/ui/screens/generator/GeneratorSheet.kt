package com.liliumapps.tesselpass.ui.screens.generator

import com.liliumapps.tesselpass.util.systemConfirmsCopy
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.ui.LocalToast
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpSwitchRow
import com.liliumapps.tesselpass.ui.design.SecondaryButton
import com.liliumapps.tesselpass.ui.design.StrengthLine
import com.liliumapps.tesselpass.ui.design.sensitiveData
import com.liliumapps.tesselpass.ui.theme.SecretStyle
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * Generate a password or passphrase. With [onUse], "Use" hands it to the field being edited;
 * without, the result is copied to the clipboard (cleared after the configured time).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeneratorSheet(
    onUse: ((String) -> Unit)?,
    onDismiss: () -> Unit,
    viewModel: GeneratorViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toast = LocalToast.current
    val copiedMessage = stringResource(R.string.generator_copied)
    QpModalSheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.generator_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                GenMode.entries.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = state.mode == mode,
                        onClick = { viewModel.setMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(index, GenMode.entries.size),
                    ) { Text(stringResource(if (mode == GenMode.PASSWORD) R.string.generator_mode_password else R.string.generator_mode_passphrase)) }
                }
            }
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.card).padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.output,
                    style = SecretStyle.copy(fontSize = 19.sp, lineHeight = 26.sp, color = MaterialTheme.ext.textHigh),
                    modifier = Modifier.weight(1f).sensitiveData(),
                )
                IconButton(onClick = viewModel::regenerate) { Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.generator_regenerate)) }
            }
            StrengthLine(state.strength, Modifier.padding(horizontal = 4.dp))

            if (state.mode == GenMode.PASSWORD) {
                QpGroup {
                    item {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.generator_length), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                                Text("${state.length}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            Slider(value = state.length.toFloat(), onValueChange = { viewModel.setLength(it.toInt()) }, valueRange = 8f..64f)
                        }
                    }
                    item { QpSwitchRow(stringResource(R.string.generator_uppercase), state.useUpper, viewModel::setUpper) }
                    item { QpSwitchRow(stringResource(R.string.generator_lowercase), state.useLower, viewModel::setLower) }
                    item { QpSwitchRow(stringResource(R.string.generator_digits), state.useDigits, viewModel::setDigits) }
                    item { QpSwitchRow(stringResource(R.string.generator_symbols), state.useSymbols, viewModel::setSymbols) }
                    item { QpSwitchRow(stringResource(R.string.generator_avoid_ambiguous), state.avoidAmbiguous, viewModel::setAvoidAmbiguous, subtitle = stringResource(R.string.generator_avoid_ambiguous_subtitle)) }
                }
            } else {
                QpGroup {
                    item {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.generator_words), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                                Text("${state.wordCount}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            Slider(value = state.wordCount.toFloat(), onValueChange = { viewModel.setWordCount(it.toInt()) }, valueRange = 3f..10f, steps = 6)
                        }
                    }
                    item {
                        QpRow(
                            title = stringResource(R.string.generator_separator),
                            trailing = {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("-", ".", " ", "_").forEach { sep ->
                                        FilterChip(
                                            selected = state.separator == sep,
                                            onClick = { viewModel.setSeparator(sep) },
                                            label = { Text(if (sep == " ") stringResource(R.string.generator_separator_space) else sep) },
                                        )
                                    }
                                }
                            },
                        )
                    }
                    item { QpSwitchRow(stringResource(R.string.generator_capitalize), state.capitalize, viewModel::setCapitalize) }
                    item { QpSwitchRow(stringResource(R.string.generator_add_number), state.includeNumber, viewModel::setIncludeNumber) }
                }
            }
            Spacer(Modifier.height(4.dp))
            if (onUse != null) {
                PrimaryButton(text = stringResource(R.string.generator_use), onClick = { onUse(state.output); onDismiss() })
            } else {
                PrimaryButton(
                    text = stringResource(R.string.action_copy),
                    icon = Icons.Filled.ContentCopy,
                    onClick = { viewModel.copyOutput(); if (!systemConfirmsCopy) toast(copiedMessage) },
                )
            }
            SecondaryButton(text = stringResource(R.string.action_close), onClick = onDismiss)
            Spacer(Modifier.width(1.dp))
        }
    }
}
