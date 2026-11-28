package com.liliumapps.tesselpass.security.yubikey

import android.app.Activity
import android.os.Bundle

/**
 * Started by Android when a YubiKey is plugged in and the person chose Tessel Pass for it
 * (res/xml/yubikey_device_filter.xml). Starting it is what grants USB access to the key, so a
 * screen waiting for the key can use it without asking; with "always open" ticked, no dialog
 * appears again. It shows nothing and reads nothing from the intent.
 */
class UsbAttachActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}
