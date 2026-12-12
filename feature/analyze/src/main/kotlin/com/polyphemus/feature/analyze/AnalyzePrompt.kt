package com.polyphemus.feature.analyze

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.polyphemus.analyze.AnalyzeState
import com.polyphemus.analyze.Fail
import com.polyphemus.analyze.Keys
import com.polyphemus.analyze.store.Capture
import com.polyphemus.analyze.store.CaptureKind
import kotlinx.coroutines.launch

/** Asks for server and invite code when unset, runs setup under [CipherFx], then the form. */
@Composable
internal fun AnalyzePrompt(
    c: Capture,
    state: AnalyzeState,
    gate: AnalyzeGate,
    actions: CapturesActions,
    onSent: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var started by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf(false) }
    var badUrl by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf(gate.serverUrl.orEmpty()) }
    var plain by remember { mutableStateOf(gate.cleartext) }
    var code by remember { mutableStateOf("") }
    val needsCode = !state.signedIn
    val blocked = blockReason(state, gate, c.kind)
    val busy = connecting || state.busy

    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.fillMaxWidth().padding(16.dp).border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.captures_prompt_title), style = MaterialTheme.typography.titleMedium)
                val error = state.error
                when {
                    !state.supported || gate.offline -> {
                        Text(stringResource(failText(if (!state.supported) Fail.NO_FHE else Fail.OFFLINE)))
                        Close(onDismiss)
                    }
                    busy -> {
                        val p = state.progress
                        CipherFx(p?.step, p?.takeIf { it.total > 0 }?.let { it.done.toFloat() / it.total })
                        p?.let { Text(progressText(it), style = MaterialTheme.typography.labelLarge) }
                        if (!connecting) TextButton(onClick = actions.cancel) { Text(stringResource(R.string.analyze_cancel)) }
                    }
                    started && error != null -> {
                        ErrorLine(failLine(error))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { started = false }) { Text(stringResource(R.string.captures_prompt_retry)) }
                            Close(onDismiss)
                        }
                    }
                    blocked == null -> {
                        val sent = {
                            onSent()
                            onDismiss()
                        }
                        when (c.kind) {
                            CaptureKind.FACE -> FaceForm(state.revealable, enabled = true) { cov ->
                                sent()
                                actions.runFace(c, cov.copy(capture = c.captureDate()))
                            }
                            else -> SpecialistForm(c.kind.model, enabled = true, onRun = { _, skin ->
                                sent()
                                actions.runSpecialist(c, skin)
                            }, fixedModality = c.kind.modality)
                        }
                        TextButton(onClick = onDismiss) { Text(stringResource(R.string.captures_prompt_no)) }
                    }
                    blocked in FIXABLE && !started -> {
                        if (needsCode) {
                            OutlinedTextField(
                                value = url,
                                onValueChange = {
                                    url = it.trim()
                                    badUrl = false
                                },
                                label = { Text(stringResource(R.string.captures_prompt_server)) },
                                isError = badUrl,
                                supportingText = if (badUrl) ({ Text(stringResource(R.string.captures_prompt_bad_url)) }) else null,
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (url.startsWith("http://", ignoreCase = true)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(plain, { plain = it })
                                    Text(stringResource(R.string.captures_prompt_plain))
                                }
                            }
                            OutlinedTextField(
                                value = code,
                                onValueChange = { v -> codeOf(v)?.let { code = it } },
                                label = { Text(stringResource(R.string.captures_prompt_code)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (state.keys != Keys.READY) Text(stringResource(R.string.captures_prompt_setup), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !needsCode || (url.isNotBlank() && code.length == 6),
                                onClick = {
                                    started = true
                                    connecting = true
                                    scope.launch {
                                        val ok = actions.connect(url.takeIf { needsCode }, plain, code.takeIf { needsCode })
                                        connecting = false
                                        if (!ok) {
                                            badUrl = true
                                            started = false
                                        }
                                    }
                                },
                            ) { Text(stringResource(R.string.captures_prompt_yes)) }
                            TextButton(onClick = onDismiss) { Text(stringResource(R.string.captures_prompt_no)) }
                        }
                    }
                    else -> {
                        Text(stringResource(failText(blocked ?: Fail.UNAVAILABLE)))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = actions.openSettings) { Text(stringResource(R.string.analyze_open_settings)) }
                            Close(onDismiss)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Close(onDismiss: () -> Unit) {
    TextButton(onClick = onDismiss) { Text(stringResource(R.string.captures_prompt_close)) }
}

/** Spaces of a pasted code are formatting; any other non-digit refuses the keystroke. */
private fun codeOf(v: String): String? = v.filterNot { it.isWhitespace() }.takeIf { s -> s.length <= 6 && s.all { it in '0'..'9' } }

/** What Yes can put right: the switch, the server, the code and the key set. */
private val FIXABLE = setOf(Fail.OFF, Fail.NO_SERVER, Fail.SIGNED_OUT, Fail.NO_KEYS)
