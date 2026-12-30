package com.liliumapps.tesselpass.ui.screens.generator

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.security.GeneratorHistory
import com.liliumapps.tesselpass.security.PasswordGenerator
import com.liliumapps.tesselpass.security.PasswordStrength
import com.liliumapps.tesselpass.util.SecureClipboard
import javax.inject.Inject

enum class GenMode { PASSWORD, PASSPHRASE, PATTERN }

data class GeneratorUiState(
    val mode: GenMode = GenMode.PASSWORD,
    val output: String = "",
    val strength: PasswordStrength.Result = PasswordStrength.evaluate(""),
    // Password options
    val length: Int = 20,
    val useLower: Boolean = true,
    val useUpper: Boolean = true,
    val useDigits: Boolean = true,
    val useSymbols: Boolean = true,
    val avoidAmbiguous: Boolean = false,
    val excludedChars: String = "",
    val customSymbols: String = "",
    // Passphrase options
    val wordCount: Int = 6,
    val separator: String = "-",
    val capitalize: Boolean = true,
    val includeNumber: Boolean = true,
    // Pattern options
    val pattern: String = PasswordGenerator.DEFAULT_PATTERN,
)

@HiltViewModel
class GeneratorViewModel @Inject constructor(
    private val clipboard: SecureClipboard,
    private val generatorHistory: GeneratorHistory,
    settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(GeneratorUiState())
    val state: StateFlow<GeneratorUiState> = _state.asStateFlow()

    val history: StateFlow<List<GeneratorHistory.Entry>> = generatorHistory.entries

    private var clipboardClearSeconds = 30

    init {
        regenerate()
        viewModelScope.launch {
            settingsRepository.settings.collect {
                clipboardClearSeconds = it.clipboardClearSeconds
            }
        }
    }

    fun regenerate() {
        val s = _state.value
        val output = when (s.mode) {
            GenMode.PASSWORD -> PasswordGenerator.generate(
                PasswordGenerator.Options(
                    length = s.length,
                    useLower = s.useLower,
                    useUpper = s.useUpper,
                    useDigits = s.useDigits,
                    useSymbols = s.useSymbols,
                    avoidAmbiguous = s.avoidAmbiguous,
                    excludedChars = s.excludedChars,
                    customSymbols = s.customSymbols.ifEmpty { null },
                ),
            )
            GenMode.PASSPHRASE -> PasswordGenerator.generatePassphrase(
                PasswordGenerator.PassphraseOptions(
                    wordCount = s.wordCount,
                    separator = s.separator,
                    capitalize = s.capitalize,
                    includeNumber = s.includeNumber,
                ),
            )
            GenMode.PATTERN -> PasswordGenerator.generatePattern(
                pattern = s.pattern,
                excludedChars = s.excludedChars,
                customSymbols = s.customSymbols.ifEmpty { null },
                avoidAmbiguous = s.avoidAmbiguous,
            )
        }
        val strength = when (s.mode) {
            GenMode.PASSWORD, GenMode.PATTERN -> PasswordStrength.evaluate(output)
            GenMode.PASSPHRASE -> PasswordStrength.fromKnownEntropy(
                PasswordGenerator.passphraseEntropyBits(
                    PasswordGenerator.PassphraseOptions(
                        wordCount = s.wordCount,
                        separator = s.separator,
                        capitalize = s.capitalize,
                        includeNumber = s.includeNumber,
                    ),
                ),
            )
        }
        _state.value = s.copy(output = output, strength = strength)
    }

    fun setMode(mode: GenMode) { _state.value = _state.value.copy(mode = mode); regenerate() }
    fun setLength(v: Int) { _state.value = _state.value.copy(length = v); regenerate() }
    fun setLower(v: Boolean) { updateEnsuringOne { copy(useLower = v) } }
    fun setUpper(v: Boolean) { updateEnsuringOne { copy(useUpper = v) } }
    fun setDigits(v: Boolean) { updateEnsuringOne { copy(useDigits = v) } }
    fun setSymbols(v: Boolean) { updateEnsuringOne { copy(useSymbols = v) } }
    fun setAvoidAmbiguous(v: Boolean) { _state.value = _state.value.copy(avoidAmbiguous = v); regenerate() }
    fun setExcludedChars(v: String) { _state.value = _state.value.copy(excludedChars = v); regenerate() }
    fun setCustomSymbols(v: String) { _state.value = _state.value.copy(customSymbols = v); regenerate() }
    fun setWordCount(v: Int) { _state.value = _state.value.copy(wordCount = v); regenerate() }
    fun setSeparator(v: String) { _state.value = _state.value.copy(separator = v); regenerate() }
    fun setCapitalize(v: Boolean) { _state.value = _state.value.copy(capitalize = v); regenerate() }
    fun setIncludeNumber(v: Boolean) { _state.value = _state.value.copy(includeNumber = v); regenerate() }
    fun setPattern(v: String) { _state.value = _state.value.copy(pattern = v); regenerate() }

    private fun updateEnsuringOne(block: GeneratorUiState.() -> GeneratorUiState) {
        val next = _state.value.block()
        // Guarantee at least one character class stays enabled.
        if (!next.useLower && !next.useUpper && !next.useDigits && !next.useSymbols) return
        _state.value = next
        regenerate()
    }

    fun recordUsed(value: String = _state.value.output) {
        generatorHistory.record(value)
    }

    fun copyOutput(value: String = _state.value.output) {
        if (value.isBlank()) return
        generatorHistory.record(value)
        clipboard.copy(
            value,
            sensitive = true,
            clearAfterSeconds = clipboardClearSeconds,
        )
    }

    fun clearHistory() {
        generatorHistory.clear()
    }
}
