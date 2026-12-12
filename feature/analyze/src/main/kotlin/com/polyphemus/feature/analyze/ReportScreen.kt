package com.polyphemus.feature.analyze

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polyphemus.analyze.DecodedReport
import com.polyphemus.analyze.JobInfo
import com.polyphemus.analyze.MetricFamily
import com.polyphemus.analyze.MetricKey
import com.polyphemus.analyze.MetricSeries
import com.polyphemus.analyze.Outcome
import com.polyphemus.analyze.ReportMetrics
import com.polyphemus.analyze.face.FaceCovariates
import com.polyphemus.analyze.face.FaceResult
import com.polyphemus.analyze.face.Logit
import com.polyphemus.analyze.face.Sex
import com.polyphemus.analyze.face.SurvReading
import com.polyphemus.analyze.specialist.SpecialistModel
import com.polyphemus.analyze.specialist.TaskResult
import com.polyphemus.analyze.store.Report
import com.polyphemus.core.design.LocalPolyphemusFonts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** Every report decoded, and each metric's series over them. */
class ReportData(val decoded: List<DecodedReport>, val series: Map<MetricKey, MetricSeries>) {
    fun byId(id: String): DecodedReport? = decoded.firstOrNull { it.report.id == id }
}

/** Decodes off the main thread; null until the first pass is done. */
@Composable
fun rememberReportData(reports: List<Report>?): ReportData? {
    val cache = remember { HashMap<String, DecodedReport>() }
    val data by produceState<ReportData?>(null, reports) {
        val list = reports ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val decoded = synchronized(cache) {
                cache.keys.retainAll(list.mapTo(HashSet()) { it.id })
                list.map { r -> cache.getOrPut(r.id) { ReportMetrics.decode(r) } }
            }
            ReportData(decoded, ReportMetrics.series(decoded).associateBy { it.key })
        }
    }
    return data
}

/** What the report screens can ask for; the app routes each to a store or the navigator. */
class ReportActions(
    val thumb: suspend (String) -> ByteArray?,
    val delete: (Set<String>) -> Unit,
    val openReport: (String) -> Unit,
    val openMetric: (MetricKey) -> Unit,
    val openCapture: (String) -> Unit,
)

private const val SECTIONS = 8

/** One report, drawn in the current theme; sections come in one after another. */
@Composable
fun ReportScreen(
    id: String,
    data: ReportData,
    /** Captures still stored; a report whose photo is among them links to it. */
    captureIds: Set<String>,
    actions: ReportActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val d = data.byId(id) ?: return
    val style = rememberReportStyle()
    val clock = rememberRevealClock(id, style, SECTIONS)
    val at = clock.at
    val tick = clock.tick
    var askDelete by remember { mutableStateOf(false) }

    if (askDelete) {
        DiscardDialog(stringResource(R.string.report_delete_confirm, 1), onDismiss = { askDelete = false }) {
            actions.delete(setOf(id))
            onBack()
        }
    }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Header(style, d.report, actions.thumb, at(0), tick) { askDelete = true } }
        when (val o = d.outcome) {
            null -> item { Card(style, stringResource(R.string.report_undecodable), 1, at(1)) {} }
            is Outcome.Face -> {
                val series = data.series
                item { FaceHero(style, o.result, o.cov, series, actions.openMetric, at(1), tick) }
                item { Race(style, o.result, at(2)) }
                item { Survival(style, o.result, series, actions.openMetric, at(3)) }
                item { Logits(style, R.string.analyze_res_health, MetricFamily.HEALTH, o.result.health, series, actions.openMetric, 4, at(4)) }
                item { Logits(style, R.string.analyze_res_spec, MetricFamily.SPEC, o.result.spec, series, actions.openMetric, 5, at(5)) }
                item { Entered(style, d.report, o.cov, at(6)) }
            }
            is Outcome.Specialist -> {
                item { Tasks(style, o, data.series, actions.openMetric, at(1)) }
                item { Entered(style, d.report, null, at(2)) }
            }
        }
        if (d.report.capture in captureIds) {
            item {
                TextButton(onClick = { actions.openCapture(d.report.capture) }, Modifier.reveal(style, 7, at(SECTIONS - 1))) {
                    Text(stringResource(R.string.report_photo))
                }
            }
        }
    }
}

@Composable
private fun Header(style: ReportStyle, r: Report, thumb: suspend (String) -> ByteArray?, progress: () -> Float, tick: () -> Int, onDiscard: () -> Unit) {
    Box(Modifier.fillMaxWidth().reveal(style, 0, progress).reportFrame(style).clipToBounds()) {
        ReportBackdrop(style, Modifier.matchParentSize())
        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            FramedBox(style, 96.dp) { ReportThumb(r.id, thumb, Modifier.fillMaxSize()) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ResolvingText(style, modelTitle(r.model, r.modality), MaterialTheme.typography.titleLarge.copy(color = reportTitleColor(style)), progress, tick)
                ResolvingText(style, stamp(r.takenAt), MaterialTheme.typography.bodyMedium.copy(fontFamily = LocalPolyphemusFonts.current.mono), progress, tick)
                Text(stringResource(R.string.analyze_res_caveat), style = MaterialTheme.typography.labelSmall)
                DiscardButton(onDiscard)
            }
        }
    }
}

/** One confirmation for every discard; [onConfirm] runs after the dialog closes. */
@Composable
internal fun DiscardDialog(text: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(stringResource(R.string.report_discard)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.analyze_cancel)) } },
    )
}

/** [compact] draws a cross that reads as Discard to a screen reader. */
@Composable
internal fun DiscardButton(onClick: () -> Unit, modifier: Modifier = Modifier, compact: Boolean = false) {
    val name = stringResource(R.string.report_discard)
    if (compact) {
        TextButton(onClick, modifier.semantics { contentDescription = name }, contentPadding = PaddingValues(0.dp)) {
            Text(Char(0xD7).toString(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
        }
    } else {
        OutlinedButton(onClick, modifier) { Text(name, color = MaterialTheme.colorScheme.error) }
    }
}

/** Text that resolves from hex glyphs under a scrambling theme; plain text otherwise. */
@Composable
internal fun ResolvingText(style: ReportStyle, text: String, textStyle: TextStyle, progress: () -> Float, tick: () -> Int) {
    Text(if (style.animate && style.scramble) scramble(text, progress(), tick()) else text, style = textStyle, maxLines = 1)
}

/** A number that resolves from glyphs or counts up, by theme. */
@Composable
internal fun HeroNumber(style: ReportStyle, value: Double, format: (Double) -> String, textStyle: TextStyle, progress: () -> Float, tick: () -> Int) {
    val text = when {
        !style.animate -> format(value)
        style.scramble -> scramble(format(value), progress(), tick())
        else -> format(value * progress())
    }
    Text(text, style = textStyle.copy(fontFamily = LocalPolyphemusFonts.current.mono), maxLines = 1)
}

@Composable
internal fun ReportThumb(id: String, load: suspend (String) -> ByteArray?, modifier: Modifier = Modifier) {
    val img by produceState<ImageBitmap?>(null, id) {
        value = withContext(Dispatchers.Default) { load(id)?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
    }
    img?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
}

@Composable
private fun Card(style: ReportStyle, title: String, seed: Int, progress: () -> Float, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().reveal(style, seed, progress).reportFrame(style).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = reportTitleColor(style))
        content()
    }
}

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.labelSmall)

/** [fraction] null shows no bar; [zero] is where a signed bar starts. */
@Composable
internal fun MetricRow(
    style: ReportStyle,
    label: String,
    value: String,
    fraction: Float?,
    series: MetricSeries?,
    onClick: (() -> Unit)?,
    zero: Float = 0f,
    progress: () -> Float = { 1f },
) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        if (fraction != null) Bar(style, fraction, Modifier.width(80.dp), zero, progress)
        Text(
            value,
            Modifier.width(50.dp),
            textAlign = TextAlign.End,
            maxLines = 1,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalPolyphemusFonts.current.mono),
        )
        Box(Modifier.size(38.dp, 14.dp)) {
            if (series != null && series.points.size >= 2) Sparkline(style, series.points.map { it.value }, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun FaceHero(
    style: ReportStyle,
    r: FaceResult,
    cov: FaceCovariates,
    series: Map<MetricKey, MetricSeries>,
    open: (MetricKey) -> Unit,
    progress: () -> Float,
    tick: () -> Int,
) {
    val age = MetricKey(MetricFamily.AGE, FACE)
    val gap = MetricKey(MetricFamily.AGE_GAP, FACE)
    val bmi = MetricKey(MetricFamily.BMI, FACE)
    Card(style, stringResource(R.string.analyze_res_output), 1, progress) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clickable { open(age) }, contentAlignment = Alignment.Center) {
                Dial(style, r.ageYears, cov.age, 0.0, 100.0, 132.dp, progress)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    HeroNumber(style, r.ageYears, ::f1, MaterialTheme.typography.headlineMedium, progress, tick)
                    Text(stringResource(R.string.analyze_res_age), style = MaterialTheme.typography.labelSmall)
                }
            }
            Column(Modifier.weight(1f).clickable { open(bmi) }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.analyze_res_bmi), style = MaterialTheme.typography.labelSmall)
                HeroNumber(style, r.bmi, ::f1, MaterialTheme.typography.headlineSmall, progress, tick)
                Gauge(style, r.bmi, BMI_LO, BMI_HI, BMI_TICKS, progress = progress)
            }
        }
        MetricRow(style, stringResource(R.string.analyze_res_age), f1(r.ageYears), null, series[age], { open(age) })
        cov.age?.let { MetricRow(style, stringResource(R.string.report_age_gap), signed(r.ageYears - it), null, series[gap], { open(gap) }) }
        MetricRow(style, stringResource(R.string.analyze_res_bmi), f1(r.bmi), null, series[bmi], { open(bmi) })
        MetricRow(style, stringResource(R.string.analyze_res_female), f2(r.pFemale), r.pFemale.toFloat(), null, null, progress = progress)
    }
}

@Composable
private fun Race(style: ReportStyle, r: FaceResult, progress: () -> Float) {
    Card(style, stringResource(R.string.analyze_res_race), 2, progress) {
        r.race.forEach { (k, v) -> MetricRow(style, label(raceText(k), k), f2(v), v.toFloat(), null, null, progress = progress) }
    }
}

@Composable
private fun Survival(style: ReportStyle, r: FaceResult, series: Map<MetricKey, MetricSeries>, open: (MetricKey) -> Unit, progress: () -> Float) {
    Card(style, stringResource(R.string.analyze_res_surv), 3, progress) {
        Note(
            stringResource(
                when {
                    !r.survCalibrated -> R.string.analyze_res_uncal
                    r.survReading == SurvReading.PROBABILITY -> R.string.analyze_res_prob
                    r.survReading == SurvReading.RANKING -> R.string.analyze_res_rank
                    else -> R.string.analyze_res_risk
                },
            ),
        )
        if (r.survival.isEmpty()) return@Card
        val points = r.survival.map { (t, s) -> ChartPoint(t, s, f3(s), ReportMetrics.horizon(t)) }
        LineChart(style, points, 0.0..1.0, Modifier.height(150.dp), progress = progress)
        val tracked = r.survReading == SurvReading.PROBABILITY
        r.survival.forEach { (t, s) ->
            val key = MetricKey(MetricFamily.SURV, FACE, sub = ReportMetrics.horizon(t))
            MetricRow(
                style, stringResource(R.string.analyze_res_years, t.toInt()), f3(s), s.toFloat(),
                series[key].takeIf { tracked }, if (tracked) ({ open(key) }) else null, progress = progress,
            )
        }
    }
}

/** Ranked highest first; bars are signed around zero on the largest magnitude shown. */
@Composable
private fun Logits(
    style: ReportStyle,
    title: Int,
    family: MetricFamily,
    logits: List<Logit>,
    series: Map<MetricKey, MetricSeries>,
    open: (MetricKey) -> Unit,
    seed: Int,
    progress: () -> Float,
) {
    if (logits.isEmpty()) return
    val ranked = remember(logits) { logits.sortedByDescending { it.logit } }
    val scale = remember(logits) { logits.maxOf { abs(it.logit) }.takeIf { it > 0.0 } ?: 1.0 }
    Card(style, stringResource(title), seed, progress) {
        Note(stringResource(R.string.analyze_res_rank))
        ranked.forEach { l ->
            val key = MetricKey(family, FACE, name = l.group)
            MetricRow(
                style, label(groupText(l.group), l.group), f2(l.logit), (0.5 + 0.5 * l.logit / scale).toFloat(),
                series[key], { open(key) }, zero = 0.5f, progress = progress,
            )
        }
    }
}

@Composable
private fun Tasks(style: ReportStyle, o: Outcome.Specialist, series: Map<MetricKey, MetricSeries>, open: (MetricKey) -> Unit, progress: () -> Float) {
    Card(style, stringResource(R.string.analyze_res_output), 1, progress) {
        if (o.tasks.any { it.calibrated }) Note(stringResource(R.string.analyze_res_specialist_note))
        o.tasks.forEach { t -> Task(style, o, t, series, open, progress) }
    }
}

@Composable
private fun Task(style: ReportStyle, o: Outcome.Specialist, t: TaskResult, series: Map<MetricKey, MetricSeries>, open: (MetricKey) -> Unit, progress: () -> Float) {
    fun key(sub: String = "") = MetricKey(MetricFamily.TASK, o.model, o.token, t.task, sub)
    val name = label(taskText(t.task), t.task)
    when (t.kind) {
        "binary" -> {
            val v = t.values[0].second
            MetricRow(style, name, f3(v), v.toFloat(), series[key()], { open(key()) }, progress = progress)
        }
        "regression" -> MetricRow(style, name, f2(t.values[0].second), null, series[key()], { open(key()) })
        "ordinal" -> {
            Text(name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
            t.values.forEach { (k, v) ->
                MetricRow(style, stringResource(R.string.analyze_res_level, k.toInt()), f3(v), v.toFloat(), null, null, progress = progress)
            }
            t.expected?.let { MetricRow(style, stringResource(R.string.analyze_res_expected), f2(it), null, series[key()], { open(key()) }) }
        }
        else -> {
            Text(name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
            t.values.forEach { (k, v) ->
                MetricRow(style, idLabel(k), f3(v), v.toFloat(), series[key(k)], { open(key(k)) }, progress = progress)
            }
        }
    }
    if (!t.calibrated) Note(stringResource(R.string.analyze_res_not_cal))
}

@Composable
private fun Entered(style: ReportStyle, r: Report, cov: FaceCovariates?, progress: () -> Float) {
    val unknown = stringResource(R.string.analyze_sex_unknown)
    Card(style, stringResource(R.string.analyze_res_entered), 6, progress) {
        JobLine(JobInfo(r.model, r.modality, r.job.submittedAt, resumed = false, capture = r.capture))
        Plain(stringResource(R.string.report_received), stamp(r.at))
        if (cov != null) {
            Plain(stringResource(R.string.analyze_res_date), cov.capture.iso() ?: unknown)
            Plain(stringResource(R.string.analyze_age_photo), cov.age?.let { f2(it).trimEnd('0').trimEnd('.') } ?: unknown)
            Plain(
                stringResource(R.string.report_sex),
                when (cov.sex) {
                    Sex.FEMALE -> stringResource(R.string.analyze_sex_f)
                    Sex.MALE -> stringResource(R.string.analyze_sex_m)
                    null -> unknown
                },
            )
            cov.revealed.forEach { (g, yes) ->
                Plain(label(groupText(g), g), stringResource(if (yes) R.string.analyze_cond_yes else R.string.analyze_cond_no))
            }
        }
        if (!r.stored) Note(stringResource(R.string.report_not_saved))
    }
}

@Composable
private fun Plain(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Text(v, style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalPolyphemusFonts.current.mono))
    }
}

/** Model name, with the modality where a model has more than one. */
@Composable
internal fun modelTitle(model: String, modality: String): String {
    val multi = (SpecialistModel.of(model)?.modalities?.size ?: 0) > 1
    return stringResource(modelText(model)) + if (multi && modality.isNotEmpty()) " · " + stringResource(modalityText(modality)) else ""
}

@Composable
internal fun metricLabel(k: MetricKey): String = when (k.family) {
    MetricFamily.AGE -> stringResource(R.string.analyze_res_age)
    MetricFamily.AGE_GAP -> stringResource(R.string.report_age_gap)
    MetricFamily.BMI -> stringResource(R.string.analyze_res_bmi)
    MetricFamily.SURV -> stringResource(R.string.report_surv, k.sub.toIntOrNull() ?: 0)
    MetricFamily.HEALTH -> label(groupText(k.name), k.name)
    MetricFamily.SPEC -> label(groupText(k.name), k.name) + " · " + stringResource(R.string.analyze_res_spec)
    MetricFamily.TASK -> modelTitle(k.model, k.modality) + " · " + label(taskText(k.name), k.name) + if (k.sub.isNotEmpty()) " · " + idLabel(k.sub) else ""
}

internal fun metricValue(k: MetricKey, v: Double): String = when (k.family) {
    MetricFamily.AGE, MetricFamily.BMI -> f1(v)
    MetricFamily.AGE_GAP -> signed(v)
    MetricFamily.HEALTH, MetricFamily.SPEC -> f2(v)
    MetricFamily.SURV, MetricFamily.TASK -> f3(v)
}

internal fun signed(v: Double): String = (if (v >= 0) "+" else "") + f1(v)

internal fun stamp(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT))

internal fun dayText(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yy-MM-dd", Locale.ROOT))

private const val FACE = "face"
private const val BMI_LO = 15.0
private const val BMI_HI = 45.0

/** WHO adult BMI class boundaries. */
private val BMI_TICKS = listOf(18.5, 25.0, 30.0)
