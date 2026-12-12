package com.polyphemus.feature.twin

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.polyphemus.core.common.RunWorld
import com.polyphemus.core.model.RunEvent
import com.polyphemus.core.model.RunFrame
import com.polyphemus.core.model.RunInput
import com.polyphemus.core.model.RunPhase
import com.polyphemus.core.model.RunSound
import com.polyphemus.core.model.RunSpec
import com.polyphemus.core.model.RunStage
import com.polyphemus.core.model.RunStats
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

    /** Set by the UI to have the GL thread publish [meter]. */
    @Volatile var metered = false

    @Volatile var meter: RunMeter? = null
        private set
    private var meterNs = 0L
    private var lastNs = 0L
    private var frames = 0
    private var worstNs = 0L

    /** Where the listener is in the song (s), negative while none plays; read on the GL thread. */
    @Volatile var songS: () -> Float = NO_SONG

    /** GL thread. Throws what the Rust side refuses. */
    fun draw(dtS: Float) {
        val f = world.frame(dtS, songS())
        panel = f.panel
        if (f.events.isNotEmpty()) events += f.events
        frame = f
        if (metered) measure() else lastNs = 0L
    }

    private fun measure() {
        val now = System.nanoTime()
        if (lastNs == 0L) {
            meterNs = now
            frames = 0
            worstNs = 0L
        } else {
            frames++
            worstNs = maxOf(worstNs, now - lastNs)
        }
        lastNs = now
        val span = now - meterNs
        if (span < METER_NS || frames == 0) return
        meter = RunMeter(frames * 1e9f / span, span / 1e6f / frames, worstNs / 1e6f, world.stats())
        meterNs = now
        frames = 0
        worstNs = 0L
    }

    companion object {
        private const val METER_NS = 500_000_000L
        val NO_SONG: () -> Float = { -1f }
    }
}

/** Half a second of frames: their rate, mean and worst interval, and the last one's cost. */
internal class RunMeter(val fps: Float, val frameMs: Float, val worstMs: Float, val last: RunStats)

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

/** Loops the stage's song on the media stream, mixing two while one gives way to the next. */
internal class RunMusic(private val song: (RunStage) -> RunSound) {
    private val lock = Object()
    private var playing = false
    private var stage = 0
    private var rewind = false
    private var quit = false

    /** The frame the listener heard at [atNs], counted from the song's top; null while silent. */
    private class Heard(val frame: Long, val atNs: Long, val rate: Int, val length: Int)

    @Volatile private var heard: Heard? = null

    /** Where the listener is in the loop (s), negative while silent; any thread. */
    fun positionS(): Float {
        val h = heard ?: return -1f
        val frame = h.frame + (System.nanoTime() - h.atNs) * h.rate / 1_000_000_000L
        return Math.floorMod(frame, h.length.toLong()) / h.rate.toFloat()
    }

    init {
        Thread({ runCatching { run() }.onFailure { Log.e("RunSound", "no game music", it) } }, "run-music").start()
    }

    /** Resumes where it paused; a new [stage] fades in at the same place in the loop. */
    fun play(stage: RunStage) = synchronized(lock) {
        this.stage = stage.ordinal
        playing = true
        lock.notifyAll()
    }

    fun pause() = synchronized(lock) { playing = false }

    /** Silent at once; the next [play] starts from the top. */
    fun stop() = synchronized(lock) {
        playing = false
        rewind = true
        lock.notifyAll()
    }

    fun release() = synchronized(lock) {
        quit = true
        lock.notifyAll()
    }

    private fun gone() = synchronized(lock) { quit }

    private fun run() {
        var rate = 0
        val songs = RunStage.entries.map { s ->
            if (gone()) return
            val sound = song(s)
            rate = sound.rate
            ShortArray(sound.pcm.size / 2).also {
                ByteBuffer.wrap(sound.pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)
            }
        }
        val length = songs.minOf { it.size }
        val floor = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build(),
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build(),
            maxOf(floor, BLOCK * 4),
            AudioTrack.MODE_STREAM,
            AudioManager.AUDIO_SESSION_ID_GENERATE,
        )
        try {
            track.setVolume(VOLUME)
            mix(track, songs, length, rate)
        } finally {
            heard = null
            track.release()
        }
    }

    /** The mixer's head runs ahead of the speaker; the track's timestamp says by how much. */
    private fun listen(track: AudioTrack, stamp: AudioTimestamp, rate: Int, length: Int) {
        val now = System.nanoTime()
        val head = track.playbackHeadPosition.toLong() and 0xFFFF_FFFFL
        val timed = track.getTimestamp(stamp)
        val at = stamp.framePosition + (now - stamp.nanoTime) * rate / 1_000_000_000L
        // A timestamp from before a pause or a rewind places the listener outside this window.
        heard = if (timed && at in head - rate / 2..head + rate / 50) {
            Heard(stamp.framePosition, stamp.nanoTime, rate, length)
        } else {
            Heard(head - rate * LATENCY_MS / 1000, now, rate, length)
        }
    }

    private fun mix(track: AudioTrack, songs: List<ShortArray>, length: Int, rate: Int) {
        val fadeStep = 1f / (FADE_S * rate)
        val stamp = AudioTimestamp()
        val block = ShortArray(BLOCK)
        var at = 0
        var from = -1
        var to = -1
        var fade = 1f
        var started = false
        while (true) {
            var on: Boolean
            var want: Int
            var top: Boolean
            synchronized(lock) {
                if (!quit && !playing && !rewind && !started) lock.wait()
                on = playing && !quit
                want = stage
                top = rewind
                rewind = false
            }
            if (gone()) return
            // An AudioTrack call can block, so none is made under the lock a touch waits on.
            if (!on || top) heard = null
            if (started && (!on || top)) {
                track.pause()
                started = false
            }
            if (top) {
                track.flush()
                at = 0
                to = -1
            }
            if (!on) continue
            if (to < 0) {
                from = want
                to = want
                fade = 1f
            } else if (want != to) {
                from = to
                to = want
                fade = 0f
            }
            val (a, b) = songs[from] to songs[to]
            for (i in 0 until BLOCK) {
                block[i] = if (fade >= 1f) b[at] else (a[at] + (b[at] - a[at]) * fade).toInt().toShort()
                fade += fadeStep
                if (++at == length) at = 0
            }
            if (!started) {
                track.play()
                started = true
            }
            track.write(block, 0, BLOCK)
            listen(track, stamp, rate, length)
        }
    }

    private companion object {
        const val BLOCK = 1024
        const val FADE_S = 1.5f

        /** Assumed from the mixer to the speaker until the track reports a timestamp. */
        const val LATENCY_MS = 40

        /** Under the effects, which play at full level. */
        const val VOLUME = 0.55f
    }
}
