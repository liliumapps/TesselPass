package com.liliumapps.tesselpass.util

import android.content.ClipData
import android.content.Context
import android.content.ClipboardManager as AndroidClipboard
import android.os.Build
import android.os.PersistableBundle
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android 13 and later show their own confirmation whenever an app copies (with the content
 * hidden for values marked sensitive). Apps can't turn it off, so on those versions the app
 * shows no "Copied" toast of its own, as Android's guidance asks.
 */
val systemConfirmsCopy: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

/**
 * Clipboard helper that (a) marks copied secrets as sensitive so they don't appear in
 * clipboard previews, and (b) auto-clears the clipboard after a configurable delay.
 */
@Singleton
class SecureClipboard @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as AndroidClipboard
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var clearJob: Job? = null
    @Volatile private var lastSensitiveText: String? = null
    /** When the clip Tessel Pass last put on the clipboard was set, to tell it apart later. */
    @Volatile private var ourClipTime: Long? = null

    fun copy(text: String, label: String = "Tessel Pass", sensitive: Boolean = true, clearAfterSeconds: Int = 0) {
        val clip = ClipData.newPlainText(label, text)
        if (sensitive) {
            val extras = PersistableBundle().apply {
                // Literal value keeps this compatible below API 33; it is the platform key.
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
            clip.description.extras = extras
        }
        clipboard.setPrimaryClip(clip)
        lastSensitiveText = text.takeIf { sensitive }
        ourClipTime = clipboard.primaryClipDescription?.timestamp

        clearJob?.cancel()
        if (clearAfterSeconds > 0) {
            clearJob = scope.launch {
                delay(clearAfterSeconds * 1000L)
                clearIfUnchanged()
            }
        }
    }

    /** Clear the last sensitive value copied by Tessel Pass, without disturbing newer clipboard data. */
    fun clearSensitive() {
        if (lastSensitiveText == null) return
        clearJob?.cancel()
        scope.launch { clearIfUnchanged() }
    }

    /**
     * Clear the clipboard if it still holds what Tessel Pass copied. That's told from the clip's
     * description (its set time), never by reading the clip itself: a read shows Android's
     * "pasted from your clipboard" notice. When Android won't share the description (the app
     * is in the background), the clipboard is cleared anyway: a secret left behind is worse
     * than losing something copied in the last few seconds.
     */
    private fun clearIfUnchanged() {
        val description = runCatching { clipboard.primaryClipDescription }.getOrNull()
        val ours = ourClipTime
        if (description == null || ours == null || description.timestamp == ours) {
            runCatching { clipboard.clearPrimaryClip() }
        }
        lastSensitiveText = null
        ourClipTime = null
    }
}
