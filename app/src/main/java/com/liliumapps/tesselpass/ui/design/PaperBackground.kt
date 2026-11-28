package com.liliumapps.tesselpass.ui.design

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * Tactile dot-grid notebook paper background, rendered in a single GPU drawPoints call
 * cached by viewport size for silky 120Hz scrolling.
 */
fun Modifier.paperDotGrid(
    spacing: Dp = 20.dp,
    dotRadius: Dp = 0.65.dp,
): Modifier = composed {
    val isDark = MaterialTheme.ext.isDark
    val bg = MaterialTheme.ext.appBackground
    val dotColor = if (isDark) {
        Color(0xFFB5BAC0).copy(alpha = 0.14f)
    } else {
        Color(0xFF6E6A61).copy(alpha = 0.18f)
    }
    this.drawWithCache {
        val step = spacing.toPx()
        val diameter = (dotRadius * 2f).toPx()
        val w = size.width
        val h = size.height
        val points = if (step > 0f) {
            buildList {
                var y = step * 0.5f
                while (y < h) {
                    var x = step * 0.5f
                    while (x < w) {
                        add(Offset(x, y))
                        x += step
                    }
                    y += step
                }
            }
        } else {
            emptyList()
        }
        onDrawBehind {
            drawRect(bg)
            if (points.isNotEmpty()) {
                drawPoints(
                    points = points,
                    pointMode = PointMode.Points,
                    color = dotColor,
                    strokeWidth = diameter,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}
