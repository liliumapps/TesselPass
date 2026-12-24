package com.liliumapps.tesselpass.security

import android.os.SystemClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Enforces brute-force protection on the master password.
 *
 * The counter and lockout window are persisted by [VaultKeyStore], so a failed-attempt streak
 * (and the escalating cool-down from [AppLockPolicy]) survives the process being killed between
 * guesses — a determined attacker can't reset the penalty just by relaunching the app.
 *
 * When the user opts into "erase after N failed attempts", reaching the threshold triggers a
 * full local wipe: the KDBX vault file, cached secrets, and all key material are destroyed, returning
 * the app to its first-run state. There is no master password to recover, so this is safe and
 * final by design.
 */
@Singleton
class AppLockManager @Inject constructor(
    private val keyStore: VaultKeyStore,
    private val settingsRepository: SettingsRepository,
    private val repository: VaultRepository,
) {
    /** Snapshot of everything the unlock UI needs to render lockout + wipe warnings. */
    data class Status(
        val failedAttempts: Int,
        val lockoutStartedAt: Long,
        val eraseAfter: Int,
        val lockoutStartedElapsed: Long = 0L,
        val rebooted: Boolean = false,
    ) {
        fun remainingLockMs(now: Long): Long =
            AppLockPolicy.remainingLockMs(failedAttempts, lockoutStartedAt, now, lockoutStartedElapsed, SystemClock.elapsedRealtime(), rebooted)

        fun isLocked(now: Long): Boolean = remainingLockMs(now) > 0L

        /** Attempts left before the destructive wipe, or null when the wipe is disabled. */
        val attemptsUntilWipe: Int?
            get() = AppLockPolicy.attemptsUntilWipe(failedAttempts, eraseAfter)
    }

    /** Returned by [beginAttempt] so [cancelAttempt] can undo only that attempt atomically. */
    data class AttemptToken(val before: VaultKeyStore.LockState, val recordedAt: Long)

    val status: Flow<Status> =
        combine(keyStore.lockState, settingsRepository.settings) { lock, settings ->
            Status(lock.failedAttempts, lock.lockoutStartedAt, settings.eraseAfterFailedAttempts, lock.lockoutStartedElapsed, lock.rebooted)
        }

    /** Outcome of recording a wrong-password attempt. */
    sealed interface FailureOutcome {
        /** Normal wrong-password; [lockedForMs] > 0 means a cool-down is now in effect. */
        data class Recorded(val failedAttempts: Int, val lockedForMs: Long, val attemptsUntilWipe: Int?) : FailureOutcome
        /** The failure crossed the erase threshold and the vault was destroyed. */
        data object Wiped : FailureOutcome
    }

    suspend fun currentStatus(): Status {
        val lock = keyStore.readLockState()
        val eraseAfter = settingsRepository.settings.first().eraseAfterFailedAttempts
        return Status(lock.failedAttempts, lock.lockoutStartedAt, eraseAfter, lock.lockoutStartedElapsed, lock.rebooted)
    }

    /** True if a cool-down is currently in effect. */
    suspend fun remainingLockMs(now: Long): Long = currentStatus().remainingLockMs(now)

    /**
     * Count an unlock attempt before checking the password, so a guess can't go uncounted when
     * the check is cancelled or the app is killed before it ends. [recordSuccess] clears it, and
     * [cancelAttempt] with the returned token undoes it when the password couldn't be checked.
     */
    suspend fun beginAttempt(now: Long): AttemptToken {
        val before = keyStore.readLockState()
        keyStore.recordFailedAttempt(now)
        return AttemptToken(before, now)
    }

    /** The attempt never checked the password (a file or key error): don't count it. */
    suspend fun cancelAttempt(token: AttemptToken) {
        keyStore.cancelFailedAttempt(token.before, token.recordedAt)
    }

    /**
     * The attempt counted by [beginAttempt] failed. May trigger a destructive wipe if the user
     * enabled it.
     */
    suspend fun recordFailure(): FailureOutcome {
        val newState = keyStore.readLockState()
        val eraseAfter = settingsRepository.settings.first().eraseAfterFailedAttempts
        if (AppLockPolicy.shouldWipe(newState.failedAttempts, eraseAfter)) {
            eraseVault()
            return FailureOutcome.Wiped
        }
        return FailureOutcome.Recorded(
            failedAttempts = newState.failedAttempts,
            lockedForMs = AppLockPolicy.lockoutDurationMs(newState.failedAttempts),
            attemptsUntilWipe = AppLockPolicy.attemptsUntilWipe(newState.failedAttempts, eraseAfter),
        )
    }

    /** Clear the counter after a successful unlock. */
    suspend fun recordSuccess() {
        keyStore.resetFailedAttempts()
    }

    /**
     * Irreversibly destroy the selected vault: its app-storage KDBX file (a user-chosen file
     * is only forgotten), cached plaintext and its biometric key.
     */
    suspend fun eraseVault() {
        // Removes the selected vault, its biometric key and its lockout state; other vaults stay.
        repository.wipeAll()
    }
}
