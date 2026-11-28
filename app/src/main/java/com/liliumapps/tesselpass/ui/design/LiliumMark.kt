package com.liliumapps.tesselpass.ui.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.tan

/**
 * The Lilium Apps mark (branding/core, mark.svg): a slanted petal "l" with a leaf and a dot.
 * [ink] is the stem and dot colour; [gap] is the background, used for the gap around the stem.
 */
@Composable
fun LiliumMark(ink: Color, gap: Color, size: Dp = 40.dp) {
    val paths = remember {
        listOf(
            "M212 444 A180 180 0 0 1 420 230 A180 180 0 0 1 212 444 Z",
            "M188 450 A280 280 0 0 1 188 62 A280 280 0 0 1 188 450 Z",
            "M268 150 A58 58 0 0 1 340 74 A58 58 0 0 1 268 150 Z",
        ).map { PathParser().parsePathString(it).toPath() }
    }
    val (leaf, stem, dot) = paths
    val leafBrush = Brush.linearGradient(
        listOf(Color(0xFFC39BFF), Color(0xFF7C4DFF), Color(0xFF4321A8)),
        start = Offset(200f, 220f),
        end = Offset(420f, 450f),
    )
    Canvas(Modifier.size(size)) {
        val scale = this.size.width / 388f
        withTransform({
            scale(scale, scale, pivot = Offset.Zero)
            translate(-30.875f, -62f)
            transform(Matrix().apply { values[Matrix.SkewX] = tan(Math.toRadians(-9.0)).toFloat() })
        }) {
            drawPath(leaf, leafBrush)
            drawPath(stem, gap, style = Stroke(width = 20f))
            drawPath(stem, ink)
            drawPath(dot, ink)
        }
    }
}

