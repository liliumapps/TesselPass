package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.security.yubikey.NITROKEY_VENDOR_ID
import com.liliumapps.tesselpass.security.yubikey.ONLYKEY_VENDOR_ID
import com.liliumapps.tesselpass.security.yubikey.UsbYubiKey
import com.liliumapps.tesselpass.security.yubikey.YUBICO_VENDOR_ID
import com.liliumapps.tesselpass.util.ShortcutAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareKeyAndShortcutsTest {

    @Test
    fun `supports Yubico, Nitrokey, and OnlyKey USB vendor IDs`() {
        assertTrue(UsbYubiKey.isSupportedVendorId(YUBICO_VENDOR_ID))
        assertTrue(UsbYubiKey.isSupportedVendorId(NITROKEY_VENDOR_ID))
        assertTrue(UsbYubiKey.isSupportedVendorId(ONLYKEY_VENDOR_ID))
        assertTrue(UsbYubiKey.isSupportedVendorId(0x1050))
        assertTrue(UsbYubiKey.isSupportedVendorId(0x20A0))
        assertTrue(UsbYubiKey.isSupportedVendorId(0x1D50))

        assertFalse(UsbYubiKey.isSupportedVendorId(0x0000))
        assertFalse(UsbYubiKey.isSupportedVendorId(0x18D1))
    }

    @Test
    fun `maps launcher shortcut intent actions accurately`() {
        assertEquals(ShortcutAction.SEARCH, ShortcutAction.fromIntentAction(ShortcutAction.SEARCH.intentAction))
        assertEquals(ShortcutAction.CODES, ShortcutAction.fromIntentAction(ShortcutAction.CODES.intentAction))
        assertEquals(ShortcutAction.GENERATOR, ShortcutAction.fromIntentAction(ShortcutAction.GENERATOR.intentAction))
        assertEquals(ShortcutAction.LOCK, ShortcutAction.fromIntentAction(ShortcutAction.LOCK.intentAction))
        assertNull(ShortcutAction.fromIntentAction("android.intent.action.MAIN"))
        assertNull(ShortcutAction.fromIntentAction(null))
    }
}
