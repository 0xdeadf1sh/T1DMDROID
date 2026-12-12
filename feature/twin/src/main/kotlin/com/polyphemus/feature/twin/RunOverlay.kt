package com.polyphemus.feature.twin

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.OrbitronFamily
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.model.RUN_NAME_LENGTH
import com.polyphemus.core.model.RunBoard
import com.polyphemus.core.model.RunEvent
import com.polyphemus.core.model.RunFrame
import com.polyphemus.core.model.RunInput
import com.polyphemus.core.model.RunPhase
import com.polyphemus.core.model.RunPrefs
import com.polyphemus.core.model.RunScore
import com.polyphemus.core.model.RunSound
import com.polyphemus.core.model.RunStage
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlinx.coroutines.delay

/** A run's touch, HUD, menus, sound and haptics, laid over the twin view that draws it. */
@Composable
internal fun RunOverlay(
    session: RunSession,
    sound: (RunEvent) -> RunSound,
    song: (RunStage) -> RunSound,
    prefs: RunPrefs,
    scores: List<RunScore>,
    name: String,
    onScore: (RunScore) -> Unit,
    board: RunBoard,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberPolyphemusHaptics()
    val player = remember(prefs.effects) { if (prefs.effects) RunSoundPlayer(sound) else null }
    DisposableEffect(player) { onDispose { player?.release() } }
    val music = remember(prefs.music) { if (prefs.music) RunMusic(song) else null }
    DisposableEffect(music) { onDispose { music?.release() } }
    DisposableEffect(session, music) {
        session.songS = music?.let { it::positionS } ?: RunSession.NO_SONG
        onDispose { session.songS = RunSession.NO_SONG }
    }
    DisposableEffect(session, prefs.stats) {
        session.metered = prefs.stats
        onDispose { session.metered = false }
    }
    val exit by rememberUpdatedState(onExit)

    // Read through lambdas below, so a new score redraws its own text and nothing else.
    val hud = remember(session) { mutableStateOf(session.frame) }
    LaunchedEffect(session) {
        while (true) {
            withFrameNanos { }
            if (session.dead) {
                exit()
                break
            }
            val f = session.frame
            if (f != hud.value) hud.value = f
            while (true) {
                val e = session.events.poll() ?: break
                player?.play(e)
                haptics.perform(e.haptic())
            }
        }
    }
    val phase by remember(session) { derivedStateOf { hud.value.phase } }
    val stage by remember(session) { derivedStateOf { hud.value.stage } }
    // A pause holds the song's place; a crash, or a retry from the pause menu, sends it to the top.
    LaunchedEffect(music, phase, stage) {
        when (phase) {
            RunPhase.Running -> music?.play(stage)
            RunPhase.Crashed -> music?.stop()
            RunPhase.Intro, RunPhase.Countdown, RunPhase.Paused -> music?.pause()
        }
    }
    val live = phase == RunPhase.Running || phase == RunPhase.Countdown
    BackHandler { if (live) session.send(RunInput.Pause) else exit() }

    val standing by rememberUpdatedState(scores)
    val initials by rememberUpdatedState(name)
    val report by rememberUpdatedState(onScore)
    var ended by remember(session) { mutableStateOf<RunScore?>(null) }
    var bestBefore by remember(session) { mutableIntStateOf(0) }
    LaunchedEffect(phase) {
        if (phase != RunPhase.Crashed) {
            ended = null
            return@LaunchedEffect
        }
        val run = RunScore(initials, hud.value.score, System.currentTimeMillis())
        bestBefore = standing.firstOrNull()?.score ?: 0
        ended = run
        if (run.score > 0) report(run)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, session) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_PAUSE) session.send(RunInput.Pause)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    Box(modifier.fillMaxSize().systemGestureExclusion()) {
        if (live || phase == RunPhase.Intro) Box(Modifier.fillMaxSize().swipes(session))
        val shown by animateFloatAsState(if (live || phase == RunPhase.Paused) 1f else 0f, tween(400), label = "hud")
        Hud(hud, scores.firstOrNull()?.score ?: 0, live, { session.send(RunInput.Pause) }, Modifier.alpha(shown))
        if (prefs.stats) Stats(session, Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 64.dp))
        when (phase) {
            RunPhase.Countdown -> Count(hud.value.count, Modifier.align(Alignment.Center))
            RunPhase.Paused -> Scrim(Brush.verticalGradient(listOf(SCRIM, SCRIM))) {
                Panel(Modifier.align(Alignment.Center)) {
                    Text(stringResource(R.string.twin_run_paused), style = arcade(26.sp), color = MaterialTheme.colorScheme.primary)
                    ArcadeButton(stringResource(R.string.twin_run_resume), filled = true) { session.send(RunInput.Tap) }
                    ArcadeButton(stringResource(R.string.twin_run_retry), filled = false) {
                        music?.stop()
                        session.send(RunInput.Restart)
                    }
                    ArcadeButton(stringResource(R.string.twin_run_quit), filled = false) { exit() }
                }
            }
            RunPhase.Crashed -> ended?.let { run ->
                // The fallen runner lies in the lower third; the scrim clears before it.
                Scrim(Brush.verticalGradient(0f to SCRIM, 0.62f to SCRIM, 0.85f to Color.Transparent)) {
                    Death(run, bestBefore, scores, board, report, { session.send(RunInput.Restart) }, exit)
                }
            }
            RunPhase.Intro, RunPhase.Running -> Unit
        }
    }
}

/** A swipe steers, jumps or slides; it is read once, as soon as it has gone [SWIPE]. */
private fun Modifier.swipes(session: RunSession) = pointerInput(session) {
    val slop = SWIPE.toPx()
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        var moved = Offset.Zero
        var swiped = false
        while (true) {
            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (!c.pressed) break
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
}

@Composable
private fun Hud(hud: State<RunFrame>, best: Int, live: Boolean, onPause: () -> Unit, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
        val pause = stringResource(R.string.twin_run_pause)
        Plate(
            Modifier.align(Alignment.TopStart).size(44.dp)
                .clickable(enabled = live, onClickLabel = pause, role = Role.Button, onClick = onPause),
        ) {
            Canvas(Modifier.size(16.dp)) {
                val w = size.width * 0.3f
                drawRect(cs.primary, Offset.Zero, size.copy(width = w))
                drawRect(cs.primary, Offset(size.width - w, 0f), size.copy(width = w))
            }
        }
        Column(Modifier.align(Alignment.TopCenter), horizontalAlignment = Alignment.CenterHorizontally) {
            Plate(Modifier.widthIn(min = 132.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Score({ hud.value.score }, arcade(34.sp, glow = cs.primary), cs.onSurface)
                    if (best > 0) {
                        Text(stringResource(R.string.twin_run_best, best), style = arcade(11.sp, FontWeight.Medium), color = cs.primary)
                    }
                }
            }
            StageTag(hud)
        }
        Plate(Modifier.align(Alignment.TopEnd).heightIn(min = 44.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.size(16.dp)) { drawPath(hexagon(size.minDimension / 2f, center), cs.tertiary, style = Stroke(size.minDimension * 0.2f)) }
                Score({ hud.value.pickups }, arcade(16.sp), cs.onSurface)
            }
        }
    }
}

/** The frame's cost, re-read four times a second; abbreviations, so nothing here is translated. */
@Composable
private fun Stats(session: RunSession, modifier: Modifier) {
    val meter by produceState<RunMeter?>(null, session) {
        while (true) {
            value = session.meter
            delay(250)
        }
    }
    val m = meter ?: return
    val s = m.last
    val text = String.format(
        Locale.ROOT,
        "FPS %.0f  %.1f ms  MAX %.1f\nCPU %.2f + %.2f ms\nDRAWS %d  TRIS %d\nINST %d  SPARKS %d",
        m.fps, m.frameMs, m.worstMs, s.stepUs / 1000f, s.drawUs / 1000f, s.draws, s.triangles, s.instances, s.sparks,
    )
    val cs = MaterialTheme.colorScheme
    Text(
        text,
        modifier.background(cs.surface.copy(alpha = 0.6f)).padding(horizontal = 6.dp, vertical = 3.dp),
        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 13.sp),
        color = cs.onSurface,
    )
}

@Composable
private fun Score(value: () -> Int, style: TextStyle, color: Color) {
    Text(value().toString(), style = style, color = color, maxLines = 1)
}

/** Names the stage as the run enters it, then gets out of the way. */
@Composable
private fun StageTag(hud: State<RunFrame>) {
    val stage by remember { derivedStateOf { hud.value.stage } }
    val shown = remember { Animatable(0f) }
    LaunchedEffect(stage) {
        shown.snapTo(1f)
        delay(2200)
        shown.animateTo(0f, tween(600))
    }
    val label = when (stage) {
        RunStage.Vessel -> R.string.twin_run_stage_vessel
        RunStage.Heart -> R.string.twin_run_stage_heart
        RunStage.Brain -> R.string.twin_run_stage_brain
    }
    Plate(Modifier.padding(top = 8.dp).graphicsLayer { alpha = shown.value }) {
        Text(stringResource(label), style = arcade(13.sp), color = MaterialTheme.colorScheme.tertiary)
    }
}

/** Each number lands large and settles, so the count reads as a beat. */
@Composable
private fun Count(count: Int, modifier: Modifier) = key(count) {
    val size = remember { Animatable(2.2f) }
    LaunchedEffect(Unit) { size.animateTo(1f, tween(220)) }
    val cs = MaterialTheme.colorScheme
    Text(count.toString(), modifier.scale(size.value), style = arcade(96.sp, glow = cs.tertiary), color = cs.onSurface)
}

@Composable
private fun Death(
    run: RunScore,
    bestBefore: Int,
    scores: List<RunScore>,
    board: RunBoard,
    onScore: (RunScore) -> Unit,
    onRetry: () -> Unit,
    onQuit: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    // Held back for the fall, and for as long as the run refuses a restart.
    var open by remember(run.atMs) { mutableStateOf(false) }
    LaunchedEffect(run.atMs) {
        delay(DEATH_DELAY_MS)
        open = true
    }
    if (!open) return
    var global by remember(run.atMs) { mutableStateOf<List<RunScore>?>(null) }
    LaunchedEffect(run.atMs) { global = runCatching { board.top() }.getOrNull() }
    var worldwide by remember(run.atMs) { mutableStateOf(false) }
    var name by remember(run.atMs) { mutableStateOf(run.name) }
    Box(Modifier.fillMaxSize().padding(top = 40.dp, bottom = 96.dp), contentAlignment = Alignment.TopCenter) {
        Panel {
            Text(stringResource(R.string.twin_run_over), style = arcade(24.sp, glow = cs.error), color = cs.error)
            var target by remember { mutableIntStateOf(0) }
            LaunchedEffect(Unit) { target = run.score }
            val counted by animateIntAsState(target, tween(700), label = "score")
            Text(counted.toString(), style = arcade(46.sp, glow = cs.primary), color = cs.onSurface)
            if (run.score > bestBefore) {
                val pulse by rememberInfiniteTransition(label = "best").animateFloat(
                    0.45f, 1f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "best",
                )
                Text(stringResource(R.string.twin_run_new_best), Modifier.alpha(pulse), style = arcade(14.sp), color = cs.tertiary)
            }
            val far = global
            if (far != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ArcadeButton(stringResource(R.string.twin_run_local), filled = !worldwide, Modifier.weight(1f)) { worldwide = false }
                    ArcadeButton(stringResource(R.string.twin_run_global), filled = worldwide, Modifier.weight(1f)) { worldwide = true }
                }
            }
            val rows = if (worldwide && far != null) far else scores
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                rows.forEachIndexed { i, row -> BoardRow(i + 1, row, mine = !worldwide && row.atMs == run.atMs) }
            }
            if (scores.any { it.atMs == run.atMs }) {
                Initials(name) {
                    name = it
                    onScore(run.copy(name = it))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ArcadeButton(stringResource(R.string.twin_run_retry), filled = true, Modifier.weight(1f), onRetry)
                ArcadeButton(stringResource(R.string.twin_run_quit), filled = false, Modifier.weight(1f), onQuit)
            }
        }
    }
}

@Composable
private fun BoardRow(rank: Int, row: RunScore, mine: Boolean) {
    val cs = MaterialTheme.colorScheme
    val color = if (mine) cs.primary else cs.onSurface
    val style = arcade(14.sp, if (mine) FontWeight.Bold else FontWeight.Medium)
    Row(
        Modifier.fillMaxWidth().background(if (mine) cs.primary.copy(alpha = 0.16f) else Color.Transparent)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(rank.toString(), Modifier.width(30.dp), style = style, color = cs.onSurfaceVariant)
        Text(row.name, Modifier.weight(1f), style = style, color = color)
        Text(row.score.toString(), style = style, color = color, textAlign = TextAlign.End)
    }
}

/** The run's three letters, each stepped through the alphabet by the arrows on it. */
@Composable
private fun Initials(name: String, onName: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberPolyphemusHaptics()
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (i in 0 until RUN_NAME_LENGTH) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                for (by in intArrayOf(1, 0, -1)) {
                    if (by == 0) {
                        Text(name[i].toString(), style = arcade(26.sp, glow = cs.primary), color = cs.onSurface)
                        continue
                    }
                    Canvas(
                        Modifier.size(48.dp, 30.dp).clickable(role = Role.Button) {
                            haptics.perform(HapticEvent.ScrubTick)
                            onName(name.replaceRange(i, i + 1, ('A' + (name[i] - 'A' + by + 26) % 26).toString()))
                        },
                    ) {
                        val (tip, base) = if (by > 0) size.height * 0.3f to size.height * 0.7f else size.height * 0.7f to size.height * 0.3f
                        val arrow = Path().apply {
                            moveTo(size.width * 0.5f, tip)
                            lineTo(size.width * 0.68f, base)
                            lineTo(size.width * 0.32f, base)
                            close()
                        }
                        drawPath(arrow, cs.primary)
                    }
                }
            }
        }
    }
}

/** Takes every touch, so nothing under a menu is steered or pressed. */
@Composable
private fun Scrim(brush: Brush, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(350)) }
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.background(brush)
            .pointerInput(Unit) { detectTapGestures { } },
        content = content,
    )
}

@Composable
private fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(260)) }
    Column(
        modifier
            .graphicsLayer {
                alpha = enter.value
                scaleX = 0.92f + 0.08f * enter.value
                scaleY = scaleX
            }
            .fillMaxWidth(0.86f)
            .widthIn(max = 360.dp)
            .clip(PANEL)
            .background(cs.surface.copy(alpha = 0.9f))
            .border(1.5.dp, cs.primary, PANEL)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** The dark tile every HUD reading sits on, so it holds against any stage behind it. */
@Composable
private fun Plate(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier
            .clip(PLATE)
            .background(cs.surface.copy(alpha = 0.78f))
            .border(1.dp, cs.primary.copy(alpha = 0.7f), PLATE)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun ArcadeButton(label: String, filled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberPolyphemusHaptics()
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(PLATE)
            .background(if (filled) cs.primary else cs.primary.copy(alpha = 0.1f))
            .border(1.5.dp, cs.primary, PLATE)
            .clickable(role = Role.Button) {
                haptics.perform(HapticEvent.Tap)
                onClick()
            }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = arcade(15.sp), color = if (filled) cs.onPrimary else cs.primary, maxLines = 1)
    }
}

private fun arcade(size: TextUnit, weight: FontWeight = FontWeight.Bold, glow: Color? = null) = TextStyle(
    fontFamily = OrbitronFamily,
    fontWeight = weight,
    fontSize = size,
    letterSpacing = 0.06.em,
    fontFeatureSettings = "tnum",
    shadow = glow?.let { Shadow(it.copy(alpha = 0.9f), Offset.Zero, 18f) },
)

private fun hexagon(r: Float, centre: Offset) = Path().apply {
    for (i in 0 until 6) {
        val a = PI / 3 * i + PI / 6
        val (x, y) = centre.x + r * cos(a).toFloat() to centre.y + r * sin(a).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

private val SWIPE = 18.dp
private val SCRIM = Color.Black.copy(alpha = 0.62f)
private val PLATE = CutCornerShape(topStart = 9.dp, bottomEnd = 9.dp)
private val PANEL = CutCornerShape(topStart = 18.dp, bottomEnd = 18.dp)

/** Past the fall, and past the run's own lock on a restart. */
private const val DEATH_DELAY_MS = 700L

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
