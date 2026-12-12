package com.polyphemus.feature.twin

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.polyphemus.core.common.RunWorld
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.LocalPolyphemusSemantics
import com.polyphemus.core.design.ScanKind
import com.polyphemus.core.design.capturesIcon
import com.polyphemus.core.design.reportsIcon
import com.polyphemus.core.design.iconStyleForTheme
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.design.scanIcon
import com.polyphemus.core.model.RUN_NAME_DEFAULT
import com.polyphemus.core.model.RunBoard
import com.polyphemus.core.model.RunEvent
import com.polyphemus.core.model.RunPrefs
import com.polyphemus.core.model.RunScore
import com.polyphemus.core.model.RunSound
import com.polyphemus.core.model.RunSpec
import com.polyphemus.core.model.RunStage
import com.polyphemus.core.model.TwinScan
import com.polyphemus.core.model.TwinTrait

/** The Rust runner's two entry points; five taps on the twin's heart start a run with them. */
class TwinRun(
    val open: (RunSpec) -> RunWorld,
    val sound: (RunEvent) -> RunSound,
    val song: (RunStage) -> RunSound,
    val board: RunBoard = RunBoard { null },
)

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
    onReports: () -> Unit = {},
    run: TwinRun? = null,
    runScores: List<RunScore> = emptyList(),
    runName: String = RUN_NAME_DEFAULT,
    onRunScore: (RunScore) -> Unit = {},
    runPrefs: RunPrefs = RunPrefs(),
) {
    val haptics = rememberPolyphemusHaptics()
    val draft = remember { mutableStateMapOf<String, Double>() }
    var editing by remember { mutableStateOf(false) }
    // A draft yields only once the stored edit matches it, so the body never snaps back mid-write.
    LaunchedEffect(overrides) {
        draft.keys.toList().forEach { k -> if (overrides[k] == draft[k]) draft.remove(k) }
    }
    val effective = effectiveScan(latest, overrides, draft)
    var trait by remember { mutableStateOf(TwinTrait.HEIGHT) }
    val edited = overrides.keys + draft.keys
    val context = LocalContext.current
    // Not saved: leaving the panel ends the run, and coming back finds the twin.
    val runner = remember(run) { run?.let { TwinRunController(context.applicationContext, it.open) } }
    val session = runner?.session
    // The bars fade but keep their room, so the view the run draws in never resizes.
    val chrome by animateFloatAsState(if (session == null) 1f else 0f, tween(300), label = "chrome")

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (effective != null) {
                Box(Modifier.alpha(chrome)) {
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
            }
            TwinView(
                effective,
                Modifier.fillMaxWidth().weight(1f),
                sensors = sensors,
                staleAfterMs = staleAfterMs,
                run = runner,
            )
            Box(Modifier.alpha(chrome)) {
                if (editing && effective != null) {
                    BackHandler(enabled = session == null) { editing = false }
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
                    val style = iconStyleForTheme(LocalPolyphemusSemantics.current.id)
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
                                stringResource(R.string.twin_action_reports),
                                remember(style) { reportsIcon(style) },
                                { haptics.perform(HapticEvent.Tap); onReports() },
                            ),
                        ),
                    )
                }
            }
        }
        // Above the bars: it takes every touch while a run is on.
        if (session != null && run != null) {
            RunOverlay(
                session, run.sound, run.song, runPrefs, runScores, runName, onRunScore, run.board,
                onExit = { runner?.stop() },
            )
        }
    }
}
