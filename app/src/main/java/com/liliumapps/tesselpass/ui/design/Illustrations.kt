package com.liliumapps.tesselpass.ui.design

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import com.liliumapps.tesselpass.ui.theme.ext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** The pictures of the "How Tessel Pass works" cards. */
enum class IntroArt { SAFE, PASSWORD, OFFLINE, AUTOFILL }

/**
 * A small looping picture for an intro card, drawn from the mark's tiles in the accent. It moves
 * while [playing] (its card is the one shown); with animations turned off in Android it shows one
 * still frame that tells the same story.
 */
@Composable
fun IntroIllustration(art: IntroArt, modifier: Modifier = Modifier, playing: Boolean = true) {
    val colors = artColors()
    val tiles = rememberMarkTiles()
    val loop = when (art) {
        IntroArt.SAFE -> rememberLoop(3400, still = 0.8f, playing)
        IntroArt.PASSWORD -> rememberLoop(3800, still = 0.9f, playing)
        IntroArt.OFFLINE -> rememberLoop(4000, still = 0.25f, playing)
        IntroArt.AUTOFILL -> rememberLoop(4400, still = 0.9f, playing)
    }
    Canvas(modifier) {
        val t = loop.value
        inUnits(100f, 100f) {
            when (art) {
                IntroArt.SAFE -> drawSafe(t, tiles, colors)
                IntroArt.PASSWORD -> drawPassword(t, tiles, colors)
                IntroArt.OFFLINE -> drawOffline(t, tiles, colors)
                IntroArt.AUTOFILL -> drawAutofill(t, tiles, colors)
            }
        }
    }
}

/** A key file: the password plus a small file, which bobs gently. Still when animations are off. */
@Composable
fun KeyFileIllustration(modifier: Modifier = Modifier) {
    val colors = artColors()
    val loop = rememberLoop(3600, still = 0.6f, playing = true)
    Canvas(modifier) { inUnits(100f, 60f) { drawKeyFile(loop.value, colors) } }
}

/** A YubiKey moving to the phone and answering over NFC. Still when animations are off. */
@Composable
fun YubiKeyIllustration(modifier: Modifier = Modifier) {
    val colors = artColors()
    val tiles = rememberMarkTiles()
    val loop = rememberLoop(3400, still = 0.5f, playing = true)
    Canvas(modifier) { inUnits(100f, 60f) { drawYubiKey(loop.value, tiles, colors) } }
}

// ---- Drawing --------------------------------------------------------------------------

private class ArtColors(
    val tiles: List<Color>,
    val primary: Color,
    val soft: Color,
    val card: Color,
    val hairline: Color,
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val background: Color,
)

/** The mark's four shades (as in [TesselPassLogo]) and the theme's neutrals. */
@Composable
private fun artColors(): ArtColors {
    val ext = MaterialTheme.ext
    return ArtColors(
        tiles = listOf(
            ext.gradientStart,
            lerp(ext.gradientStart, ext.gradientEnd, 0.5f),
            ext.gradientEnd,
            lerp(ext.gradientEnd, Color.Black, 0.3f),
        ),
        primary = MaterialTheme.colorScheme.primary,
        soft = ext.accentSoft,
        card = ext.card,
        hairline = MaterialTheme.colorScheme.outline,
        ink = ext.textHigh,
        muted = ext.textMed,
        faint = ext.textLow,
        background = ext.appBackground,
    )
}

@Composable
private fun rememberMarkTiles(): List<Path> = remember { TesselMarkTiles.map { PathParser().parsePathString(it).toPath() } }

/** 0 → 1 over [millis], again and again; [still] when animations are off or the picture isn't [playing]. */
@Composable
private fun rememberLoop(millis: Int, still: Float, playing: Boolean): State<Float> {
    if (rememberAnimationsOff() || !playing) return rememberUpdatedState(still)
    return rememberInfiniteTransition(label = "art").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(millis, easing = LinearEasing)),
        label = "loop",
    )
}

/** Draws in a [width] × [height] box of units, scaled to fit and centred. */
private inline fun DrawScope.inUnits(width: Float, height: Float, block: DrawScope.() -> Unit) {
    val k = min(size.width / width, size.height / height)
    translate((size.width - width * k) / 2f, (size.height - height * k) / 2f) {
        scale(k, pivot = Offset.Zero) { block() }
    }
}

/** How far [t] is through [from]..[to], from 0 to 1. */
private fun span(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)

private fun ease(x: Float): Float = FastOutSlowInEasing.transform(x)

/** Up and back down as [x] goes from 0 to 1. */
private fun bump(x: Float): Float = sin(PI.toFloat() * x)

private val TurnEasing = CubicBezierEasing(0.6f, 0f, 0.2f, 1f)

// Outward direction of each tile (top, right, bottom, left).
private val OUTWARD = listOf(Offset(0f, -1f), Offset(1f, 0f), Offset(0f, 1f), Offset(-1f, 0f))

/** The mark, [size] units wide around [center], tiles parted by [part] mark units. */
private fun DrawScope.drawMark(
    tiles: List<Path>,
    colors: List<Color>,
    center: Offset,
    size: Float,
    part: Float = 0f,
    rotation: Float = 0f,
    alpha: Float = 1f,
) {
    translate(center.x - size / 2f, center.y - size / 2f) {
        scale(size / 100f, pivot = Offset.Zero) {
            rotate(rotation, pivot = Offset(50f, 50f)) {
                tiles.forEachIndexed { i, path ->
                    translate(OUTWARD[i].x * part, OUTWARD[i].y * part) { drawPath(path, colors[i], alpha = alpha) }
                }
            }
        }
    }
}

private fun DrawScope.box(
    color: Color,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    radius: Float,
    alpha: Float = 1f,
    style: DrawStyle = Fill,
) {
    drawRoundRect(color, Offset(left, top), Size(right - left, bottom - top), CornerRadius(radius), alpha = alpha, style = style)
}

/** A ring that grows and fades as [p] goes from 0 to 1. */
private fun DrawScope.pulse(color: Color, center: Offset, from: Float, grow: Float, p: Float) {
    if (p <= 0f || p >= 1f) return
    drawCircle(color, radius = from + grow * ease(p), center = center, alpha = 0.55f * (1f - p), style = Stroke(1.6f))
}

/** A small key: a ring, a shaft and two teeth, starting at [at] and pointing right. */
private fun DrawScope.drawKeyGlyph(color: Color, at: Offset, scale: Float = 1f, alpha: Float = 1f) {
    val ring = 3.2f * scale
    val stroke = 1.6f * scale
    drawCircle(color, radius = ring, center = at, alpha = alpha, style = Stroke(stroke))
    val shaftStart = at.x + ring
    val shaftEnd = shaftStart + 7f * scale
    drawLine(color, Offset(shaftStart, at.y), Offset(shaftEnd, at.y), strokeWidth = stroke, cap = StrokeCap.Round, alpha = alpha)
    drawLine(color, Offset(shaftEnd - 3.2f * scale, at.y), Offset(shaftEnd - 3.2f * scale, at.y + 2.6f * scale), strokeWidth = stroke, cap = StrokeCap.Round, alpha = alpha)
    drawLine(color, Offset(shaftEnd - 0.8f * scale, at.y), Offset(shaftEnd - 0.8f * scale, at.y + 2.2f * scale), strokeWidth = stroke, cap = StrokeCap.Round, alpha = alpha)
}

/** Card 1: the tiles slide together from apart, lock with a little jolt and a ring, then fade to start again. */
private fun DrawScope.drawSafe(t: Float, tiles: List<Path>, c: ArtColors) {
    val center = Offset(50f, 50f)
    drawCircle(c.soft, radius = 44f, center = center)
    val alpha = span(t, 0f, 0.1f) * (1f - span(t, 0.9f, 1f))
    val close = ease(span(t, 0.08f, 0.46f))
    val jolt = bump(span(t, 0.46f, 0.6f))
    drawMark(tiles, c.tiles, center, size = 52f + 3f * jolt, part = 26f * (1f - close) - 2f * jolt, alpha = alpha)
    pulse(c.primary, center, from = 30f, grow = 14f, p = span(t, 0.46f, 0.8f))
}

/** Card 2: a password is typed, then the mark turns a quarter like a key. */
private fun DrawScope.drawPassword(t: Float, tiles: List<Path>, c: ArtColors) {
    val markCenter = Offset(50f, 38f)
    drawCircle(c.soft, radius = 30f, center = markCenter)
    val turn = TurnEasing.transform(span(t, 0.42f, 0.72f))
    drawMark(tiles, c.tiles, markCenter, size = 40f, part = 7f * bump(turn), rotation = 90f * turn)
    pulse(c.primary, markCenter, from = 24f, grow = 10f, p = span(t, 0.72f, 0.9f))

    // The password field under the mark.
    box(c.card, 20f, 72f, 80f, 88f, 8f)
    box(c.hairline, 20f, 72f, 80f, 88f, 8f, style = Stroke(1f))
    drawKeyGlyph(c.primary, Offset(29f, 80f), scale = 0.9f)
    val fade = 1f - span(t, 0.93f, 1f)
    repeat(5) { i ->
        val shown = span(t, 0.05f + i * 0.06f, 0.09f + i * 0.06f) * fade
        if (shown > 0f) drawCircle(c.ink, radius = 2f, center = Offset(46f + i * 7f, 80f), alpha = shown)
    }
}

/** Card 3: the mark inside a phone, breathing, beside signal bars that are crossed out. */
private fun DrawScope.drawOffline(t: Float, tiles: List<Path>, c: ArtColors) {
    box(c.card, 28f, 8f, 66f, 92f, 9f)
    box(c.muted, 28f, 8f, 66f, 92f, 9f, style = Stroke(2f))
    drawLine(c.muted, Offset(42f, 14f), Offset(52f, 14f), strokeWidth = 1.6f, cap = StrokeCap.Round)
    val breath = 0.5f - 0.5f * cos(2f * PI.toFloat() * t)
    drawMark(tiles, c.tiles, Offset(47f, 52f), size = 24f, part = 3f * breath)

    // No signal: four bars, faint, with a stroke through them.
    repeat(4) { i ->
        val height = 4f + i * 3.4f
        val x = 74f + i * 5f
        box(c.faint, x, 30f - height, x + 3f, 30f, 1f, alpha = 0.6f)
    }
    drawLine(c.muted, Offset(72f, 14f), Offset(94f, 32f), strokeWidth = 2f, cap = StrokeCap.Round)
}

/** Card 4: Tessel Pass offers a login above a sign-in form; tapping it fills the name, the password, and lights the button. */
private fun DrawScope.drawAutofill(t: Float, tiles: List<Path>, c: ArtColors) {
    val fade = 1f - span(t, 0.93f, 1f)
    // The sign-in form.
    box(c.card, 14f, 32f, 86f, 94f, 8f)
    box(c.hairline, 14f, 32f, 86f, 94f, 8f, style = Stroke(1f))
    box(c.hairline, 22f, 41f, 78f, 53f, 4f, style = Stroke(1.2f))
    box(c.hairline, 22f, 58f, 78f, 70f, 4f, style = Stroke(1.2f))
    val name = ease(span(t, 0.38f, 0.55f)) * fade
    if (name > 0f) box(c.muted, 27f, 46f, 27f + 30f * name, 48f, 1f)
    repeat(6) { i ->
        val shown = span(t, 0.55f + i * 0.04f, 0.58f + i * 0.04f) * fade
        if (shown > 0f) drawCircle(c.ink, radius = 1.8f, center = Offset(29f + i * 6f, 64f), alpha = shown)
    }
    val lit = span(t, 0.8f, 0.86f) * fade
    box(c.primary, 22f, 77f, 78f, 87f, 5f, alpha = 0.3f + 0.7f * lit)

    // The suggestion above it, with the mark.
    val offer = ease(span(t, 0.05f, 0.2f)) * fade
    if (offer > 0f) {
        translate(top = 4f * (1f - offer)) {
            box(c.soft, 24f, 8f, 76f, 25f, 8.5f, alpha = offer)
            drawMark(tiles, c.tiles, Offset(33f, 16.5f), size = 9f, alpha = offer)
            box(c.primary, 41f, 15.5f, 66f, 17.5f, 1f, alpha = 0.6f * offer)
        }
        pulse(c.primary, Offset(60f, 16.5f), from = 1f, grow = 9f, p = span(t, 0.25f, 0.38f))
    }
}

/** Help: the password, plus a small file with a key on it. */
private fun DrawScope.drawKeyFile(t: Float, c: ArtColors) {
    // The password.
    box(c.card, 4f, 22f, 40f, 38f, 8f)
    box(c.hairline, 4f, 22f, 40f, 38f, 8f, style = Stroke(1f))
    val fade = 1f - span(t, 0.9f, 1f)
    repeat(3) { i ->
        val shown = span(t, 0.04f + i * 0.07f, 0.08f + i * 0.07f) * fade
        if (shown > 0f) drawCircle(c.ink, radius = 2f, center = Offset(14f + i * 8f, 30f), alpha = shown)
    }
    // Plus.
    val grow = 1f + 0.18f * bump(span(t, 0.32f, 0.5f))
    drawLine(c.primary, Offset(50f - 4f * grow, 30f), Offset(50f + 4f * grow, 30f), strokeWidth = 2f, cap = StrokeCap.Round)
    drawLine(c.primary, Offset(50f, 30f - 4f * grow), Offset(50f, 30f + 4f * grow), strokeWidth = 2f, cap = StrokeCap.Round)
    // The file, with a folded corner.
    val bob = -2.5f * sin(2f * PI.toFloat() * t)
    translate(top = bob) {
        val page = Path().apply {
            moveTo(62f, 14f)
            quadraticTo(62f, 10f, 66f, 10f)
            lineTo(77f, 10f)
            lineTo(84f, 17f)
            lineTo(84f, 46f)
            quadraticTo(84f, 50f, 80f, 50f)
            lineTo(66f, 50f)
            quadraticTo(62f, 50f, 62f, 46f)
            close()
        }
        drawPath(page, c.soft)
        drawPath(page, c.primary, style = Stroke(1.6f))
        val fold = Path().apply {
            moveTo(77f, 10f)
            lineTo(77f, 17f)
            lineTo(84f, 17f)
        }
        drawPath(fold, c.primary, style = Stroke(1.6f))
        drawKeyGlyph(c.primary, Offset(68.5f, 32f), scale = 0.95f)
    }
}

/** Help: a YubiKey slides to the phone and answers over NFC. */
private fun DrawScope.drawYubiKey(t: Float, tiles: List<Path>, c: ArtColors) {
    // The phone.
    box(c.card, 66f, 4f, 92f, 56f, 6f)
    box(c.muted, 66f, 4f, 92f, 56f, 6f, style = Stroke(1.8f))
    drawMark(tiles, c.tiles, Offset(79f, 30f), size = 12f)
    // The key: a dark body, a ring hole, the gold touch contact and the USB-C plug.
    val dx = 10f * ease(span(t, 0f, 0.35f)) * (1f - ease(span(t, 0.8f, 1f)))
    translate(left = dx) {
        box(c.ink, 6f, 22f, 42f, 38f, 5f)
        drawCircle(c.background, radius = 2.6f, center = Offset(11.5f, 30f))
        drawCircle(GOLD, radius = 4.4f, center = Offset(31f, 30f))
        box(c.muted, 42f, 26.5f, 48f, 33.5f, 1.5f)
    }
    // The answer: three arcs between the key and the phone.
    repeat(3) { i ->
        val p = span(t, 0.36f + i * 0.08f, 0.62f + i * 0.08f)
        if (p > 0f && p < 1f) {
            val r = 3f + i * 3.5f
            drawArc(
                c.primary,
                startAngle = -40f,
                sweepAngle = 80f,
                useCenter = false,
                topLeft = Offset(49f + dx - r, 30f - r),
                size = Size(2f * r, 2f * r),
                alpha = bump(p),
                style = Stroke(1.6f, cap = StrokeCap.Round),
            )
        }
    }
}

/** The colour of a YubiKey's touch contact. */
private val GOLD = Color(0xFFD9A933)
