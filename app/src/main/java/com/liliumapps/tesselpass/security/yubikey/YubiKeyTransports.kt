package com.liliumapps.tesselpass.security.yubikey

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.nfc.TagLostException
import android.nfc.tech.IsoDep
import java.io.IOException

/** Yubico's USB vendor id (res/xml/yubikey_device_filter.xml). */
const val YUBICO_VENDOR_ID = 0x1050

/** Nitrokey's USB vendor id (Clay Logic / Nitrokey, Yubico-compatible HMAC-SHA1 challenge-response). */
const val NITROKEY_VENDOR_ID = 0x20A0

/** OnlyKey's USB vendor id (OpenMoko / CryptoTrust, Yubico-compatible HMAC-SHA1 challenge-response). */
const val ONLYKEY_VENDOR_ID = 0x1D50

/** All USB vendor ids accepted for Yubico-compatible OTP HID challenge-response. */
val SUPPORTED_CHALLENGE_RESPONSE_VENDOR_IDS: Set<Int> = setOf(
    YUBICO_VENDOR_ID,
    NITROKEY_VENDOR_ID,
    ONLYKEY_VENDOR_ID,
)

/**
 * A YubiKey plugged in over USB (USB-C, or USB-A through an OTG adapter), spoken to through its
 * OTP HID interface (the keyboard one: class HID, boot subclass, keyboard protocol) with feature
 * reports sent as control transfers, as yubikit-android's UsbOtpConnection does. Claiming the
 * interface detaches Android's keyboard driver from it until [close].
 */
class UsbYubiKey private constructor(
    private val device: UsbDevice,
    private val connection: UsbDeviceConnection,
    private val hid: UsbInterface,
) : YubiKeyConnection {

    private val stateLock = Any()
    @Volatile private var closed = false
    private var activeTransfers = 0
    private var hardwareClosed = false

    @Volatile override var lastStatus: OtpStatus? = null
        private set

    override val kind = YubiKeyConnection.Kind.USB
    override val isConnected: Boolean get() = !closed

    val deviceName: String get() = device.deviceName

    private val transport = object : OtpHidProtocol.Transport {
        override fun getFeatureReport(report: ByteArray) = transfer(UsbConstants.USB_DIR_IN, HID_GET_REPORT, report)
        override fun setFeatureReport(report: ByteArray) = transfer(UsbConstants.USB_DIR_OUT, HID_SET_REPORT, report)
    }

    private fun transfer(direction: Int, request: Int, report: ByteArray) {
        synchronized(stateLock) {
            if (closed) throw YubiKeyException(YubiKeyException.Reason.DISCONNECTED, "The YubiKey was unplugged")
            activeTransfers++
        }
        try {
            val count = connection.controlTransfer(
                direction or UsbConstants.USB_TYPE_CLASS or RECIPIENT_INTERFACE,
                request,
                REPORT_TYPE_FEATURE shl 8,
                hid.id,
                report,
                report.size,
                TRANSFER_TIMEOUT_MS,
            )
            if (count != report.size) throw YubiKeyException(YubiKeyException.Reason.DISCONNECTED, "USB transfer failed")
        } finally {
            synchronized(stateLock) {
                activeTransfers--
                closeHardwareIfReadyLocked()
            }
        }
    }

    private fun closeHardwareIfReadyLocked() {
        if (closed && activeTransfers == 0 && !hardwareClosed) {
            hardwareClosed = true
            runCatching { connection.releaseInterface(hid) }
            runCatching { connection.close() }
        }
    }

    override fun challengeResponse(slot: Int, challenge: ByteArray, onTouch: () -> Unit, isCancelled: () -> Boolean): ByteArray =
        usb {
            OtpHidProtocol(transport).challengeResponse(OtpHidProtocol.hmacCommand(slot), challenge, onTouch, isCancelled) { lastStatus = it }
        }

    override fun slotStatus(): OtpStatus? = usb { OtpHidProtocol(transport).readStatus().also { lastStatus = it } }

    private fun <T> usb(block: () -> T): T = synchronized(this) {
        try {
            block()
        } catch (e: YubiKeyException) {
            throw e
        } catch (e: RuntimeException) {
            throw YubiKeyException(YubiKeyException.Reason.DISCONNECTED, "USB transfer failed", e)
        }
    }

    override fun close() {
        synchronized(stateLock) {
            if (closed) return
            closed = true
            closeHardwareIfReadyLocked()
        }
    }

    companion object {
        private const val RECIPIENT_INTERFACE = 0x01
        private const val HID_GET_REPORT = 0x01
        private const val HID_SET_REPORT = 0x09
        private const val REPORT_TYPE_FEATURE = 0x03
        private const val TRANSFER_TIMEOUT_MS = 1_000
        private const val SUBCLASS_BOOT = 1
        private const val PROTOCOL_KEYBOARD = 1

        fun isSupportedVendorId(vendorId: Int): Boolean = vendorId in SUPPORTED_CHALLENGE_RESPONSE_VENDOR_IDS

        fun isYubiKey(device: UsbDevice): Boolean = isSupportedVendorId(device.vendorId) && otpInterface(device) != null

        /**
         * A Yubico device without the OTP keyboard interface: a YubiKey whose OTP application is
         * turned off over USB (Interfaces in Yubico Authenticator / YubiKey Manager). Its other
         * interfaces (FIDO, CCID) are listed without asking for USB access.
         */
        fun isOtpTurnedOff(device: UsbDevice): Boolean = device.vendorId == YUBICO_VENDOR_ID && otpInterface(device) == null

        /** The OTP (keyboard) HID interface, or null when the key's OTP application is turned off. */
        private fun otpInterface(device: UsbDevice): UsbInterface? =
            (0 until device.interfaceCount).map(device::getInterface).firstOrNull {
                isOtpInterface(it.interfaceClass, it.interfaceSubclass, it.interfaceProtocol)
            }

        /** Class HID, boot subclass, keyboard protocol: the OTP interface (FIDO is HID too, but not a boot keyboard). */
        fun isOtpInterface(interfaceClass: Int, subclass: Int, protocol: Int): Boolean =
            interfaceClass == UsbConstants.USB_CLASS_HID && subclass == SUBCLASS_BOOT && protocol == PROTOCOL_KEYBOARD

        /** Open [device], which the app must have permission for. */
        fun open(manager: UsbManager, device: UsbDevice): UsbYubiKey {
            val hid = otpInterface(device) ?: throw YubiKeyException(YubiKeyException.Reason.UNSUPPORTED, "No OTP interface")
            val connection = manager.openDevice(device) ?: throw YubiKeyException(YubiKeyException.Reason.NO_PERMISSION, "Couldn't open the YubiKey")
            if (!connection.claimInterface(hid, true)) {
                connection.close()
                throw YubiKeyException(YubiKeyException.Reason.FAILED, "Couldn't claim the YubiKey's OTP interface")
            }
            return UsbYubiKey(device, connection, hid)
        }
    }
}

/** A YubiKey held to the phone (NFC, ISO-DEP), valid while it stays in the field. */
class NfcYubiKey private constructor(private val isoDep: IsoDep) : YubiKeyConnection {

    @Volatile private var closed = false

    override val kind = YubiKeyConnection.Kind.NFC
    override val isConnected: Boolean get() = !closed && runCatching { isoDep.isConnected }.getOrDefault(false)

    @Volatile override var lastStatus: OtpStatus? = null
        private set

    override fun challengeResponse(slot: Int, challenge: ByteArray, onTouch: () -> Unit, isCancelled: () -> Boolean): ByteArray {
        if (isCancelled()) throw YubiKeyException(YubiKeyException.Reason.CANCELLED, "Cancelled")
        return nfc(isCancelled) { protocol ->
            protocol.challengeResponse(OtpHidProtocol.hmacCommand(slot), challenge, isCancelled = isCancelled)
        }
    }

    override fun slotStatus(): OtpStatus? = nfc { it.readStatus() }

    private fun <T> nfc(isCancelled: () -> Boolean = { false }, block: (OtpApduProtocol) -> T): T =
        synchronized(this) {
            if (isCancelled()) throw YubiKeyException(YubiKeyException.Reason.CANCELLED, "Cancelled")
            if (closed) throw YubiKeyException(YubiKeyException.Reason.DISCONNECTED, "The YubiKey moved away")
            val protocol = OtpApduProtocol(isoDep::transceive)
            try {
                if (!isoDep.isConnected) {
                    isoDep.connect()
                    isoDep.timeout = TIMEOUT_MS
                }
                block(protocol)
            } catch (e: YubiKeyException) {
                throw e
            } catch (e: TagLostException) {
                if (isCancelled()) throw YubiKeyException(YubiKeyException.Reason.CANCELLED, "Cancelled", e)
                throw YubiKeyException(YubiKeyException.Reason.DISCONNECTED, "The YubiKey moved away", e)
            } catch (e: IOException) {
                if (isCancelled()) throw YubiKeyException(YubiKeyException.Reason.CANCELLED, "Cancelled", e)
                throw YubiKeyException(YubiKeyException.Reason.DISCONNECTED, "NFC failed", e)
            } catch (e: RuntimeException) {
                // SecurityException / IllegalStateException when the tag object is stale (the key
                // left and came back, or the connection was closed meanwhile).
                if (isCancelled()) throw YubiKeyException(YubiKeyException.Reason.CANCELLED, "Cancelled", e)
                throw YubiKeyException(YubiKeyException.Reason.DISCONNECTED, "NFC tag is stale", e)
            } finally {
                protocol.lastStatus?.let { lastStatus = it }
                if (closed) runCatching { isoDep.close() }
            }
        }

    override fun close() {
        if (closed) return
        closed = true
        // IsoDep.close() is thread-safe and aborts an in-flight transceive() without blocking the caller.
        runCatching { isoDep.close() }
    }

    companion object {
        const val TIMEOUT_MS = 5_000

        /** Connect to a tag just discovered (reader mode's thread); null if it already left. */
        fun connect(isoDep: IsoDep): NfcYubiKey? = try {
            isoDep.connect()
            isoDep.timeout = TIMEOUT_MS
            NfcYubiKey(isoDep)
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }
}
