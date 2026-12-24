package com.liliumapps.tesselpass.security

/**
 * Pure, side-effect-free brute-force lockout policy for the master password.
 *
 * The vault's only secret is the master password, and unlocking is a purely local operation,
 * so nothing outside the app rate-limits guessing. This policy imposes an escalating cool-down
 * once a run of failed attempts crosses [FREE_ATTEMPTS], turning an offline dictionary attack
 * into a wall-clock-bound one. It is intentionally free of Android/coroutine dependencies so it
 * can be exhaustively unit-tested; persistence and timing live in [AppLockManager].
 */
object AppLockPolicy {

    /** Consecutive failures allowed before any delay kicks in. */
    const val FREE_ATTEMPTS = 4

    /**
     * Lockout duration (ms) that applies *after* the [failedAttempts]-th consecutive failure.
     * The first penalised failure (the 5th overall) yields the first tier, and each further
     * failure escalates up to the cap. Returns 0 while still within the free allowance.
     */
    fun lockoutDurationMs(failedAttempts: Int): Long {
        if (failedAttempts <= FREE_ATTEMPTS) return 0L
        // 5th→15s, 6th→30s, 7th→60s, 8th→2m, 9th→5m, 10th+→15m (capped).
        val tiers = longArrayOf(
            15_000L,
            30_000L,
            60_000L,
            120_000L,
            300_000L,
            900_000L,
        )
        val index = (failedAttempts - FREE_ATTEMPTS - 1).coerceAtMost(tiers.lastIndex)
        return tiers[index]
    }

    /**
     * Milliseconds still remaining on a lockout, given the moment it started ([lockoutStartedAt],
     * 0 if none) and how many failures have accrued. Clamped at 0. A clock that jumps backwards
     * (e.g. user changes the device time) can't extend the lockout beyond its nominal duration.
     *
     * With [startedElapsed] and [nowElapsed] (time since the phone started, which the device clock
     * doesn't move), the longer of the two is used, so moving the clock forward can't cut it short.
     * When [rebooted] is true (the lockout started on a previous boot), [nowElapsed] since boot
     * still bounds the cooldown so rebooting + advancing the wall clock cannot bypass it.
     */
    fun remainingLockMs(
        failedAttempts: Int,
        lockoutStartedAt: Long,
        now: Long,
        startedElapsed: Long = 0L,
        nowElapsed: Long = 0L,
        rebooted: Boolean = false,
    ): Long {
        val duration = lockoutDurationMs(failedAttempts)
        if (duration == 0L || lockoutStartedAt <= 0L) return 0L
        fun remaining(start: Long, at: Long): Long {
            // A backwards jump would make elapsed negative; treat the full duration as pending.
            val elapsed = (at - start).coerceAtLeast(0L)
            return (duration - elapsed).coerceAtLeast(0L)
        }
        val byClock = remaining(lockoutStartedAt, now)
        if (rebooted && nowElapsed >= 0L) {
            return maxOf(byClock, (duration - nowElapsed).coerceAtLeast(0L))
        }
        if (startedElapsed <= 0L || nowElapsed < startedElapsed) return byClock
        return maxOf(byClock, remaining(startedElapsed, nowElapsed))
    }

    fun isLocked(failedAttempts: Int, lockoutStartedAt: Long, now: Long): Boolean =
        remainingLockMs(failedAttempts, lockoutStartedAt, now) > 0L

    /**
     * Attempts remaining before the optional destructive wipe fires, or null when the wipe is
     * disabled ([eraseAfter] <= 0). Never negative.
     */
    fun attemptsUntilWipe(failedAttempts: Int, eraseAfter: Int): Int? {
        if (eraseAfter <= 0) return null
        return (eraseAfter - failedAttempts).coerceAtLeast(0)
    }

    /** Whether the vault should be erased now, i.e. the wipe threshold has been reached. */
    fun shouldWipe(failedAttempts: Int, eraseAfter: Int): Boolean =
        eraseAfter > 0 && failedAttempts >= eraseAfter
}
