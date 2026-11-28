package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.data.kdbx.KdbxChallenge
import com.liliumapps.tesselpass.security.yubikey.OtpStatus
import com.liliumapps.tesselpass.security.yubikey.SlotState
import com.liliumapps.tesselpass.security.yubikey.YubiKeyConnection
import com.liliumapps.tesselpass.security.yubikey.YubiKeyException
import com.liliumapps.tesselpass.security.yubikey.YubiKeySession
import com.liliumapps.tesselpass.ui.LocalizedException
import com.liliumapps.tesselpass.ui.UiText
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Waiting for a key, answering, caching and retrying, with fake connections. Test secrets only. */
class YubiKeySessionTest {

    private val secret = SoftYubiKey.KEEPASSXC_TEST_SECRET
    private val seed = ByteArray(32) { it.toByte() }
    private val expected = SoftYubiKey.respond(secret, KdbxChallenge.yubiKeyChallenge(seed))

    private class FakeKey(
        private val secret: ByteArray,
        override val kind: YubiKeyConnection.Kind = YubiKeyConnection.Kind.NFC,
        private val failures: MutableList<YubiKeyException.Reason> = mutableListOf(),
    ) : YubiKeyConnection {
        var asked = 0
        var slotsAsked = mutableListOf<Int>()
        override var isConnected = true
        override fun challengeResponse(slot: Int, challenge: ByteArray, onTouch: () -> Unit, isCancelled: () -> Boolean): ByteArray {
            asked++
            slotsAsked += slot
            failures.removeFirstOrNull()?.let { throw YubiKeyException(it, it.name) }
            return SoftYubiKey.respond(secret, challenge)
        }
        override fun slotStatus(): OtpStatus? = null
        override fun close() {
            isConnected = false
        }
    }

    @Test
    fun waitsForAKey_thenAnswers() = runBlocking {
        val session = YubiKeySession()
        val answer = async { session.respond(2, seed) }
        withTimeout(5_000) { session.state.first { it is YubiKeySession.State.Waiting } }
        val key = FakeKey(secret)
        session.offer(key)
        assertArrayEquals(expected, withTimeout(5_000) { answer.await() })
        assertEquals(listOf(2), key.slotsAsked)
        assertEquals(YubiKeySession.State.Read, session.state.value)
    }

    @Test
    fun keepsTheLastResponse_untilReset() = runBlocking {
        val session = YubiKeySession()
        val key = FakeKey(secret)
        session.offer(key)
        session.respond(2, seed)
        assertArrayEquals(expected, session.respond(2, seed))
        assertEquals(1, key.asked)
        // Another slot or seed asks the key again.
        session.respond(1, seed)
        assertEquals(2, key.asked)
        session.reset()
        assertEquals(YubiKeySession.State.Idle, session.state.value)
        assertTrue(!key.isConnected)
    }

    @Test
    fun keyThatLeaves_isAskedForAgain() = runBlocking {
        val session = YubiKeySession()
        val flaky = FakeKey(secret, failures = mutableListOf(YubiKeyException.Reason.DISCONNECTED))
        session.offer(flaky)
        val answer = async { session.respond(2, seed) }
        val waiting = withTimeout(5_000) { session.state.first { it is YubiKeySession.State.Waiting } } as YubiKeySession.State.Waiting
        assertTrue(waiting.again)
        session.offer(FakeKey(secret))
        assertArrayEquals(expected, withTimeout(5_000) { answer.await() })
    }

    @Test
    fun emptySlot_failsWithAMessage() = runBlocking {
        val session = YubiKeySession()
        session.offer(FakeKey(secret, failures = mutableListOf(YubiKeyException.Reason.EMPTY_SLOT)))
        val error = runCatching { session.respond(2, seed) }.exceptionOrNull()
        assertTrue(error is LocalizedException)
        assertTrue(session.state.value is YubiKeySession.State.Failed)
    }

    @Test
    fun cachedResponse_expires() = runBlocking {
        var now = 0L
        val session = YubiKeySession(clock = { now })
        val key = FakeKey(secret)
        session.offer(key)
        session.respond(2, seed)
        now += YubiKeySession.CACHE_MILLIS
        session.respond(2, seed)
        assertEquals(2, key.asked)
    }

    // ---- Slot status ------------------------------------------------------------------

    @Test
    fun describe_readsTheSlots_withoutAChallenge() = runBlocking {
        val session = YubiKeySession()
        val sim = SimulatedHidKey(mapOf(1 to SimSlot.Otp, 2 to SimSlot.ChallengeResponse(secret)))
        assertEquals(null, session.describe(waitForKey = false))
        session.offer(SoftUsbConnection(sim))
        val status = session.describe(waitForKey = false)!!
        assertEquals(SlotState.TOUCH_TRIGGERED, status.slot(1))
        assertEquals(2, status.autoPick)
        assertEquals(status, session.slotStatus.value)
        assertEquals(0, sim.challenges)
    }

    @Test
    fun aChallenge_alsoTellsTheSlots_andExplainsAnOtpSlot() = runBlocking {
        val session = YubiKeySession()
        // The phone's YubiKey 4: both slots touch-triggered.
        val sim = SimulatedHidKey(mapOf(1 to SimSlot.Otp, 2 to SimSlot.Otp), firmware = intArrayOf(4, 3, 7))
        session.offer(SoftUsbConnection(sim))
        val error = runCatching { session.respond(2, seed) }.exceptionOrNull() as LocalizedException
        assertEquals(R.string.yubikey_error_slot_otp, (error.text as UiText.Res).id)
        assertTrue(session.slotStatus.value!!.noneCanAnswer)
        assertEquals(0, sim.challenges)
    }

    @Test
    fun emptySlot_hasItsOwnMessage() = runBlocking {
        val session = YubiKeySession()
        session.offer(SoftNfcConnection(SimulatedApduKey(mapOf(1 to SimSlot.ChallengeResponse(secret)))))
        val error = runCatching { session.respond(2, seed) }.exceptionOrNull() as LocalizedException
        assertEquals(R.string.yubikey_error_empty_slot, (error.text as UiText.Res).id)
        assertEquals(listOf<Any>(2), (error.text as UiText.Res).args)
    }

    @Test
    fun otpTurnedOff_isShownWhileWaiting() = runBlocking {
        val session = YubiKeySession()
        val answer = async { runCatching { session.respond(2, seed) } }
        withTimeout(5_000) { session.state.first { it is YubiKeySession.State.Waiting } }
        session.setOtpOff(true)
        assertEquals(YubiKeySession.State.Waiting(again = false, otpOff = true), session.state.value)
        assertTrue(session.otpOff.value)
        session.setOtpOff(false)
        assertEquals(YubiKeySession.State.Waiting(), session.state.value)
        answer.cancel()
    }

    @Test
    fun otpTurnedOffOverNfc_failsWithTheReason() = runBlocking {
        val session = YubiKeySession()
        session.offer(SoftNfcConnection(SimulatedApduKey(mapOf(2 to SimSlot.ChallengeResponse(secret)), otpApplet = false)))
        val error = runCatching { session.respond(2, seed) }.exceptionOrNull() as LocalizedException
        assertEquals(R.string.yubikey_error_otp_off_nfc, (error.text as UiText.Res).id)
    }

    @Test
    fun nfcRefusals_areRetriedThreeTimes_thenFailWithTheCode() = runBlocking {
        val session = YubiKeySession()
        val offered = mutableListOf<SoftNfcConnection>()
        val answer = async { runCatching { session.respond(2, seed) } }
        // Present a key (that keeps answering 69 85) whenever the session waits for one.
        val presenter = launch {
            while (true) {
                if (session.waiting && !session.hasKey) {
                    SoftNfcConnection(SimulatedApduKey(mapOf(2 to secret), conditionsNotSatisfied = true)).also {
                        offered += it
                        session.offer(it)
                    }
                }
                delay(5)
            }
        }
        val error = withTimeout(5_000) { answer.await() }.exceptionOrNull() as LocalizedException
        presenter.cancel()
        assertEquals(YubiKeySession.MAX_REFUSALS, offered.size)
        val text = error.text as UiText.Res
        assertEquals(R.string.yubikey_error_refused, text.id)
        assertEquals(listOf<Any>("6985"), text.args)
        assertTrue(session.state.value is YubiKeySession.State.Failed)
    }

    // ---- Test key ---------------------------------------------------------------------

    private fun test(slots: Map<Int, SimSlot>, firmware: IntArray = intArrayOf(5, 4, 3)): Pair<YubiKeySession.KeyTest, SimulatedHidKey> = runBlocking {
        val challenges = mutableListOf<ByteArray>()
        val session = YubiKeySession(random = { bytes -> java.util.Random(7).nextBytes(bytes); challenges += bytes })
        val sim = SimulatedHidKey(slots, firmware)
        session.offer(SoftUsbConnection(sim))
        val result = session.testKey()
        // Throwaway challenges are zeroed afterwards, and nothing is cached for the vault's seed.
        assertTrue(challenges.all { c -> c.all { it == 0.toByte() } })
        result to sim
    }

    @Test
    fun testKey_works() {
        val (result, sim) = test(mapOf(1 to SimSlot.Otp, 2 to SimSlot.ChallengeResponse(secret)))
        assertEquals(YubiKeySession.SlotTest.HOLDS_OTP, result.slot1)
        assertEquals(YubiKeySession.SlotTest.WORKS, result.slot2)
        assertEquals("5.4.3", result.status!!.firmware)
        // Only the slot that might answer was challenged.
        assertEquals(1, sim.challenges)
    }

    @Test
    fun testKey_emptyAndOtp() {
        val (result, sim) = test(mapOf(1 to SimSlot.Otp, 2 to SimSlot.Empty), firmware = intArrayOf(4, 3, 7))
        assertEquals(YubiKeySession.SlotTest.HOLDS_OTP, result.slot1)
        assertEquals(YubiKeySession.SlotTest.EMPTY, result.slot2)
        assertEquals(0, sim.challenges)
    }

    @Test
    fun testKey_touchThatNeverCame_andNotChallengeResponse() {
        val (result, _) = test(mapOf(1 to SimSlot.ChallengeResponse(secret, touchPolls = 3, neverTouched = true), 2 to SimSlot.Programmed))
        assertEquals(YubiKeySession.SlotTest.TOUCH_TIMEOUT, result.slot1)
        assertEquals(YubiKeySession.SlotTest.NOT_CHALLENGE_RESPONSE, result.slot2)
    }

    @Test
    fun testKey_bothWork_withATouch() {
        val (result, sim) = test(mapOf(1 to SimSlot.ChallengeResponse(secret, touchPolls = 2), 2 to SimSlot.ChallengeResponse(secret)))
        assertEquals(YubiKeySession.SlotTest.WORKS, result.slot1)
        assertEquals(YubiKeySession.SlotTest.WORKS, result.slot2)
        assertEquals(2, sim.challenges)
    }

    @Test
    fun testKey_error() = runBlocking {
        val session = YubiKeySession()
        session.offer(FakeKey(secret, failures = mutableListOf(YubiKeyException.Reason.FAILED, YubiKeyException.Reason.FAILED)))
        val result = session.testKey()
        assertEquals(YubiKeySession.SlotTest.ERROR, result.slot1)
        assertEquals(YubiKeySession.SlotTest.ERROR, result.slot2)
        assertEquals(null, result.status)
    }

    @Test
    fun testKey_doesNotTouchTheCachedResponse() = runBlocking {
        val session = YubiKeySession()
        val key = FakeKey(secret)
        session.offer(key)
        session.respond(2, seed)
        session.testKey()
        val asked = key.asked
        assertArrayEquals(expected, session.respond(2, seed))
        assertEquals(asked, key.asked)
    }
}
