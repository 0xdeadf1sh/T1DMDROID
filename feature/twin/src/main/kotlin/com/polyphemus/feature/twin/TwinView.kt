package com.polyphemus.feature.twin

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.TextureView
import android.view.ViewConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.resolveAsTypeface
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.os.SystemClock
import com.polyphemus.core.design.HapticEvent
import com.polyphemus.core.design.LocalAnimationsEnabled
import com.polyphemus.core.design.rememberPolyphemusHaptics
import com.polyphemus.core.design.LocalPolyphemusFonts
import com.polyphemus.core.design.LocalPolyphemusSemantics
import com.polyphemus.core.model.SensorPlacement
import com.polyphemus.core.model.TwinScan
import kotlinx.coroutines.delay
import kotlin.math.hypot

/** The 3D twin; a new [scan] eases the body to its shape. */
@Composable
fun TwinView(
    scan: TwinScan?,
    modifier: Modifier = Modifier,
    sensors: List<TwinSensor> = emptyList(),
    staleAfterMs: Long = Long.MAX_VALUE,
    /** Non-null: a tap on the skin answers with a placement whose sensorId is blank. */
    onPlace: ((SensorPlacement) -> Unit)? = null,
    /** Non-null: taps on the heart are counted towards a run, which then draws in this view. */
    run: TwinRunController? = null,
) {
    val context = LocalContext.current
    val body = remember { loadBody(context) }
    val palette = LocalPolyphemusSemantics.current
    val cs = MaterialTheme.colorScheme
    val animate = LocalAnimationsEnabled.current
    val view = remember { TwinTextureView(context, body) }
    view.renderer.colors = TwinColors(palette.background.rgb(), cs.primary.rgb(), cs.secondary.rgb())
    view.animate = animate
    view.renderer.animate = animate
    val face by LocalFontFamilyResolver.current.resolveAsTypeface(LocalPolyphemusFonts.current.mono)
    view.renderer.labelTypeface = face
    val place by rememberUpdatedState(onPlace)
    val placing = onPlace != null
    val haptics = rememberPolyphemusHaptics()
    val accent = cs.tertiary.rgb()
    LaunchedEffect(placing, run) {
        val main = Handler(Looper.getMainLooper())
        view.renderer.onPick = if (!placing) null else { hit ->
            main.post { place?.invoke(SensorPlacement("", body.topologyHash, hit.tri, hit.u, hit.v)) }
        }
        view.onTap = when {
            placing -> { x, y ->
                view.renderer.requestPick(2f * x / view.width - 1f, 1f - 2f * y / view.height)
                view.kick()
            }
            run != null -> { x, y ->
                val h = view.renderer.heartNdc
                val dx = (2f * x / view.width - 1f - (h?.get(0) ?: 0f)) * view.width / view.height
                val dy = 1f - 2f * y / view.height - (h?.get(1) ?: 0f)
                val on = h != null && hypot(dx, dy) <= h[2]
                if (on) {
                    view.renderer.pulse()
                    view.kick()
                }
                if (run.tap(on, SystemClock.uptimeMillis(), accent)) haptics.perform(HapticEvent.ScrubTick)
            }
            else -> null
        }
    }
    DisposableEffect(run) {
        run?.attach(view)
        onDispose { run?.detach(view) }
    }
    val playing = run?.session != null
    view.playing = playing
    LaunchedEffect(sensors, staleAfterMs) {
        val placed = sensors.filter { s -> s.placement?.let { TwinPick.valid(it, body) } == true }
        while (true) {
            val now = System.currentTimeMillis()
            view.renderer.sensors = placed.map { s ->
                val p = s.placement!!
                val glow = TwinSignal.glowAt(s.rssiDbm, s.lastReadingMs, now, staleAfterMs)
                SensorDraw(p.tri, p.u, p.v, glow ?: -1f, s.focus, s.label, s.serial)
            }
            view.kick()
            delay(GLOW_TICK_MS)
        }
    }

    LaunchedEffect(scan?.id, scan?.outputs) {
        view.renderer.show(TwinMorphs.weights(scan, body))
        view.kick()
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> view.resume()
                Lifecycle.Event.ON_PAUSE -> view.pause()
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
    AndroidView(factory = { view }, modifier = modifier)
}

/** Re-judges staleness while no new reading arrives. */
private const val GLOW_TICK_MS = 10_000L

private fun Color.rgb() = floatArrayOf(red, green, blue)

@Volatile private var cachedBody: TwinBody? = null

internal fun loadBody(context: Context): TwinBody =
    cachedBody ?: TwinBody.parse(context.assets.open("twin_body.bin").use { it.readBytes() }).also { cachedBody = it }

@Volatile private var cachedOrgans: Map<String, TwinOrgan>? = null

/** Empty if the asset is missing or bad: the twin still draws, without organs. */
private fun loadOrgans(context: Context): Map<String, TwinOrgan> = cachedOrgans ?: runCatching {
    TwinOrgan.parse(context.assets.open("twin_organs.bin").use { it.readBytes() })
}.onFailure { Log.e("TwinView", "organs", it) }.getOrDefault(emptyMap()).also { cachedOrgans = it }

@Volatile private var cachedSystems: List<TwinSystem>? = null

/** Empty if the asset is missing or bad: the twin still draws, without vessels or nerves. */
private fun loadSystems(context: Context): List<TwinSystem> = cachedSystems ?: runCatching {
    TwinSystem.parse(context.assets.open("twin_systems.bin").use { it.readBytes() })
}.onFailure { Log.e("TwinView", "systems", it) }.getOrDefault(emptyList()).also { cachedSystems = it }

/** One renderer outlives the views, so its shape and camera carry over; GL rebuilds per surface. */
private object SharedTwinRenderer {
    private var instance: TwinRenderer? = null
    private var owner: Any? = null

    /** A second live view, as in a nav cross-fade, gets its own: one renderer, one GL thread. */
    @Synchronized
    fun acquire(by: Any, make: () -> TwinRenderer): TwinRenderer {
        if (owner != null) return make()
        owner = by
        return instance ?: make().also { instance = it }
    }

    @Synchronized
    fun release(by: Any) {
        if (owner === by) owner = null
    }
}

/** TextureView, not SurfaceView: it composites in-window, so Compose draws over and under it. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
internal class TwinTextureView(context: Context, body: TwinBody) : TextureView(context),
    TextureView.SurfaceTextureListener {
    val renderer = SharedTwinRenderer.acquire(this) { TwinRenderer(body, loadOrgans(context), loadSystems(context)) }
    var animate = true

    /** A run owns the view: touches go to its overlay, and the frame clock never stops. */
    var playing = false
        set(v) {
            if (field == v) return
            field = v
            kick()
        }
    var onTap: ((x: Float, y: Float) -> Unit)? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var downMs = 0L
    private var multi = false
    private var gl: GlThread? = null
    private var running = false
    private var lastFrameNs = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var activeId = MotionEvent.INVALID_POINTER_ID

    /** ≤60 fps from the frame clock, never the panel's full 120 Hz. */
    private val tick = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            // A run draws on every vsync and never idles; the panel keeps to 60 fps.
            val game = playing || renderer.run != null
            if (frameTimeNanos - lastFrameNs >= if (game) GAME_FRAME_NS else FRAME_NS) {
                lastFrameNs = frameTimeNanos
                gl?.requestRender()
            }
            if (animate || game) Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            renderer.zoomTarget = (renderer.zoomTarget / d.scaleFactor).coerceIn(ZOOM_IN_LIMIT, 2.2f)
            return true
        }
    })

    init {
        surfaceTextureListener = this
    }

    fun resume() {
        if (running) return
        running = true
        kick()
    }

    fun pause() {
        running = false
        Choreographer.getInstance().removeFrameCallback(tick)
    }

    fun kick() {
        if (!running) return
        Choreographer.getInstance().removeFrameCallback(tick)
        Choreographer.getInstance().postFrameCallback(tick)
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
        gl = GlThread(st, w, h, renderer).also { it.start() }
        kick()
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
        gl?.resize(w, h)
        kick()
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        gl?.quitAndJoin()
        gl = null
        SharedTwinRenderer.release(this)
        return true
    }

    // The surface, if any, is destroyed after this returns; without one, nothing else releases.
    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (gl == null) SharedTwinRenderer.release(this)
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scale.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                track(e, 0)
                downX = e.x
                downY = e.y
                downMs = e.eventTime
                multi = false
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> multi = true
            // The finger that stays down takes over; its stale delta was what snapped the view.
            MotionEvent.ACTION_POINTER_UP -> track(e, if (e.actionIndex == 0) 1 else 0)
            MotionEvent.ACTION_MOVE -> if (!scale.isInProgress && e.pointerCount == 1) {
                val i = e.findPointerIndex(activeId)
                if (i >= 0) {
                    val dYaw = (e.getX(i) - lastX) / width * 4f
                    renderer.yawTarget -= dYaw
                    renderer.pitchTarget = (renderer.pitchTarget + (e.getY(i) - lastY) / height * 2f)
                        .coerceIn(-0.2f, 0.9f)
                    lastX = e.getX(i)
                    lastY = e.getY(i)
                }
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val still = hypot(e.x - downX, e.y - downY) < slop && e.eventTime - downMs < TAP_MS
                if (!multi && still) onTap?.invoke(e.x, e.y)
            }
            MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        renderer.lastTouchNs = System.nanoTime()
        kick()
        return true
    }

    private fun track(e: MotionEvent, index: Int) {
        activeId = e.getPointerId(index)
        lastX = e.getX(index)
        lastY = e.getY(index)
    }

    private companion object {
        const val FRAME_NS = 15_000_000L
        const val GAME_FRAME_NS = 7_000_000L
        const val TAP_MS = 300L
    }
}

/** Owns the EGL context; draws one frame per [requestRender], idles otherwise. */
internal class GlThread(
    private val st: SurfaceTexture,
    private var w: Int,
    private var h: Int,
    private val renderer: GLSurfaceView.Renderer,
) : Thread("twin-gl") {
    private val lock = Object()
    private var pending = true
    private var resized = false
    private var quit = false

    fun requestRender() = synchronized(lock) {
        pending = true
        lock.notifyAll()
    }

    fun resize(width: Int, height: Int) = synchronized(lock) {
        w = width
        h = height
        resized = true
        pending = true
        lock.notifyAll()
    }

    fun quitAndJoin() {
        synchronized(lock) {
            quit = true
            lock.notifyAll()
        }
        join(1_000)
    }

    override fun run() {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
        var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        try {
            val v = IntArray(2)
            check(EGL14.eglInitialize(display, v, 0, v, 1)) { "eglInitialize" }
            val config = chooseConfig(display)
            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
            ctx = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            check(ctx != EGL14.EGL_NO_CONTEXT) { "eglCreateContext" }
            surface = EGL14.eglCreateWindowSurface(display, config, st, intArrayOf(EGL14.EGL_NONE), 0)
            check(surface != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface" }
            check(EGL14.eglMakeCurrent(display, surface, surface, ctx)) { "eglMakeCurrent" }
            renderer.onSurfaceCreated(null, null)
            renderer.onSurfaceChanged(null, w, h)
            while (true) {
                var resize = false
                var width = 0
                var height = 0
                synchronized(lock) {
                    while (!pending && !quit) lock.wait()
                    if (quit) return
                    pending = false
                    if (resized) {
                        resized = false
                        resize = true
                        width = w
                        height = h
                    }
                }
                if (resize) renderer.onSurfaceChanged(null, width, height)
                renderer.onDrawFrame(null)
                EGL14.eglSwapBuffers(display, surface)
            }
        } catch (e: Exception) {
            Log.e("TwinGl", "twin GL thread stopped", e)
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, ctx)
        }
    }

    private fun chooseConfig(display: EGLDisplay): EGLConfig {
        val attribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 24,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, n, 0) && n[0] > 0) { "eglChooseConfig" }
        return configs[0]!!
    }

    private companion object {
        const val EGL_OPENGL_ES3_BIT = 0x40
    }
}
