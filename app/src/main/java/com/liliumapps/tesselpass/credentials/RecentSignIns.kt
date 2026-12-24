package com.liliumapps.tesselpass.credentials

import android.os.SystemClock
import com.liliumapps.tesselpass.autofill.AutofillMatcher
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Remembers logins Tessel Pass recently filled or returned during the current unlocked session,
 * so WebAuthn conditional create ([TesselPassCredentialEventsService]) only silently upgrades an
 * account that actually just signed in with a password. Held in memory only and cleared on lock.
 */
@Singleton
class RecentSignIns @Inject constructor() {

    private data class Record(
        val host: String?,
        val packageName: String?,
        val signature: String?,
        val username: String,
        val atElapsedMs: Long,
    )

    private val records = ArrayDeque<Record>()

    @Synchronized
    fun recordWeb(host: String, username: String, nowElapsedMs: Long = SystemClock.elapsedRealtime()) {
        val cleanHost = AutofillMatcher.normalizeHost(host) ?: return
        val cleanUser = username.trim()
        if (cleanUser.isEmpty()) return
        pruneLocked(nowElapsedMs)
        records.addLast(Record(host = cleanHost, packageName = null, signature = null, username = cleanUser, atElapsedMs = nowElapsedMs))
        trimSizeLocked()
    }

    @Synchronized
    fun recordApp(packageName: String, signature: String?, username: String, nowElapsedMs: Long = SystemClock.elapsedRealtime()) {
        val cleanUser = username.trim()
        if (packageName.isBlank() || cleanUser.isEmpty()) return
        pruneLocked(nowElapsedMs)
        records.addLast(Record(host = null, packageName = packageName, signature = signature, username = cleanUser, atElapsedMs = nowElapsedMs))
        trimSizeLocked()
    }

    @Synchronized
    fun wasUsedRecently(
        caller: PasskeyCaller,
        rpId: String,
        username: String,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
    ): Boolean {
        val cleanUser = username.trim()
        if (cleanUser.isEmpty()) return false
        pruneLocked(nowElapsedMs)
        val normalizedRp = rpId.lowercase()
        return records.any { rec ->
            if (!rec.username.equals(cleanUser, ignoreCase = true)) return@any false
            when (caller) {
                is PasskeyCaller.Browser -> rec.host != null && (rec.host == normalizedRp || rec.host.endsWith(".$normalizedRp"))
                is PasskeyCaller.App -> rec.packageName == caller.packageName &&
                    rec.signature != null && rec.signature.equals(caller.signature, ignoreCase = true)
            }
        }
    }

    @Synchronized
    fun clear() {
        records.clear()
    }

    private fun pruneLocked(nowElapsedMs: Long) {
        while (records.isNotEmpty()) {
            val age = nowElapsedMs - records.first().atElapsedMs
            if (age < 0L || age > WINDOW_MS) records.removeFirst() else break
        }
    }

    private fun trimSizeLocked() {
        while (records.size > MAX_RECORDS) records.removeFirst()
    }

    companion object {
        const val WINDOW_MS = 5 * 60 * 1000L
        private const val MAX_RECORDS = 32
    }
}
