package com.liliumapps.tesselpass.util

import android.app.Activity
import android.os.Build
import android.view.Window

/**
 * Protects Tessel Pass windows against tapjacking: hides non-system overlay windows on Android 12+
 * (`setHideOverlayWindows`) and blocks obscured touches on all versions (`filterTouchesWhenObscured`,
 * which covers Android 11 as well). System windows (the keyboard, notifications) stay.
 */
object OverlayGuard {
    fun hideOverlays(activity: Activity) = hideOverlays(activity.window)

    fun hideOverlays(window: Window) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setHideOverlayWindows(true)
        }
        window.decorView.filterTouchesWhenObscured = true
    }
}
