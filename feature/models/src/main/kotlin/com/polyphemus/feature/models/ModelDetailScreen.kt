package com.polyphemus.feature.models

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.polyphemus.core.design.LocalPolyphemusFonts
import com.polyphemus.core.design.text
import com.polyphemus.core.model.UiText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.fadingEdges
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.model.BacktestRefusal
import com.polyphemus.core.model.BacktestSensor
import com.polyphemus.core.model.BacktestStop
import com.polyphemus.core.model.BandCalibration
import com.polyphemus.core.model.BandCalibrationOutcome
import com.polyphemus.core.model.BandFitRefusal
import com.polyphemus.core.model.CgEga
import com.polyphemus.core.model.ErrorGridLattices
import com.polyphemus.core.model.HorizonMetrics
import com.polyphemus.core.model.InferenceState
import com.polyphemus.core.model.ModelMeta
import com.polyphemus.core.model.ModelBacktest
import com.polyphemus.core.model.ModelMetrics
import com.polyphemus.core.model.ModelTelemetry
import com.polyphemus.core.design.label
import kotlin.math.abs

/** Realized accuracy per §6.1-6.3. */
@Composable
fun ModelDetailScreen(
    state: InferenceState,
    modelId: String,
    accuracy: ModelMetrics?,
    accuracyLoading: Boolean,
    onRecomputeAccuracy: () -> Unit,
    /** Null while lattices still classified off-main; empty when the core had none. */
    lattices: ErrorGridLattices?,
    /** Empty on a stub core, which leaves the axes unlabelled. */
    trendBinEdges: List<Double> = emptyList(),
    cgEga: CgEga?,
    cgEgaLoading: Boolean,
    onComputeCgEga: () -> Unit,
    /** §8.4. Null when never fitted. */
    bandCalibration: BandCalibration? = null,
    bandCalibrationFitting: Boolean = false,
    /** Null on a fresh open, so a reopen re-announces nothing already read. */
    bandCalibrationOutcome: BandCalibrationOutcome? = null,
    onFitBandCalibration: () -> Unit = {},
    /** Manual: a correction fitted across a sensor swap measures the gap between two sensors. */
    onDropBandCalibration: () -> Unit = {},
    /** Null until one is run for this model in this process. */
    backtest: ModelBacktest? = null,
    backtestSensors: List<BacktestSensor> = emptyList(),
    onBacktest: (days: Int?) -> Unit = {},
    onCancelBacktest: () -> Unit = {},
    onExportBacktest: () -> Unit = {},
    backtestExportStatus: String? = null,
) {
    val meta = state.metaOf(modelId)
    val telemetry = state.telemetryOf(modelId)
    val running = state.runningOf(modelId)
    val haptics = rememberPolyphemusHaptics()
    // Hoisted above LazyColumn: state in a lazy item dies on scroll-out, closing the dialog.
    var showDropCalibration by remember { mutableStateOf(false) }

    // Hoisted for the same reason; saveable so rotation keeps it, keyed on model, stored nowhere.
    var gridHorizonMin by rememberSaveable(modelId) { mutableStateOf(CLARKE_GRID_DEFAULT_MIN) }
    val dotCache = remember(modelId) { DotRasterCache() }

    val backtestDone = backtest as? ModelBacktest.Done
    // Keyed on the run: a finished backtest opens on its own figures.
    var viewBacktest by rememberSaveable(modelId, backtestDone?.finishedAtMs) { mutableStateOf(true) }
    val showingBacktest = backtestDone != null && viewBacktest
    val shown = if (backtestDone != null && viewBacktest) backtestDone.metrics else accuracy
    val shownLoading = !showingBacktest && accuracyLoading

    val listState = rememberLazyListState()
    LazyColumn(
        Modifier.fillMaxSize().padding(16.dp).fadingEdges(listState),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            Text(modelId, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, fontFamily = LocalPolyphemusFonts.current.mono)
            running?.let {
                Text(
                    // label() carries precision; only a graph model is fp32 authority.
                    it.backend.label() +
                        if (it.selected) " | " + stringResource(R.string.models_selected_authority) else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        section(R.string.models_section_model) {
            val na = stringResource(R.string.models_na)
            if (meta == null) {
                Note(R.string.models_no_descriptor)
            } else {
                KeyVal(R.string.models_kv_parameters, meta.paramCount?.let { "${fmtParams(it)}  (${"%,d".format(it)})" } ?: na)
                KeyVal(
                    R.string.models_kv_artifact_size,
                    meta.diskBytes?.let { fmtBytes(it) } ?: stringResource(R.string.models_na_no_pte),
                )
                KeyVal(R.string.models_kv_dims, listOfNotNull(meta.dModel, meta.nLayers, meta.nHeads).joinToStringOr(na))
                KeyVal(R.string.models_kv_patch_dim, meta.patchDim?.toString() ?: na)
                KeyVal(R.string.models_kv_context, rangeOr(na, meta.minContextPatches, meta.maxContextPatches))
                KeyVal(
                    R.string.models_kv_horizon,
                    meta.predictionHorizonHours?.let { stringResource(R.string.models_dur_h, it.toString()) } ?: na,
                )
                KeyVal(R.string.models_kv_arch, "${meta.archVersion ?: "?"} / ${meta.executorchVersion ?: "?"}")
            }
        }

        section(R.string.models_section_telemetry) {
            val res = LocalContext.current.resources
            if (telemetry == null || telemetry.predictions == 0L) {
                Note(R.string.models_no_forecasts)
            } else {
                KeyVal(R.string.models_kv_predictions, "%,d".format(telemetry.predictions))
                KeyVal(R.string.models_kv_avg_exec, fmtMs(res, telemetry.avgInferenceMs))
                KeyVal(R.string.models_kv_total_inference, fmtDuration(res, telemetry.totalInferenceMs))
                state.latencyOf(modelId)?.let {
                    KeyVal(R.string.models_kv_recent, "${fmtMs(res, it.p50Ms)} / ${fmtMs(res, it.p95Ms)}")
                }
            }
        }


        section(R.string.models_section_backtest) {
            BacktestControls(backtest, backtestSensors, onBacktest, onCancelBacktest, onExportBacktest, backtestExportStatus)
        }

        // Keep prior rows through a recompute: collapse to "Computing…" only with no prior suite.
        val suite = shown?.suite
        val scored = suite?.horizons.orEmpty().filter { it.sufficient }

        section(R.string.models_section_accuracy) {
            if (backtestDone != null) AccuracySourcePicker(showingBacktest) { viewBacktest = it }
            Note(if (showingBacktest) R.string.models_replayed_vs else R.string.models_forecast_vs)
            when {
                scored.isNotEmpty() -> {
                    Table(bandTable(LocalContext.current.resources, scored))
                    // §6.2: band figure may not stand apart from coverage/width; table has both.
                    ErrorByHorizonFigure(scored)
                }
                shownLoading -> Note(R.string.models_computing)
                else -> Note(emptyWhy(shown).text())
            }
            suite?.horizons.orEmpty().filterNot { it.sufficient }.forEach {
                Note(stringResource(R.string.models_insufficient_n, it.horizonMin, it.n, shown?.minSamples ?: 0))
            }
            if (!showingBacktest) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { haptics.perform(HapticEvent.Tap); onRecomputeAccuracy() },
                    ) { Text(stringResource(R.string.models_recompute)) }
                    if (accuracyLoading && scored.isNotEmpty()) {
                        Note(R.string.models_recomputing)
                    }
                }
            }
        }

        if (scored.isNotEmpty()) {
            // §6.2: realized coverage against what both bands claim.
            section(R.string.models_section_calibration) { CalibrationFigure(scored) }
            section(R.string.models_section_clarke) { ClarkeFigure(scored) }
            // Five shares individually, never an A+B: the paper's panel declines to report one.
            section(R.string.models_section_dts) {
                DtsFigure(scored)
                Table(dtsTable(LocalContext.current.resources, scored))
            }
            // Per horizon: trend agreement decays, pooling would hide that.
            section(R.string.models_section_trend) {
                Note(R.string.models_trend_cat_note)
                TrendCategoryFigure(scored)
                Table(trendTable(LocalContext.current.resources, scored))
            }
            // §6.2: the same block on the median line, kept a table apart from the band figures.
            section(R.string.models_section_median) { Table(medianTable(LocalContext.current.resources, scored)) }
            section(R.string.models_section_outer) { Table(outerTable(LocalContext.current.resources, scored)) }
            section(R.string.models_section_excursions) {
                Note(R.string.models_excursion_note)
                Table(excursionTable(LocalContext.current.resources, scored))
            }
        }

        // Outside the scored gate deliberately: a figure that declines to draw must say why.
        val pick = clarkeGridPick(suite?.horizons.orEmpty(), gridHorizonMin)
        val gridRefusal = pick.refusal(shown?.minSamples ?: 0)

        // One horizon for all three: a 30-min Clarke share never reads against a 120-min DTS one.
        gridSection(
            R.string.models_grid_clarke_title,
            R.string.models_grid_clarke_note,
            pick, gridRefusal, shown, { gridHorizonMin = it },
        ) { h ->
            when {
                lattices == null -> Note(R.string.models_computing)
                lattices.clarke.isEmpty -> Note(R.string.models_zones_unavailable)
                h.medianLine.points.isEmpty() -> Note(R.string.models_no_pairs)
                else -> ErrorGridFigure(h.horizonMin, h.medianLine.points, { it.clarke.ordinal }, lattices.clarke, dotCache)
            }
        }

        // Beside Clarke, not replacing: DTS zone A isn't Clarke's flat ±20%, edges are dts_risk's.
        gridSection(
            R.string.models_grid_dts_title,
            R.string.models_grid_dts_note,
            pick, gridRefusal, shown, { gridHorizonMin = it },
        ) { h ->
            when {
                lattices == null -> Note(R.string.models_computing)
                lattices.dts.isEmpty -> Note(R.string.models_zones_unavailable)
                h.medianLine.points.isEmpty() -> Note(R.string.models_no_pairs)
                else -> ErrorGridFigure(h.horizonMin, h.medianLine.points, { it.dts.ordinal }, lattices.dts, dotCache)
            }
        }

        // §6.2: band projection equals truth wherever covered; a rate off it sits on the diagonal.
        gridSection(
            R.string.models_grid_trend_title,
            R.string.models_grid_trend_note,
            pick, gridRefusal, shown, { gridHorizonMin = it },
        ) { h ->
            if (h.trend.isEmpty) {
                Note(R.string.models_no_pairs)
            } else {
                TrendMatrixFigure(h.trend, trendBinLabels(trendBinEdges))
            }
        }

        // §6.3: whole window, the costly pass, so only on request.
        section(R.string.models_section_cgega) {
            // A backtest walks it in the same pass; the live one only on request.
            val shownCgEga = if (showingBacktest) suite?.cgega else cgEga
            when {
                shownCgEga != null -> {
                    CgEgaFigure(shownCgEga)
                    Table(cgEgaTable(LocalContext.current.resources, shownCgEga))
                }
                !showingBacktest && cgEgaLoading -> Note(R.string.models_computing)
                scored.isEmpty() -> Note(R.string.models_needs_scored)
                showingBacktest -> Note(R.string.models_nothing_scoreable)
                else -> TextButton(
                    onClick = { haptics.perform(HapticEvent.Tap); onComputeCgEga() },
                ) { Text(stringResource(R.string.models_compute)) }
            }
        }

        section(R.string.models_section_band_recal) {
            Note(R.string.models_display_only)
            if (bandCalibration == null) {
                Note(R.string.models_not_fitted)
            } else {
                // The apply reads the same predicate; a lapsed correction's rows are a past record.
                if (bandCalibration.expiredAt(System.currentTimeMillis())) {
                    Note(stringResource(R.string.models_expired_after, bandCalibration.windowDays))
                }
                KeyVal(R.string.models_kv_fitted, "%tF %<tR".format(bandCalibration.fittedAtMs))
                KeyVal(R.string.models_kv_fit_held, "${bandCalibration.nCal} / ${bandCalibration.nEval}")
                KeyVal(
                    R.string.models_kv_cov,
                    "${f2(bandCalibration.cov90Raw)} -> ${f2(bandCalibration.cov90Cal)}",
                )
                KeyVal(
                    R.string.models_kv_band_width,
                    "${f1(bandCalibration.meanWidth90Raw)} -> ${f1(bandCalibration.meanWidth90Cal)} mg/dL",
                )
                KeyVal(R.string.models_kv_max_shift, "${f1(bandCalibration.maxAbsDeltaMgdl)} mg/dL")
            }
            // The two BandFitRefusal arms come first: neither reached the window walk.
            bandCalibrationOutcome?.let { o ->
                val fit = o.fit
                when {
                    o.refusal == BandFitRefusal.BUSY -> Note(R.string.models_fit_running)
                    o.refusal == BandFitRefusal.HORIZON_UNKNOWN -> Note(R.string.models_no_forecast_horizon)
                    fit == null -> Note(R.string.models_nothing_scoreable)
                    !fit.sufficient -> Note(stringResource(R.string.models_fit_windows_need, fit.nCal, fit.minCalWindows))
                    else -> Unit // The rows above already say it.
                }
                if (o.adapterAttached) Note(R.string.models_adapter_attached)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    enabled = !bandCalibrationFitting,
                    onClick = { haptics.perform(HapticEvent.Tap); onFitBandCalibration() },
                ) { Text(stringResource(R.string.models_recalibrate)) }
                // Confirmed: the raw fan returns until the next fit.
                if (bandCalibration != null) {
                    TextButton(
                        enabled = !bandCalibrationFitting,
                        onClick = { haptics.perform(HapticEvent.Warn); showDropCalibration = true },
                    ) { Text(stringResource(R.string.models_drop)) }
                }
                if (bandCalibrationFitting) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }
        }
    }

    if (showDropCalibration) {
        AlertDialog(
            onDismissRequest = { haptics.perform(HapticEvent.Reject); showDropCalibration = false },
            title = { Text(stringResource(R.string.models_drop_title)) },
            text = { Text(stringResource(R.string.models_drop_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.perform(HapticEvent.Commit)
                        onDropBandCalibration()
                        showDropCalibration = false
                    },
                ) { Text(stringResource(R.string.models_drop)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { haptics.perform(HapticEvent.Reject); showDropCalibration = false },
                ) { Text(stringResource(R.string.models_cancel)) }
            },
        )
    }
}

@Composable
private fun Table(t: MetricTable) {
    com.polyphemus.core.design.DataTable(t.columns, t.rows, minWidth = t.minWidth)
}

/** Minutes; 60 separates model error from persistence but keeps the scatter about the forecast. */
internal const val CLARKE_GRID_DEFAULT_MIN = 60

/** options: every scored horizon, ascending; selected is the record itself, not an index. */
internal data class ClarkeGridPick(
    val options: List<Int>,
    val selected: HorizonMetrics?,
) {
    /** Null where it may be drawn. Never substitutes another horizon. */
    fun refusal(minSamples: Int): UiText? =
        selected?.takeUnless { it.sufficient }
            ?.let { UiText.res(R.string.models_insufficient_n, it.horizonMin, it.n, minSamples) }
}

/** wantedMin is minutes, not an index, so it survives a recompute that adds/drops a horizon. */
internal fun clarkeGridPick(horizons: List<HorizonMetrics>, wantedMin: Int): ClarkeGridPick {
    val ordered = horizons.sortedBy { it.horizonMin }
    val chosen = ordered.firstOrNull { it.horizonMin == wantedMin }
        ?: ordered.minByOrNull { abs(it.horizonMin - wantedMin) }
    return ClarkeGridPick(ordered.map { it.horizonMin }, chosen)
}

/** Material3 1.3.1 performs no haptic of its own, so the tick is fired here. */
@Composable
private fun ClarkeHorizonPicker(options: List<Int>, selected: Int?, onSelect: (Int) -> Unit) {
    val haptics = rememberPolyphemusHaptics()
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        options.forEachIndexed { i, h ->
            SegmentedButton(
                selected = h == selected,
                onClick = { haptics.perform(HapticEvent.SegmentTick); onSelect(h) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
            ) { Text(stringResource(R.string.models_horizon_short, h)) }
        }
    }
}

/** Null: the whole record. */
private val BACKTEST_DAYS = listOf(30, 90, null)

internal fun backtestSpan(res: Resources, days: Int?): String =
    if (days == null) res.getString(R.string.models_all) else res.getString(R.string.models_days_short, days)

@Composable
private fun noReadingsIn(days: Int?): String =
    if (days == null) stringResource(R.string.models_no_readings) else stringResource(R.string.models_no_readings_in, days)

@Composable
private fun BacktestControls(
    backtest: ModelBacktest?,
    sensors: List<BacktestSensor>,
    onRun: (days: Int?) -> Unit,
    onCancel: () -> Unit,
    onExport: () -> Unit,
    exportStatus: String?,
) {
    val haptics = rememberPolyphemusHaptics()
    val res = LocalContext.current.resources
    val running = backtest as? ModelBacktest.Running
    var days by rememberSaveable {
        mutableStateOf(if (backtest != null && backtest.days in BACKTEST_DAYS) backtest.days else 30)
    }
    val nowMs = remember(sensors) { System.currentTimeMillis() }
    val since = days?.let { nowMs - it * 86_400_000L } ?: Long.MIN_VALUE
    val hasReadings = sensors.any { it.newestMs >= since }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        BACKTEST_DAYS.forEachIndexed { i, d ->
            SegmentedButton(
                selected = d == days,
                enabled = running == null,
                onClick = { haptics.perform(HapticEvent.SegmentTick); days = d },
                shape = SegmentedButtonDefaults.itemShape(i, BACKTEST_DAYS.size),
            ) { Text(backtestSpan(res, d)) }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (running == null) {
            TextButton(
                onClick = { haptics.perform(HapticEvent.Tap); onRun(days) },
                enabled = hasReadings,
            ) { Text(stringResource(R.string.models_run)) }
            if (!hasReadings) Note(noReadingsIn(days))
        } else {
            TextButton(onClick = { haptics.perform(HapticEvent.Reject); onCancel() }) {
                Text(stringResource(R.string.models_cancel))
            }
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            if (running.total > 0) {
                Spacer(Modifier.width(8.dp))
                Mono("%,d / %,d".format(running.done, running.total))
            }
        }
    }
    when (backtest) {
        is ModelBacktest.Done -> {
            Note(
                stringResource(
                    R.string.models_backtest_done,
                    backtestSpan(res, backtest.days),
                    "%,d".format(backtest.nForecasts),
                    "%,d".format(backtest.nOrigins),
                    fmtDuration(res, backtest.elapsedMs.toDouble()),
                ),
            )
            if (backtest.forecastsBySource.size > 1) {
                // Never the raw id: it can carry the serial the name-privacy setting hides.
                Note(
                    backtest.forecastsBySource.entries.joinToString(" | ") { (id, n) ->
                        "${sensors.firstOrNull { it.id == id }?.label ?: "CGM"} %,d".format(n)
                    },
                )
            }
            if (backtest.adapterAttached) Note(R.string.models_adapter_attached)
            when (backtest.stopped) {
                BacktestStop.TOO_HOT -> Note(R.string.models_stopped_hot)
                BacktestStop.MODEL_CHANGED -> Note(R.string.models_stopped_reloaded)
                null -> Unit
            }
            TextButton(onClick = { haptics.perform(HapticEvent.Tap); onExport() }) {
                Text(stringResource(R.string.models_export_pdf))
            }
            exportStatus?.let { Note(it) }
        }
        is ModelBacktest.Refused -> Note(
            when (backtest.refusal) {
                BacktestRefusal.BUSY -> stringResource(R.string.models_bt_busy)
                BacktestRefusal.NOT_LOADED -> stringResource(R.string.models_bt_not_loaded)
                BacktestRefusal.NO_ARTIFACT -> stringResource(R.string.models_bt_no_artifact)
                BacktestRefusal.NO_SENSOR -> stringResource(R.string.models_bt_no_sensor)
                BacktestRefusal.NO_HISTORY -> noReadingsIn(backtest.days)
                BacktestRefusal.FAILED -> stringResource(R.string.models_bt_failed)
            },
        )
        is ModelBacktest.Running, null -> Unit
    }
}

@Composable
private fun AccuracySourcePicker(backtest: Boolean, onSelect: (backtest: Boolean) -> Unit) {
    val haptics = rememberPolyphemusHaptics()
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        listOf(
            false to stringResource(R.string.models_live),
            true to stringResource(R.string.models_section_backtest),
        ).forEachIndexed { i, (isBacktest, label) ->
            SegmentedButton(
                selected = backtest == isBacktest,
                onClick = { haptics.perform(HapticEvent.SegmentTick); onSelect(isBacktest) },
                shape = SegmentedButtonDefaults.itemShape(i, 2),
            ) { Text(label) }
        }
    }
}

internal fun emptyWhy(m: ModelMetrics?): UiText {
    if (m == null) return UiText.res(R.string.models_why_none)
    val built = m.nMatured - m.nIncomplete
    return when {
        // Ahead of the history arms: after a sensor change there IS history.
        m.nForeignSource > 0 && m.nMatured == 0 -> UiText.plural(R.plurals.models_why_foreign, m.nForeignSource)
        m.nMatured == 0 -> UiText.res(R.string.models_why_no_matured)
        built == 0 -> UiText.res(R.string.models_why_gaps, m.nIncomplete, m.nMatured)
        m.suite.nWindows == 0 -> UiText.plural(R.plurals.models_why_unscoreable, built)
        else -> UiText.plural(R.plurals.models_why_windows, m.suite.nWindows)
    }
}

/** A LazyListScope extension, not composable: body composes later, inside the lazy item. */
private inline fun androidx.compose.foundation.lazy.LazyListScope.gridSection(
    @StringRes title: Int,
    @StringRes note: Int,
    pick: ClarkeGridPick,
    refusal: UiText?,
    accuracy: ModelMetrics?,
    crossinline onSelect: (Int) -> Unit,
    crossinline body: @Composable (HorizonMetrics) -> Unit,
) {
    section(title) {
        Note(note)
        if (pick.options.size > 1) {
            ClarkeHorizonPicker(
                options = pick.options,
                selected = pick.selected?.horizonMin,
                onSelect = { onSelect(it) },
            )
        }
        val h = pick.selected
        when {
            h == null -> Note(emptyWhy(accuracy).text())
            refusal != null -> Note(refusal.text())
            else -> body(h)
        }
    }
}

private inline fun androidx.compose.foundation.lazy.LazyListScope.section(
    @StringRes title: Int,
    crossinline body: @Composable () -> Unit,
) {
    item {
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { body() }
    }
}

@Composable
private fun KeyVal(@StringRes k: Int, v: String) {
    com.polyphemus.core.design.KeyValueRow(stringResource(k), v, numeric = false)
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Note(@StringRes id: Int) = Note(stringResource(id))

@Composable
private fun Mono(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = LocalPolyphemusFonts.current.mono)
}

private fun List<Int>.joinToStringOr(na: String): String = if (isEmpty()) na else joinToString(" / ")

private fun rangeOr(na: String, lo: Int?, hi: Int?): String =
    if (lo == null && hi == null) na else "${lo ?: "?"}-${hi ?: "?"}"

private fun fmtMs(res: Resources, ms: Double): String =
    res.getString(R.string.models_ms, if (ms >= 100) "${ms.toInt()}" else "%.1f".format(ms))

internal fun fmtDuration(res: Resources, ms: Double): String = when {
    ms >= 3_600_000 -> res.getString(R.string.models_dur_h, "%.2f".format(ms / 3_600_000))
    ms >= 60_000 -> res.getString(R.string.models_dur_min, "%.1f".format(ms / 60_000))
    ms >= 1_000 -> res.getString(R.string.models_dur_s, "%.2f".format(ms / 1_000))
    else -> res.getString(R.string.models_ms, "${ms.toInt()}")
}
