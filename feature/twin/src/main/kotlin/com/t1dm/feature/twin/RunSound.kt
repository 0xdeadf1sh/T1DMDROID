package com.t1dm.feature.twin

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** The runner's effects, synthesised rather than sampled: mono 16-bit PCM at [RATE]. */
internal object RunSynth {
    const val RATE = 44_100

    private enum class Wave { Sine, Square, Saw, Noise }

    /** One voice: a glide from [f0] to [f1] Hz under a fast attack and an exponential decay. */
    private class Voice(
        val wave: Wave, val f0: Float, val f1: Float, val seconds: Float,
        val gain: Float, val decay: Float, val delay: Float = 0f,
    )

    fun render(e: RunEvent): ShortArray = when (e) {
        RunEvent.Count -> mix(Voice(Wave.Square, 440f, 440f, 0.11f, 0.35f, 22f), Voice(Wave.Sine, 880f, 880f, 0.11f, 0.3f, 22f))
        RunEvent.Go -> mix(Voice(Wave.Square, 880f, 880f, 0.32f, 0.35f, 8f), Voice(Wave.Sine, 1320f, 1320f, 0.32f, 0.3f, 8f))
        RunEvent.Lane -> mix(Voice(Wave.Noise, 2600f, 700f, 0.09f, 0.4f, 26f), Voice(Wave.Sine, 520f, 760f, 0.07f, 0.25f, 30f))
        RunEvent.Bump -> mix(Voice(Wave.Square, 130f, 95f, 0.09f, 0.45f, 28f))
        RunEvent.Jump -> mix(Voice(Wave.Sine, 280f, 920f, 0.2f, 0.5f, 9f), Voice(Wave.Saw, 140f, 460f, 0.2f, 0.15f, 12f))
        RunEvent.Land -> mix(Voice(Wave.Sine, 150f, 55f, 0.14f, 0.8f, 20f), Voice(Wave.Noise, 900f, 300f, 0.08f, 0.3f, 40f))
        RunEvent.Slide -> mix(Voice(Wave.Noise, 3200f, 500f, 0.42f, 0.5f, 6f), Voice(Wave.Saw, 220f, 90f, 0.3f, 0.15f, 9f))
        RunEvent.Pickup -> mix(
            Voice(Wave.Square, 988f, 988f, 0.07f, 0.3f, 18f),
            Voice(Wave.Square, 1319f, 1319f, 0.16f, 0.3f, 14f, delay = 0.06f),
        )
        RunEvent.Crash -> mix(
            Voice(Wave.Noise, 5000f, 200f, 0.75f, 0.8f, 5f),
            Voice(Wave.Saw, 240f, 38f, 0.75f, 0.45f, 4f),
            Voice(Wave.Sine, 90f, 40f, 0.5f, 0.6f, 6f),
        )
        RunEvent.Milestone -> mix(
            Voice(Wave.Square, 659f, 659f, 0.1f, 0.28f, 14f),
            Voice(Wave.Square, 880f, 880f, 0.1f, 0.28f, 14f, delay = 0.09f),
            Voice(Wave.Square, 1319f, 1319f, 0.3f, 0.3f, 8f, delay = 0.18f),
        )
    }

    private fun mix(vararg voices: Voice): ShortArray {
        val n = (voices.maxOf { it.delay + it.seconds } * RATE).toInt() + 1
        val sum = FloatArray(n)
        val rng = Random(1)
        for (v in voices) {
            val len = (v.seconds * RATE).toInt()
            val from = (v.delay * RATE).toInt()
            var phase = 0f
            var low = 0f
            for (i in 0 until len) {
                val f = v.f0 * (v.f1 / v.f0).pow(i / len.toFloat())
                phase += f / RATE
                phase -= phase.toInt()
                val raw = when (v.wave) {
                    Wave.Sine -> sin(2f * PI.toFloat() * phase)
                    Wave.Square -> if (phase < 0.5f) 1f else -1f
                    Wave.Saw -> 2f * phase - 1f
                    Wave.Noise -> {
                        // White noise through a one-pole low-pass whose corner follows the glide.
                        low += (rng.nextFloat() * 2f - 1f - low) * (1f - exp(-2f * PI.toFloat() * f / RATE))
                        low * 1.6f
                    }
                }
                val t = i / RATE.toFloat()
                val env = minOf(t / ATTACK_S, 1f) * exp(-v.decay * t) * minOf((len - i) / (RELEASE_S * RATE), 1f)
                sum[from + i] += raw * env * v.gain
            }
        }
        return ShortArray(n) { (sum[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
    }

    private const val ATTACK_S = 0.004f
    private const val RELEASE_S = 0.01f
}

/** Plays [RunSynth]'s effects as game audio on the media stream; main thread only. */
internal class RunSound {
    private val tracks = HashMap<RunEvent, AudioTrack>()
    private var streak = 0
    private var lastPickupNs = 0L

    init {
        runCatching {
            for (e in RunEvent.entries) {
                val pcm = RunSynth.render(e)
                val track = AudioTrack(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RunSynth.RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                    pcm.size * 2,
                    AudioTrack.MODE_STATIC,
                    AudioManager.AUDIO_SESSION_ID_GENERATE,
                )
                track.write(pcm, 0, pcm.size)
                tracks[e] = track
            }
        }.onFailure { Log.e("RunSound", "no game audio", it) }
    }

    /** Pickups taken in quick succession climb a semitone each, up to an octave. */
    fun play(e: RunEvent) {
        val track = tracks[e] ?: return
        var rate = RunSynth.RATE
        if (e == RunEvent.Pickup) {
            val now = System.nanoTime()
            streak = if (now - lastPickupNs < STREAK_NS) minOf(streak + 1, 12) else 0
            lastPickupNs = now
            rate = (RunSynth.RATE * 2f.pow(streak / 12f)).toInt()
        }
        runCatching {
            track.stop()
            track.reloadStaticData()
            track.setPlaybackRate(rate)
            track.play()
        }
    }

    fun release() {
        tracks.values.forEach { runCatching { it.release() } }
        tracks.clear()
    }

    private companion object {
        const val STREAK_NS = 600_000_000L
    }
}
