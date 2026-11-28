package com.liliumapps.tesselpass.debugtools

import android.nfc.cardemulation.HostApduService
import android.os.Bundle

/**
 * Debug builds only: answers an NFC reader the way a YubiKey's OTP applet does for
 * challenge-response: SELECT of AID A0 00 00 05 27 20 01, then `00 01 <slot> 00 Lc <challenge>`
 * with slot 0x30 (slot 1) or 0x38 (slot 2), replying with the 20-byte HMAC-SHA1 and 90 00.
 */
class FakeYubiKeyService : HostApduService() {

    override fun processCommandApdu(apdu: ByteArray, extras: Bundle?): ByteArray {
        if (!FakeYubiKey.enabled(this)) return SW_CONDITIONS_NOT_SATISFIED
        if (apdu.size < 4) return SW_WRONG_LENGTH
        val ins = apdu[1].toInt() and 0xFF
        val p1 = apdu[2].toInt() and 0xFF
        return when {
            // SELECT by name: answer like the OTP applet (firmware version 5.4.3, status bytes whose
            // touch level marks each slot with a secret as programmed, not touch-triggered).
            ins == 0xA4 -> byteArrayOf(0x05, 0x04, 0x03, 0x01, touchLevel().toByte(), 0x00) + SW_OK
            ins == 0x01 && (p1 == SLOT_1 || p1 == SLOT_2) -> {
                val challenge = data(apdu) ?: return SW_WRONG_LENGTH
                val slot = FakeYubiKey.slot(this, if (p1 == SLOT_1) 1 else 2)
                val response = FakeYubiKey.respond(slot, challenge) ?: return SW_CONDITIONS_NOT_SATISFIED
                FakeYubiKey.answered++
                response + SW_OK
            }
            else -> SW_INS_NOT_SUPPORTED
        }
    }

    override fun onDeactivated(reason: Int) = Unit

    /** CONFIG1_VALID (0x01) / CONFIG2_VALID (0x02) for the slots that have a secret. */
    private fun touchLevel(): Int =
        (if (FakeYubiKey.slot(this, 1).secretHex.isNotEmpty()) 0x01 else 0) or
            (if (FakeYubiKey.slot(this, 2).secretHex.isNotEmpty()) 0x02 else 0)

    /** The command's data field (short Lc). */
    private fun data(apdu: ByteArray): ByteArray? {
        if (apdu.size < 5) return ByteArray(0)
        val lc = apdu[4].toInt() and 0xFF
        if (apdu.size < 5 + lc) return null
        return apdu.copyOfRange(5, 5 + lc)
    }

    private companion object {
        const val SLOT_1 = 0x30
        const val SLOT_2 = 0x38
        val SW_OK = byteArrayOf(0x90.toByte(), 0x00)
        val SW_WRONG_LENGTH = byteArrayOf(0x67, 0x00)
        val SW_CONDITIONS_NOT_SATISFIED = byteArrayOf(0x69, 0x85.toByte())
        val SW_INS_NOT_SUPPORTED = byteArrayOf(0x6D, 0x00)
    }
}
