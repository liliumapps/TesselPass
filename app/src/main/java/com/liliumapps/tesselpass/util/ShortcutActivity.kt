package com.liliumapps.tesselpass.util

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.liliumapps.tesselpass.MainActivity
import com.liliumapps.tesselpass.security.LockManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

/** The launcher shortcut waiting for the open vault to carry it out. */
object PendingShortcut {
    private val _action = MutableStateFlow<ShortcutAction?>(null)
    val action: StateFlow<ShortcutAction?> = _action.asStateFlow()

    fun request(action: ShortcutAction) { _action.value = action }

    fun consumed() { _action.value = null }
}

/**
 * Where the launcher shortcuts land. It isn't exported (Android starts a shortcut as the app that
 * published it), so other apps can't lock the vault or steer the app with these actions. Shows
 * nothing: it notes what was asked and opens the app.
 */
@AndroidEntryPoint
class ShortcutActivity : ComponentActivity() {

    @Inject lateinit var lockManager: LockManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (val action = ShortcutAction.fromIntentAction(intent.action)) {
            null -> Unit
            ShortcutAction.LOCK -> lockManager.lockNow()
            else -> PendingShortcut.request(action)
        }
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}
