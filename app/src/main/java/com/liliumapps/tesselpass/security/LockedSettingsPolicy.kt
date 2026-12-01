package com.liliumapps.tesselpass.security

/**
 * What the settings page on the lock screen may change once a vault exists. Anyone holding the
 * phone can open that page, so it may only make protection stricter: loosening auto-lock, the
 * clipboard timer, or the lock switches needs an unlocked vault.
 *
 * "Erase after failed attempts" can't be changed there at all: turning it off would let a guesser
 * keep going, and turning it on would let them wipe the vault on purpose.
 */
object LockedSettingsPolicy {
    /** Auto-lock seconds; 0 or less locks immediately, the strictest. */
    fun allowsAutoLock(current: Int, new: Int): Boolean = new.coerceAtLeast(0) <= current.coerceAtLeast(0)

    /** Clipboard clear seconds; 0 or less never clears, the loosest. */
    fun allowsClipboardClear(current: Int, new: Int): Boolean = new > 0 && (current <= 0 || new <= current)

    /** A protection switch (on is stricter) may be turned on but not off. */
    fun allowsSwitch(current: Boolean, new: Boolean): Boolean = new || !current
}
