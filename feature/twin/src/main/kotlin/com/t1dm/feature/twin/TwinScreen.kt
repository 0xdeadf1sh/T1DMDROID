package com.t1dm.feature.twin

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.LocalT1dmSemantics
import com.t1dm.core.design.ScanKind
import com.t1dm.core.design.iconStyleForTheme
import com.t1dm.core.design.rememberT1dmHaptics
import com.t1dm.core.design.scanIcon
import com.t1dm.core.model.TwinScan
import com.t1dm.core.model.TwinSource
import com.t1dm.core.model.TwinTrait
import java.util.Locale

/** [latest] null: no scan yet, and the twin stands at MakeHuman's neutral. */
@Composable
fun TwinScreen(
    latest: TwinScan?,
    scanCount: Int,
    overrides: Map<String, Double>,
    onScan: () -> Unit,
    onOverride: (key: String, value: Double?) -> Unit,
    onResetOverrides: () -> Unit,
    modifier: Modifier = Modifier,
    sensors: List<TwinSensor> = emptyList(),
    staleAfterMs: Long = Long.MAX_VALUE,
) {
    val haptics = rememberT1dmHaptics()
    val cs = MaterialTheme.colorScheme
    val draft = remember { mutableStateMapOf<String, Double>() }
    var editing by remember { mutableStateOf(false) }
    // A draft yields only once the stored edit matches it, so the body never snaps back mid-write.
    LaunchedEffect(overrides) {
        draft.keys.toList().forEach { k -> if (overrides[k] == draft[k]) draft.remove(k) }
    }
    val effective = effectiveScan(latest, overrides, draft)
    var trait by remember { mutableStateOf(TwinTrait.HEIGHT) }
    val edited = overrides.keys + draft.keys

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (effective != null) {
                TwinTraitBar(
                    effective,
                    selected = trait.takeIf { editing },
                    edited = edited,
                    onPick = {
                        haptics.perform(HapticEvent.Tap)
                        editing = !(editing && trait == it)
                        trait = it
                    },
                    enabled = latest != null,
                )
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                TwinView(
                    effective,
                    Modifier.fillMaxSize(),
                    sensors = sensors,
                    staleAfterMs = staleAfterMs,
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val tag = when {
                        latest == null -> stringResource(R.string.twin_tag_no_scan)
                        latest.source == TwinSource.MOCK -> stringResource(R.string.twin_tag_mock)
                        else -> latest.source.uppercase(Locale.ROOT)
                    }
                    Text(
                        if (overrides.isEmpty()) tag else "$tag | " + stringResource(R.string.twin_tag_edited),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.secondary,
                    )
                    Text(
                        pluralStringResource(R.plurals.twin_scan_count, scanCount, scanCount),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            if (editing && effective != null) {
                BackHandler { editing = false }
                TwinEditBar(
                    selected = trait,
                    value = effective[trait] ?: trait.mid(),
                    edited = edited,
                    onDrag = { draft[trait.key] = it },
                    onCommit = { draft[trait.key]?.let { onOverride(trait.key, it) } },
                    onReset = {
                        draft.clear()
                        onResetOverrides()
                    },
                )
            } else {
                val style = iconStyleForTheme(LocalT1dmSemantics.current.id)
                TwinToolbar(
                    listOf(
                        PanelAction(
                            stringResource(R.string.twin_action_scan_face),
                            remember(style) { scanIcon(ScanKind.FACE, style) },
                            { haptics.perform(HapticEvent.Tap); onScan() },
                        ),
                        // No eye or skin pipeline yet.
                        PanelAction(
                            stringResource(R.string.twin_action_scan_eye),
                            remember(style) { scanIcon(ScanKind.EYE, style) },
                            {},
                            enabled = false,
                        ),
                        PanelAction(
                            stringResource(R.string.twin_action_scan_skin),
                            remember(style) { scanIcon(ScanKind.SKIN, style) },
                            {},
                            enabled = false,
                        ),
                    ),
                )
            }
        }
    }
}
