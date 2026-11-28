package com.liliumapps.tesselpass.security

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.util.AttachmentCache
import com.liliumapps.tesselpass.util.ScanHandoff
import com.liliumapps.tesselpass.util.SecureClipboard
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates auto-locking. The activity reports foreground/background transitions; when the
 * app has been backgrounded longer than the configured timeout, the vault locks and its
 * in-memory contents are cleared. The timeout is read from [SettingsRepository] at the moment
 * of backgrounding, so it always reflects the current preference.
 *
 * The countdown runs on an application-scoped [Dispatchers.Default] scope (not the Activity's
 * main-thread scope) so the timer keeps ticking while the app is backgrounded and isn't
 * starved by a paused main looper.
 */
@Singleton
class LockManager @Inject constructor(
    private val crypto: VaultCrypto,
    private val repository: VaultRepository,
    private val settingsRepository: SettingsRepository,
    private val clipboard: SecureClipboard,
    private val attachments: AttachmentCache,
    private val scanHandoff: ScanHandoff,
    private val singleTap: com.liliumapps.tesselpass.credentials.SingleTapUnlock,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Accessed from the main thread (lifecycle callbacks) and the Default dispatcher (the
    // countdown coroutine calling lockNow). @Volatile + synchronized keeps writes visible and
    // the cancel/assign atomic so a returning-to-foreground never races a pending lock.
    @Volatile private var backgroundJob: Job? = null
    private val lock = Any()

    /** Called when the app goes to background. Schedules a lock per the configured timeout. */
    fun onBackground() = synchronized(lock) {
        backgroundJob?.cancel()
        if (!crypto.isUnlocked) return
        backgroundJob = scope.launch {
            val timeout = settingsRepository.settings.first().autoLockSeconds
            if (timeout <= 0) {
                lockNow()
            } else {
                delay(timeout * 1000L)
                lockNow()
            }
        }
    }

    /** Called when the app returns to foreground; cancels any pending lock. */
    fun onForeground() = synchronized(lock) {
        backgroundJob?.cancel()
        backgroundJob = null
    }

    fun lockNow() = synchronized(lock) {
        backgroundJob?.cancel()
        backgroundJob = null
        crypto.lock()
        repository.clear()
        clipboard.clearSensitive()
        attachments.clear()
        scanHandoff.clear()
        singleTap.clear()
    }
}
