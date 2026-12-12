package com.polyphemus.feature.analyze

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.font.FontFamily
import com.polyphemus.analyze.store.KeyInfo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.polyphemus.analyze.AnalyzeState
import com.polyphemus.analyze.Fail
import com.polyphemus.analyze.Failure
import com.polyphemus.analyze.JobInfo
import com.polyphemus.analyze.Keys
import com.polyphemus.analyze.Outcome
import com.polyphemus.analyze.Progress
import com.polyphemus.analyze.Step
import com.polyphemus.analyze.client.ParamSetInfo
import com.polyphemus.analyze.client.originOf
import com.polyphemus.analyze.face.FaceCovariates
import com.polyphemus.analyze.face.FaceResult
import com.polyphemus.analyze.face.Sex
import com.polyphemus.analyze.face.SurvReading
import com.polyphemus.analyze.specialist.SkinMeta
import com.polyphemus.analyze.specialist.SpecialistModel
import com.polyphemus.analyze.specialist.TaskResult
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

/** What the account section can ask for; the app routes each to the controller. */
class AccountActions(
    /** Collects the first finished pending result; nothing else collects them. */
    val fetch: () -> Unit,
    val redeem: (String) -> Unit,
    val setup: () -> Unit,
    val dismiss: () -> Unit,
    val cancel: () -> Unit,
    val forget: () -> Unit,
    val discardLostKeys: () -> Unit,
    /** A new key set in this parameter set, made, uploaded and committed. */
    val setLevel: (String) -> Unit,
)

/** Code, keys and pending results; running a job happens in the captures gallery. */
@Composable
fun PolyphemusAccount(
    state: AnalyzeState,
    enabled: Boolean,
    offline: Boolean,
    serverUrl: String?,
    actions: AccountActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!state.supported) {
            Text(stringResource(R.string.analyze_unsupported))
            return@Column
        }
        if (!enabled || serverUrl.isNullOrBlank()) return@Column
        if (offline) Text(stringResource(R.string.analyze_fail_offline))
        val mismatch = state.boundOrigin != null && originOf(serverUrl) != state.boundOrigin
        if (mismatch) ErrorLine(failLine(Failure(Fail.ORIGIN, state.boundOrigin.orEmpty())))
        StatusLines(state, actions.cancel, hideOrigin = mismatch)
        // A result with no capture to keep it, from a job sent before captures existed.
        state.outcome?.takeIf { it.job.capture.isEmpty() }?.let { o ->
            JobLine(o.job)
            Results(o)
            OutlinedButton(onClick = actions.dismiss) { Text(stringResource(R.string.analyze_dismiss)) }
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
        if (state.levels.isNotEmpty()) {
            LevelPicker(state, enabled = !state.busy && state.keys != Keys.LOST, onPick = actions.setLevel)
        }
        when (state.keys) {
            Keys.LOST -> ResetKeysButton(state.pending, enabled = !state.busy, onConfirm = actions.discardLostKeys)
            Keys.READY -> Text(stringResource(R.string.analyze_keys_ready))
            else -> {
                Text(
                    if (state.keys == Keys.NONE) {
                        stringResource(R.string.analyze_keys_none, uploadMb(state.levels.firstOrNull { it.id == state.level }))
                    } else {
                        stringResource(R.string.analyze_keys_local, state.uploaded.size)
                    },
                )
                Button(enabled = !state.busy, onClick = actions.setup) { Text(stringResource(R.string.analyze_setup)) }
            }
        }
        state.keysId?.let { KeySetInfo(it, state.keyInfo, state.serverLevel, state.serverLevelKnown) }
        ForgetButton(actions.forget, enabled = !state.busy)
    }
}

/** One chip per offered parameter set; picking another one asks first, since it re-keys. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LevelPicker(state: AnalyzeState, enabled: Boolean, onPick: (String) -> Unit) {
    var asking by remember { mutableStateOf<ParamSetInfo?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.analyze_level), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.levels.forEach { s ->
                FilterChip(
                    selected = s.id == state.level,
                    enabled = enabled,
                    onClick = { if (s.id != state.level) asking = s },
                    label = { Text(s.id) },
                )
            }
        }
    }
    asking?.let { s ->
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(stringResource(R.string.analyze_level_confirm_title, s.id)) },
            text = { Text(stringResource(R.string.analyze_level_confirm_body, uploadMb(s))) },
            confirmButton = {
                TextButton(onClick = {
                    asking = null
                    onPick(s.id)
                }) { Text(stringResource(R.string.analyze_level_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { asking = null }) { Text(stringResource(R.string.analyze_cancel)) }
            },
        )
    }
}

/** Evaluation-key upload in MB: ~160 MB at ring 16,384, linear in the ring dimension. */
private fun uploadMb(s: ParamSetInfo?): Int = ((s?.ringDim?.takeIf { it > 0 } ?: 16_384) / 16_384.0 * 160).toInt()

/** Progress with its cancel, then the error lines. */
@Composable
internal fun StatusLines(state: AnalyzeState, onCancel: () -> Unit, hideOrigin: Boolean = false) {
    state.progress?.let { ProgressLine(it, onCancel) }
    if (state.running && state.progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    state.error?.takeUnless { it.kind == Fail.ORIGIN && hideOrigin }?.let { e ->
        // A slow link or a key operation still running pauses setup, parts kept: not an error.
        if (e.kind == Fail.SLOW || e.kind == Fail.KEY_OP_BUSY) Text(failLine(e)) else ErrorLine(failLine(e))
    }
    state.fetchError?.let { ErrorLine(failLine(it)) }
}

@Composable
internal fun ErrorLine(text: String) = Text(text, color = MaterialTheme.colorScheme.error)

@Composable
internal fun failLine(e: Failure): String {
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
internal fun JobLine(j: JobInfo) {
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
    Text(progressText(p))
    if (p.total > 0) {
        LinearProgressIndicator(progress = { (p.done.toFloat() / p.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    TextButton(onClick = onCancel) {
        Text(stringResource(if (charged(p)) R.string.analyze_stop_waiting else R.string.analyze_cancel))
    }
}

/** QUEUED is set only once the job's record is written, so the job is kept from then on. */
internal fun charged(p: Progress) = p.step == Step.QUEUED || p.step == Step.EVALUATING || p.step == Step.DECRYPTING

@Composable
internal fun progressText(p: Progress): String {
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
    return label + amount
}

/** The key set's id, its public parts' SHA-256, and when it was made, registered and last used. */
@Composable
private fun KeySetInfo(id: String, info: KeyInfo?, serverLevel: String?, serverLevelKnown: Boolean) {
    val never = stringResource(R.string.analyze_key_never)
    Text(stringResource(R.string.analyze_key_title), style = MaterialTheme.typography.titleSmall)
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Line(stringResource(R.string.analyze_key_id), id)
            if (serverLevelKnown) {
                Line(stringResource(R.string.analyze_key_level), serverLevel ?: stringResource(R.string.analyze_key_level_none))
            }
            if (info != null) {
                Line(stringResource(R.string.analyze_key_created), whenText(info.createdAt))
                Line(stringResource(R.string.analyze_key_committed), info.committedAt?.let(::whenText) ?: never)
                Line(stringResource(R.string.analyze_key_used), info.lastUsedAt?.let(::whenText) ?: never)
                Line(stringResource(R.string.analyze_key_jobs), info.jobs.toString())
                Text(stringResource(R.string.analyze_key_sha), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
                info.sha256.forEach { (part, hex) ->
                    Text("$part  ${hex.chunked(16).joinToString(" ")}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

private fun whenText(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT))

private const val AGE_CHARS = 8
private val AGE_TEXT = "${FaceCovariates.AGE_RANGE.start.toInt()}-${FaceCovariates.AGE_RANGE.endInclusive.toInt()}"

private fun mb(b: Long) =String.format(Locale.ROOT, "%.1f", b / 1e6)

private enum class Tri { UNKNOWN, YES, NO }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FaceForm(revealable: List<String>, enabled: Boolean, onRun: (FaceCovariates) -> Unit) {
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
internal fun SpecialistForm(model: String, enabled: Boolean, onRun: (String, SkinMeta?) -> Unit, fixedModality: String? = null) {
    val m = SpecialistModel.of(model) ?: return
    var modality by remember(model) { mutableStateOf(fixedModality ?: m.modalities.first()) }
    var age by remember { mutableStateOf("") }
    var sex by remember { mutableStateOf<Sex?>(null) }
    var site by remember { mutableStateOf<String?>(null) }
    if (fixedModality == null && m.modalities.size > 1) {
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
internal fun Results(o: Outcome) {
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

internal fun f1(v: Double): String = String.format(Locale.ROOT, "%.1f", v)
internal fun f2(v: Double): String = String.format(Locale.ROOT, "%.2f", v)
internal fun f3(v: Double): String = String.format(Locale.ROOT, "%.3f", v)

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
    Fail.NO_LEVEL -> R.string.analyze_fail_no_level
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
