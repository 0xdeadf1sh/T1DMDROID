package com.t1dm.feature.analyze

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.t1dm.analyze.AnalyzeState
import com.t1dm.analyze.Fail
import com.t1dm.analyze.Failure
import com.t1dm.analyze.JobInfo
import com.t1dm.analyze.Keys
import com.t1dm.analyze.Outcome
import com.t1dm.analyze.Progress
import com.t1dm.analyze.Step
import com.t1dm.analyze.client.originOf
import com.t1dm.analyze.face.CaptureDate
import com.t1dm.analyze.face.FaceCovariates
import com.t1dm.analyze.face.FaceResult
import com.t1dm.analyze.face.Sex
import com.t1dm.analyze.face.SurvReading
import com.t1dm.analyze.pipeline.ImageLoad
import com.t1dm.analyze.pipeline.Photo
import com.t1dm.analyze.specialist.SkinMeta
import com.t1dm.analyze.specialist.SpecialistModel
import com.t1dm.analyze.specialist.TaskResult
import com.t1dm.core.design.PolyphemusEye
import com.t1dm.core.design.ServerUrlField
import com.t1dm.core.design.fadingEdges
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

/** What the screen can ask for; the app routes each to the controller or the settings store. */
class AnalyzeActions(
    val saveServer: (url: String, allowCleartext: Boolean) -> Unit,
    val openPrivacy: () -> Unit,
    /** Collects the first finished pending result; nothing else collects them. */
    val fetch: () -> Unit,
    val redeem: (String) -> Unit,
    val setup: () -> Unit,
    val setMeteredOk: (Boolean) -> Unit,
    /** The covariates carry the capture date shown beside the photo. */
    val runFace: (Photo, FaceCovariates) -> Unit,
    val runSpecialist: (model: String, Photo, modality: String, SkinMeta?) -> Unit,
    val dismiss: () -> Unit,
    val cancel: () -> Unit,
    val forget: () -> Unit,
    val discardLostKeys: () -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnalyzeScreen(
    state: AnalyzeState,
    enabled: Boolean,
    offline: Boolean,
    serverUrl: String?,
    cleartextAllowed: Boolean,
    meteredOk: Boolean,
    actions: AnalyzeActions,
    modifier: Modifier = Modifier,
) {
    var camera by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf("face") }
    var photo by remember { mutableStateOf<Photo?>(null) }
    var capture by remember(photo) { mutableStateOf(photo?.capture ?: CaptureDate()) }
    var sentPhoto by remember { mutableStateOf<Photo?>(null) }
    var photoError by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                photo = null
                photoError = null
                val r = withContext(Dispatchers.IO) { runCatching { ImageLoad.fromUri(context.contentResolver, uri) } }
                photo = r.getOrNull()
                if (r.isFailure) photoError = R.string.analyze_fail_photo
            }
        }
    }
    if (camera) {
        BackHandler { camera = false }
        AnalyzeCamera(
            front = model == "face",
            square = model == "tongue",
            onCaptured = { shot ->
                camera = false
                scope.launch {
                    photo = null
                    photoError = null
                    val today = LocalDate.now()
                    val date = CaptureDate(today.year, today.monthValue, today.dayOfMonth)
                    val r = withContext(Dispatchers.Default) {
                        runCatching {
                            shot.jpeg?.let { ImageLoad.fromCameraJpeg(it, shot.rotation, date) }
                                ?: ImageLoad.fromCamera(shot.bitmap ?: error("no frame"), shot.rotation, date)
                        }
                    }
                    photo = r.getOrNull()
                    if (r.isFailure) photoError = R.string.analyze_fail_capture
                }
            },
            onError = { id ->
                camera = false
                photoError = id
            },
            onCancel = { camera = false },
            modifier = modifier,
        )
        return
    }

    val scroll = rememberScrollState()
    Column(
        modifier.fillMaxSize().fadingEdges(scroll).verticalScroll(scroll).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { PolyphemusEye(48.dp) }
        if (!state.supported) {
            Text(stringResource(R.string.analyze_unsupported))
            return@Column
        }
        when {
            !enabled -> {
                Text(stringResource(R.string.analyze_fail_off))
                Button(onClick = actions.openPrivacy) { Text(stringResource(R.string.analyze_open_privacy)) }
                return@Column
            }
            offline -> Text(stringResource(R.string.analyze_fail_offline))
        }
        ServerUrlField(
            serverUrl,
            cleartextAllowed,
            label = stringResource(R.string.analyze_server),
            enabled = !state.busy,
            locked = state.signedIn,
            lockedText = stringResource(R.string.analyze_server_locked),
            onSave = actions.saveServer,
        )
        if (serverUrl.isNullOrBlank()) return@Column
        val mismatch = state.boundOrigin != null && originOf(serverUrl) != state.boundOrigin
        if (mismatch) ErrorLine(failLine(Failure(Fail.ORIGIN, state.boundOrigin.orEmpty())))

        state.progress?.let { ProgressLine(it, actions.cancel) }
        if (state.running && state.progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.error?.takeUnless { it.kind == Fail.ORIGIN && mismatch }?.let { e ->
            // A slow link or a key operation still running pauses setup, parts kept: not an error.
            if (e.kind == Fail.SLOW || e.kind == Fail.KEY_OP_BUSY) Text(failLine(e)) else ErrorLine(failLine(e))
        }
        state.fetchError?.let { ErrorLine(failLine(it)) }
        state.outcome?.let { o ->
            if (o.job.resumed || sentPhoto == null || sentPhoto !== photo) JobLine(o.job)
            Results(o)
            if (state.pending > 0) Text(stringResource(R.string.analyze_pending, state.pending))
            OutlinedButton(onClick = actions.dismiss) { Text(stringResource(R.string.analyze_dismiss)) }
            return@Column
        }

        if (!state.signedIn) {
            CodeRow(enabled = !state.busy, onRedeem = actions.redeem)
            return@Column
        }
        state.jobsLeft?.let { Text(stringResource(R.string.analyze_jobs_left, it)) }
        if (state.pending > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.analyze_pending, state.pending), Modifier.weight(1f))
                TextButton(enabled = !state.busy && state.keys != Keys.LOST, onClick = actions.fetch) {
                    Text(stringResource(R.string.analyze_fetch))
                }
            }
        }

        if (state.keys == Keys.LOST) {
            ResetKeysButton(state.pending, enabled = !state.busy, onConfirm = actions.discardLostKeys)
        } else if (state.keys != Keys.READY) {
            Text(
                when (state.keys) {
                    Keys.NONE -> stringResource(R.string.analyze_keys_none)
                    else -> stringResource(R.string.analyze_keys_local, state.uploaded.size)
                },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = meteredOk, onCheckedChange = actions.setMeteredOk)
                Text(stringResource(R.string.analyze_metered), Modifier.padding(start = 8.dp))
            }
            Button(enabled = !state.busy, onClick = actions.setup) { Text(stringResource(R.string.analyze_setup)) }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.models.forEach { m ->
                    FilterChip(
                        selected = model == m.id,
                        enabled = !state.busy && m.available && m.reason == null,
                        onClick = { model = m.id },
                        label = { Text(stringResource(modelText(m.id))) },
                    )
                }
            }
            val sel = state.models.firstOrNull { it.id == model }
            if (sel != null && (!sel.available || sel.reason != null)) {
                Text(stringResource(failText(sel.reason ?: Fail.UNAVAILABLE)) + if (sel.detail.isNotBlank()) " (${sel.detail})" else "")
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !state.busy, onClick = { camera = true }) {
                        Text(stringResource(R.string.analyze_camera))
                    }
                    OutlinedButton(
                        enabled = !state.busy,
                        onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    ) { Text(stringResource(R.string.analyze_photo)) }
                }
                photoError?.let { ErrorLine(stringResource(it)) }
                photo?.let { Text(stringResource(R.string.analyze_photo_ready, it.img.w, it.img.h)) }
                if (model == "face") {
                    if (photo != null) CaptureRow(capture, enabled = !state.busy) { capture = it }
                    FaceForm(state.revealable, enabled = photo != null && !state.busy) { cov ->
                        photo?.let {
                            sentPhoto = it
                            actions.runFace(it, cov.copy(capture = capture))
                        }
                    }
                } else {
                    SpecialistForm(model, enabled = photo != null && !state.busy) { mod, skin ->
                        photo?.let {
                            sentPhoto = it
                            actions.runSpecialist(model, it, mod, skin)
                        }
                    }
                }
            }
        }
        ForgetButton(actions.forget, enabled = !state.busy)
    }
}

@Composable
private fun ErrorLine(text: String) = Text(text, color = MaterialTheme.colorScheme.error)

@Composable
private fun failLine(e: Failure): String {
    val wait = e.retryAfterS
    if (e.kind == Fail.COOLDOWN && wait != null) {
        return stringResource(R.string.analyze_fail_cooldown, ceil(wait / 60.0).toInt().coerceAtLeast(1))
    }
    // An error code the app has no words for: the server's cleaned message, marked as its words.
    if (e.kind == Fail.SERVER && e.detail.isNotBlank()) return stringResource(R.string.analyze_fail_server_says, e.detail)
    if (e.kind == Fail.JOB_FAILED) return stringResource(jobFailText(e.detail))
    return stringResource(failText(e.kind)) + if (e.detail.isNotBlank()) " (${e.detail})" else ""
}

/** Which job a shown result belongs to: model, and when its photo was sent. */
@Composable
private fun JobLine(j: JobInfo) {
    val multi = (SpecialistModel.of(j.model)?.modalities?.size ?: 0) > 1
    val name = stringResource(modelText(j.model)) + if (multi && j.modality.isNotEmpty()) " (${stringResource(modalityText(j.modality))})" else ""
    Text(stringResource(R.string.analyze_res_job, name, sentAt(j.submittedAt)), style = MaterialTheme.typography.titleSmall)
}

private fun sentAt(ms: Long): String {
    val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val pattern = if (t.toLocalDate() == LocalDate.now()) "HH:mm" else "yyyy-MM-dd HH:mm"
    return t.format(DateTimeFormatter.ofPattern(pattern, Locale.ROOT))
}

@Composable
private fun ResetKeysButton(pending: Int, enabled: Boolean, onConfirm: () -> Unit) {
    var ask by remember { mutableStateOf(false) }
    Button(enabled = enabled, onClick = { ask = true }) { Text(stringResource(R.string.analyze_keys_reset)) }
    if (ask) {
        AlertDialog(
            onDismissRequest = { ask = false },
            text = {
                Text(
                    if (pending > 0) {
                        stringResource(R.string.analyze_keys_lost_confirm, pending)
                    } else {
                        stringResource(R.string.analyze_keys_lost_confirm_none)
                    },
                )
            },
            confirmButton = { TextButton(onClick = { ask = false; onConfirm() }) { Text(stringResource(R.string.analyze_delete)) } },
            dismissButton = { TextButton(onClick = { ask = false }) { Text(stringResource(R.string.analyze_cancel)) } },
        )
    }
}

/** The capture date that enters the input; cleared or never known, it enters as unknown. */
@Composable
private fun CaptureRow(date: CaptureDate, enabled: Boolean, onChange: (CaptureDate) -> Unit) {
    var ask by remember { mutableStateOf(false) }
    val iso = date.iso()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (iso != null) stringResource(R.string.analyze_taken, iso) else stringResource(R.string.analyze_taken_unknown),
            Modifier.weight(1f),
        )
        if (iso != null) {
            TextButton(enabled = enabled, onClick = { onChange(CaptureDate()) }) { Text(stringResource(R.string.analyze_date_clear)) }
        } else {
            TextButton(enabled = enabled, onClick = { ask = true }) { Text(stringResource(R.string.analyze_date_set)) }
        }
    }
    if (ask) {
        var year by remember { mutableStateOf("") }
        var month by remember { mutableStateOf("") }
        val today = LocalDate.now()
        val entry = NumberText.date(year, month, today)
        val lastMonth = if (year.trim() == today.year.toString()) today.monthValue else 12
        AlertDialog(
            onDismissRequest = { ask = false },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(year, { year = it }, R.string.analyze_year, 6, entry.yearBad, "${CaptureDate.FIRST_YEAR}-${today.year}", false)
                    NumberField(month, { month = it }, R.string.analyze_month, 4, entry.monthBad, "1-$lastMonth", false)
                }
            },
            confirmButton = {
                TextButton(enabled = entry.date != null, onClick = { entry.date?.let(onChange); ask = false }) {
                    Text(stringResource(R.string.analyze_save))
                }
            },
            dismissButton = { TextButton(onClick = { ask = false }) { Text(stringResource(R.string.analyze_cancel)) } },
        )
    }
}

/** Keeps every character typed up to [max]; [bad] marks the field and shows the [range] allowed. */
@Composable
private fun NumberField(
    value: String,
    onValue: (String) -> Unit,
    @StringRes label: Int,
    max: Int,
    bad: Boolean,
    range: String,
    decimal: Boolean,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> if (v.length <= max) onValue(v) },
        label = { Text(stringResource(label)) },
        isError = bad,
        supportingText = if (bad) ({ Text(range) }) else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
    )
}

@Composable
private fun CodeRow(enabled: Boolean, onRedeem: (String) -> Unit) {
    var code by remember { mutableStateOf("") }
    OutlinedTextField(
        value = code,
        // Spaces of a pasted code are formatting; any other non-digit refuses the keystroke.
        onValueChange = { v -> v.filterNot { it.isWhitespace() }.takeIf { s -> s.length <= 6 && s.all { it in '0'..'9' } }?.let { code = it } },
        label = { Text(stringResource(R.string.analyze_code)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    )
    Button(enabled = enabled && code.length == 6, onClick = { onRedeem(code) }) { Text(stringResource(R.string.analyze_redeem)) }
}

@Composable
private fun ProgressLine(p: Progress, onCancel: () -> Unit) {
    val label = when (p.step) {
        Step.CONNECTING -> stringResource(R.string.analyze_step_connecting)
        Step.WAIT_WIFI -> stringResource(R.string.analyze_step_wifi)
        Step.WAIT_VPN -> stringResource(R.string.analyze_step_wifi_vpn)
        Step.DOWNLOAD -> stringResource(R.string.analyze_step_download)
        Step.KEYGEN -> stringResource(R.string.analyze_step_keygen)
        Step.UPLOAD -> stringResource(R.string.analyze_step_upload, p.part)
        Step.WAIT_KEY_OP -> stringResource(R.string.analyze_step_wait_key_op)
        Step.COMMIT -> stringResource(R.string.analyze_step_commit)
        Step.EMBED -> stringResource(R.string.analyze_step_embed)
        Step.ENCRYPT -> stringResource(R.string.analyze_step_encrypt)
        Step.SUBMITTING -> stringResource(R.string.analyze_step_submit)
        Step.QUEUED -> stringResource(R.string.analyze_step_queued)
        Step.EVALUATING -> stringResource(R.string.analyze_step_evaluating)
        Step.DECRYPTING -> stringResource(R.string.analyze_step_decrypting)
    }
    val amount = if (p.total > 0) " " + stringResource(R.string.analyze_mb, mb(p.done), mb(p.total)) else ""
    Text(label + amount)
    if (p.total > 0) {
        LinearProgressIndicator(progress = { (p.done.toFloat() / p.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    // QUEUED is set only once the job's record is written, so the job is kept from then on.
    val charged = p.step == Step.QUEUED || p.step == Step.EVALUATING || p.step == Step.DECRYPTING
    TextButton(onClick = onCancel) {
        Text(stringResource(if (charged) R.string.analyze_stop_waiting else R.string.analyze_cancel))
    }
}

private const val AGE_CHARS = 8
private val AGE_TEXT = "${FaceCovariates.AGE_RANGE.start.toInt()}-${FaceCovariates.AGE_RANGE.endInclusive.toInt()}"

private fun mb(b: Long) =String.format(Locale.ROOT, "%.1f", b / 1e6)

private enum class Tri { UNKNOWN, YES, NO }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FaceForm(revealable: List<String>, enabled: Boolean, onRun: (FaceCovariates) -> Unit) {
    var age by remember { mutableStateOf("") }
    var sex by remember { mutableStateOf<Sex?>(null) }
    val reveals = remember { mutableStateMapOf<String, Tri>() }
    var showConditions by remember { mutableStateOf(false) }
    val typed = NumberText.decimal(age, FaceCovariates.AGE_RANGE)
    NumberField(age, { age = it }, R.string.analyze_age_photo, AGE_CHARS, typed is Typed.Bad, AGE_TEXT, true)
    SexChips(sex) { sex = it }
    if (revealable.isNotEmpty()) {
        TextButton(onClick = { showConditions = !showConditions }) { Text(stringResource(R.string.analyze_conditions)) }
        if (showConditions) {
            revealable.forEach { g ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(label(groupText(g), g), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Tri.entries.forEach { t ->
                        FilterChip(
                            selected = (reveals[g] ?: Tri.UNKNOWN) == t,
                            onClick = { reveals[g] = t },
                            label = { Text(stringResource(triText(t))) },
                        )
                    }
                }
            }
        }
    }
    Button(
        enabled = enabled && typed !is Typed.Bad,
        onClick = {
            onRun(
                FaceCovariates(
                    age = (typed as? Typed.Ok)?.value,
                    sex = sex,
                    revealed = reveals.filterValues { it != Tri.UNKNOWN }.mapValues { it.value == Tri.YES },
                ),
            )
        },
    ) { Text(stringResource(R.string.analyze_run)) }
}

@Composable
private fun SexChips(sex: Sex?, onPick: (Sex?) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(null to R.string.analyze_sex_unknown, Sex.FEMALE to R.string.analyze_sex_f, Sex.MALE to R.string.analyze_sex_m)
            .forEach { (s, label) -> FilterChip(selected = sex == s, onClick = { onPick(s) }, label = { Text(stringResource(label)) }) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpecialistForm(model: String, enabled: Boolean, onRun: (String, SkinMeta?) -> Unit) {
    val m = SpecialistModel.of(model) ?: return
    var modality by remember(model) { mutableStateOf(m.modalities.first()) }
    var age by remember { mutableStateOf("") }
    var sex by remember { mutableStateOf<Sex?>(null) }
    var site by remember { mutableStateOf<String?>(null) }
    if (m.modalities.size > 1) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            m.modalities.forEach { t ->
                FilterChip(selected = modality == t, onClick = { modality = t }, label = { Text(stringResource(modalityText(t))) })
            }
        }
    }
    val typed = NumberText.decimal(age, FaceCovariates.AGE_RANGE)
    if (m == SpecialistModel.SKIN) {
        NumberField(age, { age = it }, R.string.analyze_age, AGE_CHARS, typed is Typed.Bad, AGE_TEXT, true)
        SexChips(sex) { sex = it }
        Text(stringResource(R.string.analyze_site))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf<String?>(null) + SkinMeta.SITES).forEach { s ->
                FilterChip(
                    selected = site == s,
                    onClick = { site = s },
                    label = { Text(if (s == null) stringResource(R.string.analyze_sex_unknown) else label(siteText(s), s)) },
                )
            }
        }
    }
    Button(
        enabled = enabled && (m != SpecialistModel.SKIN || typed !is Typed.Bad),
        onClick = {
            onRun(modality, if (m == SpecialistModel.SKIN) SkinMeta((typed as? Typed.Ok)?.value, sex, site) else null)
        },
    ) { Text(stringResource(R.string.analyze_run)) }
}

@Composable
private fun ForgetButton(onForget: () -> Unit, enabled: Boolean) {
    var ask by remember { mutableStateOf(false) }
    TextButton(enabled = enabled, onClick = { ask = true }) { Text(stringResource(R.string.analyze_forget)) }
    if (ask) {
        AlertDialog(
            onDismissRequest = { ask = false },
            text = { Text(stringResource(R.string.analyze_forget_confirm)) },
            confirmButton = { TextButton(onClick = { ask = false; onForget() }) { Text(stringResource(R.string.analyze_delete)) } },
            dismissButton = { TextButton(onClick = { ask = false }) { Text(stringResource(R.string.analyze_cancel)) } },
        )
    }
}

@Composable
private fun Results(o: Outcome) {
    Text(stringResource(R.string.analyze_res_caveat), style = MaterialTheme.typography.labelMedium)
    when (o) {
        is Outcome.Face -> FaceResults(o.result, o.cov)
        is Outcome.Specialist -> SpecialistResults(o.tasks)
    }
}

@Composable
private fun FaceResults(r: FaceResult, cov: FaceCovariates) {
    val unknown = stringResource(R.string.analyze_sex_unknown)
    Section(stringResource(R.string.analyze_res_entered))
    Line(stringResource(R.string.analyze_res_date), cov.capture.iso() ?: unknown)
    Line(stringResource(R.string.analyze_age_photo), cov.age?.let { f2(it).trimEnd('0').trimEnd('.') } ?: unknown)
    Section(stringResource(R.string.analyze_res_output))
    Line(stringResource(R.string.analyze_res_age), f1(r.ageYears))
    Line(stringResource(R.string.analyze_res_female), f2(r.pFemale))
    Line(stringResource(R.string.analyze_res_bmi), f1(r.bmi))
    Section(stringResource(R.string.analyze_res_race))
    r.race.forEach { (k, v) -> Line(label(raceText(k), k), f2(v)) }
    Section(stringResource(R.string.analyze_res_surv))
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
    r.survival.forEach { (t, s) -> Line(stringResource(R.string.analyze_res_years, t.toInt()), f3(s)) }
    Section(stringResource(R.string.analyze_res_health))
    Note(stringResource(R.string.analyze_res_rank))
    r.health.forEach { Line(label(groupText(it.group), it.group), f2(it.logit)) }
    Section(stringResource(R.string.analyze_res_spec))
    Note(stringResource(R.string.analyze_res_rank))
    r.spec.forEach { Line(label(groupText(it.group), it.group), f2(it.logit)) }
}

@Composable
private fun SpecialistResults(tasks: List<TaskResult>) {
    if (tasks.any { it.calibrated }) Note(stringResource(R.string.analyze_res_specialist_note))
    tasks.forEach { t ->
        val name = label(taskText(t.task), t.task)
        when (t.kind) {
            "binary" -> Line(name, f3(t.values[0].second))
            "regression" -> Line(name, f2(t.values[0].second))
            "ordinal" -> {
                Section(name)
                t.values.forEach { (k, v) -> Line(stringResource(R.string.analyze_res_level, k.toInt()), f3(v)) }
                t.expected?.let { Line(stringResource(R.string.analyze_res_expected), f2(it)) }
            }
            else -> {
                Section(name)
                t.values.forEach { (k, v) -> Line(idLabel(k), f3(v)) }
            }
        }
        if (!t.calibrated) Note(stringResource(R.string.analyze_res_not_cal))
    }
}

@Composable
private fun Section(text: String) = Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall)

@Composable
private fun Line(k: String, v: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(v, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun f1(v: Double) = String.format(Locale.ROOT, "%.1f", v)
private fun f2(v: Double) = String.format(Locale.ROOT, "%.2f", v)
private fun f3(v: Double) = String.format(Locale.ROOT, "%.3f", v)

@StringRes
private fun triText(t: Tri) = when (t) {
    Tri.UNKNOWN -> R.string.analyze_cond_unknown
    Tri.YES -> R.string.analyze_cond_yes
    Tri.NO -> R.string.analyze_cond_no
}

@StringRes
internal fun modelText(id: String) = when (id) {
    "face" -> R.string.analyze_model_face
    "fundus" -> R.string.analyze_model_fundus
    "eye" -> R.string.analyze_model_eye
    "skin" -> R.string.analyze_model_skin
    else -> R.string.analyze_model_tongue
}

@StringRes
internal fun modalityText(t: String) = when (t) {
    "external" -> R.string.analyze_mod_external
    "slit_lamp" -> R.string.analyze_mod_slit_lamp
    "dermoscopic" -> R.string.analyze_mod_dermoscopic
    "clinical" -> R.string.analyze_mod_clinical
    else -> R.string.analyze_mod_tbp
}

@StringRes
internal fun failText(f: Fail) = when (f) {
    Fail.OFF -> R.string.analyze_fail_off
    Fail.OFFLINE -> R.string.analyze_fail_offline
    Fail.NO_SERVER -> R.string.analyze_fail_no_server
    Fail.CLEARTEXT -> R.string.analyze_fail_cleartext
    Fail.SIGNED_OUT -> R.string.analyze_fail_signed_out
    Fail.ORIGIN -> R.string.analyze_fail_origin
    Fail.BAD_CODE -> R.string.analyze_fail_bad_code
    Fail.RATE_LIMITED -> R.string.analyze_fail_rate_limited
    Fail.NO_JOBS -> R.string.analyze_fail_no_jobs
    Fail.TOO_MANY -> R.string.analyze_fail_too_many
    Fail.COOLDOWN -> R.string.analyze_fail_cooldown_later
    Fail.BUSY -> R.string.analyze_fail_busy
    Fail.SLOW -> R.string.analyze_fail_slow
    Fail.KEY_OP_BUSY -> R.string.analyze_fail_key_op
    Fail.JOB_SLOW -> R.string.analyze_fail_job_slow
    Fail.NO_KEYS -> R.string.analyze_fail_no_keys
    Fail.KEYS_MISMATCH -> R.string.analyze_fail_keys_mismatch
    Fail.KEYS_LOST -> R.string.analyze_fail_keys_lost
    Fail.KEYSTORE -> R.string.analyze_fail_keystore
    Fail.PENDING -> R.string.analyze_fail_pending
    Fail.NO_FACE -> R.string.analyze_fail_no_face
    Fail.FACE_SMALL -> R.string.analyze_fail_face_small
    Fail.EMBEDDER_MISMATCH -> R.string.analyze_fail_mismatch
    Fail.PACK -> R.string.analyze_fail_pack
    Fail.UNAVAILABLE -> R.string.analyze_fail_unavailable
    Fail.NO_FHE -> R.string.analyze_fail_no_fhe
    Fail.SERVER -> R.string.analyze_fail_server
    Fail.NETWORK -> R.string.analyze_fail_network
    Fail.JOB_FAILED -> R.string.analyze_fail_job
    Fail.JOB_GONE -> R.string.analyze_fail_job_gone
    Fail.INTERNAL -> R.string.analyze_fail_internal
    Fail.NO_NETWORK -> R.string.analyze_fail_no_network
    Fail.HOST -> R.string.analyze_fail_host
    Fail.UNREACHABLE -> R.string.analyze_fail_unreachable
    Fail.TIMEOUT -> R.string.analyze_fail_timeout
    Fail.TLS -> R.string.analyze_fail_tls
    Fail.EVAL_DOWN -> R.string.analyze_fail_eval_down
    Fail.CODE_ENDED -> R.string.analyze_fail_code_ended
    Fail.NO_MODEL -> R.string.analyze_fail_no_model
    Fail.TOO_LARGE -> R.string.analyze_fail_too_large
    Fail.BAD_URL -> R.string.analyze_fail_bad_url
}

/** A failed job's SPEC §3 error code; codes without their own line share the generic one. */
@StringRes
internal fun jobFailText(code: String) = when (code) {
    "fast_unreachable" -> R.string.analyze_job_eval_down
    "keys_replaced" -> R.string.analyze_job_keys_replaced
    "no_keyset" -> R.string.analyze_job_no_keys
    "revoked" -> R.string.analyze_job_revoked
    "cancelled" -> R.string.analyze_job_cancelled
    "bad_ciphertext" -> R.string.analyze_job_rejected
    else -> R.string.analyze_fail_job
}
