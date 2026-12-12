package com.polyphemus.app.backup

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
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
import com.polyphemus.core.model.ExportFormat
import com.polyphemus.core.model.ExportKind
import com.polyphemus.core.model.ExportRequest
import com.polyphemus.core.model.Trackers
import com.polyphemus.core.model.UiText
import com.polyphemus.data.export.DataExporter
import com.polyphemus.data.export.fillOrDiscard
import com.polyphemus.feature.backup.ExportChoice
import com.polyphemus.feature.backup.ExportPanelState
import com.polyphemus.feature.backup.ExportScreen
import com.polyphemus.feature.health.labelRes
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import com.polyphemus.feature.health.R as HealthR

/** ACTION_CREATE_DOCUMENT whose MIME type is chosen per launch: name to type. */
private class CreateTypedDocument : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.second)
            .putExtra(Intent.EXTRA_TITLE, input.first)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        intent?.data.takeIf { resultCode == Activity.RESULT_OK }
}

private const val DEFAULT_DAYS = 30L

/** A tracker's table is offered only while its tracker is on; the rest always. */
internal fun exportKindsFor(trackers: Set<String>): List<ExportKind> = ExportKind.ALL.filter { k ->
    k.measurement?.let { it.key in trackers } ?: (k != ExportKind.MEDICATIONS || Trackers.MEDICATIONS in trackers)
}

/** Nothing is written until the user picks the file; [preselect] comes from a Health tracker. */
@Composable
fun ExportRoute(container: AppContainer, preselect: List<ExportKind>) {
    val ctx = LocalContext.current
    val today = remember { LocalDate.now(ZoneId.systemDefault()).toEpochDay() }
    var selected by rememberSaveable { mutableStateOf(ExportKind.encode(preselect)) }
    var format by rememberSaveable { mutableStateOf(ExportFormat.CSV) }
    var fromDay by rememberSaveable { mutableStateOf(today - DEFAULT_DAYS + 1) }
    var toDay by rememberSaveable { mutableStateOf(today) }
    var includeRoute by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<UiText?>(null) }
    val exporter = remember { DataExporter(container.database, container.dispatchers.io) }
    val trackers by container.trackers.collectAsState(null)
    val offered = exportKindsFor(trackers ?: return)
    val kinds = ExportKind.decode(selected).filter { it in offered }
    val request = ExportRequest(kinds, format, fromDay, toDay, includeRoute && ExportKind.EXERCISE in kinds)

    val picker = rememberLauncherForActivityResult(CreateTypedDocument()) { uri ->
        if (uri == null) { status = UiText.res(R.string.app_export_cancelled); return@rememberLauncherForActivityResult }
        busy = true
        container.appScope.launch {
            status = runCatching {
                val rows = fillOrDiscard({ DocumentsContract.deleteDocument(ctx.contentResolver, uri) }) {
                    ctx.contentResolver.openOutputStream(uri, "wt")?.use { exporter.export(it, request) }
                        ?: refuse(R.string.app_backup_could_not_open)
                }
                UiText.plural(R.plurals.app_backup_exported_rows, rows)
            }.getOrElse { UiText.res(R.string.app_export_failed, it.detailText()) }
            busy = false
        }
    }

    ExportScreen(
        state = ExportPanelState(
            choices = offered.map { ExportChoice(it.key, exportLabel(it)) },
            selected = kinds.map { it.key }.toSet(),
            format = format,
            fromDay = fromDay,
            toDay = toDay,
            maxDay = today,
            routeKey = ExportKind.EXERCISE.key,
            includeRoute = includeRoute,
            busy = busy,
            status = status?.text(),
        ),
        onToggle = { key, on ->
            val k = ExportKind.forKey(key) ?: return@ExportScreen
            selected = ExportKind.encode(if (on) kinds + k else kinds - k)
        },
        onFormat = { format = it },
        onRange = { a, b -> fromDay = minOf(a, b); toDay = maxOf(a, b) },
        onIncludeRoute = { includeRoute = it },
        onExport = {
            status = null
            val stem = kinds.singleOrNull()?.key ?: "export"
            val name = "polyphemus-$stem-${LocalDate.ofEpochDay(fromDay)}_${LocalDate.ofEpochDay(toDay)}.${request.extension}"
            picker.launch(name to request.mime)
        },
    )
}

@Composable
private fun exportLabel(k: ExportKind): String = stringResource(
    k.measurement?.labelRes() ?: when (k) {
        ExportKind.GLUCOSE -> R.string.app_nav_bg
        ExportKind.MEALS -> R.string.app_nav_meals
        ExportKind.INSULIN -> R.string.app_nav_insulin
        ExportKind.EXERCISE -> R.string.app_nav_exercise
        ExportKind.LOGGED_EXERCISE -> R.string.app_export_logged_exercise
        ExportKind.STEPS -> HealthR.string.health_steps
        else -> HealthR.string.health_meds
    },
)
