package com.polyphemus.feature.insulin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.polyphemus.calc.AdviceGate
import com.polyphemus.calc.AdviceResult
import com.polyphemus.calc.Candidate
import com.polyphemus.calc.DecisionCard
import com.polyphemus.core.design.ConfirmLogDialog
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.PendingLog
import com.polyphemus.core.design.fadingEdges
import com.polyphemus.core.design.panelCardColors
import com.polyphemus.core.design.rememberHapticDetent
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.design.text
import com.polyphemus.core.design.verticalScrollbar
import com.polyphemus.core.model.InsulinKind
import kotlin.math.roundToInt

/** Fail-closed verdict view; Accept records only, never actuates. No Accept on refusal. */
@Composable
fun BolusCalculatorScreen(
    result: AdviceResult?,
    targetLowMgdl: Double,
    targetHighMgdl: Double,
    initialTargetMgdl: Double,
    /** The target [result] was computed for; null = the Settings objective, or no result. */
    resultTargetMgdl: Double? = null,
    /** Names the Settings objective an unmoved slider leaves in force. */
    objectiveLabel: String,
    /** Null = fresh; else Accept is withheld. */
    stale: AdviceGate.Stale? = null,
    isComputing: Boolean = false,
    /** Null means unresolved; an Accept that would write a dose stays closed until it lands. */
    insulinLabel: String? = null,
    onAccept: (Candidate) -> Unit = {},
    /** Null = the Settings objective. */
    onRecompute: (targetMgdl: Double?) -> Unit = {},
) {
    // Guards only Slider's start<=end invariant; bounds are the clamp, this never narrows them.
    val lo = minOf(targetLowMgdl, targetHighMgdl)
    val hi = maxOf(targetLowMgdl, targetHighMgdl).let { if (it > lo) it else lo + 1.0 }
    // Null until the slider moves: only a moved slider overrides the Settings objective.
    var movedTarget by remember { mutableStateOf(resultTargetMgdl) }
    // Keyed on the result, not Running: the slider shows what the recommendation aimed at.
    LaunchedEffect(result) {
        if (result != null) movedTarget = resultTargetMgdl
    }
    val targetInForce = movedTarget?.coerceIn(lo, hi)
    val scroll = rememberScrollState()
    val haptics = rememberPolyphemusHaptics()

    // padding inside the scroll, scrollbar before verticalScroll, so it tracks the true viewport.
    Column(
        Modifier.fillMaxSize().verticalScrollbar(scroll).fadingEdges(scroll).verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TargetBgSlider(
            targetInForce ?: initialTargetMgdl.coerceIn(lo, hi),
            lo,
            hi,
            if (targetInForce == null) stringResource(R.string.insulin_settings_objective, objectiveLabel)
            else stringResource(R.string.insulin_aims_median),
        ) { movedTarget = it }
        when (result) {
            null -> Text(stringResource(R.string.insulin_no_recommendation), style = MaterialTheme.typography.bodyMedium)
            is AdviceResult.Refused -> RefusedCard(result)
            is AdviceResult.Recommended -> RecommendedBody(
                result,
                insulinLabel,
                stale,
                AdviceGate.sameTarget(resultTargetMgdl, targetInForce),
                onAccept,
            )
        }
        Button(
            onClick = { haptics.perform(HapticEvent.Tap); onRecompute(targetInForce) },
            enabled = !isComputing,
            modifier = Modifier.padding(top = 4.dp),
        ) {
            if (isComputing) {
                CircularProgressIndicator(
                    Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = LocalContentColor.current,
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.insulin_recomputing))
            } else {
                Text(stringResource(R.string.insulin_recompute))
            }
        }
    }
}

/** The [low]…[high] bounds are the clamp; no separate "safe range" is imposed on the choice. */
@Composable
private fun TargetBgSlider(target: Double, low: Double, high: Double, caption: String, onChange: (Double) -> Unit) {
    // One detent per whole mg/dL, matching the read-out's digits.
    val targetDetent = rememberHapticDetent(HapticEvent.ScrubTick)
    Card(Modifier.fillMaxWidth(), colors = panelCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.insulin_target_bg), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text("${target.roundToInt()} mg/dL", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Slider(
                value = target.toFloat(),
                onValueChange = { targetDetent.at(it.roundToInt()); onChange(it.toDouble()) },
                valueRange = low.toFloat()..high.toFloat(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${low.roundToInt()}", style = MaterialTheme.typography.labelSmall, color = LocalContentColor.current.copy(alpha = 0.6f))
                Text("${high.roundToInt()}", style = MaterialTheme.typography.labelSmall, color = LocalContentColor.current.copy(alpha = 0.6f))
            }
            Text(
                caption,
                style = MaterialTheme.typography.labelSmall,
                color = LocalContentColor.current.copy(alpha = 0.6f),
            )
        }
    }
}

@Composable
private fun RefusedCard(refused: AdviceResult.Refused) {
    val haptics = rememberPolyphemusHaptics()
    // Keyed on reasons: same refusal re-rendered is silent, a new rail tripping speaks again.
    LaunchedEffect(refused.reasons) { haptics.perform(HapticEvent.Warn) }
    Card(Modifier.fillMaxWidth(), colors = panelCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.insulin_no_dose), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            refused.reasons.forEach { Text("* ${it.text()}",style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
private fun RecommendedBody(
    rec: AdviceResult.Recommended,
    insulinLabel: String?,
    stale: AdviceGate.Stale?,
    targetMatches: Boolean,
    onAccept: (Candidate) -> Unit,
) {
    var acknowledged by remember(rec) { mutableStateOf(false) }
    var confirmed by remember(rec) { mutableStateOf(false) }
    val confirmSatisfied = !rec.requiresConfirmation || confirmed
    // Third gate, additive to the checkboxes: they gate enabled, this gates what the press does.
    var pendingAccept by remember(rec) { mutableStateOf<Candidate?>(null) }
    val haptics = rememberPolyphemusHaptics()

    Card(Modifier.fillMaxWidth(), colors = panelCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (stale != null) {
                Text(
                    when (stale) {
                        AdviceGate.Stale.AGED ->
                            stringResource(R.string.insulin_expired_aged, AdviceGate.TTL_MS / 60_000L)
                        AdviceGate.Stale.LOG_CHANGED -> stringResource(R.string.insulin_expired_log_changed)
                        AdviceGate.Stale.CLOCK_BACK -> stringResource(R.string.insulin_expired_clock_back)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (rec.rescueCarbsG != null) {
                Text(
                    stringResource(R.string.insulin_treat_low_first),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    stringResource(R.string.insulin_rescue_carbs, rec.rescueCarbsG!!.toInt()),
                    style = MaterialTheme.typography.headlineSmall,
                )
            } else {
                Text(stringResource(R.string.insulin_recommended), style = MaterialTheme.typography.titleMedium)
                Text("${fmt(rec.best.doseU)} U", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                rec.best.splits?.let { parts ->
                    val pieces = parts.map { stringResource(R.string.insulin_split_part, fmt(it.units), "${it.offsetMin}") }
                    Text(
                        stringResource(R.string.insulin_split, pieces.joinToString(" -> ")),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }

    if (rec.railNotes.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            rec.railNotes.forEach { Text("* ${it.text()}",style = MaterialTheme.typography.labelMedium, color = LocalContentColor.current.copy(alpha = 0.7f)) }
        }
    }

    DecisionCardView(rec.card)

    RankedList(rec.ranked)

    if (stale != null) return

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = acknowledged,
            onCheckedChange = { on -> haptics.toggled(on); acknowledged = on },
        )
        Text(stringResource(R.string.insulin_read_card), style = MaterialTheme.typography.bodyMedium)
    }
    if (rec.requiresConfirmation) {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = confirmed,
                    onCheckedChange = { on -> haptics.toggled(on); confirmed = on },
                )
                Text(stringResource(R.string.insulin_mandatory_confirmation), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            }
            rec.card.confirmationReasons.forEach {
                Text("* ${it.text()}",style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            }
        }
    }
    // Only a dose-writing accept needs [insulinLabel], which is why it is a precondition below.
    val writesDose = rec.rescueCarbsG == null && rec.best.doseU > 0.0
    if (!targetMatches) {
        Text(stringResource(R.string.insulin_target_changed), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
    }
    // Only press recording a dosing decision; carb-rescue/0U writes+commits, real dose proposes.
    Button(
        onClick = {
            if (!writesDose) {
                haptics.perform(HapticEvent.Commit)
                onAccept(rec.best)
            } else {
                haptics.perform(HapticEvent.Tap)
                pendingAccept = rec.best
            }
        },
        enabled = acknowledged && confirmSatisfied && targetMatches && (!writesDose || insulinLabel != null),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            when {
                rec.rescueCarbsG != null -> stringResource(R.string.insulin_accept_treat_low)
                else -> stringResource(R.string.insulin_accept_dose, fmt(rec.best.doseU))
            },
        )
    }

    // Non-null by the gate above: never a placeholder standing in for an insulin it has not read.
    val label = insulinLabel
    if (label != null) pendingAccept?.let { c ->
        ConfirmLogDialog(
            pending = PendingLog.Dose(c.doseU, InsulinKind.BOLUS, label),
            onConfirm = { onAccept(c); pendingAccept = null },
            onDismiss = { pendingAccept = null },
        )
    }
}

@Composable
private fun DecisionCardView(card: DecisionCard) {
    Card(Modifier.fillMaxWidth(), colors = panelCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.insulin_decision_card), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            fieldRow(
                stringResource(R.string.insulin_card_last_reading),
                card.ageOfLastRealReadingMin?.let { stringResource(R.string.insulin_min_ago, "$it") }
                    ?: stringResource(R.string.insulin_none),
            )
            fieldRow(
                stringResource(R.string.insulin_card_interpolated),
                "${(card.interpolatedFraction * 100).toInt()}%" +
                    if (card.warmup) stringResource(R.string.insulin_warmup_suffix) else "",
            )
            fieldRow(stringResource(R.string.insulin_card_backend), "${card.backend}")
            fieldRow(
                stringResource(R.string.insulin_card_assumed_iob),
                card.assumedIobU?.let { stringResource(R.string.insulin_iob_logged_only, fmt(it)) }
                    ?: stringResource(R.string.insulin_unknown),
            )
            fieldRow(
                stringResource(R.string.insulin_card_last_dose),
                card.minSinceLastLoggedDose?.let { stringResource(R.string.insulin_min_ago, "$it") }
                    ?: stringResource(R.string.insulin_never),
            )
            fieldRow(
                stringResource(R.string.insulin_card_band_width),
                card.bandWidthMgdl?.let { "+/-${(it / 2).toInt()} mg/dL" } ?: "-",
            )
            // Disclosed only when not default: shifts the last_bg anchor the other rows qualify.
            if (card.smoothingWindow != DecisionCard.DEFAULT_SMOOTHING_WINDOW) {
                fieldRow(
                    stringResource(R.string.insulin_card_bg_filter),
                    if (card.smoothingWindow <= 1) stringResource(R.string.insulin_filter_off)
                    else pluralStringResource(
                        R.plurals.insulin_filter_samples,
                        card.smoothingWindow,
                        card.smoothingWindow,
                        card.smoothingWindow * 5,
                    ),
                )
            }
        }
    }
}

@Composable
private fun RankedList(ranked: List<Candidate>) {
    val top = ranked.filter { it.score.isFinite() }.take(6)
    if (top.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.insulin_alternatives), style = MaterialTheme.typography.titleSmall)
        top.forEach { c ->
            // Median minimum, what the veto reads; band's minimum would explain a different block.
            val low = c.fan.minMedianBg()?.toInt()
            fieldRow(
                "${fmt(c.doseU)} U",
                stringResource(R.string.insulin_score, "%.2f".format(c.score)) +
                    (low?.let { stringResource(R.string.insulin_min_suffix, it) } ?: ""),
            )
        }
    }
}

/** Dimmed label uses content colour in force, not onSurface; panelCardColors may reject it. */
@Composable
private fun fieldRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = LocalContentColor.current.copy(alpha = 0.6f))
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

private fun fmt(u: Double): String = if (u == u.toLong().toDouble()) u.toLong().toString() else "%.1f".format(u)
