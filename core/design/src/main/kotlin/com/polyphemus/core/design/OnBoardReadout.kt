package com.polyphemus.core.design

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.polyphemus.core.model.IobCobReadout
import com.polyphemus.core.model.SensitivityEstimate
import com.polyphemus.core.model.UnitSpace

/** One definition of the read-out's ORDER/WORDING (IOB,COB,ICR,ISF); layout is per-consumer. */
object OnBoardReadout {

    fun separator(compact: Boolean): String = if (compact) " | " else "   |   "

    fun iob(iobU: Double, compact: Boolean): String =
        if (compact) "IOB ${"%.1f".format(iobU)}U" else "IOB ${"%.2f".format(iobU)} U"

    fun cob(cobG: Double, compact: Boolean): String =
        if (compact) "COB ${"%.0f".format(cobG)}g" else "COB ${"%.0f".format(cobG)} g"

    /** Below 10 g/U, %.0f renders anything under 0.5 (small negatives included) as 0g/U. */
    fun icr(gPerU: Double, compact: Boolean): String {
        val n = if (Math.abs(gPerU) < 10.0) "%.1f".format(gPerU) else "%.0f".format(gPerU)
        return if (compact) "ICR ${n}g/U" else "ICR $n g/U"
    }

    /** Scales per SPEC/invariants.md §3; Kovatchev falls back to mg/dL, not a per-unit value. */
    fun isf(isfMgdlPerU: Double, unit: UnitSpace, compact: Boolean): String {
        val (n, u) = when (unit) {
            UnitSpace.MmolL -> "%.1f".format(isfMgdlPerU / MGDL_PER_MMOLL) to "mmol/L/U"
            else -> "%.0f".format(isfMgdlPerU) to "mg/dL/U"
        }
        return if (compact) "ISF $n$u" else "ISF $n $u"
    }

    fun horizon(horizonMs: Long): String {
        val minutes = horizonMs / 60_000L
        return if (minutes % 60L == 0L) "${minutes / 60L}h" else "${minutes}m"
    }

    /** Sign only — magnitude is deliberately not judged; SensitivityProbe carries no band. */
    fun suspect(estimate: SensitivityEstimate): Boolean =
        estimate.isfMgdlPerU <= 0.0 || estimate.icrGPerU <= 0.0

    /** [notAvailable] is [R.string.design_sensitivity_na], resolved by the caller. */
    fun sensitivityParts(
        estimate: SensitivityEstimate?,
        unit: UnitSpace,
        compact: Boolean,
        notAvailable: String,
    ): List<String> =
        if (estimate == null) {
            listOf(notAvailable)
        } else {
            listOf(
                icr(estimate.icrGPerU, compact),
                // Horizon qualifies both: marginal response, not whole-dose meaning.
                "${isf(estimate.isfMgdlPerU, unit, compact)} @${horizon(estimate.horizonMs)}",
            )
        }

    private const val MGDL_PER_MMOLL = 18.0182
}

/** Sensitivity pair reads N/A, not blank — provenance names where IOB came from (§3.6-F). */
@Composable
fun IobCobLine(
    iobCob: IobCobReadout,
    sensitivity: SensitivityEstimate?,
    unit: UnitSpace,
    modifier: Modifier = Modifier,
    provenance: String? = null,
) {
    val ink = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
    val suspectInk = MaterialTheme.colorScheme.error
    val sep = OnBoardReadout.separator(compact = false)
    val na = stringResource(R.string.design_sensitivity_na)
    val text = buildAnnotatedString {
        withStyle(SpanStyle(color = ink)) {
            append(OnBoardReadout.iob(iobCob.iobU, compact = false))
            append(sep)
            append(OnBoardReadout.cob(iobCob.cobG, compact = false))
        }
        val parts = OnBoardReadout.sensitivityParts(sensitivity, unit, compact = false, notAvailable = na)
        val marked = sensitivity != null && OnBoardReadout.suspect(sensitivity)
        // Only the figures are marked; the separators stay in the base ink, as the BG panel does.
        parts.forEach {
            withStyle(SpanStyle(color = ink)) { append(sep) }
            withStyle(SpanStyle(color = if (marked) suspectInk else ink)) { append(it) }
        }
    }
    // Horizontally scrollable (softWrap=false); one ScrollState keeps both lines synced.
    val scroll = rememberScrollState()
    Column(modifier.fillMaxWidth().horizontalScroll(scroll).padding(top = 4.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = ink, softWrap = false)
        if (provenance != null) {
            Text(
                provenance,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                softWrap = false,
            )
        }
    }
}
