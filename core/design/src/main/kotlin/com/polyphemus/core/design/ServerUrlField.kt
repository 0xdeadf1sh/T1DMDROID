package com.polyphemus.core.design

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.polyphemus.core.common.cleartextHostOf
import com.polyphemus.core.common.serverUrlValid

/** A server URL with the plain-http opt-in; while [locked], [lockedText] replaces Save. */
@Composable
fun ServerUrlField(
    url: String?,
    cleartext: Boolean,
    label: String,
    enabled: Boolean,
    locked: Boolean,
    lockedText: String,
    onSave: (url: String, allowCleartext: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var text by remember(url) { mutableStateOf(url.orEmpty()) }
    // The tick belongs to one host: typing another host shows it unticked.
    var allowedHost by remember(url, cleartext) { mutableStateOf(if (cleartext) cleartextHostOf(url.orEmpty()) else null) }
    val trimmed = text.trim()
    val invalid = trimmed.isNotEmpty() && !serverUrlValid(trimmed)
    val host = cleartextHostOf(trimmed)
    val plain = host != null
    val allow = plain && host == allowedHost
    Column(modifier) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(label) },
            singleLine = true,
            isError = invalid,
            supportingText = if (invalid) ({ Text(stringResource(R.string.design_server_invalid)) }) else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        if (plain) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = allow, onCheckedChange = { on -> allowedHost = if (on) host else null })
                Text(stringResource(R.string.design_server_cleartext))
            }
        }
        if (trimmed.trimEnd('/') != url.orEmpty() || (plain && allow != cleartext)) {
            if (locked) {
                Text(lockedText, color = MaterialTheme.colorScheme.error)
            } else {
                Button(enabled = enabled && !invalid, onClick = { onSave(trimmed, allow) }) {
                    Text(stringResource(R.string.design_save))
                }
            }
        }
    }
}
