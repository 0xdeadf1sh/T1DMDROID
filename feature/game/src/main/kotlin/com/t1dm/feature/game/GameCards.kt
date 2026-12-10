package com.t1dm.feature.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Inner vertex radius of a five-point star, as a share of the outer. */
private const val STAR_INNER = 0.42f

/** Three stars in a row, [earned] of them filled; the rest are outlines. */
@Composable
internal fun Stars(earned: Int, lit: Color, dim: Color, modifier: Modifier = Modifier, size: Dp = 26.dp) {
    val path = remember { Path() }
    Canvas(modifier.size(width = size * 3.4f, height = size)) {
        val r = this.size.height * 0.5f
        val pitch = this.size.width / 3f
        for (i in 0 until 3) {
            val cx = pitch * (i + 0.5f)
            path.rewind()
            for (k in 0 until 10) {
                val a = (-PI / 2 + k * PI / 5).toFloat()
                val rr = if (k % 2 == 0) r else r * STAR_INNER
                val x = cx + cos(a) * rr
                val y = r + sin(a) * rr
                if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            if (i < earned) drawPath(path, lit) else drawPath(path, dim, style = Stroke(width = r * 0.12f))
        }
    }
}
