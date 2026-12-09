package com.t1dm.feature.twin

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.LocalT1dmSemantics
import com.t1dm.core.design.ScanKind
import com.t1dm.core.design.capturesIcon
import com.t1dm.core.design.iconStyleForTheme
import com.t1dm.core.design.rememberT1dmHaptics
import com.t1dm.core.design.runIcon
import com.t1dm.core.design.scanIcon
import com.t1dm.core.model.TwinScan
import com.t1dm.core.model.TwinTrait

/** [latest] null: no scan yet, and the twin stands at MakeHuman's neutral. */
@Composable
fun TwinScreen(
    latest: TwinScan?,
    overrides: Map<String, Double>,
    onScan: () -> Unit,
    onOverride: (key: String, value: Double?) -> Unit,
    onResetOverrides: () -> Unit,
    modifier: Modifier = Modifier,
    sensors: List<TwinSensor> = emptyList(),
    staleAfterMs: Long = Long.MAX_VALUE,
    onScanEye: () -> Unit = {},
    onScanSkin: () -> Unit = {},
    onCaptures: () -> Unit = {},
    onRun: () -> Unit = {},
) {
    val haptics = rememberT1dmHaptics()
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
            TwinView(
                effective,
                Modifier.fillMaxWidth().weight(1f),
                sensors = sensors,
                staleAfterMs = staleAfterMs,
            )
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
                        PanelAction(
                            stringResource(R.string.twin_action_scan_eye),
                            remember(style) { scanIcon(ScanKind.EYE, style) },
                            { haptics.perform(HapticEvent.Tap); onScanEye() },
                        ),
                        PanelAction(
                            stringResource(R.string.twin_action_scan_skin),
                            remember(style) { scanIcon(ScanKind.SKIN, style) },
                            { haptics.perform(HapticEvent.Tap); onScanSkin() },
                        ),
                        PanelAction(
                            stringResource(R.string.twin_action_captures),
                            remember(style) { capturesIcon(style) },
                            { haptics.perform(HapticEvent.Tap); onCaptures() },
                        ),
                        PanelAction(
                            stringResource(R.string.twin_action_run),
                            remember(style) { runIcon(style) },
                            { haptics.perform(HapticEvent.Tap); onRun() },
                        ),
                    ),
                )
            }
        }
    }
}
