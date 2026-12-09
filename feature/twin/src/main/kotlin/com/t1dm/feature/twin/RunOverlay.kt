package com.t1dm.feature.twin

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.rememberT1dmHaptics
import com.t1dm.core.model.RunEvent
import com.t1dm.core.model.RunInput
import com.t1dm.core.model.RunPhase
import com.t1dm.core.model.RunSound
import kotlin.math.abs
import kotlin.math.max

/** A run's touch, score, sound and haptics, laid over the twin view that draws it. */
@Composable
internal fun RunOverlay(
    session: RunSession,
    sound: (RunEvent) -> RunSound,
    best: Int,
    onBest: (Int) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberT1dmHaptics()
    val player = remember { RunSoundPlayer(sound) }
    DisposableEffect(player) { onDispose { player.release() } }
    val exit by rememberUpdatedState(onExit)
    BackHandler { exit() }

    var hud by remember(session) { mutableStateOf(session.frame) }
    LaunchedEffect(session) {
        while (true) {
            withFrameNanos { }
            if (session.dead) {
                exit()
                break
            }
            val f = session.frame
            if (f != hud) hud = f
            while (true) {
                val e = session.events.poll() ?: break
                player.play(e)
                haptics.perform(e.haptic())
            }
        }
    }
    val record by rememberUpdatedState(best)
    val report by rememberUpdatedState(onBest)
    LaunchedEffect(hud.phase) {
        if (hud.phase == RunPhase.Crashed && hud.score > record) report(hud.score)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, session) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_PAUSE) session.send(RunInput.Pause)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    Box(
        modifier
            .fillMaxSize()
            .systemGestureExclusion()
            .pointerInput(session) {
                val slop = SWIPE.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    var moved = Offset.Zero
                    var swiped = false
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) {
                            if (!swiped) session.send(RunInput.Tap)
                            break
                        }
                        moved += c.positionChange()
                        c.consume()
                        if (swiped || max(abs(moved.x), abs(moved.y)) < slop) continue
                        swiped = true
                        session.send(
                            when {
                                abs(moved.x) > abs(moved.y) -> if (moved.x > 0f) RunInput.Right else RunInput.Left
                                moved.y < 0f -> RunInput.Jump
                                else -> RunInput.Slide
                            },
                        )
                    }
                }
            },
    ) {
        val shown by animateFloatAsState(if (hud.phase == RunPhase.Intro) 0f else 1f, tween(500), label = "hud")
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = 12.dp).alpha(shown),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(hud.score.toString(), style = MaterialTheme.typography.displayMedium, color = cs.primary)
            val top = max(best, if (hud.phase == RunPhase.Crashed) hud.score else 0)
            if (top > 0) {
                Text(
                    stringResource(R.string.twin_run_best, top),
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.secondary,
                )
            }
        }
        when (hud.phase) {
            RunPhase.Countdown -> key(hud.count) {
                // Each number lands large and settles, so the count reads as a beat.
                val size = remember { Animatable(1.8f) }
                LaunchedEffect(Unit) { size.animateTo(1f, tween(200)) }
                Text(
                    hud.count.toString(),
                    style = MaterialTheme.typography.displayLarge,
                    color = cs.tertiary,
                    modifier = Modifier.align(Alignment.Center).scale(size.value),
                )
            }
            RunPhase.Paused, RunPhase.Crashed -> {
                val ready = remember { Animatable(0f) }
                LaunchedEffect(Unit) { ready.animateTo(1f, tween(400, delayMillis = 300)) }
                PlayGlyph(cs.secondary, Modifier.align(Alignment.Center).alpha(ready.value))
            }
            RunPhase.Intro, RunPhase.Running -> Unit
        }
    }
}

@Composable
private fun PlayGlyph(color: Color, modifier: Modifier) {
    Canvas(modifier.size(72.dp)) {
        val p = Path().apply {
            moveTo(size.width * 0.3f, size.height * 0.2f)
            lineTo(size.width * 0.82f, size.height * 0.5f)
            lineTo(size.width * 0.3f, size.height * 0.8f)
            close()
        }
        drawPath(p, color)
    }
}

private val SWIPE = 18.dp

private fun RunEvent.haptic() = when (this) {
    RunEvent.Count -> HapticEvent.Tap
    RunEvent.Go -> HapticEvent.Confirm
    RunEvent.Lane -> HapticEvent.StrokeStart
    RunEvent.Bump -> HapticEvent.EdgeStop
    RunEvent.Jump -> HapticEvent.DragStart
    RunEvent.Land -> HapticEvent.DragEnd
    RunEvent.Slide -> HapticEvent.ToggleOff
    RunEvent.Pickup -> HapticEvent.ScrubTick
    RunEvent.Crash -> HapticEvent.Commit
    RunEvent.Milestone -> HapticEvent.NavSwitch
}
