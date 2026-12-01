package com.liliumapps.tesselpass

import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContentResolver
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.security.LockManager
import com.liliumapps.tesselpass.BuildConfig
import com.liliumapps.tesselpass.ui.TesselPassApp
import com.liliumapps.tesselpass.util.OverlayGuard
import javax.inject.Inject

/**
 * Single-activity host. Extends [FragmentActivity] so AndroidX BiometricPrompt can attach.
 * Manages FLAG_SECURE, foreground/background auto-lock signalling, and incoming .kdbx open/share intents.
 */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject lateinit var lockManager: LockManager
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var proAccess: ProAccess

    private val incomingFileUri = MutableStateFlow<Uri?>(null)

    // Locks the vault the moment the screen turns off, if the user enabled that.
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                lifecycleScope.launch {
                    if (settingsRepository.settings.first().lockOnScreenOff) lockManager.lockNow()
                }
            }
        }
    }

    // Before Android 13, the language chosen in Settings (Android applies it itself on 13 and later).
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.liliumapps.tesselpass.data.AppLanguages.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OverlayGuard.hideOverlays(this)
        // Protect the first rendered frame and task snapshot before DataStore settings arrive.
        if (!BuildConfig.DEBUG) setSecure(true)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            screenOffReceiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        // Other autofill services must not read or save what's typed in the vault.
        window.decorView.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (savedInstanceState == null) {
            extractIncomingFile(intent)?.let { incomingFileUri.value = it }
        }
        setContent {
            TesselPassApp(
                onSecureFlagChange = { secure -> setSecure(secure) },
                onSystemBarAppearanceChange = { light ->
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    controller.isAppearanceLightStatusBars = light
                    controller.isAppearanceLightNavigationBars = light
                },
                incomingFileUri = incomingFileUri,
                onIncomingFileConsumed = { incomingFileUri.value = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractIncomingFile(intent)?.let { incomingFileUri.value = it }
    }

    private fun extractIncomingFile(intent: Intent?): Uri? {
        if (intent == null) return null
        val uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            else -> null
        }
        // Only content:// URIs, which the sending app grants. A file:// path would be read with
        // Tessel Pass's own permissions, including its private files.
        return uri?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
    }

    private fun setSecure(secure: Boolean) {
        // In debug builds we never set FLAG_SECURE so QA screenshots/screen capture work.
        if (secure && !BuildConfig.DEBUG) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    override fun onStop() {
        super.onStop()
        // App is no longer visible — start the auto-lock countdown. The singleton LockManager
        // owns an application-scoped Default-dispatcher timer, so it fires even while backgrounded.
        lockManager.onBackground()
    }

    override fun onStart() {
        super.onStart()
        proAccess.refresh()
        lockManager.onForeground()
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { unregisterReceiver(screenOffReceiver) }
    }
}
