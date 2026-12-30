package com.liliumapps.tesselpass.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.data.kdbx.UnsupportedKdfException
import com.liliumapps.tesselpass.ui.resolve
import com.liliumapps.tesselpass.data.kdbx.DatabaseCipher
import com.liliumapps.tesselpass.data.kdbx.DatabaseKdfKind
import com.liliumapps.tesselpass.data.kdbx.DatabaseSettings
import com.liliumapps.tesselpass.data.kdbx.DatabaseSettingsSnapshot
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import com.liliumapps.tesselpass.ui.design.QpSwitchRow
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.theme.ext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Edit KDBX encryption, key derivation, compression, recycle bin, history limits, default
 * username, and database description.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DatabaseSettingsSheet(
    initial: DatabaseSettingsSnapshot,
    usesYubiKey: Boolean,
    readOnly: Boolean,
    onSave: (DatabaseSettingsSnapshot) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var cipher by remember(initial) { mutableStateOf(initial.cipher) }
    var kdfKind by remember(initial) { mutableStateOf(initial.kdfKind) }
    var memoryText by remember(initial) { mutableStateOf(initial.argon2MemoryMib.toString()) }
    var iterText by remember(initial) { mutableStateOf(initial.argon2Iterations.toString()) }
    var parallelText by remember(initial) { mutableStateOf(initial.argon2Parallelism.toString()) }
    var roundsText by remember(initial) { mutableStateOf(initial.aesRounds.toString()) }
    var compressed by remember(initial) { mutableStateOf(initial.compressed) }
    var recycleBin by remember(initial) { mutableStateOf(initial.recycleBinEnabled) }
    var histItemsText by remember(initial) { mutableStateOf(initial.historyMaxItems.toString()) }
    var histSizeText by remember(initial) { mutableStateOf(initial.historyMaxSizeMb.toString()) }
    var defaultUser by remember(initial) { mutableStateOf(initial.defaultUsername) }
    var description by remember(initial) { mutableStateOf(initial.description) }
    var benchMs by remember { mutableStateOf<Long?>(null) }
    var benching by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val resources = LocalContext.current.resources

    /** Fields that aren't shown for the chosen key derivation keep their saved value. */
    val argon2 = kdfKind != DatabaseKdfKind.AES_KDF
    fun numbersValid(): Boolean =
        histItemsText.toIntOrNull() != null && (histSizeText.toIntOrNull()?.let { it <= DatabaseSettings.MAX_HISTORY_MB } == true) &&
            (!initial.isVer4 || if (argon2) {
                memoryText.toIntOrNull() != null && iterText.toLongOrNull() != null && parallelText.toIntOrNull() != null
            } else {
                roundsText.toLongOrNull() != null
            })

    fun describe(e: Throwable): String? = if (e is UnsupportedKdfException) resources.resolve(e.text) else e.message

    fun buildSnapshot(): DatabaseSettingsSnapshot = initial.copy(
        cipher = cipher,
        kdfKind = kdfKind,
        argon2MemoryMib = memoryText.toIntOrNull() ?: initial.argon2MemoryMib,
        argon2Iterations = iterText.toLongOrNull() ?: initial.argon2Iterations,
        argon2Parallelism = parallelText.toIntOrNull() ?: initial.argon2Parallelism,
        aesRounds = roundsText.toLongOrNull() ?: initial.aesRounds,
        compressed = compressed,
        recycleBinEnabled = recycleBin,
        historyMaxItems = histItemsText.toIntOrNull() ?: initial.historyMaxItems,
        historyMaxSizeMb = histSizeText.toIntOrNull() ?: initial.historyMaxSizeMb,
        defaultUsername = defaultUser,
        description = description,
    )

    val canEditKdf = initial.isVer4 && !usesYubiKey && !readOnly

    QpModalSheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.db_settings_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            Text(
                initial.formatVersion,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.ext.textMed,
                modifier = Modifier.padding(horizontal = 6.dp),
            )

            if (initial.isVer4) {
                Text(stringResource(R.string.db_settings_cipher), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.ext.textMed, modifier = Modifier.padding(horizontal = 6.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    DatabaseCipher.entries.forEachIndexed { idx, c ->
                        SegmentedButton(
                            selected = cipher == c,
                            onClick = { if (!readOnly) cipher = c },
                            enabled = !readOnly,
                            shape = SegmentedButtonDefaults.itemShape(idx, DatabaseCipher.entries.size),
                        ) { Text(if (c == DatabaseCipher.AES_256) "AES-256" else "ChaCha20") } // l10n-ok: cipher names
                    }
                }

                Text(stringResource(R.string.db_settings_kdf), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.ext.textMed, modifier = Modifier.padding(horizontal = 6.dp))
                if (usesYubiKey) {
                    InfoNote(stringResource(R.string.db_settings_kdf_yubikey_note), tone = BadgeTone.Accent)
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    DatabaseKdfKind.entries.forEachIndexed { idx, kind ->
                        SegmentedButton(
                            selected = kdfKind == kind,
                            onClick = { if (canEditKdf) { kdfKind = kind; benchMs = null; error = null } },
                            enabled = canEditKdf,
                            shape = SegmentedButtonDefaults.itemShape(idx, DatabaseKdfKind.entries.size),
                        ) {
                            Text(
                                when (kind) {
                                    DatabaseKdfKind.ARGON2ID -> "Argon2id" // l10n-ok: KDF algorithm name
                                    DatabaseKdfKind.ARGON2D -> "Argon2d" // l10n-ok: KDF algorithm name
                                    DatabaseKdfKind.AES_KDF -> "AES-KDF" // l10n-ok: KDF algorithm name
                                },
                            )
                        }
                    }
                }

                if (kdfKind == DatabaseKdfKind.AES_KDF) {
                    QpTextField(
                        value = roundsText,
                        onValueChange = { roundsText = it.filter(Char::isDigit); benchMs = null; error = null },
                        label = stringResource(R.string.db_settings_aes_rounds),
                        enabled = canEditKdf,
                        keyboardType = KeyboardType.Number,
                    )
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QpTextField(
                            value = memoryText,
                            onValueChange = { memoryText = it.filter(Char::isDigit); benchMs = null; error = null },
                            label = stringResource(R.string.db_settings_memory_mib),
                            enabled = canEditKdf,
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier.weight(1f),
                        )
                        QpTextField(
                            value = iterText,
                            onValueChange = { iterText = it.filter(Char::isDigit); benchMs = null; error = null },
                            label = stringResource(R.string.db_settings_iterations),
                            enabled = canEditKdf,
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier.weight(1f),
                        )
                        QpTextField(
                            value = parallelText,
                            onValueChange = { parallelText = it.filter(Char::isDigit); benchMs = null; error = null },
                            label = stringResource(R.string.db_settings_parallelism),
                            enabled = canEditKdf,
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (numbersValid() && DatabaseSettings.isWeak(buildSnapshot())) {
                    InfoNote(stringResource(R.string.db_settings_kdf_weak), tone = BadgeTone.Warn)
                }
                if (canEditKdf) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            benchMs?.let { stringResource(R.string.db_settings_benchmark_result, it) } ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.ext.textMed,
                        )
                        TextButton(
                            enabled = !benching,
                            onClick = {
                                if (!numbersValid()) {
                                    error = resources.getString(R.string.db_settings_number_invalid)
                                    return@TextButton
                                }
                                benching = true
                                error = null
                                val snap = buildSnapshot()
                                scope.launch {
                                    try {
                                        benchMs = withContext(Dispatchers.Default) { DatabaseSettings.benchmarkMillis(snap) }
                                    } catch (e: Exception) {
                                        error = describe(e)
                                    } catch (_: OutOfMemoryError) {
                                        error = resources.getString(R.string.db_settings_out_of_memory)
                                    } finally {
                                        benching = false
                                    }
                                }
                            },
                        ) { Text(stringResource(if (benching) R.string.db_settings_benchmarking else R.string.db_settings_benchmark)) }
                    }
                }
            }

            QpGroup {
                if (initial.isVer4) {
                    item {
                        QpSwitchRow(
                            title = stringResource(R.string.db_settings_compression),
                            subtitle = stringResource(R.string.db_settings_compression_subtitle),
                            checked = compressed,
                            enabled = !readOnly,
                            onCheckedChange = { compressed = it },
                        )
                    }
                }
                item {
                    QpSwitchRow(
                        title = stringResource(R.string.db_settings_recycle_bin),
                        subtitle = stringResource(R.string.db_settings_recycle_bin_subtitle),
                        checked = recycleBin,
                        enabled = !readOnly,
                        onCheckedChange = { recycleBin = it },
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QpTextField(
                    value = histItemsText,
                    onValueChange = { histItemsText = it.filter { ch -> ch.isDigit() || ch == '-' } },
                    label = stringResource(R.string.db_settings_history_items),
                    enabled = !readOnly,
                    keyboardType = KeyboardType.Number,
                    modifier = Modifier.weight(1f),
                )
                QpTextField(
                    value = histSizeText,
                    onValueChange = { histSizeText = it.filter { ch -> ch.isDigit() || ch == '-' } },
                    label = stringResource(R.string.db_settings_history_size_mb),
                    enabled = !readOnly,
                    keyboardType = KeyboardType.Number,
                    modifier = Modifier.weight(1f),
                )
            }

            QpTextField(
                value = defaultUser,
                onValueChange = { defaultUser = it },
                label = stringResource(R.string.db_settings_default_user),
                enabled = !readOnly,
            )
            QpTextField(
                value = description,
                onValueChange = { description = it },
                label = stringResource(R.string.db_settings_description),
                enabled = !readOnly,
                singleLine = false,
                minLines = 2,
            )

            error?.let { InfoNote(it, tone = BadgeTone.Danger) }
            if (!readOnly) {
                PrimaryButton(
                    text = stringResource(R.string.action_save),
                    onClick = {
                        if (!numbersValid()) {
                            error = resources.getString(R.string.db_settings_number_invalid)
                            return@PrimaryButton
                        }
                        val snap = buildSnapshot()
                        val check = if (canEditKdf && DatabaseSettings.kdfChanged(initial, snap)) runCatching { DatabaseSettings.buildKdf(snap) } else Result.success(Unit)
                        check.onSuccess { onSave(snap) }.onFailure { error = describe(it) }
                    },
                )
            }
        }
    }
}
