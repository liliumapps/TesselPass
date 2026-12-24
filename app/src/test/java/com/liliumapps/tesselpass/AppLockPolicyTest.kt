package com.liliumapps.tesselpass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.security.AppLockPolicy

class AppLockPolicyTest {

    @Test
    fun noLockoutWithinFreeAttempts() {
        for (n in 0..AppLockPolicy.FREE_ATTEMPTS) {
            assertEquals("attempt $n should be free", 0L, AppLockPolicy.lockoutDurationMs(n))
        }
    }

    @Test
    fun lockoutEscalatesThenCaps() {
        assertEquals(15_000L, AppLockPolicy.lockoutDurationMs(5))
        assertEquals(30_000L, AppLockPolicy.lockoutDurationMs(6))
        assertEquals(60_000L, AppLockPolicy.lockoutDurationMs(7))
        assertEquals(120_000L, AppLockPolicy.lockoutDurationMs(8))
        assertEquals(300_000L, AppLockPolicy.lockoutDurationMs(9))
        assertEquals(900_000L, AppLockPolicy.lockoutDurationMs(10))
        // Cap holds for arbitrarily many further failures.
        assertEquals(900_000L, AppLockPolicy.lockoutDurationMs(11))
        assertEquals(900_000L, AppLockPolicy.lockoutDurationMs(50))
    }

    @Test
    fun remainingCountsDownAndClampsAtZero() {
        val start = 1_000_000L
        // 5th failure => 15s lockout.
        assertEquals(15_000L, AppLockPolicy.remainingLockMs(5, start, start))
        assertEquals(5_000L, AppLockPolicy.remainingLockMs(5, start, start + 10_000L))
        assertEquals(0L, AppLockPolicy.remainingLockMs(5, start, start + 15_000L))
        assertEquals(0L, AppLockPolicy.remainingLockMs(5, start, start + 999_999L))
    }

    @Test
    fun backwardsClockJumpDoesNotExtendBeyondDuration() {
        val start = 1_000_000L
        // now < start (user moved the clock back) => full duration still pending, never more.
        val remaining = AppLockPolicy.remainingLockMs(5, start, start - 60_000L)
        assertEquals(15_000L, remaining)
    }

    @Test
    fun isLockedTracksRemaining() {
        val start = 500_000L
        assertTrue(AppLockPolicy.isLocked(5, start, start + 1_000L))
        assertFalse(AppLockPolicy.isLocked(5, start, start + 15_000L))
        assertFalse(AppLockPolicy.isLocked(3, start, start)) // within free attempts
    }

    @Test
    fun wipeDisabledByDefault() {
        assertNull(AppLockPolicy.attemptsUntilWipe(9, 0))
        assertFalse(AppLockPolicy.shouldWipe(100, 0))
    }

    @Test
    fun wipeCountsDownAndFires() {
        assertEquals(3, AppLockPolicy.attemptsUntilWipe(7, 10))
        assertEquals(0, AppLockPolicy.attemptsUntilWipe(10, 10))
        assertEquals(0, AppLockPolicy.attemptsUntilWipe(12, 10)) // never negative
        assertFalse(AppLockPolicy.shouldWipe(9, 10))
        assertTrue(AppLockPolicy.shouldWipe(10, 10))
        assertTrue(AppLockPolicy.shouldWipe(11, 10))
    }

    @Test
    fun movingTheClockForwardDoesNotEndALockout() {
        val attempts = AppLockPolicy.FREE_ATTEMPTS + 1
        val duration = AppLockPolicy.lockoutDurationMs(attempts)
        // Wall clock moved a day ahead, but only one second has really passed.
        val remaining = AppLockPolicy.remainingLockMs(attempts, lockoutStartedAt = 1_000L, now = 86_400_000L, startedElapsed = 5_000L, nowElapsed = 6_000L)
        assertEquals(duration - 1_000L, remaining)
    }

    @Test
    fun withoutElapsedTimeTheWallClockDecides() {
        val attempts = AppLockPolicy.FREE_ATTEMPTS + 1
        assertEquals(0L, AppLockPolicy.remainingLockMs(attempts, lockoutStartedAt = 1_000L, now = 86_400_000L))
    }

    @Test
    fun rebootAndAdvancingWallClockDoesNotBypassCooldown() {
        val attempts = AppLockPolicy.FREE_ATTEMPTS + 1
        val duration = AppLockPolicy.lockoutDurationMs(attempts)
        // Device rebooted and wall clock jumped a day ahead, but only 2s have elapsed since boot.
        val remaining = AppLockPolicy.remainingLockMs(
            failedAttempts = attempts,
            lockoutStartedAt = 1_000L,
            now = 86_400_000L,
            startedElapsed = 0L,
            nowElapsed = 2_000L,
            rebooted = true,
        )
        assertEquals(duration - 2_000L, remaining)
    }
}
