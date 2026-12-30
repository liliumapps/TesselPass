package com.liliumapps.tesselpass

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.security.LockManager
import com.liliumapps.tesselpass.BuildConfig
import com.liliumapps.tesselpass.ui.TesselPassApp
import com.liliumapps.tesselpass.util.AppShortcuts
import com.liliumapps.tesselpass.util.OverlayGuard
import com.liliumapps.tesselpass.util.ShortcutAction
import javax.inject.Inject

/**
 * Single-activity host. Extends [FragmentActivity] so AndroidX BiometricPrompt can attach.
 * Manages FLAG_SECURE, foreground/background auto-lock signalling, and incoming .kdbx open/share intents.
 */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject lateinit var lockManager: LockManager
    @Inject lateinit var proAccess: ProAccess

    private val incomingFileUri = MutableStateFlow<Uri?>(null)
    private val shortcutAction = MutableStateFlow<ShortcutAction?>(null)

    // Before Android 13, the language chosen in Settings (Android applies it itself on 13 and later).
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.liliumapps.tesselpass.data.AppLanguages.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OverlayGuard.hideOverlays(this)
        // Protect the first rendered frame and task snapshot before DataStore settings arrive.
        if (!BuildConfig.DEBUG) setSecure(true)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(false)
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)

        // Other autofill services must not read or save what's typed in the vault.
        window.decorView.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (savedInstanceState == null) {
            extractIncomingFile(intent)?.let { incomingFileUri.value = it }
            handleShortcutIntent(intent)
        }
        AppShortcuts.publish(this)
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
                shortcutAction = shortcutAction,
                onShortcutConsumed = { shortcutAction.value = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractIncomingFile(intent)?.let { incomingFileUri.value = it }
        handleShortcutIntent(intent)
    }

    private fun handleShortcutIntent(intent: Intent?) {
        if (intent == null) return
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        val action = ShortcutAction.fromIntentAction(intent.action) ?: return
        if (action == ShortcutAction.LOCK) {
            lockManager.lockNow()
        } else {
            shortcutAction.value = action
        }
    }

    private fun extractIncomingFile(intent: Intent?): Uri? {
        if (intent == null) return null
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return null
        val uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            else -> null
        }
        // Only content:// URIs granted by another app; reject file:// and our own FileProvider
        // authorities (including multi-user `<userId>@<authority>` prefixes stripped by ContentResolver).
        if (uri?.scheme != ContentResolver.SCHEME_CONTENT) return null
        val authority = uri.authority.orEmpty().substringAfterLast('@')
        if (authority.isEmpty() || authority == packageName || authority.startsWith("$packageName.")) return null
        return uri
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
        lockManager.onActivityStopped(isChangingConfigurations)
    }

    override fun onStart() {
        super.onStart()
        proAccess.refresh()
        AppShortcuts.publish(this)
        lockManager.onActivityStarted()
    }
}
