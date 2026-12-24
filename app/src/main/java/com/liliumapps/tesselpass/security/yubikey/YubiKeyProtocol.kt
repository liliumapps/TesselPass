package com.liliumapps.tesselpass.security.yubikey

import java.io.IOException

/** Why a YubiKey couldn't answer a challenge. */
class YubiKeyException(
    val reason: Reason,
    message: String,
    cause: Throwable? = null,
    /** The ISO 7816 status word (e.g. 0x6985) when an NFC key answered with one. */
    val statusWord: Int? = null,
) : IOException(message, cause) {
    enum class Reason {
        /** The slot is empty (nothing programmed in it). */
        EMPTY_SLOT,
        /** The slot types something when touched (Yubico OTP, a static password or HOTP): it can't answer a challenge. */
        SLOT_HOLDS_OTP,
        /** The slot is programmed but didn't answer a challenge (not HMAC-SHA1 challenge-response, as far as can be told). */
        NOT_CHALLENGE_RESPONSE,
        /** The slot needs a touch and none came before the key gave up waiting. */
        TOUCH_TIMEOUT,
        /** Unplugged, or moved away from the phone, during the exchange. */
        DISCONNECTED,
        /** Over NFC the key answered "conditions not satisfied" (69 85): presenting it again may help, a few times. */
        REFUSED,
        /** Android didn't allow Tessel Pass to use the USB device. */
        NO_PERMISSION,
        /** A YubiKey whose OTP application is turned off for this connection (USB or NFC). */
        OTP_DISABLED,
        /** Nothing in the key answers like a YubiKey's OTP application. */
        UNSUPPORTED,
        CANCELLED,
        FAILED,
    }

    companion object {
        /** The reason a programmed slot gave no answer, as far as [status] tells. */
        fun noAnswer(slot: Int, status: OtpStatus?): YubiKeyException = when (status?.slot(slot)) {
            SlotState.EMPTY -> YubiKeyException(Reason.EMPTY_SLOT, "Slot $slot is empty")
            SlotState.TOUCH_TRIGGERED -> YubiKeyException(Reason.SLOT_HOLDS_OTP, "Slot $slot holds an OTP or a static password")
            else -> YubiKeyException(Reason.NOT_CHALLENGE_RESPONSE, "Slot $slot isn't set up for challenge-response")
        }

        /** Refuse before challenging a slot that [status] says can't answer. */
        fun checkCanAnswer(slot: Int, status: OtpStatus?) {
            val state = status?.slot(slot) ?: return
            if (!state.mightAnswer) throw noAnswer(slot, status)
        }
    }
}

/**
 * What one slot of a YubiKey's OTP application holds, from its status (no challenge needed).
 * Read the way yubikit-android's ConfigurationState reads the status's touch level.
 */
enum class SlotState {
    EMPTY,
    /** Programmed to type when touched: Yubico OTP (slot 1 from the factory), a static password or HOTP. */
    TOUCH_TRIGGERED,
    /** Programmed, not touch-triggered: most likely HMAC-SHA1 challenge-response (a challenge confirms it). */
    PROGRAMMED_NOT_TOUCH,
    /** The key's status doesn't say (old firmware, or one whose status over NFC isn't reliable). */
    UNKNOWN;

    /** Whether a challenge to this slot might be answered. */
    val mightAnswer: Boolean get() = this == PROGRAMMED_NOT_TOUCH || this == UNKNOWN
}

/**
 * The YubiKey OTP application's status: firmware version, programming sequence and the "touch
 * level" flags (little-endian) that say which slots are programmed and which are triggered by
 * touch. Over USB it is bytes 1..6 of any 8-byte feature report read while idle (ykcore's
 * yk_get_status, yubikit-android OtpProtocol.readStatus); over NFC it is the data of the OTP
 * applet's SELECT response (yubikit-android YubiOtpSession). Bits from yubikit-android's
 * ConfigurationState / ykcore's ykdef.h: CONFIG1_VALID 0x01, CONFIG2_VALID 0x02 (firmware 2.1+),
 * CONFIG1_TOUCH 0x04, CONFIG2_TOUCH 0x08 (firmware 3.0+).
 */
data class OtpStatus(
    val major: Int,
    val minor: Int,
    val micro: Int,
    val programmingSequence: Int,
    val touchLevel: Int,
    /** False when the flags can't be trusted (yubikit-android's 5.0.0–5.2.4 NFC "dummy status"). */
    val flagsReliable: Boolean = true,
) {
    val firmware: String get() = "$major.$minor.$micro"

    fun atLeast(major: Int, minor: Int, micro: Int): Boolean =
        compareValuesBy(this, OtpStatus(major, minor, micro, 0, 0), { it.major }, { it.minor }, { it.micro }) >= 0

    fun slot(slot: Int): SlotState {
        require(slot == 1 || slot == 2) { "YubiKey slots are 1 and 2" }
        if (!flagsReliable || !atLeast(2, 1, 0)) return SlotState.UNKNOWN
        val valid = if (slot == 1) CONFIG1_VALID else CONFIG2_VALID
        if (touchLevel and valid == 0) return SlotState.EMPTY
        if (!atLeast(3, 0, 0)) return SlotState.UNKNOWN
        val touch = if (slot == 1) CONFIG1_TOUCH else CONFIG2_TOUCH
        return if (touchLevel and touch != 0) SlotState.TOUCH_TRIGGERED else SlotState.PROGRAMMED_NOT_TOUCH
    }

    /** The slots a challenge might be answered by, slot 2 first (the usual one). */
    val usableSlots: List<Int> get() = listOf(2, 1).filter { slot(it).mightAnswer }

    /** The slot to pick without asking: the only one that might answer, or null (none, or both). */
    val autoPick: Int? get() = usableSlots.singleOrNull()

    /** Neither slot can answer a challenge: the key has to be set up first. */
    val noneCanAnswer: Boolean get() = usableSlots.isEmpty()

    companion object {
        const val CONFIG1_VALID = 0x01
        const val CONFIG2_VALID = 0x02
        const val CONFIG1_TOUCH = 0x04
        const val CONFIG2_TOUCH = 0x08
        const val STATUS_BYTES = 6

        /** From status bytes: version (3), programming sequence, touch level (2, little-endian). */
        fun parse(status: ByteArray, offset: Int = 0, flagsReliable: Boolean = true): OtpStatus? {
            if (status.size < offset + STATUS_BYTES) return null
            fun at(i: Int) = status[offset + i].toInt() and 0xFF
            return OtpStatus(at(0), at(1), at(2), at(3), at(4) or (at(5) shl 8), flagsReliable)
        }

        /** From an 8-byte USB feature report read while the key is idle: bytes 1..6 (byte 0 and the last are not status). */
        fun fromFeatureReport(report: ByteArray): OtpStatus? =
            if (report.size < OtpHidProtocol.FEATURE_REPORT_SIZE) null else parse(report, offset = 1)

        /**
         * From the OTP applet's SELECT response over NFC. [managementVersion] is the version the
         * Management applet gave, if it answered (yubikit-android prefers it over NFC); firmware
         * 5.0.0 up to 5.2.5 gives no usable flags over NFC.
         */
        fun fromSelectResponse(data: ByteArray, managementVersion: Triple<Int, Int, Int>? = null): OtpStatus? {
            val parsed = parse(data) ?: return null
            val withVersion = managementVersion?.let { (a, b, c) -> parsed.copy(major = a, minor = b, micro = c) } ?: parsed
            val dummy = withVersion.atLeast(5, 0, 0) && !withVersion.atLeast(5, 2, 5)
            return if (dummy) withVersion.copy(flagsReliable = false) else withVersion
        }

        /** "5.4.3" (or text holding it, as the Management applet answers) as numbers. */
        fun parseVersion(text: String): Triple<Int, Int, Int>? =
            Regex("(\\d+)\\.(\\d+)\\.(\\d+)").find(text)?.destructured?.let { (a, b, c) ->
                Triple(a.toInt(), b.toInt(), c.toInt())
            }
    }
}

/** One YubiKey connected over USB or NFC, ready for a challenge. */
interface YubiKeyConnection : AutoCloseable {
    val kind: Kind

    /** False once the key was unplugged or left the NFC field. */
    val isConnected: Boolean

    /** The status read last (by [slotStatus] or a challenge), if any. */
    val lastStatus: OtpStatus? get() = null

    /**
     * The 20-byte HMAC-SHA1 response of slot [slot] (1 or 2) to [challenge] (64 bytes, already
     * padded). Blocks, possibly while the key waits for a touch ([onTouch] is called then); stops
     * early when [isCancelled] turns true. A slot whose status says it can't answer is refused
     * before it is challenged. Throws [YubiKeyException].
     */
    fun challengeResponse(slot: Int, challenge: ByteArray, onTouch: () -> Unit, isCancelled: () -> Boolean): ByteArray

    /**
     * What the key's slots hold, from its status, without a challenge (nothing blinks, no touch).
     * Null if the key doesn't say. Throws [YubiKeyException].
     */
    fun slotStatus(): OtpStatus?

    enum class Kind { USB, NFC }
}

/**
 * The YubiKey OTP application's HID protocol (USB), as Yubico's ykcore (yubikey-personalization,
 * ykcore.c) and yubikit-android (OtpProtocol.java) implement it.
 *
 * A command is a 70-byte frame — 64-byte payload, slot/command byte, CRC-16 of the payload
 * (little-endian), 3 filler bytes — written as ten 8-byte feature reports (HID SET_REPORT): 7 data
 * bytes and a last byte of `0x80 | sequence`. All-zero parts other than the first and last are
 * skipped. Before each write the key must have cleared the write flag (0x80) in the status byte
 * (the last byte of a GET_REPORT feature report).
 *
 * The response is read with GET_REPORT: while the key computes or waits for a touch the status
 * byte has neither 0x40 (response pending) nor is 0; 0x20 means it waits for a touch (seconds left
 * in the low 5 bits). Data reports carry 0x40 | sequence; the sequence going back to 0 ends the
 * response. An HMAC-SHA1 response is 20 bytes plus a CRC-16 whose residue over the 22 bytes is
 * 0xF0B8, in four 7-byte parts. A plain status report (status byte 0) instead of data means the
 * slot didn't answer: not configured, or a touch that never came. A dummy report (0x8F) resets
 * the key's read state afterwards.
 *
 * Any report read while the key is idle also carries its status in bytes 1..6 ([OtpStatus]); it is
 * read before a challenge, so a slot that is empty or types an OTP is refused without one.
 */
class OtpHidProtocol(
    private val transport: Transport,
    private val sleep: (Long) -> Unit = Thread::sleep,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** HID feature reports of the OTP interface, 8 bytes each. */
    interface Transport {
        fun getFeatureReport(report: ByteArray)
        fun setFeatureReport(report: ByteArray)
    }

    /**
     * The key's status from one feature report, or null if it can't be read (a response still
     * pending even after its read state was reset).
     */
    fun readStatus(): OtpStatus? {
        val report = ByteArray(FEATURE_REPORT_SIZE)
        try {
            transport.getFeatureReport(report)
            if (report[DATA_PER_REPORT].toInt() and RESP_PENDING_FLAG != 0) {
                // Left over from an exchange that wasn't read to the end: data, not status.
                resetState()
                transport.getFeatureReport(report)
                if (report[DATA_PER_REPORT].toInt() and RESP_PENDING_FLAG != 0) return null
            }
            return OtpStatus.fromFeatureReport(report)
        } finally {
            report.fill(0)
        }
    }

    /** [onStatus] gets the status read before the challenge. */
    fun challengeResponse(
        command: Int,
        challenge: ByteArray,
        onTouch: () -> Unit,
        isCancelled: () -> Boolean,
        onStatus: (OtpStatus?) -> Unit = {},
    ): ByteArray {
        require(challenge.size == SLOT_DATA_SIZE) { "HMAC challenges are 64 bytes" }
        val slot = slotOf(command)
        try {
            val status = readStatus()
            onStatus(status)
            YubiKeyException.checkCanAnswer(slot, status)
            sendFrame(command, challenge, isCancelled)
            val data = readResponse(onTouch, isCancelled) { throw YubiKeyException.noAnswer(slot, status) }
            try {
                if (data.size < HMAC_RESPONSE_BYTES + 2 || crc16(data, HMAC_RESPONSE_BYTES + 2) != CRC_OK_RESIDUAL) {
                    throw YubiKeyException(YubiKeyException.Reason.FAILED, "Bad checksum in the YubiKey's response")
                }
                return data.copyOf(HMAC_RESPONSE_BYTES)
            } finally {
                data.fill(0)
            }
        } catch (e: YubiKeyException) {
            if (e.reason == YubiKeyException.Reason.CANCELLED || e.reason == YubiKeyException.Reason.TOUCH_TIMEOUT) runCatching { resetState() }
            throw e
        }
    }

    private fun sendFrame(command: Int, payload: ByteArray, isCancelled: () -> Boolean) {
        val frame = ByteArray(FRAME_SIZE)
        payload.copyInto(frame)
        frame[SLOT_DATA_SIZE] = command.toByte()
        val crc = crc16(payload, SLOT_DATA_SIZE)
        frame[SLOT_DATA_SIZE + 1] = (crc and 0xFF).toByte()
        frame[SLOT_DATA_SIZE + 2] = (crc ushr 8 and 0xFF).toByte()
        val report = ByteArray(FEATURE_REPORT_SIZE)
        try {
            for (seq in 0 until FRAME_SIZE / DATA_PER_REPORT) {
                frame.copyInto(report, 0, seq * DATA_PER_REPORT, (seq + 1) * DATA_PER_REPORT)
                val last = seq == FRAME_SIZE / DATA_PER_REPORT - 1
                if (seq != 0 && !last && (0 until DATA_PER_REPORT).all { report[it] == 0.toByte() }) continue
                report[DATA_PER_REPORT] = (SLOT_WRITE_FLAG or seq).toByte()
                awaitReadyToWrite(isCancelled)
                transport.setFeatureReport(report)
            }
        } finally {
            frame.fill(0)
            report.fill(0)
        }
    }

    private fun awaitReadyToWrite(isCancelled: () -> Boolean) {
        val report = ByteArray(FEATURE_REPORT_SIZE)
        val deadline = clock() + WRITE_READY_TIMEOUT_MS
        while (true) {
            transport.getFeatureReport(report)
            if (report[DATA_PER_REPORT].toInt() and SLOT_WRITE_FLAG == 0) return
            if (isCancelled()) throw YubiKeyException(YubiKeyException.Reason.CANCELLED, "Cancelled")
            if (clock() > deadline) throw YubiKeyException(YubiKeyException.Reason.FAILED, "The YubiKey didn't take the challenge")
            sleep(WRITE_POLL_MS)
        }
    }

    private fun readResponse(onTouch: () -> Unit, isCancelled: () -> Boolean, noAnswer: () -> Nothing): ByteArray {
        val out = ByteArray(MAX_RESPONSE)
        var length = 0
        var seq = 0
        var touchAsked = false
        var idleSince = -1L
        val report = ByteArray(FEATURE_REPORT_SIZE)
        val deadline = clock() + RESPONSE_TIMEOUT_MS
        try {
            while (true) {
                transport.getFeatureReport(report)
                val status = report[DATA_PER_REPORT].toInt() and 0xFF
                if (status != 0) idleSince = -1L
                when {
                    status and RESP_PENDING_FLAG != 0 -> {
                        val reportSeq = status and SEQUENCE_MASK
                        if (reportSeq == seq) {
                            if (length + DATA_PER_REPORT > out.size) throw YubiKeyException(YubiKeyException.Reason.FAILED, "The YubiKey's response is too long")
                            report.copyInto(out, length, 0, DATA_PER_REPORT)
                            length += DATA_PER_REPORT
                            seq++
                        } else if (reportSeq == 0) {
                            resetState()
                            return out.copyOf(length)
                        } else {
                            // Out of order: poll again, but never past the deadline.
                            if (isCancelled()) throw YubiKeyException(YubiKeyException.Reason.CANCELLED, "Cancelled")
                            if (clock() > deadline) throw YubiKeyException(YubiKeyException.Reason.FAILED, "Garbled response from the YubiKey")
                            sleep(BUSY_POLL_MS)
                        }
                    }
                    status == 0 -> {
                        if (length > 0) throw YubiKeyException(YubiKeyException.Reason.FAILED, "Incomplete response from the YubiKey")
                        if (touchAsked) throw YubiKeyException(YubiKeyException.Reason.TOUCH_TIMEOUT, "The YubiKey wasn't touched in time")
                        // A plain status means no answer is coming, but give the key a moment to
                        // start (ykcore polls for the pending flag rather than trust one report).
                        if (idleSince < 0) idleSince = clock()
                        if (clock() - idleSince >= IDLE_GRACE_MS) noAnswer()
                        if (isCancelled()) throw YubiKeyException(YubiKeyException.Reason.CANCELLED, "Cancelled")
                        sleep(BUSY_POLL_MS)
                    }
                    else -> {
                        if (status and RESP_TIMEOUT_WAIT_FLAG != 0 && !touchAsked) {
                            touchAsked = true
                            onTouch()
                        }
                        if (isCancelled()) throw YubiKeyException(YubiKeyException.Reason.CANCELLED, "Cancelled")
                        if (clock() > deadline) throw YubiKeyException(YubiKeyException.Reason.TOUCH_TIMEOUT, "The YubiKey didn't answer in time")
                        sleep(if (touchAsked) TOUCH_POLL_MS else BUSY_POLL_MS)
                    }
                }
            }
        } finally {
            out.fill(0)
            report.fill(0)
        }
    }

    /** Tell the key nothing more is read (ykcore's yk_force_key_update). */
    private fun resetState() {
        val report = ByteArray(FEATURE_REPORT_SIZE)
        report[DATA_PER_REPORT] = DUMMY_REPORT_WRITE.toByte()
        transport.setFeatureReport(report)
    }

    companion object {
        const val FEATURE_REPORT_SIZE = 8
        const val DATA_PER_REPORT = FEATURE_REPORT_SIZE - 1
        const val SLOT_DATA_SIZE = 64
        const val FRAME_SIZE = SLOT_DATA_SIZE + 6
        const val HMAC_RESPONSE_BYTES = 20

        const val SLOT_CHAL_HMAC1 = 0x30
        const val SLOT_CHAL_HMAC2 = 0x38

        const val SLOT_WRITE_FLAG = 0x80
        const val RESP_PENDING_FLAG = 0x40
        const val RESP_TIMEOUT_WAIT_FLAG = 0x20
        const val SEQUENCE_MASK = 0x1F
        const val DUMMY_REPORT_WRITE = 0x8F
        const val CRC_OK_RESIDUAL = 0xF0B8

        /** 20 bytes + CRC, rounded up to whole 7-byte parts, with room to spare. */
        private const val MAX_RESPONSE = 5 * DATA_PER_REPORT
        private const val WRITE_READY_TIMEOUT_MS = 1_150L
        private const val WRITE_POLL_MS = 10L
        private const val BUSY_POLL_MS = 20L
        private const val TOUCH_POLL_MS = 100L
        private const val IDLE_GRACE_MS = 300L

        /** The key itself stops waiting for a touch after about 15 seconds; this is the backstop. */
        const val RESPONSE_TIMEOUT_MS = 30_000L

        /** The slot's command byte, `SLOT_CHAL_HMAC1` or `SLOT_CHAL_HMAC2`. */
        fun hmacCommand(slot: Int): Int = when (slot) {
            1 -> SLOT_CHAL_HMAC1
            2 -> SLOT_CHAL_HMAC2
            else -> throw IllegalArgumentException("YubiKey slots are 1 and 2")
        }

        /** The slot (1 or 2) a challenge command asks. */
        fun slotOf(command: Int): Int = when (command) {
            SLOT_CHAL_HMAC1 -> 1
            SLOT_CHAL_HMAC2 -> 2
            else -> throw IllegalArgumentException("Not a challenge-response command")
        }

        /** CRC-16 (ISO 13239, as Yubico's yubikey_crc16): init 0xFFFF, reflected poly 0x8408, no final xor. */
        fun crc16(data: ByteArray, length: Int = data.size): Int {
            var crc = 0xFFFF
            for (i in 0 until length) {
                crc = crc xor (data[i].toInt() and 0xFF)
                repeat(8) {
                    val carry = crc and 1
                    crc = crc ushr 1
                    if (carry != 0) crc = crc xor 0x8408
                }
            }
            return crc and 0xFFFF
        }
    }
}


/**
 * The YubiKey OTP application over ISO 7816 (NFC), as KeePassXC's YubiKeyInterfacePCSC: SELECT the
 * application by AID (Yubico's A0 00 00 05 27 20 01, then the compatible ones KeePassXC also
 * tries), then `00 01 <slot command> 00 40 <64-byte challenge>`, answered with the 20-byte
 * HMAC-SHA1 and 90 00. Over NFC the tap is the touch.
 *
 * Yubico's SELECT response carries the OTP status ([OtpStatus.fromSelectResponse]). As
 * yubikit-android's YubiOtpSession does over NFC, the Management applet is selected first for the
 * firmware version; a key whose Management applet answers but whose OTP applet doesn't has OTP
 * over NFC turned off.
 */
class OtpApduProtocol(private val transmit: (ByteArray) -> ByteArray) {

    /** The status from the last SELECT of Yubico's OTP applet; null for other keys. */
    var lastStatus: OtpStatus? = null
        private set

    /** Select the OTP applet and return its status, without a challenge. */
    fun readStatus(): OtpStatus? = select()

    fun challengeResponse(
        command: Int,
        challenge: ByteArray,
        isCancelled: () -> Boolean = { false },
    ): ByteArray {
        require(challenge.size == OtpHidProtocol.SLOT_DATA_SIZE) { "HMAC challenges are 64 bytes" }
        val slot = OtpHidProtocol.slotOf(command)
        val status = select(isCancelled)
        YubiKeyException.checkCanAnswer(slot, status)
        val apdu = byteArrayOf(CLA_ISO, INS_API_REQ, command.toByte(), 0, challenge.size.toByte()) + challenge
        try {
            val response = try {
                exchange(apdu, isCancelled)
            } catch (e: YubiKeyException) {
                // An empty or OTP-only slot rejects the command (6A 82 / 6D 00), as KeePassXC reads it.
                if (e.reason == YubiKeyException.Reason.UNSUPPORTED) throw YubiKeyException.noAnswer(slot, status)
                throw e
            }
            try {
                if (response.size != OtpHidProtocol.HMAC_RESPONSE_BYTES) throw YubiKeyException.noAnswer(slot, status)
                return response.copyOf()
            } finally {
                response.fill(0)
            }
        } finally {
            apdu.fill(0)
        }
    }

    private fun select(isCancelled: () -> Boolean = { false }): OtpStatus? {
        lastStatus = null
        val management = selectManagement(isCancelled)
        for ((index, aid) in AIDS.withIndex()) {
            val data = try {
                exchange(selectApdu(aid), isCancelled)
            } catch (e: YubiKeyException) {
                if (e.reason != YubiKeyException.Reason.UNSUPPORTED) throw e
                continue
            }
            try {
                // Only Yubico's own applet answers with Yubico's status layout.
                val status = if (index == 0) OtpStatus.fromSelectResponse(data, management.version) else null
                lastStatus = status
                return status
            } finally {
                data.fill(0)
            }
        }
        if (management.answered) throw YubiKeyException(YubiKeyException.Reason.OTP_DISABLED, "The YubiKey's OTP application is turned off over NFC")
        throw YubiKeyException(YubiKeyException.Reason.UNSUPPORTED, "No YubiKey OTP application")
    }

    private class Management(val answered: Boolean, val version: Triple<Int, Int, Int>?)

    /** The Management applet answers with the firmware version as text (not on a YubiKey NEO). */
    private fun selectManagement(isCancelled: () -> Boolean = { false }): Management = try {
        val data = exchange(selectApdu(MANAGEMENT_AID), isCancelled)
        try {
            Management(true, OtpStatus.parseVersion(String(data, Charsets.US_ASCII)))
        } finally {
            data.fill(0)
        }
    } catch (e: YubiKeyException) {
        if (e.reason == YubiKeyException.Reason.DISCONNECTED || e.reason == YubiKeyException.Reason.CANCELLED) throw e
        Management(false, null)
    }

    private fun selectApdu(aid: ByteArray) = byteArrayOf(CLA_ISO, INS_SELECT, P1_SELECT_BY_NAME, 0, aid.size.toByte()) + aid

    /** One command and its data, following 61 xx (more data) with bounded GET RESPONSE loops. */
    private fun exchange(apdu: ByteArray, isCancelled: () -> Boolean = { false }): ByteArray {
        if (isCancelled()) throw YubiKeyException(YubiKeyException.Reason.CANCELLED, "Cancelled")
        var reply = transmit(apdu)
        var data = ByteArray(0)
        var continuations = 0
        try {
            while (true) {
                if (reply.size < 2) {
                    reply.fill(0)
                    throw YubiKeyException(YubiKeyException.Reason.FAILED, "Short reply from the YubiKey")
                }
                val sw1 = reply[reply.size - 2].toInt() and 0xFF
                val sw2 = reply[reply.size - 1].toInt() and 0xFF
                val chunkLen = reply.size - 2
                if (data.size + chunkLen > MAX_APDU_RESPONSE_BYTES) {
                    reply.fill(0)
                    throw YubiKeyException(YubiKeyException.Reason.FAILED, "The YubiKey's response is too long")
                }
                val next = ByteArray(data.size + chunkLen)
                data.copyInto(next)
                reply.copyInto(next, data.size, 0, chunkLen)
                data.fill(0)
                reply.fill(0)
                data = next
                when {
                    sw1 == 0x90 && sw2 == 0x00 -> return data
                    sw1 == SW_MORE_DATA -> {
                        if (++continuations > MAX_CONTINUATIONS) {
                            throw YubiKeyException(YubiKeyException.Reason.FAILED, "Too many GET RESPONSE continuations from the YubiKey")
                        }
                        if (isCancelled()) throw YubiKeyException(YubiKeyException.Reason.CANCELLED, "Cancelled")
                        reply = transmit(byteArrayOf(CLA_ISO, INS_GET_RESPONSE, 0, 0, sw2.toByte()))
                    }
                    else -> throw statusError(sw1 shl 8 or sw2)
                }
            }
        } catch (e: Throwable) {
            data.fill(0)
            throw e
        }
    }

    companion object {
        private const val CLA_ISO: Byte = 0x00
        private const val INS_SELECT: Byte = 0xA4.toByte()
        private const val INS_GET_RESPONSE: Byte = 0xC0.toByte()
        private const val INS_API_REQ: Byte = 0x01
        private const val P1_SELECT_BY_NAME: Byte = 0x04
        private const val SW_MORE_DATA = 0x61
        private const val MAX_CONTINUATIONS = 16
        private const val MAX_APDU_RESPONSE_BYTES = 1024

        const val SW_CONDITIONS_NOT_SATISFIED = 0x6985
        const val SW_FILE_NOT_FOUND = 0x6A82

        /** KeePassXC's list (YubiKeyInterfacePCSC.h m_aid_codes), Yubico's own first. */
        val AIDS: List<ByteArray> = listOf(
            byteArrayOf(0xA0.toByte(), 0x00, 0x00, 0x05, 0x27, 0x20, 0x01),
            byteArrayOf(0xA0.toByte(), 0x00, 0x00, 0x05, 0x27, 0x21, 0x01),
            byteArrayOf(0xA0.toByte(), 0x00, 0x00, 0x06, 0x17, 0x00, 0x07, 0x53, 0x4E, 0xAF.toByte(), 0x01),
        )

        /** Yubico's Management applet (yubikit-android AppId.MANAGEMENT). */
        val MANAGEMENT_AID: ByteArray = byteArrayOf(0xA0.toByte(), 0x00, 0x00, 0x05, 0x27, 0x47, 0x11, 0x17)

        /** What a status word other than 90 00 / 61 xx means, keeping the word for the message. */
        fun statusError(sw: Int): YubiKeyException {
            val code = "%04X".format(sw)
            return when {
                // Conditions not satisfied: the key wants a touch or the applet timed out; tap again (a few times).
                sw == SW_CONDITIONS_NOT_SATISFIED -> YubiKeyException(YubiKeyException.Reason.REFUSED, "YubiKey status $code", statusWord = sw)
                sw == SW_FILE_NOT_FOUND || sw ushr 8 == 0x6D || sw ushr 8 == 0x6E ->
                    YubiKeyException(YubiKeyException.Reason.UNSUPPORTED, "Not supported by this key ($code)", statusWord = sw)
                else -> YubiKeyException(YubiKeyException.Reason.FAILED, "YubiKey error $code", statusWord = sw)
            }
        }
    }
}
