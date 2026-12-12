package com.polyphemus.app.stats

import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.polyphemus.app.R
import com.polyphemus.app.detailText
import com.polyphemus.app.di.AppContainer
import com.polyphemus.app.refuse
import com.polyphemus.core.design.text
import com.polyphemus.core.model.MeasurementType
import com.polyphemus.core.model.Trackers
import com.polyphemus.core.model.UiText
import com.polyphemus.data.export.fillOrDiscard
import com.polyphemus.feature.health.labelRes
import com.polyphemus.feature.stats.HealthReportScreen
import com.polyphemus.feature.stats.ReportChoice
import com.polyphemus.feature.stats.ReportPanelState
import com.polyphemus.feature.stats.dailySteps
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import com.polyphemus.feature.health.R as HealthR

private const val DAY_MS = 86_400_000L
private const val DEFAULT_DAYS = 30L

/** Offered: glucose and meals always; a tracker only while on; steps only while recorded. */
internal fun reportSections(trackers: Set<String>, recordSteps: Boolean): List<String> = buildList {
    add(ReportSections.GLUCOSE)
    MeasurementType.entries.filter { it.key in trackers }.forEach { add(it.key) }
    if (Trackers.MEDICATIONS in trackers) add(ReportSections.MEDICATIONS)
    add(ReportSections.MEALS)
    if (recordSteps) add(ReportSections.STEPS)
}

/** Data → Health report: the file exists only once the user has picked where it goes. */
@Composable
internal fun HealthReportRoute(container: AppContainer) {
    val ctx = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now(zone).toEpochDay() }
    val trackers by container.trackers.collectAsState(null)
    val recordSteps by container.settingsStore.recordSteps.collectAsState(false)
    var unticked by rememberSaveable { mutableStateOf("") }
    var fromDay by rememberSaveable { mutableStateOf(today - DEFAULT_DAYS + 1) }
    var toDay by rememberSaveable { mutableStateOf(today) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<UiText?>(null) }
    val on = trackers ?: return
    val off = unticked.split(',').toSet()
    val offered = reportSections(on, recordSteps)
    val selected = offered.filterNot { it in off }.toSet()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri == null) { status = UiText.res(R.string.app_export_cancelled); return@rememberLauncherForActivityResult }
        busy = true
        val printed = name.trim().takeIf { it.isNotEmpty() }
        container.appScope.launch {
            val discard: () -> Unit = { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, uri) } }
            status = runCatching {
                fillOrDiscard(discard) {
                    val report = loadReport(container, fromDay, toDay, selected, zone)
                    if (report.isEmpty) {
                        discard()
                        return@runCatching UiText.res(R.string.app_report_empty)
                    }
                    val target = container.statsRepository.currentTargetRange()
                    val unitSpace = container.statsRepository.currentUnitSpace()
                    withContext(container.dispatchers.io) {
                        ctx.contentResolver.openOutputStream(uri, "wt")?.use {
                            StatsPdf.writeReport(
                                ctx, it, report, target, unitSpace, container.nativeCore.clinicalCuts(), printed, LocalDate.now(zone),
                            )
                        } ?: refuse(R.string.app_could_not_open_file)
                    }
                }
                UiText.res(R.string.app_export_report_done)
            }.getOrElse { UiText.res(R.string.app_export_failed, it.detailText()) }
            busy = false
        }
    }

    HealthReportScreen(
        state = ReportPanelState(
            choices = offered.map { ReportChoice(it, sectionLabel(it)) },
            selected = selected,
            fromDay = fromDay,
            toDay = toDay,
            maxDay = today,
            name = name,
            busy = busy,
            status = status?.text(),
        ),
        onToggle = { key, tick -> unticked = (if (tick) off - key else off + key).filter { it.isNotEmpty() }.joinToString(",") },
        onRange = { a, b -> fromDay = minOf(a, b); toDay = maxOf(a, b) },
        onName = { name = it },
        onCreate = {
            status = null
            picker.launch("polyphemus-report-${LocalDate.ofEpochDay(fromDay)}_${LocalDate.ofEpochDay(toDay)}.pdf")
        },
    )
}

@Composable
private fun sectionLabel(key: String): String = stringResource(
    MeasurementType.forKey(key)?.labelRes() ?: when (key) {
        ReportSections.GLUCOSE -> R.string.app_report_sec_glucose
        ReportSections.MEDICATIONS -> HealthR.string.health_meds
        ReportSections.MEALS -> R.string.app_nav_meals
        else -> HealthR.string.health_steps
    },
)

/** Reads on the repositories' own dispatchers; the reduction runs on default. */
private suspend fun loadReport(
    container: AppContainer,
    fromDay: Long,
    toDay: Long,
    sections: Set<String>,
    zone: ZoneId,
): HealthReport {
    val fromMs = LocalDate.ofEpochDay(fromDay).atStartOfDay(zone).toInstant().toEpochMilli()
    val toMs = LocalDate.ofEpochDay(toDay + 1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
    val types = MeasurementType.entries.filter { it.key in sections }
    val meds = ReportSections.MEDICATIONS in sections
    val glucose = if (ReportSections.GLUCOSE in sections) container.statsRepository.rangeStats(fromMs, toMs) else null
    val rows = if (types.isEmpty()) emptyList() else container.measurements(types.map { it.key }).first()
    val units = container.settingsStore.healthUnits.first()
    val heightCm = container.userHeightCm.first()
    val medList = if (meds) container.medications.first() else emptyList()
    val intakes = if (meds) container.intakesSince(fromMs).first() else emptyList()
    val meals = if (ReportSections.MEALS in sections) container.mealIntakeSince(fromMs).first() else emptyList()
    // A day of margin each side: step rows are then kept by their own local day.
    val samples = if (ReportSections.STEPS in sections) {
        container.statsRepository.statSamples(fromMs - DAY_MS, toMs + DAY_MS)
    } else {
        emptyList()
    }
    return withContext(container.dispatchers.default) {
        buildHealthReport(
            fromDay = fromDay,
            toDay = toDay,
            fromMs = fromMs,
            toMs = toMs,
            nowMs = System.currentTimeMillis(),
            zone = zone,
            sections = sections,
            glucose = glucose,
            types = types,
            rows = rows,
            units = units,
            heightCm = heightCm,
            meds = medList,
            intakes = intakes,
            meals = meals,
            stepsByDay = dailySteps(samples),
        )
    }
}
