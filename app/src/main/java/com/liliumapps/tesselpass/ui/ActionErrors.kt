package com.liliumapps.tesselpass.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.liliumapps.tesselpass.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * What to say when changing the vault failed (a full disk, a shared file that's gone). A screen
 * shows each once with [ShowErrors]; without it the change just doesn't happen, unexplained.
 */
class ActionErrors {
    private val channel = Channel<UiText>(Channel.BUFFERED)
    val messages: Flow<UiText> = channel.receiveAsFlow()

    fun report(error: Throwable) {
        if (error is CancellationException) return
        channel.trySend(error.userMessage(uiText(R.string.vault_error_save_failed)))
    }

    /** Runs [block], reporting its failure. */
    inline fun guard(block: () -> Unit) {
        runCatching(block).onFailure(::report)
    }
}

@Composable
fun ShowErrors(errors: ActionErrors) {
    val toast = rememberUiToast()
    LaunchedEffect(errors, toast) { errors.messages.collect(toast) }
}
