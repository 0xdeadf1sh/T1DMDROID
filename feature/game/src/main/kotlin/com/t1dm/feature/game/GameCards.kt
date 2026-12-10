package com.t1dm.feature.game

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import com.t1dm.core.design.LocalAnimationsEnabled
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 0 to 1 once, from entering composition; already 1 with motion off. */
@Composable
internal fun rememberAppear(durationMs: Int): State<Float> {
    val motionOn = LocalAnimationsEnabled.current
    val a = remember { Animatable(if (motionOn) 0f else 1f) }
    LaunchedEffect(Unit) { a.animateTo(1f, tween(durationMs)) }
    return a.asState()
}

/** An end card's entrance: fades in while growing the last tenth of its size. */
internal fun Modifier.cardEntrance(appear: State<Float>): Modifier = graphicsLayer {
    val k = appear.value
    alpha = k
    scaleX = 0.9f + 0.1f * k
    scaleY = 0.9f + 0.1f * k
}

/** A dusk veil and paper type: the cards take the scene's colours, not the theme's. */
internal val CARD_FILL = Color(0xB8141222)
internal val CARD_INK = Color(0xFFF7F4EC)
internal val CARD_LIT = Color(0xFFFFD27A)

/** An end card: a translucent veil over the scene, no border and no elevation. */
@Composable
internal fun GameCard(modifier: Modifier, appear: State<Float>, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.cardEntrance(appear),
        shape = RoundedCornerShape(18.dp),
        color = CARD_FILL,
        contentColor = CARD_INK,
    ) {
        Column(
            Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

@Composable
internal fun CardAction(text: String, onClick: () -> Unit) {
    TextButton(onClick, colors = ButtonDefaults.textButtonColors(contentColor = CARD_INK)) {
        Text(text, fontWeight = FontWeight.Light, letterSpacing = 1.5.sp)
    }
}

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
