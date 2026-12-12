package com.polyphemus.feature.analyze

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polyphemus.analyze.DecodedReport
import com.polyphemus.analyze.MetricFamily
import com.polyphemus.analyze.MetricKey
import com.polyphemus.analyze.MetricPoint
import com.polyphemus.analyze.MetricSeries
import com.polyphemus.analyze.Outcome
import com.polyphemus.core.design.LocalPolyphemusFonts
import java.util.Locale
import kotlin.math.min

/** Reports to discard, and whether the request came from a trend. */
private class Discard(val ids: Set<String>, val trend: Boolean)

@Composable
private fun DiscardPrompt(d: Discard, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val text = stringResource(if (d.trend) R.string.trend_discard_confirm else R.string.report_delete_confirm, d.ids.size)
    DiscardDialog(text, onDismiss, onConfirm)
}

/** Every report, newest first, and every metric's trend; a long press starts a selection. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReportsScreen(data: ReportData, actions: ReportActions, modifier: Modifier = Modifier) {
    val style = rememberReportStyle()
    var trends by rememberSaveable { mutableStateOf(false) }
    var model by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var ask by remember { mutableStateOf<Discard?>(null) }
    val models = remember(data) { data.decoded.map { it.report.model }.distinct() }
    val shown = data.decoded.filter { model == null || it.report.model == model }
    val clock = rememberRevealClock(trends, style, STAGGERED + 1)

    ask?.let { d ->
        DiscardPrompt(d, onDismiss = { ask = null }) {
            actions.delete(d.ids)
            selected = selected - d.ids
        }
    }

    Column(modifier.fillMaxSize()) {
        if (selected.isNotEmpty()) {
            BackHandler { selected = emptySet() }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.captures_selected, selected.size), Modifier.weight(1f))
                TextButton(onClick = { selected = shown.mapTo(HashSet()) { it.report.id } }) { Text(stringResource(R.string.captures_all)) }
                DiscardButton({ ask = Discard(selected, trend = false) })
            }
        } else {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(!trends, { trends = false }, { Text(stringResource(R.string.reports_tab_list)) })
                FilterChip(trends, { trends = true }, { Text(stringResource(R.string.reports_tab_trends)) })
                if (models.size > 1) {
                    models.forEach { m ->
                        FilterChip(model == m, { model = if (model == m) null else m }, { Text(stringResource(modelText(m))) })
                    }
                }
            }
        }
        if (data.decoded.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.reports_empty)) }
            return@Column
        }
        if (trends) {
            val groups = remember(data, model) { trendGroups(data.series.values.filter { model == null || it.key.model == model }) }
            LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(groups, key = { _, g -> g.id }) { i, g ->
                    val progress = clock.at(min(i, STAGGERED))
                    Column(Modifier.fillMaxWidth().reveal(style, i, progress).reportFrame(style).padding(14.dp)) {
                        Text(groupTitle(g), style = MaterialTheme.typography.titleSmall, color = reportTitleColor(style))
                        if (g.section == Section.HEALTH || g.section == Section.SPEC) {
                            Text(stringResource(R.string.analyze_res_rank), style = MaterialTheme.typography.labelSmall)
                        }
                        g.series.forEach { s ->
                            TrendRow(style, s, progress, { actions.openMetric(s.key) }) { ask = Discard(s.reports, trend = true) }
                        }
                    }
                }
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(shown, key = { _, d -> d.report.id }) { i, d ->
                    val id = d.report.id
                    val on = id in selected
                    val toggle = { selected = if (on) selected - id else selected + id }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .reveal(style, i, clock.at(min(i, STAGGERED)))
                            .combinedClickable(onClick = { if (selected.isEmpty()) actions.openReport(id) else toggle() }, onLongClick = toggle)
                            .reportFrame(style)
                            .then(if (on) Modifier.border(3.dp, MaterialTheme.colorScheme.secondary) else Modifier)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FramedBox(style, 56.dp) { ReportThumb(id, actions.thumb, Modifier.fillMaxSize()) }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(modelTitle(d.report.model, d.report.modality), style = MaterialTheme.typography.titleSmall, color = reportTitleColor(style))
                            Text(stamp(d.report.takenAt), style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalPolyphemusFonts.current.mono))
                            headline(d)?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                        if (selected.isEmpty()) DiscardButton({ ask = Discard(setOf(id), trend = false) }, Modifier.size(40.dp), compact = true)
                    }
                }
            }
        }
    }
}

/** List entries past this index come in with it, so a long list does not trickle in. */
private const val STAGGERED = 7

/** A face report's age and BMI; a specialist report's first binary task. */
@Composable
private fun headline(d: DecodedReport): String? = when (val o = d.outcome) {
    null -> stringResource(R.string.report_undecodable)
    is Outcome.Face ->
        stringResource(R.string.analyze_res_age) + " " + f1(o.result.ageYears) + " · " + stringResource(R.string.analyze_res_bmi) + " " + f1(o.result.bmi)
    is Outcome.Specialist -> o.tasks.firstOrNull { it.kind == "binary" }?.let { label(taskText(it.task), it.task) + " " + f3(it.values[0].second) }
}

private enum class Section { OUTPUT, SURV, HEALTH, SPEC, TASK }

private class TrendGroup(val model: String, val modality: String, val section: Section, val series: List<MetricSeries>) {
    val id: String get() = "$model|$modality|$section"
}

private fun sectionOf(f: MetricFamily) = when (f) {
    MetricFamily.AGE, MetricFamily.AGE_GAP, MetricFamily.BMI -> Section.OUTPUT
    MetricFamily.SURV -> Section.SURV
    MetricFamily.HEALTH -> Section.HEALTH
    MetricFamily.SPEC -> Section.SPEC
    MetricFamily.TASK -> Section.TASK
}

/** Face first, then each specialist model and modality; within a group, by family and name. */
private fun trendGroups(series: List<MetricSeries>): List<TrendGroup> =
    series.sortedWith(SERIES_ORDER)
        .groupBy { Triple(it.key.model, it.key.modality, sectionOf(it.key.family)) }
        .map { (k, v) -> TrendGroup(k.first, k.second, k.third, v) }

@Composable
private fun groupTitle(g: TrendGroup): String {
    val section = when (g.section) {
        Section.OUTPUT -> R.string.analyze_res_output
        Section.SURV -> R.string.analyze_res_surv
        Section.HEALTH -> R.string.analyze_res_health
        Section.SPEC -> R.string.analyze_res_spec
        Section.TASK -> null
    }
    return modelTitle(g.model, g.modality) + (section?.let { " · " + stringResource(it) } ?: "")
}

/** The label inside a group, where the group title already names the model and family. */
@Composable
private fun shortLabel(k: MetricKey): String = when (k.family) {
    MetricFamily.HEALTH, MetricFamily.SPEC -> label(groupText(k.name), k.name)
    MetricFamily.TASK -> label(taskText(k.name), k.name) + if (k.sub.isNotEmpty()) " · " + idLabel(k.sub) else ""
    else -> metricLabel(k)
}

/** A signed difference in the metric's own precision. */
internal fun metricDelta(k: MetricKey, d: Double): String {
    val digits = when (k.family) {
        MetricFamily.AGE, MetricFamily.AGE_GAP, MetricFamily.BMI -> 1
        MetricFamily.HEALTH, MetricFamily.SPEC -> 2
        MetricFamily.SURV, MetricFamily.TASK -> 3
    }
    return String.format(Locale.ROOT, "%+.${digits}f", d)
}

@Composable
private fun TrendRow(style: ReportStyle, s: MetricSeries, progress: () -> Float, onClick: () -> Unit, onDiscard: () -> Unit) {
    val mono = LocalPolyphemusFonts.current.mono
    val values = s.points.map { it.value }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(shortLabel(s.key), Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        Sparkline(style, values, Modifier.size(84.dp, 30.dp), fill = true, progress = progress)
        Column(Modifier.width(54.dp), horizontalAlignment = Alignment.End) {
            Text(metricValue(s.key, values.last()), maxLines = 1, style = MaterialTheme.typography.bodySmall.copy(fontFamily = mono))
            if (values.size > 1) {
                Text(
                    metricDelta(s.key, values.last() - values[values.size - 2]),
                    maxLines = 1,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = mono, color = style.muted),
                )
            }
        }
        DiscardButton(onDiscard, Modifier.size(40.dp), compact = true)
    }
}

private val SERIES_ORDER: Comparator<MetricSeries> =
    compareBy<MetricSeries>({ it.key.model != "face" }, { it.key.model }, { it.key.modality }, { it.key.family.ordinal }, { it.key.sub.toIntOrNull() ?: 0 }, { it.key.name }, { it.key.sub })

private const val TREND_SECTIONS = 3

/** One metric over time: touch the chart to read a point; a row opens its report. */
@Composable
fun MetricScreen(key: MetricKey, data: ReportData, actions: ReportActions, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val style = rememberReportStyle()
    val series = data.series[key]
    val points = series?.points.orEmpty()
    if (points.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.reports_empty)) }
        return
    }
    val clock = rememberRevealClock(key, style, TREND_SECTIONS)
    var picked by remember(points.size) { mutableStateOf<Int?>(null) }
    var ask by remember { mutableStateOf<Discard?>(null) }
    val at = (picked ?: points.lastIndex).coerceIn(0, points.lastIndex)

    ask?.let { d ->
        DiscardPrompt(d, onDismiss = { ask = null }) {
            actions.delete(d.ids)
            if (d.ids.size >= points.size) onBack()
        }
    }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { TrendHeader(style, key, points, at, clock) { ask = Discard(series?.reports.orEmpty(), trend = true) } }
        item {
            Column(Modifier.fillMaxWidth().reveal(style, 1, clock.at(1)).reportFrame(style).padding(horizontal = 6.dp, vertical = 10.dp)) {
                val chart = remember(points) { points.map { ChartPoint(it.t.toDouble(), it.value, metricValue(key, it.value), dayText(it.t)) } }
                LineChart(
                    style, chart, if (key.family == MetricFamily.SURV) 0.0..1.0 else null, Modifier.height(240.dp),
                    labelEvery = (points.size + MAX_LABELS - 1) / MAX_LABELS,
                    guides = true, selected = picked, onSelect = { picked = it }, progress = clock.at(1),
                )
            }
        }
        item {
            Column(Modifier.fillMaxWidth().reveal(style, 2, clock.at(2)).reportFrame(style).padding(horizontal = 14.dp, vertical = 8.dp)) {
                points.indices.reversed().forEach { i ->
                    PointRow(style, key, points, i, i == picked, { actions.openReport(points[i].report) }) {
                        ask = Discard(setOf(points[i].report), trend = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun TrendHeader(style: ReportStyle, key: MetricKey, points: List<MetricPoint>, at: Int, clock: RevealClock, onDiscard: () -> Unit) {
    val mono = LocalPolyphemusFonts.current.mono
    val shown = points[at]
    val values = points.map { it.value }
    val none = "-"
    Box(Modifier.fillMaxWidth().reveal(style, 0, clock.at(0)).reportFrame(style).clipToBounds()) {
        ReportBackdrop(style, Modifier.matchParentSize())
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(metricLabel(key), style = MaterialTheme.typography.titleSmall, color = reportTitleColor(style))
            if (key.family == MetricFamily.HEALTH || key.family == MetricFamily.SPEC) {
                Text(stringResource(R.string.analyze_res_rank), style = MaterialTheme.typography.labelSmall)
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HeroNumber(style, shown.value, { metricValue(key, it) }, MaterialTheme.typography.displaySmall, clock.at(0), clock.tick)
                Text(stamp(shown.t), Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.bodySmall.copy(fontFamily = mono))
            }
            Row(Modifier.fillMaxWidth()) {
                Stat(style, R.string.trend_prev, if (at > 0) metricDelta(key, shown.value - values[at - 1]) else none)
                Stat(style, R.string.trend_first, if (at > 0) metricDelta(key, shown.value - values[0]) else none)
                Stat(style, R.string.trend_n, points.size.toString())
            }
            Row(Modifier.fillMaxWidth()) {
                Stat(style, R.string.trend_min, metricValue(key, values.min()))
                Stat(style, R.string.trend_max, metricValue(key, values.max()))
                Stat(style, R.string.trend_mean, metricValue(key, values.average()))
            }
            DiscardButton(onDiscard)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Stat(style: ReportStyle, label: Int, value: String) {
    Column(Modifier.weight(1f)) {
        Text(stringResource(label), maxLines = 1, style = MaterialTheme.typography.labelSmall.copy(color = style.muted))
        Text(value, maxLines = 1, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = LocalPolyphemusFonts.current.mono))
    }
}

@Composable
private fun PointRow(style: ReportStyle, key: MetricKey, points: List<MetricPoint>, i: Int, picked: Boolean, onClick: () -> Unit, onDiscard: () -> Unit) {
    val mono = LocalPolyphemusFonts.current.mono
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (picked) Modifier.background(style.primary.copy(alpha = 0.14f)) else Modifier)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stamp(points[i].t), Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.bodySmall.copy(fontFamily = mono))
        if (i > 0) {
            Text(
                metricDelta(key, points[i].value - points[i - 1].value),
                maxLines = 1,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = mono, color = style.muted),
            )
        }
        Text(
            metricValue(key, points[i].value),
            Modifier.width(56.dp),
            textAlign = TextAlign.End,
            maxLines = 1,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = mono),
        )
        DiscardButton(onDiscard, Modifier.size(40.dp), compact = true)
    }
}

private const val MAX_LABELS = 5
