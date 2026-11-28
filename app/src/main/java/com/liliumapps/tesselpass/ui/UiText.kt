package com.liliumapps.tesselpass.ui

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

/**
 * A message a ViewModel or service hands to the UI without building English
 * itself. The UI resolves it against the current locale's resources. Arguments
 * may be plain values or nested [UiText], which are resolved first.
 */
sealed interface UiText {
    data class Res(
        @param:StringRes val id: Int,
        val args: List<Any> = emptyList(),
    ) : UiText

    data class Plural(
        @param:PluralsRes val id: Int,
        val count: Int,
        val args: List<Any> = listOf(count),
    ) : UiText

    /** Text that is shown as it is: a file name, or a message from the system. */
    data class Raw(val text: String) : UiText

    /** Several messages shown together, separated by a space. */
    data class Joined(val parts: List<UiText>) : UiText
}

fun uiText(
    @StringRes id: Int,
    vararg args: Any,
): UiText = UiText.Res(id, args.toList())

/** A count phrase; the count is also the first format argument unless [args] are given. */
fun uiPlural(
    @PluralsRes id: Int,
    count: Int,
    vararg args: Any,
): UiText = UiText.Plural(id, count, if (args.isEmpty()) listOf(count) else args.toList())

fun Resources.resolve(text: UiText): String =
    when (text) {
        is UiText.Res -> getString(text.id, *resolveArgs(text.args))
        is UiText.Plural -> getQuantityString(text.id, text.count, *resolveArgs(text.args))
        is UiText.Raw -> text.text
        is UiText.Joined -> text.parts.joinToString(" ") { resolve(it) }
    }

/** [text] in the current language, for Compose. */
@Composable
@ReadOnlyComposable
fun UiText.asString(): String {
    LocalConfiguration.current
    return LocalContext.current.resources.resolve(this)
}

private fun Resources.resolveArgs(args: List<Any>): Array<Any> =
    args.map { if (it is UiText) resolve(it) else it }.toTypedArray()

/**
 * A failure whose [text] is meant for the person, e.g. "That file isn't a KeePass vault".
 * [message] stays English for logs.
 */
class LocalizedException(
    val text: UiText,
    message: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/** What to show for this failure: its [LocalizedException.text], or the system's own message. */
fun Throwable.userMessage(fallback: UiText): UiText =
    (this as? LocalizedException)?.text ?: message?.takeIf { it.isNotBlank() }?.let(UiText::Raw) ?: fallback

/** [LocalToast] for a [UiText], e.g. a ViewModel's `onResult: (UiText) -> Unit`. */
@Composable
fun rememberUiToast(): (UiText) -> Unit {
    val toast = LocalToast.current
    val resources = LocalContext.current.resources
    return remember(toast, resources) { { text -> toast(resources.resolve(text)) } }
}
