package com.liliumapps.tesselpass.ui.design

import android.os.SystemClock
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.ui.theme.AccentPalette
import com.liliumapps.tesselpass.ui.theme.ext

/** The loader's logo size; [VaultOpening] draws the same mark in the same place. */
private val LoaderLogoSize = 96.dp

/**
 * Shown while a vault is being unlocked: the key derivation is slow on purpose, then the
 * database is read. The mark turns like a key meanwhile. Covers the screen and swallows taps
 * so nothing can be changed. The app's own unlock uses [UnlockCover], which also plays the opening.
 */
@Composable
fun UnlockingScreen(message: String, accent: AccentPalette, modifier: Modifier = Modifier) {
    LoaderLayout(modifier.background(MaterialTheme.ext.appBackground), logo = {
        TesselPassLogo(size = LoaderLogoSize, accent = accent, motion = LogoMotion.KeyTurn)
    }) {
        LoaderText(message)
    }
}

/**
 * The one loader for unlocking a vault, from the first key turn to the opened vault, so nothing
 * is swapped or cross-faded on the way: [update] it with what the app is doing and draw it with
 * [UnlockCover] above every screen.
 */
@Stable
class UnlockCoverState(private val scope: CoroutineScope) {
    private enum class Stage { Hidden, Working, Opening }

    private var stage by mutableStateOf(Stage.Hidden)
    private var openedAt = 0L
    private var progress by mutableFloatStateOf(0f)

    /** The step shown under the logo; kept while the cover fades so the text doesn't vanish first. */
    var message by mutableStateOf("")
        private set

    /** Whether the cover is on screen; the screens under it should change without animating meanwhile. */
    val visible: Boolean get() = stage != Stage.Hidden

    /**
     * [busy]: a vault is being unlocked, created or read. [unlocked]: the vault is open and on
     * screen underneath. [failed]: the attempt ended with an error (or the vault was locked), so
     * the cover hides immediately instead of waiting for an unlock transition.
     */
    suspend fun update(busy: Boolean, unlocked: Boolean, failed: Boolean, step: String?, animate: Boolean) {
        step?.let { message = it }
        when {
            stage == Stage.Working && unlocked -> open(animate)
            stage == Stage.Opening && !unlocked -> stage = Stage.Hidden
            stage == Stage.Hidden && busy && !unlocked -> stage = Stage.Working
            stage == Stage.Working && !busy -> {
                // Done but not shown open yet: the app's phase follows a moment later. Wait briefly
                // only when not failed/locked.
                if (!failed) delay(400)
                stage = Stage.Hidden
            }
        }
    }

    private fun open(animate: Boolean) {
        openedAt = SystemClock.uptimeMillis()
        progress = 0f
        stage = Stage.Opening
        // On its own scope: later updates must not cut the opening short.
        scope.launch {
            try {
                if (animate) animate(0f, 1f, animationSpec = tween(OPEN_MILLIS, easing = LinearEasing)) { value, _ -> progress = value }
            } finally {
                stage = Stage.Hidden
            }
        }
    }

    internal val motion: LogoMotion
        get() = if (stage == Stage.Opening) LogoMotion.Opening(progress, openedAt) else LogoMotion.KeyTurn

    /** 1 while working; while opening it holds as the turn finishes, then fades as the tiles part. */
    internal val coverAlpha: Float
        get() = if (stage == Stage.Opening) 1f - ((progress - 0.3f) / 0.7f).coerceIn(0f, 1f) else 1f

    /** The text goes first, while the key turn finishes. */
    internal val textAlpha: Float
        get() = if (stage == Stage.Opening) 1f - (progress / 0.3f).coerceIn(0f, 1f) else 1f
}

@Composable
fun rememberUnlockCoverState(): UnlockCoverState {
    val scope = rememberCoroutineScope()
    return remember(scope) { UnlockCoverState(scope) }
}

/** Draws [state]: the turning key while working, then the opening over the vault. */
@Composable
fun UnlockCover(state: UnlockCoverState, accent: AccentPalette, modifier: Modifier = Modifier) {
    if (!state.visible) return
    LoaderLayout(modifier.background(MaterialTheme.ext.appBackground.copy(alpha = state.coverAlpha)), logo = {
        TesselPassLogo(size = LoaderLogoSize, accent = accent, motion = state.motion)
    }) {
        LoaderText(state.message, Modifier.graphicsLayer { alpha = state.textAlpha })
    }
}

@Composable
private fun LoaderText(message: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(28.dp))
        AnimatedContent(targetState = message, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "unlock-step") { text ->
            Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.ext.textHigh, textAlign = TextAlign.Center)
        }
        Text(
            stringResource(R.string.unlocking_explainer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.ext.textLow,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 48.dp, vertical = 8.dp),
        )
    }
}

/** The logo exactly in the middle of the screen, with [below] under it. */
@Composable
private fun LoaderLayout(modifier: Modifier, logo: @Composable () -> Unit, below: @Composable () -> Unit) {
    Column(
        modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        logo()
        Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { below() }
    }
}
