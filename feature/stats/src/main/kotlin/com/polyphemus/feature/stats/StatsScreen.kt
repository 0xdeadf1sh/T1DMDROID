package com.polyphemus.feature.stats

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.fadingEdges
import com.polyphemus.core.design.panelCardColors
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.design.text
import com.polyphemus.core.model.AdvancedStats
import com.polyphemus.core.model.ClinicalCuts
import com.polyphemus.core.model.EpisodeSummary
import com.polyphemus.core.model.HeatStat
import com.polyphemus.core.model.StatsComposite
import com.polyphemus.core.model.StatsWindow
import com.polyphemus.core.model.SubBands
import com.polyphemus.core.model.TargetRange
import com.polyphemus.core.model.TodBucket
import com.polyphemus.core.model.UnitSpace

/** PDF sections follow this order; Correlation has none. */
enum class StatsTab(@StringRes val label: Int, val glucose: Boolean) {
    SUMMARY(R.string.stats_tab_summary, true),
    PROFILE(R.string.stats_tab_profile, true),
    SPREAD(R.string.stats_tab_spread, true),
    EVENTS(R.string.stats_tab_events, true),
    BODY(R.string.stats_tab_body, false),
    VITALS(R.string.stats_tab_vitals, false),
    CORRELATION(R.string.stats_tab_correlation, false),
}

/** Pure paint over the hoisted [StatsViewModel.UiState]; [scanTab] paints Body and Vitals. */
@Composable
fun StatsScreen(
    state: StatsViewModel.UiState,
    kovatchevF: (Double) -> Double,
    // UNAVAILABLE (no native lib) withholds the heatmap.
    cuts: ClinicalCuts,
    tab: StatsTab,
    onSelectTab: (StatsTab) -> Unit,
    onSelectWindow: (StatsWindow) -> Unit,
    onSetUnitSpace: (UnitSpace) -> Unit,
    onSetTargetRange: (Int, Int) -> Unit,
    onRecompute: () -> Unit,
    exportEnabled: Boolean,
    onExportPdf: () -> Unit,
    onOpenReport: () -> Unit,
    exportStatus: String?,
    scanTab: @Composable (StatsTab) -> Unit,
    correlationTab: @Composable () -> Unit,
) {
    val haptics = rememberPolyphemusHaptics()
    Column(Modifier.fillMaxSize()) {
        ScrollableTabRow(selectedTabIndex = tab.ordinal, containerColor = Color.Transparent, edgePadding = 16.dp) {
            StatsTab.entries.forEach { t ->
                Tab(
                    selected = t == tab,
                    onClick = { haptics.perform(HapticEvent.SegmentTick); onSelectTab(t) },
                    text = { Text(stringResource(t.label)) },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { haptics.perform(HapticEvent.Tap); onExportPdf() },
                enabled = exportEnabled,
            ) {
                Text(stringResource(R.string.stats_export_pdf))
            }
            OutlinedButton(onClick = { haptics.perform(HapticEvent.Tap); onOpenReport() }) {
                Text(stringResource(R.string.stats_report))
            }
            exportStatus?.let {
                Text(
                    it,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalContentColor.current.copy(alpha = 0.7f),
                )
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (tab.glucose) {
                // Keyed so each tab opens at its top.
                key(tab) { GlucoseTab(state, tab, kovatchevF, cuts, onSelectWindow, onSetUnitSpace, onSetTargetRange, onRecompute) }
            } else if (tab == StatsTab.CORRELATION) {
                correlationTab()
            } else {
                scanTab(tab)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GlucoseTab(
    state: StatsViewModel.UiState,
    tab: StatsTab,
    kovatchevF: (Double) -> Double,
    cuts: ClinicalCuts,
    onSelectWindow: (StatsWindow) -> Unit,
    onSetUnitSpace: (UnitSpace) -> Unit,
    onSetTargetRange: (Int, Int) -> Unit,
    onRecompute: () -> Unit,
) {
    // The busy indicator is a weightless overlay, so nothing shifts while it shows.
    val haptics = rememberPolyphemusHaptics()
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .fadingEdges(scroll)
                .verticalScroll(scroll)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            WindowSwitcher(state.window, onSelectWindow)
            UnitSwitcher(state.unitSpace, onSetUnitSpace)

            OutlinedButton(
                onClick = { haptics.perform(HapticEvent.Tap); onRecompute() },
                enabled = !state.recomputing,
            ) {
                if (state.recomputing) {
                    CircularProgressIndicator(
                        Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = LocalContentColor.current,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.stats_recomputing))
                } else {
                    Text(stringResource(R.string.stats_recompute))
                }
            }

            val composite = state.composite
            if (composite == null) {
                Text(stringResource(R.string.stats_loading), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }

            if (state.emptyReason != null) {
                InfoCard(state.emptyReason.text())
                return@Column
            }

            val local = composite.local
            val unit = composite.unitSpace
            val unitRisk = stringResource(R.string.stats_unit_risk)
            val unitIndex = stringResource(R.string.stats_unit_index)

            if (tab == StatsTab.PROFILE && local.agp.isNotEmpty()) {
                SectionCard(stringResource(R.string.stats_agp_title)) {
                    Text(
                        stringResource(R.string.stats_agp_caption),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalContentColor.current.copy(alpha = 0.7f),
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    AgpChart(
                        agp = local.agp,
                        unit = unit,
                        target = composite.targetRange,
                        kovatchevF = kovatchevF,
                        medianColor = MaterialTheme.colorScheme.primary,
                    )
                }
            } else if (tab == StatsTab.PROFILE) {
                InfoCard(stringResource(R.string.stats_no_local_history))
            }

            val tirTitle = stringResource(
                R.string.stats_tir_title,
                composite.targetRange.lowMgdl,
                composite.targetRange.highMgdl,
            )
            if (tab == StatsTab.SUMMARY) SectionCard(tirTitle) {
                TirBar(local.subBands)
                Box(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TirLegend(stringResource(R.string.stats_below), local.tbr, BAND_LOW)
                    TirLegend(stringResource(R.string.stats_in_range), local.tir, BAND_IN)
                    TirLegend(stringResource(R.string.stats_above), local.tar, BAND_HIGH)
                }
                Box(Modifier.height(12.dp))
                TargetRangeEditor(
                    low = composite.targetRange.lowMgdl,
                    high = composite.targetRange.highMgdl,
                    onChange = onSetTargetRange,
                )
            }

            if (tab == StatsTab.SUMMARY) SectionCard(stringResource(R.string.stats_glycemic_metrics)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Metric(stringResource(R.string.stats_metric_mean), fmtLevel(local.meanBg, unit, kovatchevF), unitLabel(unit))
                    Metric("GMI", fmt(local.gmi, 1), "%")
                    Metric("CV", fmt(local.cv, 1), "%")
                    Metric("SD", fmtSpread(local.sd, unit), spreadUnit(unit))
                    Metric("LBGI", fmt(local.lbgi, 1), unitRisk)
                    Metric("HBGI", fmt(local.hbgi, 1), unitRisk)
                    Metric("MAGE", fmtSpread(local.mage, unit), spreadUnit(unit))
                    Metric("GRI", fmt(local.gri, 0), unitIndex)
                    Metric(stringResource(R.string.stats_metric_samples), local.nSamples.toString(), "")
                }
            }

            if (tab == StatsTab.SPREAD) SectionCard(stringResource(R.string.stats_variability)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Metric("MODD", fmtSpread(local.modd, unit), spreadUnit(unit))
                    Metric("CONGA-1h", fmtSpread(local.conga1, unit), spreadUnit(unit))
                    Metric("CONGA-2h", fmtSpread(local.conga2, unit), spreadUnit(unit))
                    Metric("CONGA-4h", fmtSpread(local.conga4, unit), spreadUnit(unit))
                    Metric(stringResource(R.string.stats_metric_day_to_day), fmtSpread(local.dtdSd, unit), spreadUnit(unit))
                    Metric("J-index", fmt(local.jIndex, 1), unitIndex)
                    Metric("M-value", fmt(local.mValue, 1), unitIndex)
                    Metric("ADRR", fmt(local.adrr, 1), unitRisk)
                    Metric("GRADE", fmt(local.grade.grade, 1), unitIndex)
                }
                Box(Modifier.height(6.dp))
                Text(
                    stringResource(
                        R.string.stats_grade_split,
                        fmtPct(local.grade.hypo),
                        fmtPct(local.grade.eu),
                        fmtPct(local.grade.hyper),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalContentColor.current.copy(alpha = 0.7f),
                )
            }

            if (tab == StatsTab.PROFILE && local.tod.any { it.n > 0 }) {
                SectionCard(stringResource(R.string.stats_tod_title)) {
                    local.tod.forEach { b -> DiurnalRow(b) }
                }
            }

            // Keys on local day per sample's own tz_offset. See advanced_stats in stats.rs.
            if (tab == StatsTab.PROFILE && local.heatmap.isNotEmpty() && cuts.isUsable) {
                // Not hoisted: the core computes both in one pass, so this is a repaint.
                var heatStat by remember { mutableStateOf(HeatStat.Median) }
                SectionCard(stringResource(R.string.stats_heatmap_title)) {
                    Text(
                        stringResource(R.string.stats_heatmap_caption, statLabel(heatStat)),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalContentColor.current.copy(alpha = 0.7f),
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HeatStat.entries.forEach { s ->
                            FilterChip(
                                selected = heatStat == s,
                                onClick = { haptics.perform(HapticEvent.SegmentTick); heatStat = s },
                                label = { Text(statLabel(s)) },
                            )
                        }
                    }
                    BgHeatmap(
                        heatmap = local.heatmap,
                        stat = heatStat,
                        unit = composite.unitSpace,
                        kovatchevF = kovatchevF,
                    )
                }
            }

            if (tab == StatsTab.SPREAD && local.histogram.any { it.count > 0 }) {
                SectionCard(stringResource(R.string.stats_distribution_title)) {
                    Text(
                        stringResource(R.string.stats_distribution_caption),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalContentColor.current.copy(alpha = 0.7f),
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    HistogramChart(local, composite.targetRange)
                }
            }

            if (tab == StatsTab.EVENTS) SectionCard(stringResource(R.string.stats_episodes_title)) {
                EpisodeRow(
                    stringResource(R.string.stats_hypo_label, composite.targetRange.lowMgdl),
                    local.hypoEpisodes, isHypo = true, unit = unit, kovatchevF = kovatchevF,
                )
                Box(Modifier.height(8.dp))
                EpisodeRow(
                    stringResource(R.string.stats_hyper_label, composite.targetRange.highMgdl),
                    local.hyperEpisodes, isHypo = false, unit = unit, kovatchevF = kovatchevF,
                )
                if (local.hypoEpisodes.count == 0 && local.hyperEpisodes.count == 0) {
                    Box(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.stats_no_excursions),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalContentColor.current.copy(alpha = 0.7f),
                    )
                }
            }

            val channels = perChannelMetrics(local)
            if (tab == StatsTab.EVENTS && channels.isNotEmpty()) {
                SectionCard(stringResource(R.string.stats_treatments)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        channels.forEach { (label, value, u) -> Metric(label, value, u) }
                    }
                }
            }
        }
        if (state.loading) {
            CircularProgressIndicator(Modifier.align(Alignment.TopEnd).padding(16.dp).size(18.dp), strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun WindowSwitcher(current: StatsWindow, onSelect: (StatsWindow) -> Unit) {
    val haptics = rememberPolyphemusHaptics()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatsWindow.entries.forEach { w ->
            FilterChip(
                selected = w == current,
                onClick = { haptics.perform(HapticEvent.SegmentTick); onSelect(w) },
                label = { Text(w.wire) },
            )
        }
    }
}

@Composable
private fun UnitSwitcher(current: UnitSpace, onSelect: (UnitSpace) -> Unit) {
    val haptics = rememberPolyphemusHaptics()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        UnitSpace.entries.forEach { u ->
            FilterChip(
                selected = u == current,
                onClick = { haptics.perform(HapticEvent.SegmentTick); onSelect(u) },
                label = { Text(unitLabel(u)) },
            )
        }
    }
}

// Dimmed lines use LocalContentColor.current, not onSurface: only it's proven AA vs card.

@Composable
internal fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = panelCardColors()) {
        Column(Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Box(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
internal fun InfoCard(text: String) {
    Card(Modifier.fillMaxWidth(), colors = panelCardColors()) {
        Text(text, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Metric(label: String, value: String, unit: String) {
    Card(Modifier.width(104.dp), colors = panelCardColors()) {
        Column(Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = LocalContentColor.current.copy(alpha = 0.7f))
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (unit.isNotEmpty()) Text(unit, style = MaterialTheme.typography.labelSmall, color = LocalContentColor.current.copy(alpha = 0.6f))
        }
    }
}

@Composable
private fun TirBar(bands: SubBands) {
    val segs = listOf(
        bands.veryLow to BAND_VLOW,
        bands.low to BAND_LOW,
        bands.inRange to BAND_IN,
        bands.high to BAND_HIGH,
        bands.veryHigh to BAND_VHIGH,
    )
    val anyData = segs.any { it.first > 0.0 }
    Row(
        Modifier
            .fillMaxWidth()
            .height(28.dp),
    ) {
        if (!anyData) {
            Box(Modifier.weight(1f).fillMaxHeight().background(LocalContentColor.current.copy(alpha = 0.12f)))
            return@Row
        }
        segs.forEach { (frac, color) ->
            if (frac > 0.0) {
                Box(Modifier.weight(frac.toFloat()).fillMaxHeight().background(color))
            }
        }
    }
}

@Composable
private fun TargetRangeEditor(low: Int, high: Int, onChange: (Int, Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.stats_target), style = MaterialTheme.typography.labelMedium, color = LocalContentColor.current.copy(alpha = 0.7f))
        Stepper(low) { onChange((low + it).coerceIn(40, high - 5), high) }
        Text("-", style = MaterialTheme.typography.bodyMedium)
        Stepper(high) { onChange(low, (high + it).coerceIn(low + 5, 400)) }
        Text("mg/dL", style = MaterialTheme.typography.labelSmall, color = LocalContentColor.current.copy(alpha = 0.6f))
    }
}

@Composable
private fun Stepper(value: Int, onDelta: (Int) -> Unit) {
    val haptics = rememberPolyphemusHaptics()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        OutlinedButton(
            onClick = { haptics.perform(HapticEvent.SegmentTick); onDelta(-5) },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(6.dp),
        ) { Text("-") }
        Text("$value", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        OutlinedButton(
            onClick = { haptics.perform(HapticEvent.SegmentTick); onDelta(5) },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(6.dp),
        ) { Text("+") }
    }
}

@Composable
private fun TirLegend(label: String, frac: Double, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.width(10.dp).height(10.dp).background(color))
        Text(stringResource(R.string.stats_legend, label, fmtPct(frac)), style = MaterialTheme.typography.bodySmall)
    }
}

@StringRes
private fun todLabel(startMin: Int): Int = when (startMin) {
    0 -> R.string.stats_tod_night
    360 -> R.string.stats_tod_morning
    720 -> R.string.stats_tod_afternoon
    else -> R.string.stats_tod_evening
}

@Composable
private fun DiurnalRow(b: TodBucket) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(todLabel(b.startMin)), style = MaterialTheme.typography.bodySmall)
            Text(
                if (b.n > 0) stringResource(R.string.stats_tod_in_range, fmtPct(b.tir), b.n)
                else stringResource(R.string.stats_no_readings),
                style = MaterialTheme.typography.bodySmall,
                color = LocalContentColor.current.copy(alpha = 0.7f),
            )
        }
        Box(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth().height(14.dp)) {
            if (b.n == 0) {
                Box(Modifier.weight(1f).fillMaxHeight().background(LocalContentColor.current.copy(alpha = 0.08f)))
            } else {
                listOf(b.tbr to BAND_LOW, b.tir to BAND_IN, b.tar to BAND_HIGH).forEach { (frac, c) ->
                    if (frac > 0.0) Box(Modifier.weight(frac.toFloat()).fillMaxHeight().background(c))
                }
            }
        }
    }
}

/** Bin height ∝ its share; coloured by the band the bin's centre falls in. */
@Composable
private fun HistogramChart(s: AdvancedStats, target: TargetRange) {
    val maxFrac = s.histogram.maxOfOrNull { it.frac }?.takeIf { it > 0.0 } ?: 1.0
    Row(
        Modifier.fillMaxWidth().height(120.dp),
        horizontalArrangement = Arrangement.spacedBy(1.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        s.histogram.forEach { bin ->
            val mid = (bin.lo + bin.hi) / 2.0
            val color = when {
                mid < target.lowMgdl -> BAND_LOW
                mid > target.highMgdl -> BAND_HIGH
                else -> BAND_IN
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .fillMaxHeight((bin.frac / maxFrac).toFloat().coerceIn(0f, 1f).let { if (bin.count > 0) it.coerceAtLeast(0.02f) else 0f })
                        .background(color),
                )
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("40", style = MaterialTheme.typography.labelSmall, color = LocalContentColor.current.copy(alpha = 0.6f))
        Text("mg/dL", style = MaterialTheme.typography.labelSmall, color = LocalContentColor.current.copy(alpha = 0.6f))
        Text("400", style = MaterialTheme.typography.labelSmall, color = LocalContentColor.current.copy(alpha = 0.6f))
    }
}

@Composable
private fun EpisodeRow(label: String, e: EpisodeSummary, isHypo: Boolean, unit: UnitSpace, kovatchevF: (Double) -> Double) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        // weight(1f) so the line wraps instead of starving the count column.
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            if (e.count > 0) {
                Text(
                    stringResource(
                        if (isHypo) R.string.stats_episode_hypo else R.string.stats_episode_hyper,
                        e.count,
                        fmtDurationMin(e.meanDurationMs),
                        fmtLevel(e.meanExtreme, unit, kovatchevF),
                        fmtLevel(e.worstExtreme, unit, kovatchevF),
                        unitLabel(unit),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalContentColor.current.copy(alpha = 0.7f),
                )
            } else {
                Text(stringResource(R.string.stats_none), style = MaterialTheme.typography.bodySmall, color = LocalContentColor.current.copy(alpha = 0.7f))
            }
        }
        Text(
            e.count.toString(),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = if (isHypo) BAND_VLOW else BAND_VHIGH,
        )
    }
}

@Composable
private fun fmtDurationMin(ms: Double): String {
    val min = (ms / 60_000.0).toInt()
    return if (min >= 60) {
        stringResource(R.string.stats_duration_h_m, min / 60, (min % 60).toString().padStart(2, '0'))
    } else {
        stringResource(R.string.stats_duration_m, min)
    }
}

@Composable
private fun perChannelMetrics(s: AdvancedStats): List<Triple<String, String, String>> {
    val carbsDay = stringResource(R.string.stats_carbs_day)
    val uPerDay = stringResource(R.string.stats_unit_u_per_day)
    val bolusBasal = stringResource(R.string.stats_bolus_basal)
    val steps = stringResource(R.string.stats_steps)
    val per5 = stringResource(R.string.stats_unit_per_5min)
    val mood = stringResource(R.string.stats_mood)
    val moodN = s.mood?.let { stringResource(R.string.stats_n, it.n) }
    return buildList {
        if (s.totalCarbs > 0.0) add(Triple(carbsDay, fmt(s.meanDailyCarbs, 0), "g"))
        if (s.totalBolus > 0.0 || s.totalBasal > 0.0) add(Triple("TDD", fmt(s.tdd, 1), uPerDay))
        if (s.totalBasal > 0.0) add(Triple(bolusBasal, fmt(s.bolusBasalRatio, 2), ""))
        s.meanSteps?.let { add(Triple(steps, fmt(it, 0), per5)) }
        s.mood?.let { add(Triple(mood, fmt(it.mean, 1), moodN.orEmpty())) }
    }
}

@Composable
private fun statLabel(stat: HeatStat): String = when (stat) {
    HeatStat.Median -> stringResource(R.string.stats_metric_median)
    HeatStat.Mean -> stringResource(R.string.stats_metric_mean)
}

@Composable
internal fun unitLabel(unit: UnitSpace): String = when (unit) {
    UnitSpace.MgDl -> "mg/dL"
    UnitSpace.MmolL -> "mmol/L"
    UnitSpace.Kovatchev -> stringResource(R.string.stats_unit_kovatchev)
}

/** Dispersion is only meaningful in a linear space — never Kovatchev; show mg/dL then. */
private fun spreadUnit(unit: UnitSpace): String = if (unit == UnitSpace.MmolL) "mmol/L" else "mg/dL"

private fun fmtSpread(mgdl: Double, unit: UnitSpace): String =
    if (unit == UnitSpace.MmolL) fmt(mgdl / 18.0182, 1) else fmt(mgdl, 0)

private fun fmtLevel(mgdl: Double, unit: UnitSpace, kovatchevF: (Double) -> Double): String {
    val v = convertBg(mgdl, unit, kovatchevF)
    return when (unit) {
        UnitSpace.MgDl -> fmt(v, 0)
        else -> fmt(v, 1)
    }
}

private fun fmtPct(frac: Double): String = "${fmt(frac * 100.0, 1)}%"

private fun fmt(v: Double, dp: Int): String = String.format("%.${dp}f", v)

// Fixed, not theme-linked — clinical convention.
private val BAND_VLOW = Color(0xFFB71C1C)
private val BAND_LOW = Color(0xFFF57C00)
private val BAND_IN = Color(0xFF2E7D32)
private val BAND_HIGH = Color(0xFFF9A825)
private val BAND_VHIGH = Color(0xFFC62828)
