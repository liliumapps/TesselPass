package com.liliumapps.tesselpass

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.security.LockedSettingsPolicy

class LockedSettingsPolicyTest {

    @Test
    fun autoLockOnlyGetsShorter() {
        assertTrue(LockedSettingsPolicy.allowsAutoLock(current = 60, new = 15))
        assertTrue(LockedSettingsPolicy.allowsAutoLock(current = 60, new = 0))
        assertTrue(LockedSettingsPolicy.allowsAutoLock(current = 60, new = 60))
        assertFalse(LockedSettingsPolicy.allowsAutoLock(current = 60, new = 900))
        assertFalse(LockedSettingsPolicy.allowsAutoLock(current = 0, new = 15))
    }

    @Test
    fun clipboardOnlyClearsSooner() {
        assertTrue(LockedSettingsPolicy.allowsClipboardClear(current = 60, new = 15))
        assertTrue(LockedSettingsPolicy.allowsClipboardClear(current = 0, new = 120))
        assertFalse(LockedSettingsPolicy.allowsClipboardClear(current = 30, new = 60))
        assertFalse(LockedSettingsPolicy.allowsClipboardClear(current = 30, new = 0))
    }

    @Test
    fun switchesOnlyTurnOn() {
        assertTrue(LockedSettingsPolicy.allowsSwitch(current = false, new = true))
        assertTrue(LockedSettingsPolicy.allowsSwitch(current = true, new = true))
        assertFalse(LockedSettingsPolicy.allowsSwitch(current = true, new = false))
    }
}
