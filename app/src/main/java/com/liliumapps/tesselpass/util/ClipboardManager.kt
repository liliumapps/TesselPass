package com.liliumapps.tesselpass.util

import android.content.ClipData
import android.content.Context
import android.content.ClipboardManager as AndroidClipboard
import android.os.Build
import android.os.PersistableBundle
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var clearJob: Job? = null
    @Volatile private var hasSensitiveClip = false
    /** When the clip Tessel Pass last put on the clipboard was set, to tell it apart later. */
    @Volatile private var ourClipTime: Long? = null
    /** Elapsed-realtime deadline for clearing the clip (keeps counting while the phone sleeps). */
    @Volatile private var clearDeadlineElapsed: Long? = null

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
        val clipTime = clipboard.primaryClipDescription?.timestamp
        synchronized(lock) {
            hasSensitiveClip = sensitive
            ourClipTime = clipTime
            clearJob?.cancel()
            clearJob = null
            if (clearAfterSeconds > 0) {
                val delayMs = clearAfterSeconds * 1000L
                clearDeadlineElapsed = SystemClock.elapsedRealtime() + delayMs
                lateinit var job: Job
                job = scope.launch {
                    delay(delayMs)
                    synchronized(lock) {
                        if (clearJob === job) clearIfUnchangedLocked()
                    }
                }
                clearJob = job
            } else {
                clearDeadlineElapsed = null
            }
        }
    }

    /** Clear the clipboard if its deadline already passed (e.g. while the phone was asleep). */
    fun clearIfExpired() {
        synchronized(lock) {
            val deadline = clearDeadlineElapsed ?: return
            if (SystemClock.elapsedRealtime() >= deadline) {
                clearJob?.cancel()
                clearJob = null
                clearIfUnchangedLocked()
            }
        }
    }

    /** Clear the last sensitive value copied by Tessel Pass, without disturbing newer clipboard data. */
    fun clearSensitive() {
        synchronized(lock) {
            if (!hasSensitiveClip) return
            clearJob?.cancel()
            clearJob = null
            clearIfUnchangedLocked()
        }
    }

    /**
     * Clear the clipboard if it still holds what Tessel Pass copied. That's told from the clip's
     * description (its set time), never by reading the clip itself: a read shows Android's
     * "pasted from your clipboard" notice. When Android won't share the description (the app
     * is in the background), the clipboard is cleared anyway: a secret left behind is worse
     * than losing something copied in the last few seconds.
     */
    private fun clearIfUnchangedLocked() {
        val description = runCatching { clipboard.primaryClipDescription }.getOrNull()
        val ours = ourClipTime
        if (description == null || ours == null || description.timestamp == ours) {
            runCatching { clipboard.clearPrimaryClip() }
        }
        hasSensitiveClip = false
        ourClipTime = null
        clearDeadlineElapsed = null
    }
}
