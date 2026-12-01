package com.liliumapps.tesselpass.util

import android.app.Activity
import android.os.Build

/**
 * Hides other apps' overlay windows while a Tessel Pass screen is shown (Android 12+), so an
 * overlay can't cover a button such as "Send whole vault" and trick someone into tapping it.
 * System windows (the keyboard, notifications) stay.
 */
object OverlayGuard {
    fun hideOverlays(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) activity.window.setHideOverlayWindows(true)
    }
}
