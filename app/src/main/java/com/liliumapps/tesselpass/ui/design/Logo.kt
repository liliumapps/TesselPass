package com.liliumapps.tesselpass.ui.design

import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.ui.theme.AccentPalette
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.sin

/** How the mark moves. */
sealed interface LogoMotion {
    data object Still : LogoMotion

    /** The tiles breathe apart and back together. */
    data object Breathe : LogoMotion

    /** Loading: the tiles part, the mark turns a quarter like a key, and they lock again. */
    data object KeyTurn : LogoMotion

    /**
     * The vault opened: the mark finishes the key turn it was in at [startedAt]
     * ([SystemClock.uptimeMillis]), then the tiles slide out to the corners and fade.
     * [progress] runs from 0 to 1 over [OPEN_MILLIS].
     */
    data class Opening(val progress: Float, val startedAt: Long) : LogoMotion
}

/** How long [LogoMotion.Opening] takes. */
const val OPEN_MILLIS = 650

/**
 * The Tessel Pass mark: four T tiles locked into a square, shaded through the accent, moving as
 * [motion] says. Each time [shakeKey] changes (not on first show) the mark shakes once, for a
 * wrong password. With animations turned off in Android, the mark stays still.
 */
@Composable
fun TesselPassLogo(
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
    accent: AccentPalette = AccentPalette.Lilium,
    motion: LogoMotion = LogoMotion.Breathe,
    shakeKey: Int = 0,
) {
    val tiles = remember { TesselMarkTiles.map { PathParser().parsePathString(it).toPath() } }
    val tileCenters = remember(tiles) { tiles.map { it.getBounds().center } }
    // Light end, midway, dark end, then a step deeper, as in the launcher icon.
    val colors = listOf(
        accent.gradientStart,
        lerp(accent.gradientStart, accent.gradientEnd, 0.5f),
        accent.gradientEnd,
        lerp(accent.gradientEnd, Color.Black, 0.3f),
    )
    val still = rememberAnimationsOff()
    val shown = if (still && motion !is LogoMotion.Opening) LogoMotion.Still else motion

    val breath = if (shown == LogoMotion.Breathe) {
        val transition = rememberInfiniteTransition(label = "logo")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(3600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "phase",
        ).value
    } else {
        0f
    }
    val now = if (shown == LogoMotion.KeyTurn) frameClock().value else 0L

    val shake = remember { Animatable(0f) }
    val firstKey = remember { shakeKey }
    LaunchedEffect(shakeKey) {
        if (shakeKey == firstKey || still) return@LaunchedEffect
        shake.snapTo(0f)
        shake.animateTo(1f, tween(550, easing = LinearEasing))
        shake.snapTo(0f)
    }

    Canvas(modifier.size(size)) {
        val pose = when (shown) {
            LogoMotion.Still -> Pose()
            LogoMotion.Breathe -> Pose(part = 1.6f * breath)
            LogoMotion.KeyTurn -> keyTurnPose(now)
            is LogoMotion.Opening -> openingPose(shown)
        }
        val s = shake.value
        val shakeX = if (s > 0f) sin(s * PI * 5).toFloat() * 9f * (1f - s) else 0f
        val jolt = if (s > 0f) 3f * (if (s < 0.2f) s / 0.2f else 1f - (s - 0.2f) / 0.8f) else 0f

        val k = this.size.minDimension / 100f
        scale(k, pivot = Offset.Zero) {
            translate(left = shakeX) {
                rotate(pose.rotation, pivot = Offset(50f, 50f)) {
                    tiles.forEachIndexed { i, path ->
                        val part = pose.part + jolt
                        val (cx, cy) = CORNERS[i]
                        translate(OUT[i].x * part + cx * pose.spread, OUT[i].y * part + cy * pose.spread) {
                            rotate(pose.tilt * if (i % 2 == 0) -1f else 1f, pivot = tileCenters[i]) {
                                drawPath(path, colors[i], alpha = pose.alpha)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Where the mark is in its motion: turned [rotation] degrees, tiles parted by [part], and when opening, spread to the corners. */
private data class Pose(
    val rotation: Float = 0f,
    val part: Float = 0f,
    val spread: Float = 0f,
    val tilt: Float = 0f,
    val alpha: Float = 1f,
)

// Outward direction of each tile (top, right, bottom, left), and the corner it opens towards.
private val OUT = listOf(Offset(0f, -1f), Offset(1f, 0f), Offset(0f, 1f), Offset(-1f, 0f))
private val CORNERS = listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)

/** A quarter turn every [TURN_MILLIS]: still for the first and last 20 %, turning in between. */
private const val TURN_MILLIS = 1600L
private val TurnEasing = CubicBezierEasing(0.6f, 0f, 0.2f, 1f)

/** The key turn at [time], on one clock for every logo so the opening can pick up where the loader was. */
private fun keyTurnPose(time: Long): Pose {
    val quarter = (time / TURN_MILLIS) % 4
    val f = ((time % TURN_MILLIS) / TURN_MILLIS.toFloat() - 0.2f) / 0.6f
    val turning = f.coerceIn(0f, 1f)
    return Pose(
        rotation = (quarter + TurnEasing.transform(turning)) * 90f,
        part = sin(PI * turning).toFloat() * 7f,
    )
}

/** First ~30 %: finish the turn and draw the tiles in a hair. Then they slide out to the corners and fade. */
private fun openingPose(opening: LogoMotion.Opening): Pose {
    val from = keyTurnPose(opening.startedAt)
    val p = opening.progress.coerceIn(0f, 1f)
    val settle = FastOutSlowInEasing.transform((p / 0.3f).coerceAtMost(1f))
    val turnedTo = ceil(from.rotation / 90f - 0.001f) * 90f
    val open = FastOutSlowInEasing.transform(((p - 0.3f) / 0.7f).coerceIn(0f, 1f))
    return Pose(
        rotation = from.rotation + (turnedTo - from.rotation) * settle,
        part = from.part + (-1.5f - from.part) * settle + 1.5f * open,
        spread = 26f * open,
        tilt = 8f * open,
        alpha = 1f - open,
    )
}

/** [SystemClock.uptimeMillis] on every frame. */
@Composable
private fun frameClock(): State<Long> = produceState(SystemClock.uptimeMillis()) {
    while (true) withFrameMillis { value = SystemClock.uptimeMillis() }
}

/** Whether Android's animations are turned off (Settings › Accessibility › Remove animations). */
@Composable
fun rememberAnimationsOff(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}
