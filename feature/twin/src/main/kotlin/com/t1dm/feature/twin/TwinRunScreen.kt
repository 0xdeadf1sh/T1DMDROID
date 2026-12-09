package com.t1dm.feature.twin

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.view.Choreographer
import android.view.TextureView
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.t1dm.core.design.HapticEvent
import com.t1dm.core.design.LocalT1dmSemantics
import com.t1dm.core.design.rememberT1dmHaptics
import com.t1dm.core.model.TwinScan
import kotlin.math.abs
import kotlin.math.max

/** The twin as an endless runner: swipes change lane, jump and slide; a tap resumes and retries. */
@Composable
fun TwinRunScreen(
    latest: TwinScan?,
    overrides: Map<String, Double>,
    best: Int,
    onBest: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val body = remember { loadBody(context) }
    val renderer = remember { RunRenderer(body, loadAnim(context), System.nanoTime()) }
    val sound = remember { RunSound() }
    DisposableEffect(sound) { onDispose { sound.release() } }
    val view = remember { RunTextureView(context, renderer) }
    val cs = MaterialTheme.colorScheme
    renderer.colors = TwinColors(LocalT1dmSemantics.current.background.rgb(), cs.primary.rgb(), cs.secondary.rgb())
    renderer.accent = cs.tertiary.rgb()
    val scan = effectiveScan(latest, overrides, emptyMap())
    LaunchedEffect(scan?.id, scan?.outputs) { renderer.show(TwinMorphs.weights(scan, body)) }

    var hud by remember { mutableStateOf(renderer.hud) }
    val haptics = rememberT1dmHaptics()
    LaunchedEffect(renderer) {
        while (true) {
            withFrameNanos { }
            val h = renderer.hud
            if (h != hud) hud = h
            while (true) {
                val e = renderer.events.poll() ?: break
                sound.play(e)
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
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> view.resume()
                Lifecycle.Event.ON_PAUSE -> {
                    renderer.inputs += RunInput.Pause
                    view.pause()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.resume()
        onDispose {
            lifecycle.removeObserver(observer)
            view.pause()
        }
    }

    Box(modifier.fillMaxSize()) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        Box(
            Modifier
                .fillMaxSize()
                .systemGestureExclusion()
                .pointerInput(renderer) {
                    val slop = SWIPE.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        var moved = Offset.Zero
                        var swiped = false
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) {
                                if (!swiped) renderer.inputs += RunInput.Tap
                                break
                            }
                            moved += c.positionChange()
                            c.consume()
                            if (swiped || max(abs(moved.x), abs(moved.y)) < slop) continue
                            swiped = true
                            renderer.inputs += when {
                                abs(moved.x) > abs(moved.y) -> if (moved.x > 0f) RunInput.Right else RunInput.Left
                                moved.y < 0f -> RunInput.Jump
                                else -> RunInput.Slide
                            }
                        }
                    }
                },
        )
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
                LaunchedEffect(Unit) { size.animateTo(1f, tween(220)) }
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

private val SWIPE = 20.dp

private fun Color.rgb() = floatArrayOf(red, green, blue)

/** Drives [renderer] at ≤60 fps on its own GL thread while resumed. */
@SuppressLint("ViewConstructor")
internal class RunTextureView(context: Context, private val renderer: RunRenderer) :
    TextureView(context), TextureView.SurfaceTextureListener {
    private var gl: GlThread? = null
    private var running = false
    private var lastFrameNs = 0L

    private val tick = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (frameTimeNanos - lastFrameNs >= FRAME_NS) {
                lastFrameNs = frameTimeNanos
                gl?.requestRender()
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        surfaceTextureListener = this
    }

    fun resume() {
        if (running) return
        running = true
        Choreographer.getInstance().postFrameCallback(tick)
    }

    fun pause() {
        running = false
        Choreographer.getInstance().removeFrameCallback(tick)
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
        gl = GlThread(st, w, h, renderer).also { it.start() }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
        gl?.resize(w, h)
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        gl?.quitAndJoin()
        gl = null
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    private companion object {
        const val FRAME_NS = 15_000_000L
    }
}
