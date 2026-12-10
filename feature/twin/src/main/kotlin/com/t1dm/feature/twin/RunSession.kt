package com.t1dm.feature.twin

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.t1dm.core.common.RunWorld
import com.t1dm.core.model.RunEvent
import com.t1dm.core.model.RunFrame
import com.t1dm.core.model.RunInput
import com.t1dm.core.model.RunPhase
import com.t1dm.core.model.RunSound
import com.t1dm.core.model.RunSpec
import com.t1dm.core.model.RunStage
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.pow

/** What the UI gives the GL thread to begin a run; [started] answers there, null on failure. */
internal class RunStart(
    val body: ByteArray,
    val anim: ByteArray,
    val accent: FloatArray,
    val open: (RunSpec) -> RunWorld,
    val started: (RunSession?) -> Unit,
)

/** One run: the GL thread steps and draws [world]; the UI reads [frame] and drains [events]. */
internal class RunSession(val world: RunWorld) {
    @Volatile var frame = RunFrame(RunPhase.Intro, 0, 0, 0, RunStage.Vessel, 1f, emptyList())
        private set
    val events = ConcurrentLinkedQueue<RunEvent>()

    /** Set by the GL thread when the Rust side refused a frame; the UI then ends the run. */
    @Volatile var dead = false

    /** Above 0 while the panel still draws beneath the game; GL thread only. */
    var panel = 1f
        private set

    /** Any thread; an input to a world already closed is dropped. */
    fun send(input: RunInput) {
        runCatching { world.input(input) }
    }

    /** GL thread. Throws what the Rust side refuses. */
    fun draw(dtS: Float) {
        val f = world.frame(dtS)
        panel = f.panel
        if (f.events.isNotEmpty()) events += f.events
        frame = f
    }
}

/** Starts a run after [TAPS] taps on the heart and ends it; main thread only. */
@Stable
class TwinRunController internal constructor(
    private val context: Context,
    private val open: (RunSpec) -> RunWorld,
) {
    internal var session by mutableStateOf<RunSession?>(null)
        private set
    private val main = Handler(Looper.getMainLooper())
    private var view: TwinTextureView? = null
    private var taps = 0
    private var lastTapMs = 0L
    private var starting = false

    internal fun attach(v: TwinTextureView) {
        view = v
    }

    internal fun detach(v: TwinTextureView) {
        if (view !== v) return
        stop()
        view = null
    }

    /** True if this tap counted towards a run. */
    internal fun tap(onHeart: Boolean, nowMs: Long, accent: FloatArray): Boolean {
        if (!onHeart || session != null || starting) {
            taps = 0
            return false
        }
        taps = if (nowMs - lastTapMs <= TAP_GAP_MS) taps + 1 else 1
        lastTapMs = nowMs
        if (taps >= TAPS) {
            taps = 0
            start(accent)
        }
        return true
    }

    private fun start(accent: FloatArray) {
        val v = view ?: return
        val body = context.assets.open("twin_body.bin").use { it.readBytes() }
        val anim = context.assets.open("twin_anim.bin").use { it.readBytes() }
        starting = true
        v.renderer.requestRun(
            RunStart(body, anim, accent, open) { s ->
                main.post {
                    // A stop, or the view going, may have come while the GL thread built the world.
                    if (starting && view === v) session = s else if (s != null) v.renderer.stopRun()
                    starting = false
                }
            },
        )
        v.kick()
    }

    internal fun stop() {
        view?.renderer?.stopRun()
        session = null
        starting = false
        view?.kick()
    }

    private companion object {
        const val TAPS = 5
        const val TAP_GAP_MS = 900L
    }
}

/** Plays the runner's effects as game audio on the media stream, on a thread of its own. */
internal class RunSoundPlayer(sound: (RunEvent) -> RunSound) {
    // An AudioTrack call can block for milliseconds; on the main thread that is a dropped frame.
    private val thread = HandlerThread("run-sound").apply { start() }
    private val worker = Handler(thread.looper)
    private val tracks = HashMap<RunEvent, AudioTrack>()
    private val rates = HashMap<RunEvent, Int>()
    private var streak = 0
    private var lastPickupNs = 0L

    init {
        worker.post { build(sound) }
    }

    private fun build(sound: (RunEvent) -> RunSound) {
        runCatching {
            for (e in RunEvent.entries) {
                val s = sound(e)
                val track = AudioTrack(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(s.rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                    s.pcm.size,
                    AudioTrack.MODE_STATIC,
                    AudioManager.AUDIO_SESSION_ID_GENERATE,
                )
                track.write(s.pcm, 0, s.pcm.size)
                tracks[e] = track
                rates[e] = s.rate
            }
        }.onFailure { Log.e("RunSound", "no game audio", it) }
    }

    /** Pickups taken in quick succession climb a semitone each, up to an octave. */
    fun play(e: RunEvent) {
        val now = System.nanoTime()
        worker.post {
            val track = tracks[e] ?: return@post
            var rate = rates[e] ?: return@post
            if (e == RunEvent.Pickup) {
                streak = if (now - lastPickupNs < STREAK_NS) minOf(streak + 1, 12) else 0
                lastPickupNs = now
                rate = (rate * 2f.pow(streak / 12f)).toInt()
            }
            runCatching {
                track.stop()
                track.reloadStaticData()
                track.setPlaybackRate(rate)
                track.play()
            }
        }
    }

    fun release() {
        worker.post {
            tracks.values.forEach { runCatching { it.release() } }
            tracks.clear()
        }
        thread.quitSafely()
    }

    private companion object {
        const val STREAK_NS = 600_000_000L
    }
}
