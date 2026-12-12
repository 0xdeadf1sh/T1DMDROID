package com.polyphemus.feature.dashboard

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.rememberPolyphemusHaptics

/** [cutCount] is how many stored readings a cut would erase. */
internal data class BgEditState(
    val hasSelection: Boolean,
    val cutCount: Int,
    val canUndo: Boolean,
    val busy: Boolean,
)

/** Acts on a selection, never makes one; a drag picks it, destructive acts are separate presses. */
@Composable
internal fun BgEditBar(
    state: BgEditState,
    note: String?,
    onDone: () -> Unit,
    onCut: () -> Unit,
    onUndo: () -> Unit,
) {
    val haptics = rememberPolyphemusHaptics()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AssistChip(
                onClick = { haptics.perform(HapticEvent.NavSwitch); onDone() },
                label = { Text(stringResource(R.string.dashboard_done)) },
            )
            // Named with its count: the one control here that destroys measured data.
            TextButton(
                onClick = { haptics.perform(HapticEvent.Warn); onCut() },
                enabled = state.cutCount > 0 && !state.busy,
            ) {
                Text(
                    if (state.cutCount > 0) stringResource(R.string.dashboard_cut_count, state.cutCount)
                    else stringResource(R.string.dashboard_cut),
                )
            }
            TextButton(onClick = onUndo, enabled = state.canUndo && !state.busy) {
                Text(stringResource(R.string.dashboard_undo))
            }
        }
        note?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
            )
        }
    }
}
