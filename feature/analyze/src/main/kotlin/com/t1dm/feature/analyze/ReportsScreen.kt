package com.t1dm.feature.analyze

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.t1dm.analyze.DecodedReport
import com.t1dm.analyze.MetricFamily
import com.t1dm.analyze.MetricKey
import com.t1dm.analyze.MetricSeries
import com.t1dm.analyze.Outcome
import com.t1dm.core.design.LocalT1dmFonts

/** Every report, newest first, and every metric's trend; a long press starts a selection. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReportsScreen(data: ReportData, actions: ReportActions, modifier: Modifier = Modifier) {
    val style = rememberReportStyle()
    var trends by rememberSaveable { mutableStateOf(false) }
    var model by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var askDelete by remember { mutableStateOf<Set<String>?>(null) }
    val models = remember(data) { data.decoded.map { it.report.model }.distinct() }
    val shown = data.decoded.filter { model == null || it.report.model == model }

    askDelete?.let { ids ->
        AlertDialog(
            onDismissRequest = { askDelete = null },
            text = { Text(stringResource(R.string.report_delete_confirm, ids.size)) },
            confirmButton = {
                TextButton(onClick = {
                    actions.delete(ids)
                    selected = selected - ids
                    askDelete = null
                }) { Text(stringResource(R.string.analyze_delete)) }
            },
            dismissButton = { TextButton(onClick = { askDelete = null }) { Text(stringResource(R.string.analyze_cancel)) } },
        )
    }

    Column(modifier.fillMaxSize()) {
        if (selected.isNotEmpty()) {
            BackHandler { selected = emptySet() }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.captures_selected, selected.size), Modifier.weight(1f))
                TextButton(onClick = { selected = shown.mapTo(HashSet()) { it.report.id } }) { Text(stringResource(R.string.captures_all)) }
                TextButton(onClick = { askDelete = selected }) { Text(stringResource(R.string.analyze_delete)) }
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
            val series = remember(data, model) {
                data.series.values.filter { model == null || it.key.model == model }.sortedWith(SERIES_ORDER)
            }
            LazyColumn(contentPadding = PaddingValues(12.dp)) {
                items(series, key = { it.key.encode() }) { s -> TrendRow(style, s) { actions.openMetric(s.key) } }
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(shown, key = { it.report.id }) { d ->
                    val id = d.report.id
                    val on = id in selected
                    val toggle = { selected = if (on) selected - id else selected + id }
                    Row(
                        Modifier
                            .fillMaxWidth()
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
                            Text(stamp(d.report.takenAt), style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalT1dmFonts.current.mono))
                            headline(d)?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
        }
    }
}

/** A face report's age and BMI; a specialist report's first binary task. */
@Composable
private fun headline(d: DecodedReport): String? = when (val o = d.outcome) {
    null -> stringResource(R.string.report_undecodable)
    is Outcome.Face ->
        stringResource(R.string.analyze_res_age) + " " + f1(o.result.ageYears) + " · " + stringResource(R.string.analyze_res_bmi) + " " + f1(o.result.bmi)
    is Outcome.Specialist -> o.tasks.firstOrNull { it.kind == "binary" }?.let { label(taskText(it.task), it.task) + " " + f3(it.values[0].second) }
}

@Composable
private fun TrendRow(style: ReportStyle, s: MetricSeries, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(metricLabel(s.key), Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        Sparkline(style, s.points.map { it.value }, Modifier.size(96.dp, 22.dp))
        Text(
            metricValue(s.key, s.points.last().value),
            Modifier.width(52.dp),
            textAlign = TextAlign.End,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalT1dmFonts.current.mono),
        )
    }
}

private val SERIES_ORDER: Comparator<MetricSeries> =
    compareBy<MetricSeries>({ it.key.model != "face" }, { it.key.model }, { it.key.modality }, { it.key.family.ordinal }, { it.key.sub.toIntOrNull() ?: 0 }, { it.key.name }, { it.key.sub })

/** One metric over time; a row opens the report its point came from. */
@Composable
fun MetricScreen(key: MetricKey, data: ReportData, onOpenReport: (String) -> Unit, modifier: Modifier = Modifier) {
    val style = rememberReportStyle()
    val points = data.series[key]?.points.orEmpty()
    Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth().reportFrame(style).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(metricLabel(key), style = MaterialTheme.typography.titleSmall, color = reportTitleColor(style))
            if (key.family == MetricFamily.HEALTH || key.family == MetricFamily.SPEC) {
                Text(stringResource(R.string.analyze_res_rank), style = MaterialTheme.typography.labelSmall)
            }
            if (points.isEmpty()) {
                Text(stringResource(R.string.reports_empty))
            } else {
                val chart = points.map { ChartPoint(it.t.toDouble(), it.value, metricValue(key, it.value), dayText(it.t)) }
                LineChart(
                    style, chart, if (key.family == MetricFamily.SURV) 0.0..1.0 else null, Modifier.height(220.dp),
                    labelEvery = (points.size + MAX_LABELS - 1) / MAX_LABELS,
                )
            }
        }
        LazyColumn {
            items(points.asReversed(), key = { it.report }) { p ->
                Row(Modifier.fillMaxWidth().clickable { onOpenReport(p.report) }.padding(vertical = 8.dp)) {
                    Text(stamp(p.t), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalT1dmFonts.current.mono))
                    Text(metricValue(key, p.value), style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalT1dmFonts.current.mono))
                }
            }
        }
    }
}

private const val MAX_LABELS = 5
