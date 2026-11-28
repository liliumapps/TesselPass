package com.liliumapps.tesselpass

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Manual diagnostic for a YubiKey plugged into the test phone: lists it, opens its OTP interface
 * and reads its status (firmware, which slots are configured, touch needed). No challenge is
 * sent and nothing secret is read. Run only on demand:
 * `adb shell am instrument -w -e class com.liliumapps.tesselpass.YubiKeyDiagnosticTest …`
 */
class YubiKeyDiagnosticTest {
    @Test
    fun describeAttachedYubiKey() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(UsbManager::class.java)
        val keys = manager.deviceList.values.filter { it.vendorId == 0x1050 }
        assumeTrue("No YubiKey plugged in", keys.isNotEmpty())
        for (device in keys) {
            log("device ${device.productName} pid=0x%04x interfaces=${device.interfaceCount} permission=${manager.hasPermission(device)}".format(device.productId))
            for (i in 0 until device.interfaceCount) {
                val itf = device.getInterface(i)
                log("  interface $i class=${itf.interfaceClass} subclass=${itf.interfaceSubclass} protocol=${itf.interfaceProtocol}")
            }
            val otp = (0 until device.interfaceCount).map(device::getInterface).firstOrNull {
                it.interfaceClass == UsbConstants.USB_CLASS_HID && it.interfaceSubclass == 1 && it.interfaceProtocol == 1
            }
            if (otp == null) { log("  no OTP (keyboard) interface: the OTP application may be turned off"); continue }
            val connection = manager.openDevice(device)
            if (connection == null) { log("  openDevice failed (no permission?)"); continue }
            log("  claimInterface=${connection.claimInterface(otp, true)}")
            val report = ByteArray(8)
            val read = connection.controlTransfer(
                UsbConstants.USB_DIR_IN or UsbConstants.USB_TYPE_CLASS or 0x01, 0x01, 0x03 shl 8, otp.id, report, report.size, 1000,
            )
            log("  status read=$read bytes")
            if (read == 8) {
                val touch = (report[5].toInt() and 0xFF) or ((report[6].toInt() and 0xFF) shl 8)
                log("  firmware ${report[1]}.${report[2]}.${report[3]} programmingSequence=${report[4]}")
                log("  slot 1 configured=${touch and 0x01 != 0}  slot 2 configured=${touch and 0x02 != 0}  slot1 touch=${touch and 0x04 != 0} slot2 touch=${touch and 0x08 != 0}")
            }
            connection.releaseInterface(otp)
            connection.close()
        }
    }

    /** Sends a random, throwaway challenge (nothing to do with any vault) to each slot through the app's own code. */
    @Test
    fun tryChallengeResponseOnEachSlot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(UsbManager::class.java)
        val device = manager.deviceList.values.firstOrNull { com.liliumapps.tesselpass.security.yubikey.UsbYubiKey.isYubiKey(it) }
        assumeTrue("No YubiKey plugged in", device != null)
        for (slot in listOf(2, 1)) {
            val key = com.liliumapps.tesselpass.security.yubikey.UsbYubiKey.open(manager, device!!)
            try {
                val challenge = ByteArray(32).also(java.security.SecureRandom()::nextBytes)
                val padded = com.liliumapps.tesselpass.data.kdbx.KdbxChallenge.yubiKeyChallenge(challenge)
                val response = key.challengeResponse(slot, padded, onTouch = { log("  slot $slot: waiting for touch… touch the key") }, isCancelled = { false })
                log("slot $slot: challenge-response OK (${response.size}-byte response)")
                response.fill(0)
            } catch (e: com.liliumapps.tesselpass.security.yubikey.YubiKeyException) {
                log("slot $slot: FAILED reason=${e.reason} (${e.message})")
            } finally {
                key.close()
            }
        }
    }

    private fun log(line: String) {
        Log.i(TAG, line)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("stream", line + "\n") })
    }

    private companion object { const val TAG = "YubiKeyDiagnostic" }
}
