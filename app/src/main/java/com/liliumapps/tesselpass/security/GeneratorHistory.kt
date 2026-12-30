package com.liliumapps.tesselpass.security

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-memory session history of recently generated passwords/passphrases (never persisted to disk).
 * Capped at [MAX_ENTRIES] and cleared immediately whenever the vault locks ([LockManager]).
 */
@Singleton
class GeneratorHistory @Inject constructor() {

    data class Entry(
        val value: String,
        val createdAt: Long,
    )

    private val lock = Any()
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    fun record(value: String, nowMillis: Long = System.currentTimeMillis()) {
        if (value.isBlank()) return
        synchronized(lock) {
            val filtered = _entries.value.filterNot { it.value == value }
            _entries.value = (listOf(Entry(value, nowMillis)) + filtered).take(MAX_ENTRIES)
        }
    }

    fun clear() {
        synchronized(lock) {
            _entries.value = emptyList()
        }
    }

    companion object {
        const val MAX_ENTRIES = 15
    }
}
