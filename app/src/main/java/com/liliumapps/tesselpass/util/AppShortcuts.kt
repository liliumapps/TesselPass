package com.liliumapps.tesselpass.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.liliumapps.tesselpass.MainActivity
import com.liliumapps.tesselpass.R

/** Deep-link actions triggered from Android launcher app shortcuts. */
enum class ShortcutAction(val intentAction: String) {
    SEARCH("com.liliumapps.tesselpass.shortcut.SEARCH"),
    CODES("com.liliumapps.tesselpass.shortcut.CODES"),
    GENERATOR("com.liliumapps.tesselpass.shortcut.GENERATOR"),
    LOCK("com.liliumapps.tesselpass.shortcut.LOCK"),
    ;

    companion object {
        fun fromIntentAction(action: String?): ShortcutAction? =
            entries.firstOrNull { it.intentAction == action }
    }
}

/**
 * Publishes localized dynamic Android launcher shortcuts using the runtime package name so
 * debug/release builds and app language switches always match cleanly.
 */
object AppShortcuts {

    fun publish(context: Context) {
        runCatching {
            val shortcuts = listOf(
                shortcut(
                    context = context,
                    id = "shortcut_search",
                    action = ShortcutAction.SEARCH,
                    shortLabel = R.string.shortcut_search_short,
                    longLabel = R.string.shortcut_search_long,
                    iconRes = R.drawable.ic_autofill_search,
                    rank = 0,
                ),
                shortcut(
                    context = context,
                    id = "shortcut_codes",
                    action = ShortcutAction.CODES,
                    shortLabel = R.string.shortcut_codes_short,
                    longLabel = R.string.shortcut_codes_long,
                    iconRes = R.drawable.ic_autofill_key,
                    rank = 1,
                ),
                shortcut(
                    context = context,
                    id = "shortcut_generator",
                    action = ShortcutAction.GENERATOR,
                    shortLabel = R.string.shortcut_generator_short,
                    longLabel = R.string.shortcut_generator_long,
                    iconRes = R.drawable.ic_passkey,
                    rank = 2,
                ),
                shortcut(
                    context = context,
                    id = "shortcut_lock",
                    action = ShortcutAction.LOCK,
                    shortLabel = R.string.shortcut_lock_short,
                    longLabel = R.string.shortcut_lock_long,
                    iconRes = R.drawable.ic_autofill_lock,
                    rank = 3,
                ),
            )
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        }
    }

    private fun shortcut(
        context: Context,
        id: String,
        action: ShortcutAction,
        shortLabel: Int,
        longLabel: Int,
        iconRes: Int,
        rank: Int,
    ): ShortcutInfoCompat {
        val intent = Intent(context, ShortcutActivity::class.java).apply {
            this.action = action.intentAction
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(context.getString(shortLabel))
            .setLongLabel(context.getString(longLabel))
            .setIcon(IconCompat.createWithResource(context, iconRes))
            .setIntent(intent)
            .setActivity(ComponentName(context, MainActivity::class.java))
            .setRank(rank)
            .build()
    }
}
