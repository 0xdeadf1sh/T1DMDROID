package com.polyphemus.ui.graph

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.polyphemus.core.design.LocalPolyphemusFonts
import com.polyphemus.core.model.UnitSpace

/** One frame for every BG-panel drawer. Drive mode shares it; never transcribe it per call site. */
object GraphInsets {
    val Right: Dp = 12.dp

    /** Two label rows: time ticks, then dates. */
    val Bottom: Dp = 32.dp

    val ModelAxis: Dp = 14.dp

    private val TopBase: Dp = 10.dp

    private val EdgeMargin: Dp = 2.dp

    fun top(hasModelClock: Boolean): Dp = if (hasModelClock) TopBase + ModelAxis else TopBase

    /** Widest y label any unit can draw, in the current font and font scale, plus its gap. */
    @Composable
    fun left(): Dp {
        val density = LocalDensity.current
        val font = LocalPolyphemusFonts.current.text
        val measurer = rememberTextMeasurer(cacheSize = 0)
        return remember(density, font, measurer) {
            val style = TextStyle(fontSize = AXIS_LABEL_SP, fontFamily = font)
            val widest = yLabelTemplates().maxOf { measurer.measure(it, style).size.width }
            with(density) { (widest + Y_LABEL_GAP_PX).toDp() } + EdgeMargin
        }
    }
}

internal val AXIS_LABEL_SP: TextUnit = 10.sp

/** Between a y label's right edge and the axis. */
internal const val Y_LABEL_GAP_PX = 6f

/** Every unit's longest label shape below 1000 mg/dL, filled with each digit in turn. */
internal fun yLabelTemplates(): List<String> {
    val zero = formatValue(0f, UnitSpace.MgDl).single()
    val shapes = listOf(
        formatValue(888f, UnitSpace.MgDl),
        formatValue(-88f, UnitSpace.MgDl),
        formatValue(88.8f, UnitSpace.MmolL),
        formatValue(-8.8f, UnitSpace.MmolL),
        formatValue(-8.88f, UnitSpace.Kovatchev),
    )
    return (0..9).flatMap { d ->
        shapes.map { s -> String(CharArray(s.length) { i -> if (s[i].isDigit()) zero + d else s[i] }) }
    }
}
