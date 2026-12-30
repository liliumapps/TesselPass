package com.liliumapps.tesselpass.ui.screens.generator

import com.liliumapps.tesselpass.util.systemConfirmsCopy
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.ui.LocalToast
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpSwitchRow
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.design.SecondaryButton
import com.liliumapps.tesselpass.ui.design.SecretValue
import com.liliumapps.tesselpass.ui.design.StrengthLine
import com.liliumapps.tesselpass.ui.design.sensitiveData
import com.liliumapps.tesselpass.ui.theme.SecretStyle
import com.liliumapps.tesselpass.ui.theme.ext

private val PATTERN_PRESETS = listOf(
    "aaaa-aaaa-aaaa-ss", // l10n-ok: password generator pattern preset
    "uuuu-dddd-llll-ss", // l10n-ok: password generator pattern preset
    "hhhh-hhhh-hhhh-hhhh", // l10n-ok: password generator pattern preset
)

/**
 * Generate a password, passphrase, or pattern-based secret. With [onUse], "Use" hands it to the
 * field being edited; without, the result is copied to the clipboard (cleared after the configured time).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GeneratorSheet(
    onUse: ((String) -> Unit)?,
    onDismiss: () -> Unit,
    viewModel: GeneratorViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    var showHistory by remember { mutableStateOf(false) }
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
                    val labelRes = when (mode) {
                        GenMode.PASSWORD -> R.string.generator_mode_password
                        GenMode.PASSPHRASE -> R.string.generator_mode_passphrase
                        GenMode.PATTERN -> R.string.generator_mode_pattern
                    }
                    SegmentedButton(
                        selected = state.mode == mode,
                        onClick = { viewModel.setMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(index, GenMode.entries.size),
                    ) { Text(stringResource(labelRes), maxLines = 1) }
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

            when (state.mode) {
                GenMode.PASSWORD -> {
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
                    QpTextField(
                        value = state.excludedChars,
                        onValueChange = viewModel::setExcludedChars,
                        label = stringResource(R.string.generator_excluded_chars),
                        mono = true,
                    )
                    if (state.useSymbols) {
                        QpTextField(
                            value = state.customSymbols,
                            onValueChange = viewModel::setCustomSymbols,
                            label = stringResource(R.string.generator_custom_symbols),
                            placeholder = stringResource(R.string.generator_custom_symbols_placeholder),
                            mono = true,
                        )
                    }
                }
                GenMode.PASSPHRASE -> {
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
                GenMode.PATTERN -> {
                    QpTextField(
                        value = state.pattern,
                        onValueChange = viewModel::setPattern,
                        label = stringResource(R.string.generator_pattern_label),
                        supportingText = stringResource(R.string.generator_pattern_help),
                        mono = true,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        PATTERN_PRESETS.forEach { preset ->
                            FilterChip(
                                selected = state.pattern == preset,
                                onClick = { viewModel.setPattern(preset) },
                                label = { Text(preset) },
                            )
                        }
                    }
                    QpTextField(
                        value = state.excludedChars,
                        onValueChange = viewModel::setExcludedChars,
                        label = stringResource(R.string.generator_excluded_chars),
                        mono = true,
                    )
                    if (state.output.isEmpty() && state.pattern.isNotEmpty()) {
                        InfoNote(stringResource(R.string.generator_pattern_impossible), tone = BadgeTone.Warn)
                    }
                }
            }

            if (history.isNotEmpty()) {
                QpGroup {
                    item {
                        QpRow(
                            title = stringResource(R.string.generator_history_title),
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (showHistory) {
                                        TextButton(onClick = viewModel::clearHistory) {
                                            Text(stringResource(R.string.generator_history_clear), color = MaterialTheme.ext.danger)
                                        }
                                    }
                                    Text(
                                        if (showHistory) stringResource(R.string.action_hide) else "${history.size}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            },
                            onClick = { showHistory = !showHistory },
                        )
                    }
                    if (showHistory) {
                        history.forEach { entry ->
                            item {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (onUse != null) {
                                                onUse(entry.value)
                                                onDismiss()
                                            } else {
                                                viewModel.copyOutput(entry.value)
                                                if (!systemConfirmsCopy) toast(copiedMessage)
                                            }
                                        }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SecretValue(
                                        value = entry.value,
                                        revealed = false,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(onClick = {
                                        viewModel.copyOutput(entry.value)
                                        if (!systemConfirmsCopy) toast(copiedMessage)
                                    }) {
                                        Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.action_copy), tint = MaterialTheme.ext.textMed)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            if (onUse != null) {
                PrimaryButton(
                    text = stringResource(R.string.generator_use),
                    enabled = state.output.isNotEmpty(),
                    onClick = { viewModel.recordUsed(state.output); onUse(state.output); onDismiss() },
                )
            } else {
                PrimaryButton(
                    text = stringResource(R.string.action_copy),
                    icon = Icons.Filled.ContentCopy,
                    enabled = state.output.isNotEmpty(),
                    onClick = { viewModel.copyOutput(); if (!systemConfirmsCopy) toast(copiedMessage) },
                )
            }
            SecondaryButton(text = stringResource(R.string.action_close), onClick = onDismiss)
            Spacer(Modifier.width(1.dp))
        }
    }
}
