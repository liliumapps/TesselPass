package com.liliumapps.tesselpass.security.yubikey

import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.data.kdbx.ChallengeResponder
import com.liliumapps.tesselpass.data.kdbx.KdbxChallenge
import com.liliumapps.tesselpass.ui.LocalizedException
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong

/**
 * One screen's YubiKey: the keys the screen's [com.liliumapps.tesselpass.ui.design.YubiKeyListener]
 * found (USB or NFC) and the challenges asked of them, with a [state] to show.
 *
 * [respond] waits for a key when none is connected, so a screen can ask before the person plugs
 * in or taps. The last response is kept for [CACHE_MILLIS] (in memory only, zeroed on [reset]),
 * so a key tapped before the password was typed, or a retried password, needs no second tap.
 *
 * What the key's slots hold ([slotStatus]) is read without a challenge ([describe]) and after
 * every challenge, so screens can say which slot can answer before asking it. [testKey] checks
 * both slots with a random throwaway challenge.
 */
class YubiKeySession(
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val random: (ByteArray) -> Unit = SecureRandom()::nextBytes,
) {

    sealed interface State {
        data object Idle : State
        /**
         * A challenge waits for a key; [again] after a key left mid-way (tap or plug in again);
         * [otpOff] when a plugged-in YubiKey has its OTP function turned off over USB.
         */
        data class Waiting(val again: Boolean = false, val otpOff: Boolean = false) : State
        data object Reading : State
        /** The key is waiting for its gold contact to be touched. */
        data object Touch : State
        data object Read : State
        data class Failed(val text: UiText) : State
    }

    /** What [testKey] found for one slot. */
    enum class SlotTest { WORKS, EMPTY, HOLDS_OTP, NOT_CHALLENGE_RESPONSE, TOUCH_TIMEOUT, ERROR }

    /** [testKey]'s report: the key's status (if it gave one) and each slot's result. */
    data class KeyTest(val status: OtpStatus?, val slot1: SlotTest, val slot2: SlotTest) {
        fun slot(slot: Int): SlotTest = if (slot == 1) slot1 else slot2
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val current = MutableStateFlow<YubiKeyConnection?>(null)

    private val _arrivals = MutableSharedFlow<YubiKeyConnection.Kind>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Each key that was connected (for reading it ahead of the unlock). */
    val arrivals: SharedFlow<YubiKeyConnection.Kind> = _arrivals.asSharedFlow()

    private val _slotStatus = MutableStateFlow<OtpStatus?>(null)

    /** What the last key's slots hold, from its status; null until a key was read. */
    val slotStatus: StateFlow<OtpStatus?> = _slotStatus.asStateFlow()

    private val _otpOff = MutableStateFlow(false)

    /** A YubiKey is plugged in whose OTP function is turned off over USB, so it can't be used. */
    val otpOff: StateFlow<Boolean> = _otpOff.asStateFlow()

    /** True while a challenge waits for a key: the listener asks for USB permission then. */
    val waiting: Boolean get() = _state.value is State.Waiting

    private val mutex = Mutex()

    private class Cached(val slot: Int, val seed: ByteArray, val response: ByteArray, val at: Long)

    private val cacheLock = Any()
    private val resetGeneration = AtomicLong(0L)
    private var cached: Cached? = null

    /** A key was found. It replaces the previous one. */
    fun offer(connection: YubiKeyConnection) {
        val previous = current.getAndUpdate { connection }
        if (previous != null && previous !== connection) runCatching { previous.close() }
        _arrivals.tryEmit(connection.kind)
    }

    /** The USB key was unplugged. */
    fun usbRemoved() {
        val previous = current.getAndUpdate { existing ->
            if (existing?.kind == YubiKeyConnection.Kind.USB) null else existing
        }
        if (previous?.kind == YubiKeyConnection.Kind.USB) {
            _slotStatus.value = null
            runCatching { previous.close() }
        }
    }

    /** Whether a YubiKey with its OTP function turned off over USB is plugged in (see UsbYubiKey.isOtpTurnedOff). */
    fun setOtpOff(off: Boolean) {
        _otpOff.value = off
        (_state.value as? State.Waiting)?.let { _state.value = it.copy(otpOff = off) }
    }

    val hasKey: Boolean get() = current.value?.isConnected == true

    /** A responder asking slot [slot], for VaultCrypto. */
    fun responder(slot: Int): ChallengeResponder = ChallengeResponder { seed -> respond(slot, seed) }

    /** Thrown by [respond] with `waitForKey = false` when no key is (still) there. */
    class NoKeyException : Exception("No YubiKey")

    /**
     * The 20-byte response of slot [slot] to [seed] (padded as KeePassXC pads it). Waits for a
     * key; throws LocalizedException if the key can't answer.
     */
    suspend fun respond(slot: Int, seed: ByteArray, waitForKey: Boolean = true): ByteArray = mutex.withLock {
        val gen = resetGeneration.get()
        val cachedCopy = synchronized(cacheLock) {
            val hit = cached
            val age = if (hit != null) clock() - hit.at else -1L
            if (hit != null && hit.slot == slot && hit.seed.contentEquals(seed) && age in 0 until CACHE_MILLIS) {
                hit.response.copyOf()
            } else {
                null
            }
        }
        if (cachedCopy != null) {
            _state.value = State.Read
            cachedCopy
        } else {
            val challenge = KdbxChallenge.yubiKeyChallenge(seed)
            try {
                ask(slot, waitForKey) { connection, isCancelled ->
                    connection.challengeResponse(slot, challenge, onTouch = { _state.value = State.Touch }, isCancelled = isCancelled)
                }.also {
                    _state.value = State.Read
                    remember(slot, seed, it, gen)
                }
            } catch (e: CancellationException) {
                if (_state.value !is State.Failed) _state.value = State.Idle
                throw e
            } catch (e: NoKeyException) {
                _state.value = State.Idle
                throw e
            } finally {
                challenge.fill(0)
            }
        }
    }

    /**
     * What the connected key's slots hold, from its status (no challenge, no touch). Waits for a
     * key unless [waitForKey] is false; then null when no key is there or the key is busy with a
     * challenge. Throws LocalizedException when the key can't be read (e.g. OTP turned off).
     */
    suspend fun describe(waitForKey: Boolean = true): OtpStatus? {
        if (!waitForKey) {
            if (!hasKey || !mutex.tryLock()) return null
            return try {
                describeLocked(waitForKey = false)
            } catch (_: NoKeyException) {
                null
            } finally {
                mutex.unlock()
            }
        }
        return mutex.withLock {
            try {
                describeLocked(waitForKey = true).also { _state.value = State.Idle }
            } catch (e: CancellationException) {
                if (_state.value !is State.Failed) _state.value = State.Idle
                throw e
            }
        }
    }

    private suspend fun describeLocked(waitForKey: Boolean): OtpStatus? =
        ask(slot = null, waitForKey = waitForKey, quiet = !waitForKey) { connection, _ -> connection.slotStatus() }

    /**
     * Test the connected key (waiting for one): read both slots' status, then send a random
     * throwaway challenge — never anything from a vault — to each slot that might answer. The
     * responses are zeroed at once and never kept.
     */
    suspend fun testKey(): KeyTest = mutex.withLock {
        try {
            val status = ask(slot = null, waitForKey = true) { connection, _ -> connection.slotStatus() }
            val results = listOf(1, 2).map { slot -> testSlot(slot, status) }
            _state.value = State.Read
            KeyTest(_slotStatus.value ?: status, results[0], results[1])
        } catch (e: CancellationException) {
            if (_state.value !is State.Failed) _state.value = State.Idle
            throw e
        }
    }

    /** One slot of [testKey]. Caller holds [mutex]. Routes through [ask] so NFC disconnect/refusal retries apply. */
    private suspend fun testSlot(slot: Int, status: OtpStatus?): SlotTest {
        when (status?.slot(slot)) {
            SlotState.EMPTY -> return SlotTest.EMPTY
            SlotState.TOUCH_TRIGGERED -> return SlotTest.HOLDS_OTP
            else -> Unit
        }
        val challenge = ByteArray(OtpHidProtocol.SLOT_DATA_SIZE).also(random)
        var late: ByteArray? = null
        return try {
            ask(slot = slot, waitForKey = true, keepFailedState = false) { connection, isCancelled ->
                connection.challengeResponse(slot, challenge, onTouch = { _state.value = State.Touch }, isCancelled = isCancelled).also { late = it }
            }.fill(0)
            late = null
            SlotTest.WORKS
        } catch (e: CancellationException) {
            throw e
        } catch (e: LocalizedException) {
            when ((e.cause as? YubiKeyException)?.reason) {
                YubiKeyException.Reason.EMPTY_SLOT -> SlotTest.EMPTY
                YubiKeyException.Reason.SLOT_HOLDS_OTP -> SlotTest.HOLDS_OTP
                YubiKeyException.Reason.NOT_CHALLENGE_RESPONSE -> SlotTest.NOT_CHALLENGE_RESPONSE
                YubiKeyException.Reason.TOUCH_TIMEOUT -> SlotTest.TOUCH_TIMEOUT
                YubiKeyException.Reason.CANCELLED -> throw CancellationException("Cancelled")
                else -> SlotTest.ERROR
            }
        } catch (_: Exception) {
            SlotTest.ERROR
        } finally {
            late?.fill(0)
            challenge.fill(0)
        }
    }

    /**
     * Run [block] on the connected key, waiting for one (again, if it leaves mid-way, or after an
     * NFC key refused up to [MAX_REFUSALS] times). Caller holds [mutex]. [slot] is only for
     * messages; [quiet] leaves [state] alone (reading a key's status in the background).
     */
    private suspend fun <T> ask(
        slot: Int?,
        waitForKey: Boolean,
        quiet: Boolean = false,
        keepFailedState: Boolean = true,
        block: (YubiKeyConnection, isCancelled: () -> Boolean) -> T,
    ): T {
        var again = false
        var refusals = 0
        while (true) {
            val connection = current.value?.takeIf { it.isConnected } ?: run {
                if (!waitForKey) throw NoKeyException()
                _state.value = State.Waiting(again, _otpOff.value)
                current.first { it != null && it.isConnected }!!
            }
            if (!quiet) _state.value = State.Reading
            val job = currentCoroutineContext()
            try {
                return withContext(Dispatchers.IO) { block(connection) { !job.isActive } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: YubiKeyException) {
                val retry = when (e.reason) {
                    YubiKeyException.Reason.DISCONNECTED -> waitForKey
                    YubiKeyException.Reason.REFUSED -> waitForKey && ++refusals < MAX_REFUSALS
                    YubiKeyException.Reason.CANCELLED -> throw CancellationException("Cancelled")
                    else -> false
                }
                val lost = e.reason == YubiKeyException.Reason.DISCONNECTED || e.reason == YubiKeyException.Reason.REFUSED
                if (lost) {
                    current.compareAndSet(connection, null)
                    runCatching { connection.close() }
                }
                if (retry) {
                    again = true
                } else {
                    // Reading ahead without waiting: a key that left (or refused once) is just not read yet.
                    if (lost && !waitForKey) throw NoKeyException()
                    val text = message(e.reason, slot, e.statusWord)
                    if (keepFailedState) _state.value = State.Failed(text)
                    throw LocalizedException(text, e.message, e)
                }
            } catch (e: Exception) {
                // Anything else from the platform (e.g. a stale tag) is a failed read, never a crash.
                val text = message(YubiKeyException.Reason.FAILED, slot)
                if (keepFailedState) _state.value = State.Failed(text)
                throw LocalizedException(text, e.message, e)
            } finally {
                connection.lastStatus?.let { _slotStatus.value = it }
            }
        }
    }

    private fun remember(slot: Int, seed: ByteArray, response: ByteArray, expectedGeneration: Long) {
        synchronized(cacheLock) {
            if (resetGeneration.get() != expectedGeneration) return
            forgetCachedLocked()
            cached = Cached(slot, seed.copyOf(), response.copyOf(), clock())
        }
    }

    private fun forgetCachedLocked() {
        cached?.let {
            it.response.fill(0)
            it.seed.fill(0)
        }
        cached = null
    }

    /** After an error was shown, back to the plain prompt. */
    fun clearFailure() {
        if (_state.value is State.Failed) _state.value = State.Idle
    }

    /** Zero and drop any prefetched/cached challenge response (e.g. when the screen leaves foreground). */
    fun clearCache() {
        resetGeneration.incrementAndGet()
        synchronized(cacheLock) { forgetCachedLocked() }
    }

    /** Forget the kept response and let go of the key. */
    fun reset() {
        resetGeneration.incrementAndGet()
        synchronized(cacheLock) { forgetCachedLocked() }
        current.getAndUpdate { null }?.let { runCatching { it.close() } }
        _slotStatus.value = null
        _state.value = State.Idle
    }

    companion object {
        const val CACHE_MILLIS = 2 * 60 * 1000L

        /** An NFC key answering "conditions not satisfied" is asked to be presented again at most this often. */
        const val MAX_REFUSALS = 3

        /** [slot] null: no particular slot was asked (reading the status). */
        fun message(reason: YubiKeyException.Reason, slot: Int?, statusWord: Int? = null): UiText {
            val code = statusWord?.let { "%04X".format(it) }
            return when (reason) {
                YubiKeyException.Reason.EMPTY_SLOT -> uiText(R.string.yubikey_error_empty_slot, slot ?: 2)
                YubiKeyException.Reason.SLOT_HOLDS_OTP -> uiText(R.string.yubikey_error_slot_otp, slot ?: 2)
                YubiKeyException.Reason.NOT_CHALLENGE_RESPONSE -> uiText(R.string.yubikey_error_not_configured, slot ?: 2)
                YubiKeyException.Reason.TOUCH_TIMEOUT -> uiText(R.string.yubikey_error_touch_timeout)
                YubiKeyException.Reason.NO_PERMISSION -> uiText(R.string.yubikey_error_no_permission)
                YubiKeyException.Reason.OTP_DISABLED -> uiText(R.string.yubikey_error_otp_off_nfc)
                YubiKeyException.Reason.UNSUPPORTED -> uiText(R.string.yubikey_error_unsupported)
                YubiKeyException.Reason.REFUSED -> uiText(R.string.yubikey_error_refused, code ?: "6985")
                else -> if (code != null) uiText(R.string.yubikey_error_status, code) else uiText(R.string.yubikey_error_failed)
            }
        }
    }
}
