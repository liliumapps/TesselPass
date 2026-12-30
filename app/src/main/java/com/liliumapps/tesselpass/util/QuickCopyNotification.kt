package com.liliumapps.tesselpass.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.security.Totp
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/** Pure-Kotlin in-memory state holder for temporary quick-copy credentials (never put in Intent extras). */
class QuickCopyState(
    private val random: SecureRandom = SecureRandom(),
) {
    enum class CopyTarget { USERNAME, PASSWORD, CODE }

    data class Payload(
        val token: String,
        val itemId: String,
        val title: String,
        val username: String?,
        val password: String?,
        val totpConfig: Totp.Config?,
        val clipboardClearSeconds: Int,
    ) {
        val hasUsername: Boolean get() = !username.isNullOrBlank()
        val hasPassword: Boolean get() = !password.isNullOrBlank()
        val hasCode: Boolean get() = totpConfig != null
        val hasAnyAction: Boolean get() = hasUsername || hasPassword || hasCode
    }

    data class CopyResult(
        val value: String,
        val sensitive: Boolean,
        val clearAfterSeconds: Int,
    )

    private val lock = Any()
    private var active: Payload? = null

    fun set(
        itemId: String,
        title: String,
        username: String?,
        password: String?,
        totpConfig: Totp.Config?,
        clipboardClearSeconds: Int,
    ): Payload? {
        val cleanUser = username?.takeIf { it.isNotBlank() }
        val cleanPass = password?.takeIf { it.isNotBlank() }
        if (cleanUser == null && cleanPass == null && totpConfig == null) return null
        val tokenBytes = ByteArray(16).also(random::nextBytes)
        val token = tokenBytes.joinToString("") { "%02x".format(it) }
        val payload = Payload(
            token = token,
            itemId = itemId,
            title = title,
            username = cleanUser,
            password = cleanPass,
            totpConfig = totpConfig,
            clipboardClearSeconds = clipboardClearSeconds,
        )
        synchronized(lock) { active = payload }
        return payload
    }

    fun resolveCopy(token: String?, target: CopyTarget, nowMillis: Long = System.currentTimeMillis()): CopyResult? {
        val current = synchronized(lock) { active } ?: return null
        if (token == null || current.token != token) return null
        return when (target) {
            CopyTarget.USERNAME -> current.username?.let {
                CopyResult(it, sensitive = false, clearAfterSeconds = 0)
            }
            CopyTarget.PASSWORD -> current.password?.let {
                CopyResult(it, sensitive = true, clearAfterSeconds = current.clipboardClearSeconds)
            }
            CopyTarget.CODE -> current.totpConfig?.let { cfg ->
                CopyResult(Totp.generate(cfg, nowMillis), sensitive = true, clearAfterSeconds = current.clipboardClearSeconds)
            }
        }
    }

    /**
     * The code for [token] was copied. A counter-based one works once: the next copy gives the
     * next code. Returns the item whose stored counter has to follow, or null when none does.
     */
    fun codeUsed(token: String?): String? = synchronized(lock) {
        val current = active?.takeIf { it.token == token } ?: return null
        val config = current.totpConfig ?: return null
        val counter = config.counter ?: return null
        active = current.copy(totpConfig = config.copy(counter = counter + 1L))
        current.itemId
    }

    fun clearIfMatches(token: String?): Boolean {
        synchronized(lock) {
            if (token == null || active?.token == token) {
                active = null
                return true
            }
            return false
        }
    }

    fun clear() {
        synchronized(lock) { active = null }
    }

    fun current(): Payload? = synchronized(lock) { active }
}

/**
 * Temporary silent notification that lets the user copy username, password, or live TOTP code
 * from the Android notification shade when signing into autofill-hostile apps.
 *
 * Security invariants:
 * - Secrets never appear in notification text or PendingIntent extras (only an ephemeral random token).
 * - Visibility is [NotificationCompat.VISIBILITY_SECRET] (hidden on lock screen).
 * - Auto-clears on vault lock ([LockManager]), swipe-dismiss, explicit Dismiss tap, or after [TIMEOUT_MS].
 */
@Singleton
class QuickCopyNotification @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clipboard: SecureClipboard,
    // Lazy: the vault's lock also clears this notification.
    private val repository: Lazy<VaultRepository>,
) {
    private val state = QuickCopyState()
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var timeoutJob: Job? = null

    fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Post or update the temporary copy notification. Returns true if posted. */
    fun show(
        itemId: String,
        title: String,
        username: String?,
        password: String?,
        totpConfig: Totp.Config?,
        clipboardClearSeconds: Int,
    ): Boolean {
        if (!hasPermission()) return false
        val payload = state.set(itemId, title, username, password, totpConfig, clipboardClearSeconds) ?: return false
        ensureChannel()

        val displayTitle = title.ifBlank { context.getString(R.string.item_untitled) }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_autofill_key)
            .setContentTitle(displayTitle)
            .setContentText(context.getString(R.string.quick_copy_notif_subtitle))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setSilent(true)
            .setLocalOnly(true)
            .setAutoCancel(false)
            .setTimeoutAfter(TIMEOUT_MS)
            .setDeleteIntent(pendingAction(ACTION_DISMISS, payload.token, requestCode = 100))

        var actionCount = 0
        if (payload.hasUsername) {
            builder.addAction(
                0,
                context.getString(R.string.quick_copy_btn_user),
                pendingAction(ACTION_COPY_USER, payload.token, requestCode = 101),
            )
            actionCount++
        }
        if (payload.hasPassword) {
            builder.addAction(
                0,
                context.getString(R.string.quick_copy_btn_password),
                pendingAction(ACTION_COPY_PASS, payload.token, requestCode = 102),
            )
            actionCount++
        }
        if (payload.hasCode) {
            builder.addAction(
                0,
                context.getString(R.string.quick_copy_btn_code),
                pendingAction(ACTION_COPY_CODE, payload.token, requestCode = 103),
            )
            actionCount++
        }
        if (actionCount < 3) {
            builder.addAction(
                0,
                context.getString(R.string.quick_copy_btn_dismiss),
                pendingAction(ACTION_DISMISS, payload.token, requestCode = 104),
            )
        }

        manager.notify(NOTIFICATION_ID, builder.build())
        scheduleTimeout(payload.token)
        return true
    }

    internal fun handleAction(action: String?, token: String?) {
        when (action) {
            ACTION_COPY_USER -> copyTarget(token, QuickCopyState.CopyTarget.USERNAME, R.string.quick_copy_btn_user)
            ACTION_COPY_PASS -> copyTarget(token, QuickCopyState.CopyTarget.PASSWORD, R.string.quick_copy_btn_password)
            ACTION_COPY_CODE -> copyTarget(token, QuickCopyState.CopyTarget.CODE, R.string.quick_copy_btn_code)
            ACTION_DISMISS -> {
                if (state.clearIfMatches(token)) {
                    timeoutJob?.cancel()
                    timeoutJob = null
                    runCatching { manager.cancel(NOTIFICATION_ID) }
                }
            }
        }
    }

    private fun copyTarget(token: String?, target: QuickCopyState.CopyTarget, labelRes: Int) {
        val result = state.resolveCopy(token, target) ?: run {
            clear()
            return
        }
        clipboard.copy(
            text = result.value,
            sensitive = result.sensitive,
            clearAfterSeconds = result.clearAfterSeconds,
        )
        if (target == QuickCopyState.CopyTarget.CODE && !repository.get().isReadOnly) {
            state.codeUsed(token)?.let { itemId ->
                scope.launch { runCatching { repository.get().codeUsed(itemId, System.currentTimeMillis()) } }
            }
        }
        if (!systemConfirmsCopy) {
            val label = context.getString(labelRes)
            Toast.makeText(context, context.getString(R.string.item_detail_copied, label), Toast.LENGTH_SHORT).show()
        }
    }

    /** Immediately wipe credentials from memory and cancel the notification (e.g. on vault lock). */
    fun clear() {
        timeoutJob?.cancel()
        timeoutJob = null
        state.clear()
        runCatching { manager.cancel(NOTIFICATION_ID) }
    }

    private fun scheduleTimeout(token: String) {
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(TIMEOUT_MS)
            if (state.current()?.token == token) {
                clear()
            }
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.quick_copy_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.quick_copy_channel_desc)
                setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun pendingAction(action: String, token: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, QuickCopyReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_TOKEN, token)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        private const val CHANNEL_ID = "tesselpass_quick_copy"
        private const val NOTIFICATION_ID = 4107
        private const val TIMEOUT_MS = 5 * 60 * 1000L

        internal const val ACTION_COPY_USER = "com.liliumapps.tesselpass.action.QUICK_COPY_USER"
        internal const val ACTION_COPY_PASS = "com.liliumapps.tesselpass.action.QUICK_COPY_PASS"
        internal const val ACTION_COPY_CODE = "com.liliumapps.tesselpass.action.QUICK_COPY_CODE"
        internal const val ACTION_DISMISS = "com.liliumapps.tesselpass.action.QUICK_COPY_DISMISS"
        internal const val EXTRA_TOKEN = "token"
    }
}

@AndroidEntryPoint
class QuickCopyReceiver : BroadcastReceiver() {

    @Inject
    lateinit var quickCopy: QuickCopyNotification

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val token = intent.getStringExtra(QuickCopyNotification.EXTRA_TOKEN)
        quickCopy.handleAction(action, token)
    }
}
