package com.liliumapps.tesselpass.security

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.autofill.AutofillHandoff
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.AppSettings
import com.liliumapps.tesselpass.util.AttachmentCache
import com.liliumapps.tesselpass.util.QuickCopyNotification
import com.liliumapps.tesselpass.util.ScanHandoff
import com.liliumapps.tesselpass.util.SecureClipboard
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates auto-locking across all Tessel Pass activities and screen-off events.
 *
 * Settings (`autoLockSeconds`, `lockOnScreenOff`) are cached eagerly in memory so immediate lock
 * (`autoLockSeconds <= 0`), deadline recording, and `ACTION_SCREEN_OFF` all execute synchronously
 * without racing DataStore or Doze sleep.
 *
 * Activities report [onActivityStarted] / [onActivityStopped] (ignoring configuration changes such
 * as rotation), so switching between two Tessel Pass activities doesn't trigger a spurious lock
 * when `old.onStop()` fires after `new.onStart()`.
 */
@Singleton
class LockManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val crypto: VaultCrypto,
    private val repository: VaultRepository,
    private val settingsRepository: SettingsRepository,
    private val clipboard: SecureClipboard,
    private val quickCopy: QuickCopyNotification,
    private val generatorHistory: GeneratorHistory,
    private val attachments: AttachmentCache,
    private val scanHandoff: ScanHandoff,
    private val singleTap: com.liliumapps.tesselpass.credentials.SingleTapUnlock,
    private val autofillHandoff: AutofillHandoff,
    private val recentSignIns: com.liliumapps.tesselpass.credentials.RecentSignIns,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val lock = Any()
    private var backgroundJob: Job? = null
    private var lockDeadline: Long? = null
    private var startedActivities = 0

    @Volatile private var autoLockSeconds: Int = AppSettings().autoLockSeconds
    @Volatile private var lockOnScreenOff: Boolean = AppSettings().lockOnScreenOff

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF && lockOnScreenOff && crypto.isUnlocked) {
                lockNow()
            }
        }
    }

    init {
        scope.launch {
            settingsRepository.settings.collect { settings ->
                autoLockSeconds = settings.autoLockSeconds
                lockOnScreenOff = settings.lockOnScreenOff
            }
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                screenOffReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
    }

    /** Called by each Tessel Pass activity in `onStart()`. */
    fun onActivityStarted() = synchronized(lock) {
        startedActivities++
        onForegroundLocked()
    }

    /** Called by each Tessel Pass activity in `onStop()`. Configuration changes never lock. */
    fun onActivityStopped(isChangingConfigurations: Boolean) = synchronized(lock) {
        startedActivities = (startedActivities - 1).coerceAtLeast(0)
        if (!isChangingConfigurations && startedActivities == 0) {
            onBackgroundLocked()
        }
    }

    /** Called when the app goes to background. Schedules a lock per the configured timeout. */
    fun onBackground() = synchronized(lock) {
        onBackgroundLocked()
    }

    /**
     * Called when the app returns to foreground. Locks if the timeout passed while the phone
     * slept; otherwise cancels the pending lock.
     */
    fun onForeground() = synchronized(lock) {
        onForegroundLocked()
    }

    private fun onBackgroundLocked() {
        backgroundJob?.cancel()
        backgroundJob = null
        lockDeadline = null
        if (!crypto.isUnlocked) return
        val timeout = autoLockSeconds
        if (timeout <= 0) {
            lockNowLocked()
            return
        }
        val delayMs = timeout * 1000L
        lockDeadline = SystemClock.elapsedRealtime() + delayMs
        lateinit var job: Job
        job = scope.launch {
            delay(delayMs)
            synchronized(lock) {
                if (backgroundJob === job) {
                    lockNowLocked()
                }
            }
        }
        backgroundJob = job
    }

    private fun onForegroundLocked() {
        clipboard.clearIfExpired()
        val deadline = lockDeadline
        if (deadline != null && SystemClock.elapsedRealtime() >= deadline) {
            lockNowLocked()
            return
        }
        backgroundJob?.cancel()
        backgroundJob = null
        lockDeadline = null
    }

    fun lockNow() = synchronized(lock) {
        lockNowLocked()
    }

    private fun lockNowLocked() {
        backgroundJob?.cancel()
        backgroundJob = null
        lockDeadline = null
        crypto.lock()
        repository.clear()
        VaultDocument.clearSizeCache()
        clipboard.clearSensitive()
        quickCopy.clear()
        generatorHistory.clear()
        attachments.clear()
        scanHandoff.clear()
        singleTap.clear()
        autofillHandoff.clear()
        recentSignIns.clear()
        com.liliumapps.tesselpass.util.VaultTileService.requestRefresh(context)
    }
}
