package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.data.kdbx.KdbxChallenge
import com.liliumapps.tesselpass.security.yubikey.OtpApduProtocol
import com.liliumapps.tesselpass.security.yubikey.OtpHidProtocol
import com.liliumapps.tesselpass.security.yubikey.OtpStatus
import com.liliumapps.tesselpass.security.yubikey.SlotState
import com.liliumapps.tesselpass.security.yubikey.UsbYubiKey
import com.liliumapps.tesselpass.security.yubikey.YubiKeyException
import com.liliumapps.tesselpass.security.yubikey.YubiKeySession
import com.liliumapps.tesselpass.ui.UiText
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The YubiKey OTP application's USB HID framing (ykcore / yubikit-android OtpProtocol) and its
 * NFC APDUs (KeePassXC YubiKeyInterfacePCSC), against simulated keys. Test secrets only.
 */
class YubiKeyProtocolTest {

    private val secret = SoftYubiKey.KEEPASSXC_TEST_SECRET

    /** The protocol on a fake clock that sleeping advances. */
    private fun hid(key: OtpHidProtocol.Transport): OtpHidProtocol {
        var now = 0L
        return OtpHidProtocol(key, sleep = { now += it }, clock = { now })
    }
    private val challenge = KdbxChallenge.yubiKeyChallenge("UnitTest".toByteArray())

    @Test
    fun crc16_matchesYubicoResidue() {
        // A block followed by its inverted CRC (little-endian) leaves the residue 0xF0B8.
        val data = "123456789".toByteArray()
        val crc = OtpHidProtocol.crc16(data).inv() and 0xFFFF
        val framed = data + byteArrayOf((crc and 0xFF).toByte(), (crc ushr 8).toByte())
        assertEquals(OtpHidProtocol.CRC_OK_RESIDUAL, OtpHidProtocol.crc16(framed))
        // CRC-16/ISO-13239 (X.25 without the final xor): check value of "123456789" is 0x906E inverted.
        assertEquals(0x906E, OtpHidProtocol.crc16(data).inv() and 0xFFFF)
    }

    @Test
    fun usb_challengeResponse_givesTheHmac_keePassXcVector() {
        val key = SimulatedHidKey(mapOf(2 to secret))
        val response = hid(key).challengeResponse(OtpHidProtocol.SLOT_CHAL_HMAC2, challenge, onTouch = {}, isCancelled = { false })
        assertArrayEquals(SoftYubiKey.respond(secret, challenge), response)
        assertEquals("2f7802c7112c301303526e7737b54d546c905076dca6e9538edf761a2264cd70", with(SoftYubiKey) { KdbxChallenge.result(response).toHex() })
        // The frame the key got: payload, command byte, CRC of the payload; read state reset after.
        assertEquals(OtpHidProtocol.SLOT_CHAL_HMAC2, key.lastCommand)
        assertTrue(key.crcOk)
        assertTrue(key.resetAfterRead)
        // All-zero parts are skipped except the first and last (ykcore yk_write_to_key).
        assertTrue(key.writtenSequences.first() == 0 && key.writtenSequences.last() == 9)
    }

    @Test
    fun usb_slot1_usesItsOwnCommand() {
        val key = SimulatedHidKey(mapOf(1 to secret))
        val response = hid(key).challengeResponse(OtpHidProtocol.hmacCommand(1), challenge, {}, { false })
        assertEquals(0x30, key.lastCommand)
        assertArrayEquals(SoftYubiKey.respond(secret, challenge), response)
    }

    @Test
    fun usb_touch_isAskedFor_thenAnswered() {
        val key = SimulatedHidKey(mapOf(2 to secret), touchPolls = 5)
        var touched = 0
        val response = hid(key).challengeResponse(OtpHidProtocol.SLOT_CHAL_HMAC2, challenge, onTouch = { touched++ }, isCancelled = { false })
        assertEquals(1, touched)
        assertArrayEquals(SoftYubiKey.respond(secret, challenge), response)
    }

    @Test
    fun usb_noTouch_timesOut() {
        val key = SimulatedHidKey(mapOf(2 to secret), touchPolls = 5, touchGivenUp = true)
        val error = runCatching {
            hid(key).challengeResponse(OtpHidProtocol.SLOT_CHAL_HMAC2, challenge, {}, { false })
        }.exceptionOrNull() as YubiKeyException
        assertEquals(YubiKeyException.Reason.TOUCH_TIMEOUT, error.reason)
    }

    @Test
    fun usb_emptySlot_isRefusedWithoutAChallenge() {
        val key = SimulatedHidKey(mapOf(1 to secret))
        val error = runCatching {
            hid(key).challengeResponse(OtpHidProtocol.SLOT_CHAL_HMAC2, challenge, {}, { false })
        }.exceptionOrNull() as YubiKeyException
        assertEquals(YubiKeyException.Reason.EMPTY_SLOT, error.reason)
        assertEquals(0, key.challenges)
    }

    @Test
    fun usb_otpSlot_isRefusedWithoutAChallenge() {
        // The real phone's YubiKey 4.3.7: factory Yubico OTP in slot 1, a static password in slot 2.
        val key = SimulatedHidKey(mapOf(1 to SimSlot.Otp, 2 to SimSlot.Otp), firmware = intArrayOf(4, 3, 7))
        for (command in listOf(OtpHidProtocol.SLOT_CHAL_HMAC1, OtpHidProtocol.SLOT_CHAL_HMAC2)) {
            val error = runCatching { hid(key).challengeResponse(command, challenge, {}, { false }) }.exceptionOrNull() as YubiKeyException
            assertEquals(YubiKeyException.Reason.SLOT_HOLDS_OTP, error.reason)
        }
        assertEquals(0, key.challenges)
    }

    @Test
    fun usb_programmedSlotThatDoesntAnswer_isNotChallengeResponse() {
        val key = SimulatedHidKey(mapOf(2 to SimSlot.Programmed))
        var status: OtpStatus? = null
        val error = runCatching {
            hid(key).challengeResponse(OtpHidProtocol.SLOT_CHAL_HMAC2, challenge, {}, { false }) { status = it }
        }.exceptionOrNull() as YubiKeyException
        assertEquals(YubiKeyException.Reason.NOT_CHALLENGE_RESPONSE, error.reason)
        assertEquals(1, key.challenges)
        assertEquals(SlotState.PROGRAMMED_NOT_TOUCH, status!!.slot(2))
    }

    @Test
    fun usb_readStatus_withoutAChallenge() {
        val key = SimulatedHidKey(mapOf(1 to SimSlot.Otp, 2 to SimSlot.ChallengeResponse(secret)), firmware = intArrayOf(5, 2, 7))
        val status = hid(key).readStatus()!!
        assertEquals("5.2.7", status.firmware)
        assertEquals(SlotState.TOUCH_TRIGGERED, status.slot(1))
        assertEquals(SlotState.PROGRAMMED_NOT_TOUCH, status.slot(2))
        assertEquals(0, key.challenges)
        assertTrue(key.writtenSequences.isEmpty())
    }

    // ---- Status parsing -------------------------------------------------------------

    /** An 8-byte feature report: byte 0 unused, version, programming sequence, touch level (LE), status byte. */
    private fun report(vararg bytes: Int) = ByteArray(8) { bytes[it].toByte() }

    @Test
    fun usbStatus_yubiKey4_bothSlotsTouchTriggered() {
        // What the YubiKey 4 (fw 4.3.7) on the phone reported: both slots valid and touch-triggered.
        val status = OtpStatus.fromFeatureReport(report(0x00, 4, 3, 7, 0x05, 0x0F, 0x00, 0x00))!!
        assertEquals("4.3.7", status.firmware)
        assertEquals(5, status.programmingSequence)
        assertEquals(SlotState.TOUCH_TRIGGERED, status.slot(1))
        assertEquals(SlotState.TOUCH_TRIGGERED, status.slot(2))
        assertTrue(status.noneCanAnswer)
        assertEquals(null, status.autoPick)
    }

    @Test
    fun usbStatus_slotStates_andTheAutoPick() {
        fun status(touch: Int) = OtpStatus.fromFeatureReport(report(0x00, 5, 4, 3, 1, touch and 0xFF, touch ushr 8, 0x00))!!
        // Factory key: Yubico OTP in slot 1, slot 2 empty.
        status(OtpStatus.CONFIG1_VALID or OtpStatus.CONFIG1_TOUCH).let {
            assertEquals(SlotState.TOUCH_TRIGGERED, it.slot(1))
            assertEquals(SlotState.EMPTY, it.slot(2))
            assertTrue(it.noneCanAnswer)
        }
        // Factory OTP in slot 1, challenge-response in slot 2: slot 2 is picked.
        status(OtpStatus.CONFIG1_VALID or OtpStatus.CONFIG1_TOUCH or OtpStatus.CONFIG2_VALID).let {
            assertEquals(SlotState.PROGRAMMED_NOT_TOUCH, it.slot(2))
            assertEquals(listOf(2), it.usableSlots)
            assertEquals(2, it.autoPick)
        }
        // Challenge-response in slot 1 only.
        assertEquals(1, status(OtpStatus.CONFIG1_VALID).autoPick)
        // Both could answer: the person chooses.
        status(OtpStatus.CONFIG1_VALID or OtpStatus.CONFIG2_VALID).let {
            assertEquals(listOf(2, 1), it.usableSlots)
            assertEquals(null, it.autoPick)
            assertTrue(!it.noneCanAnswer)
        }
        // Empty key.
        assertTrue(status(0).noneCanAnswer)
        // The LED bit (0x10) changes nothing.
        assertEquals(2, status(OtpStatus.CONFIG2_VALID or 0x10).autoPick)
    }

    @Test
    fun usbStatus_olderFirmware_saysLess() {
        // Before 2.1 nothing is known; before 3.0 only whether a slot is programmed.
        val old = OtpStatus.fromFeatureReport(report(0, 2, 0, 9, 1, 0x03, 0, 0))!!
        assertEquals(SlotState.UNKNOWN, old.slot(1))
        assertEquals(SlotState.UNKNOWN, old.slot(2))
        val two = OtpStatus.fromFeatureReport(report(0, 2, 2, 0, 1, OtpStatus.CONFIG1_VALID or OtpStatus.CONFIG1_TOUCH, 0, 0))!!
        assertEquals(SlotState.UNKNOWN, two.slot(1))
        assertEquals(SlotState.EMPTY, two.slot(2))
        assertEquals(1, two.autoPick)
        assertEquals(null, OtpStatus.fromFeatureReport(ByteArray(4)))
    }

    @Test
    fun nfcStatus_fromTheSelectResponse() {
        // Version, programming sequence, touch level (LE): slot 1 OTP, slot 2 challenge-response.
        val data = byteArrayOf(5, 4, 3, 7, 0x07, 0x00)
        val status = OtpStatus.fromSelectResponse(data)!!
        assertEquals("5.4.3", status.firmware)
        assertEquals(7, status.programmingSequence)
        assertEquals(SlotState.TOUCH_TRIGGERED, status.slot(1))
        assertEquals(SlotState.PROGRAMMED_NOT_TOUCH, status.slot(2))
        // The Management applet's version wins; 5.0.0–5.2.4 give no usable flags over NFC (yubikit-android).
        val dummy = OtpStatus.fromSelectResponse(data, managementVersion = Triple(5, 1, 2))!!
        assertEquals("5.1.2", dummy.firmware)
        assertEquals(SlotState.UNKNOWN, dummy.slot(1))
        assertEquals(SlotState.UNKNOWN, dummy.slot(2))
        assertEquals(null, dummy.autoPick)
        assertTrue(!dummy.noneCanAnswer)
        assertEquals(SlotState.TOUCH_TRIGGERED, OtpStatus.fromSelectResponse(data, Triple(5, 2, 5))!!.slot(1))
        assertEquals(null, OtpStatus.fromSelectResponse(byteArrayOf(5, 4, 3)))
        assertEquals(Triple(5, 4, 3), OtpStatus.parseVersion("5.4.3"))
        assertEquals(Triple(5, 7, 1), OtpStatus.parseVersion("Virtual mgmt - FW version 5.7.1"))
        assertEquals(null, OtpStatus.parseVersion("none"))
    }

    @Test
    fun usbInterfaces_otpIsTheBootKeyboard() {
        assertTrue(UsbYubiKey.isOtpInterface(3, 1, 1))
        // FIDO is HID too, but not a boot keyboard: a key with only FIDO / CCID has OTP turned off.
        assertTrue(!UsbYubiKey.isOtpInterface(3, 0, 0))
        assertTrue(!UsbYubiKey.isOtpInterface(11, 0, 0))
    }

    @Test
    fun usb_cancelWhileWaitingForTouch_resetsTheKey() {
        val key = SimulatedHidKey(mapOf(2 to secret), touchPolls = 1_000)
        var polls = 0
        val error = runCatching {
            hid(key).challengeResponse(OtpHidProtocol.SLOT_CHAL_HMAC2, challenge, {}, { ++polls > 3 })
        }.exceptionOrNull() as YubiKeyException
        assertEquals(YubiKeyException.Reason.CANCELLED, error.reason)
        assertTrue(key.resetAfterRead)
    }

    @Test
    fun nfc_selectsTheOtpApplet_thenAsksTheSlot() {
        val card = SimulatedApduKey(mapOf(2 to secret))
        val response = OtpApduProtocol(card::transmit).challengeResponse(OtpHidProtocol.SLOT_CHAL_HMAC2, challenge)
        assertArrayEquals(SoftYubiKey.respond(secret, challenge), response)
        // Management first (the firmware version), then the OTP applet.
        assertEquals("00a4040008a000000527471117", card.commands[0])
        assertEquals("00a4040007a0000005272001", card.commands[1])
        assertTrue(card.commands.last().startsWith("0001380040"))
        assertEquals(5 + 64, card.commands.last().length / 2)
    }

    @Test
    fun nfc_followsMoreDataWithGetResponse() {
        val card = SimulatedApduKey(mapOf(2 to secret), chunked = true)
        val response = OtpApduProtocol(card::transmit).challengeResponse(OtpHidProtocol.SLOT_CHAL_HMAC2, challenge)
        assertArrayEquals(SoftYubiKey.respond(secret, challenge), response)
        assertTrue(card.commands.any { it.startsWith("00c00000") })
    }

    @Test
    fun nfc_triesKeePassXcsOtherAids() {
        val card = SimulatedApduKey(mapOf(2 to secret), aid = OtpApduProtocol.AIDS[1])
        val response = OtpApduProtocol(card::transmit).challengeResponse(OtpHidProtocol.SLOT_CHAL_HMAC2, challenge)
        assertArrayEquals(SoftYubiKey.respond(secret, challenge), response)
    }

    @Test
    fun nfc_errors() {
        fun reason(card: SimulatedApduKey) = (runCatching {
            OtpApduProtocol(card::transmit).challengeResponse(OtpHidProtocol.SLOT_CHAL_HMAC2, challenge)
        }.exceptionOrNull() as YubiKeyException).reason
        assertEquals(YubiKeyException.Reason.EMPTY_SLOT, reason(SimulatedApduKey(mapOf(1 to secret))))
        assertEquals(YubiKeyException.Reason.SLOT_HOLDS_OTP, reason(SimulatedApduKey(mapOf(2 to SimSlot.Otp))))
        assertEquals(YubiKeyException.Reason.NOT_CHALLENGE_RESPONSE, reason(SimulatedApduKey(mapOf(2 to SimSlot.Programmed))))
        assertEquals(YubiKeyException.Reason.UNSUPPORTED, reason(SimulatedApduKey(emptyMap<Int, SimSlot>(), aid = byteArrayOf(1, 2, 3), management = false)))
        assertEquals(YubiKeyException.Reason.REFUSED, reason(SimulatedApduKey(mapOf(2 to secret), conditionsNotSatisfied = true)))
    }

    @Test
    fun nfc_slotThatCantAnswer_isNeverChallenged() {
        val card = SimulatedApduKey(mapOf(1 to SimSlot.Otp, 2 to SimSlot.Empty))
        runCatching { OtpApduProtocol(card::transmit).challengeResponse(OtpHidProtocol.SLOT_CHAL_HMAC1, challenge) }
        assertEquals(0, card.challenges)
    }

    @Test
    fun nfc_otpTurnedOff_isToldApart() {
        // Management answers, the OTP applet doesn't: OTP over NFC is turned off.
        val off = SimulatedApduKey(mapOf(2 to SimSlot.ChallengeResponse(secret)), otpApplet = false)
        val error = runCatching { OtpApduProtocol(off::transmit).readStatus() }.exceptionOrNull() as YubiKeyException
        assertEquals(YubiKeyException.Reason.OTP_DISABLED, error.reason)
        // A card answering neither isn't a YubiKey.
        val other = SimulatedApduKey(emptyMap<Int, SimSlot>(), management = false, otpApplet = false)
        assertEquals(YubiKeyException.Reason.UNSUPPORTED, (runCatching { OtpApduProtocol(other::transmit).readStatus() }.exceptionOrNull() as YubiKeyException).reason)
    }

    @Test
    fun nfc_readStatus_withoutAChallenge() {
        val card = SimulatedApduKey(mapOf(1 to SimSlot.Otp, 2 to SimSlot.ChallengeResponse(secret)), firmware = "5.7.1")
        val status = OtpApduProtocol(card::transmit).readStatus()!!
        assertEquals("5.7.1", status.firmware)
        assertEquals(2, status.autoPick)
        assertEquals(0, card.challenges)
    }

    @Test
    fun nfc_statusWords_keepTheirCode() {
        fun error(word: Int) = runCatching {
            OtpApduProtocol(SimulatedApduKey(mapOf(2 to SimSlot.ChallengeResponse(secret)), challengeStatus = word)::transmit)
                .challengeResponse(OtpHidProtocol.SLOT_CHAL_HMAC2, challenge)
        }.exceptionOrNull() as YubiKeyException
        error(0x6985).let {
            assertEquals(YubiKeyException.Reason.REFUSED, it.reason)
            assertEquals(0x6985, it.statusWord)
        }
        error(0x6F00).let {
            assertEquals(YubiKeyException.Reason.FAILED, it.reason)
            assertEquals(0x6F00, it.statusWord)
            // The message the person sees names the code.
            val text = YubiKeySession.message(it.reason, 2, it.statusWord) as UiText.Res
            assertEquals(R.string.yubikey_error_status, text.id)
            assertEquals(listOf<Any>("6F00"), text.args)
        }
        val refused = YubiKeySession.message(YubiKeyException.Reason.REFUSED, 2, 0x6985) as UiText.Res
        assertEquals(R.string.yubikey_error_refused, refused.id)
        assertEquals(listOf<Any>("6985"), refused.args)
        // An unknown word in the 6A range other than 6A82 is a failure with its code, not "unsupported".
        assertEquals(YubiKeyException.Reason.FAILED, OtpApduProtocol.statusError(0x6A80).reason)
        assertEquals(YubiKeyException.Reason.UNSUPPORTED, OtpApduProtocol.statusError(0x6D00).reason)
    }

    @Test
    fun nfc_rogueInfiniteContinuationLoop_failsBounded() {
        var calls = 0
        val protocol = OtpApduProtocol { apdu ->
            calls++
            // First SELECT Management fails cleanly, second SELECT OTP returns endless 61 FF continuations.
            if (calls == 1) byteArrayOf(0x6A, 0x82.toByte())
            else ByteArray(32) + byteArrayOf(0x61, 0xFF.toByte())
        }
        val error = runCatching {
            protocol.challengeResponse(OtpHidProtocol.SLOT_CHAL_HMAC2, challenge)
        }.exceptionOrNull() as YubiKeyException
        assertEquals(YubiKeyException.Reason.FAILED, error.reason)
        assertTrue("Expected bounded APDU exchange, got $calls calls", calls <= 25)
    }
}
