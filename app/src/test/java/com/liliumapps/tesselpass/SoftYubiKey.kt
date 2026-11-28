package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.data.kdbx.ChallengeResponder
import com.liliumapps.tesselpass.data.kdbx.KdbxChallenge
import com.liliumapps.tesselpass.security.yubikey.OtpApduProtocol
import com.liliumapps.tesselpass.security.yubikey.OtpHidProtocol
import com.liliumapps.tesselpass.security.yubikey.OtpStatus
import com.liliumapps.tesselpass.security.yubikey.YubiKeyConnection
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * A YubiKey HMAC-SHA1 challenge-response slot in software (JDK HMAC-SHA1), for tests. In variable
 * input mode the key drops the trailing run of bytes equal to the last one (KeePassXC's padding);
 * a fixed 64-byte slot uses all 64. Test secrets only.
 */
object SoftYubiKey {
    /** KeePassXC's TestYkChallengeResponseKey secret (tests/TestYkChallengeResponseKey.cpp). */
    val KEEPASSXC_TEST_SECRET: ByteArray = hex("1ce30fd78d20dcfa40b50c18779afb0f02288db7")

    fun respond(secret: ByteArray, challenge: ByteArray, variableInput: Boolean = true): ByteArray {
        var length = challenge.size
        if (variableInput && length > 0) {
            val last = challenge[length - 1]
            while (length > 0 && challenge[length - 1] == last) length--
        }
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(secret, "HmacSHA1"))
        mac.update(challenge, 0, length)
        return mac.doFinal()
    }

    /** What VaultCrypto would get from a key with [secret]: the padded seed's response. */
    fun responder(secret: ByteArray, variableInput: Boolean = true, onAsk: (ByteArray) -> Unit = {}): ChallengeResponder =
        ChallengeResponder { seed ->
            onAsk(seed)
            respond(secret, KdbxChallenge.yubiKeyChallenge(seed), variableInput)
        }

    fun hex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}

/** What a simulated YubiKey slot holds. Test secrets only. */
sealed interface SimSlot {
    data object Empty : SimSlot
    /** Touch-triggered: Yubico OTP (slot 1 from the factory), a static password or HOTP. */
    data object Otp : SimSlot
    /** Programmed and not touch-triggered, yet no HMAC-SHA1 challenge-response (e.g. challenge-response Yubico OTP). */
    data object Programmed : SimSlot
    /** HMAC-SHA1 challenge-response; with [touchPolls] the key waits for a touch that comes ([neverTouched] false) or not. */
    class ChallengeResponse(val secret: ByteArray, val touchPolls: Int = 0, val neverTouched: Boolean = false) : SimSlot
}

/** The status touch level a key with [slots] reports (ykdef.h CONFIGn_VALID / CONFIGn_TOUCH). */
fun touchLevelOf(slots: Map<Int, SimSlot>): Int = listOf(1, 2).sumOf { slot ->
    when (slots[slot] ?: SimSlot.Empty) {
        SimSlot.Empty -> 0
        SimSlot.Otp -> (if (slot == 1) 0x01 else 0x02) or (if (slot == 1) 0x04 else 0x08)
        else -> if (slot == 1) 0x01 else 0x02
    }
}

/**
 * A YubiKey's OTP HID interface as ykcore sees it: 8-byte feature reports, status in bytes 1..6
 * and the status byte last, a 70-byte frame written in 7-byte parts, the response read in 7-byte
 * parts.
 */
class SimulatedHidKey(
    private val slots: Map<Int, SimSlot>,
    private val firmware: IntArray = intArrayOf(5, 4, 3),
) : OtpHidProtocol.Transport {
    constructor(secrets: Map<Int, ByteArray>, touchPolls: Int = 0, touchGivenUp: Boolean = false) :
        this(secrets.mapValues<Int, ByteArray, SimSlot> { SimSlot.ChallengeResponse(it.value, touchPolls, touchGivenUp) })

    private val frame = ByteArray(70)
    private var response: ByteArray? = null
    private var responseIndex = 0
    private var waitPolls = 0
    private var givenUp = false
    private var statusOnly = false
    private val programmingSequence = 3

    var lastCommand = -1
    var crcOk = false
    var resetAfterRead = false
    val writtenSequences = mutableListOf<Int>()

    /** Challenges that reached the key (a refused slot is never challenged). */
    var challenges = 0

    override fun setFeatureReport(report: ByteArray) {
        val status = report[7].toInt() and 0xFF
        if (status == 0x8F) {
            response = null
            statusOnly = false
            resetAfterRead = true
            return
        }
        check(status and 0x80 != 0)
        val seq = status and 0x1F
        if (seq == 0) frame.fill(0)
        writtenSequences += seq
        report.copyInto(frame, seq * 7, 0, 7)
        if (seq == 9) process()
    }

    private fun process() {
        challenges++
        val payload = frame.copyOf(64)
        lastCommand = frame[64].toInt() and 0xFF
        val crc = (frame[65].toInt() and 0xFF) or ((frame[66].toInt() and 0xFF) shl 8)
        crcOk = crc == OtpHidProtocol.crc16(payload)
        val slot = when (lastCommand) {
            0x30 -> 1
            0x38 -> 2
            else -> 0
        }
        val config = slots[slot] as? SimSlot.ChallengeResponse
        if (config == null || !crcOk) {
            statusOnly = true
            return
        }
        waitPolls = config.touchPolls
        givenUp = config.neverTouched
        val hmac = SoftYubiKey.respond(config.secret, payload)
        val inverted = OtpHidProtocol.crc16(hmac).inv() and 0xFFFF
        response = (hmac + byteArrayOf((inverted and 0xFF).toByte(), (inverted ushr 8).toByte())).copyOf(28)
        responseIndex = 0
    }

    private fun status(report: ByteArray) {
        report[1] = firmware[0].toByte()
        report[2] = firmware[1].toByte()
        report[3] = firmware[2].toByte()
        report[4] = programmingSequence.toByte()
        val touch = touchLevelOf(slots)
        report[5] = (touch and 0xFF).toByte()
        report[6] = (touch ushr 8).toByte()
    }

    override fun getFeatureReport(report: ByteArray) {
        report.fill(0)
        val pending = response
        when {
            waitPolls > 0 && pending != null -> {
                status(report)
                waitPolls--
                report[7] = (0x20 or 14).toByte() // waiting for a touch, 14 s left
                if (waitPolls == 0 && givenUp) {
                    response = null
                    statusOnly = true
                }
            }
            statusOnly -> status(report)
            pending != null -> {
                if (responseIndex < 4) {
                    pending.copyInto(report, 0, responseIndex * 7, responseIndex * 7 + 7)
                    report[7] = (0x40 or responseIndex).toByte()
                    responseIndex++
                } else {
                    report[7] = 0x40 // sequence back to 0: done
                }
            }
            else -> status(report)
        }
    }
}

/** A YubiKey's OTP applet over ISO 7816, as KeePassXC's PC/SC driver talks to it (and the Management applet). */
class SimulatedApduKey(
    private val slots: Map<Int, SimSlot>,
    private val aid: ByteArray = OtpApduProtocol.AIDS[0],
    private val chunked: Boolean = false,
    private val conditionsNotSatisfied: Boolean = false,
    /** Answer every challenge with this status word instead. */
    private val challengeStatus: Int? = null,
    private val firmware: String = "5.4.3",
    private val management: Boolean = true,
    /** False: OTP turned off over NFC (the applet doesn't answer SELECT). */
    private val otpApplet: Boolean = true,
) {
    constructor(secrets: Map<Int, ByteArray>, aid: ByteArray = OtpApduProtocol.AIDS[0], chunked: Boolean = false, conditionsNotSatisfied: Boolean = false) :
        this(secrets.mapValues<Int, ByteArray, SimSlot> { SimSlot.ChallengeResponse(it.value) }, aid, chunked, conditionsNotSatisfied)

    val commands = mutableListOf<String>()
    private var selected = false
    private var rest: ByteArray? = null

    /** Challenges that reached the applet. */
    val challenges: Int get() = commands.count { it.startsWith("0001") }

    private fun sw(word: Int) = byteArrayOf((word ushr 8).toByte(), word.toByte())

    fun transmit(apdu: ByteArray): ByteArray {
        commands += apdu.joinToString("") { "%02x".format(it) }
        val ins = apdu[1].toInt() and 0xFF
        val p1 = apdu[2].toInt() and 0xFF
        return when (ins) {
            0xA4 -> {
                val name = apdu.copyOfRange(5, apdu.size)
                selected = false
                when {
                    management && name.contentEquals(OtpApduProtocol.MANAGEMENT_AID) -> firmware.toByteArray() + sw(0x9000)
                    otpApplet && name.contentEquals(aid) -> {
                        selected = true
                        val version = firmware.split('.').map { it.toInt().toByte() }
                        val touch = touchLevelOf(slots)
                        version.toByteArray() + byteArrayOf(1, touch.toByte(), (touch ushr 8).toByte()) + sw(0x9000)
                    }
                    else -> sw(0x6A82)
                }
            }
            0x01 -> {
                check(selected)
                if (conditionsNotSatisfied) return sw(0x6985)
                challengeStatus?.let { return sw(it) }
                val config = slots[if (p1 == 0x30) 1 else if (p1 == 0x38) 2 else 0] as? SimSlot.ChallengeResponse ?: return sw(0x6A82)
                val lc = apdu[4].toInt() and 0xFF
                val hmac = SoftYubiKey.respond(config.secret, apdu.copyOfRange(5, 5 + lc))
                if (chunked) {
                    rest = hmac.copyOfRange(10, 20)
                    hmac.copyOf(10) + byteArrayOf(0x61, 10)
                } else {
                    hmac + sw(0x9000)
                }
            }
            0xC0 -> (rest ?: ByteArray(0)).also { rest = null } + sw(0x9000)
            else -> sw(0x6D00)
        }
    }
}

/** A simulated USB key as the app's connection, through the real HID protocol on a fake clock. */
class SoftUsbConnection(val key: SimulatedHidKey) : YubiKeyConnection {
    private var now = 0L
    override val kind = YubiKeyConnection.Kind.USB
    override var isConnected = true
    override var lastStatus: OtpStatus? = null
    private fun protocol() = OtpHidProtocol(key, sleep = { now += it }, clock = { now })
    override fun challengeResponse(slot: Int, challenge: ByteArray, onTouch: () -> Unit, isCancelled: () -> Boolean): ByteArray =
        protocol().challengeResponse(OtpHidProtocol.hmacCommand(slot), challenge, onTouch, isCancelled) { lastStatus = it }
    override fun slotStatus(): OtpStatus? = protocol().readStatus().also { lastStatus = it }
    override fun close() {
        isConnected = false
    }
}

/** A simulated NFC key as the app's connection, through the real APDU protocol. */
class SoftNfcConnection(val card: SimulatedApduKey) : YubiKeyConnection {
    private val protocol = OtpApduProtocol(card::transmit)
    override val kind = YubiKeyConnection.Kind.NFC
    override var isConnected = true
    override val lastStatus: OtpStatus? get() = protocol.lastStatus
    override fun challengeResponse(slot: Int, challenge: ByteArray, onTouch: () -> Unit, isCancelled: () -> Boolean): ByteArray =
        protocol.challengeResponse(OtpHidProtocol.hmacCommand(slot), challenge)
    override fun slotStatus(): OtpStatus? = protocol.readStatus()
    override fun close() {
        isConnected = false
    }
}
