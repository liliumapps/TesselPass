package com.liliumapps.tesselpass.autofill

import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Logins Android asked to save, held in memory keyed by an opaque per-request token between
 * [TesselPassAutofillService] / [com.liliumapps.tesselpass.credentials.CredentialActivity] and
 * [SaveScreen], so passwords never travel in an Intent and concurrent save requests don't
 * overwrite each other. Cleared whenever the vault locks ([com.liliumapps.tesselpass.security.LockManager]).
 */
@Singleton
class AutofillHandoff @Inject constructor() {

    data class PendingSave(
        val username: String,
        val password: String,
        /** The app the login was typed into. */
        val packageName: String,
        /** The website, only when a trusted browser reported it. */
        val webDomain: String?,
        /** System-supplied signing certificate digest when available (e.g. Credential Manager). */
        val signature: String? = null,
    )

    private val entries = LinkedHashMap<String, PendingSave>()
    private val random = SecureRandom()

    @Synchronized
    fun put(save: PendingSave): String {
        while (entries.size >= MAX_ENTRIES) {
            val oldest = entries.keys.firstOrNull() ?: break
            entries.remove(oldest)
        }
        val token = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        entries[token] = save
        return token
    }

    @Synchronized
    fun peek(token: String?): PendingSave? =
        if (token != null) entries[token] else entries.values.lastOrNull()

    @Synchronized
    fun remove(token: String?) {
        if (token != null) entries.remove(token)
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    private companion object {
        const val MAX_ENTRIES = 8
    }
}
