package com.liliumapps.tesselpass.util

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Carries a scanned one-time code setup link from the Codes tab to the new item editor in
 * memory, so the secret never goes into a navigation route (which ends up in saved state).
 */
@Singleton
class ScanHandoff @Inject constructor() {
    @Volatile private var otpUri: String? = null

    fun putOtp(uri: String) { otpUri = uri }

    /** The pending link, once; null when there's none. */
    fun takeOtp(): String? = otpUri.also { otpUri = null }

    fun clear() { otpUri = null }
}
