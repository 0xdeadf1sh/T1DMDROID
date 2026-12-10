package com.t1dm.feature.game

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/** One piece: an eight-bar loop of eighth notes over its own scale. A `.` is a rest. */
internal class Song(
    /** Seconds per beat. */
    val beatS: Float,
    /** MIDI note of the tonic the melody's degrees count from, and of the pad's. */
    val leadMidi: Int,
    val padMidi: Int,
    val scale: IntArray,
    /** One base-36 scale degree per bar: the root of that bar's triad. */
    val chords: String,
    /** Sixty-four base-36 scale degrees: the two melodies the loop alternates. */
    val a: String,
    val b: String,
)

private val MAJOR = intArrayOf(0, 2, 4, 5, 7, 9, 11)
private val LYDIAN = intArrayOf(0, 2, 4, 6, 7, 9, 11)
private val MINOR = intArrayOf(0, 2, 3, 5, 7, 8, 10)

/** Indexed by [songFor]: dawn, day, dusk, night. */
internal val SONGS = arrayOf(
    Song(
        0.95f, 65, 53, LYDIAN, "01050121",
        "4...7.6." + "5...3..." + "4.2.4.7." + "9...7..." + "8.7.4..." + "5.3.5.8." + "6...4.2." + "3.......",
        "0...2.4." + "3...1..." + "2.4...7." + "5......." + "4.7.8.7." + "5...3..." + "4...2..." + "1.......",
    ),
    Song(
        0.80f, 62, 50, MAJOR, "04530234",
        "4.7.9.87" + "8..64..." + "5.7.9.75" + "7..53..." + "4.7.9.b9" + "8..69..." + "a.975.7." + "8.......",
        "2...4.2." + "1...4..." + "0.2.5.4." + "3...5..." + "2.4.7.9." + "8.6.4..." + "5.7.5.3." + "4.......",
    ),
    Song(
        0.90f, 71, 59, MINOR, "05260356",
        "4...2.0." + "2...0..." + "2.4.6.4." + "3...1..." + "4.5.4.2." + "3...5.3." + "2.0...2." + "1.......",
        "7...6.4." + "5...4.2." + "4...6.9." + "8...6..." + "7.4.2.0." + "3.5.7.5." + "4...2.0." + "6.......",
    ),
    Song(
        1.10f, 69, 57, MINOR, "03540534",
        "4......." + "3...5..." + "2...0..." + "1......." + "4...7..." + "5...4.2." + "3...0..." + "1.......",
        "0...2..." + "0......." + "7...5..." + "4......." + "2...4..." + "0......." + "5...3..." + "4.......",
    ),
)

/** The piece for a local hour: the same turns of the day the sky's keyframes hold. */
internal fun songFor(hour: Float): Int = when {
    !hour.isFinite() -> 1
    hour < 4.5f || hour >= 19.5f -> 3
    hour < 8f -> 0
    hour < 16f -> 1
    else -> 2
}

/** A pad under plucked notes through one echo. Audio thread only; `render` allocates nothing. */
internal class GameMusic(private val sampleRate: Int) {
    /** Index into [SONGS], or -1 for none; taken up at the next loop's first bar. */
    @Volatile
    var song = -1

    private var playing: Song? = null
    private var step = 0
    private var loop = 0
    private var untilTick = 0

    private val padInc = FloatArray(BANKS * PAD_NOTES)
    private val padPhase = FloatArray(BANKS * PAD_NOTES * 2)
    private val bankGain = FloatArray(BANKS)
    private var bank = 0
    private var lfo = 0f

    private val pPhase = FloatArray(PLUCKS)
    private val pInc = FloatArray(PLUCKS)
    private val pEnv = FloatArray(PLUCKS)
    private val pPeak = FloatArray(PLUCKS)
    private val pDecay = FloatArray(PLUCKS)
    private val pAttack = IntArray(PLUCKS)

    private val echo = FloatArray((ECHO_S * sampleRate).toInt().coerceAtLeast(1))
    private var echoAt = 0
    private var echoLp = 0f

    private val attackFrames = (ATTACK_S * sampleRate).toInt().coerceAtLeast(1)
    private val fade = 1f / (CROSSFADE_S * sampleRate)

    /** [frames] mono samples into [out]; exact silence while no song has been asked for. */
    fun render(out: FloatArray, frames: Int) {
        if (playing == null && song < 0) {
            out.fill(0f, 0, frames)
            return
        }
        for (i in 0 until frames) {
            if (untilTick <= 0) tick()
            untilTick--

            lfo += LFO_HZ / sampleRate
            if (lfo >= 1f) lfo -= 1f
            var pad = 0f
            for (b in 0 until BANKS) {
                val target = if (b == bank && playing != null) 1f else 0f
                val g = bankGain[b] + (target - bankGain[b]).coerceIn(-fade, fade)
                bankGain[b] = g
                if (g <= 1e-4f) continue
                var sum = 0f
                for (n in 0 until PAD_NOTES) {
                    val k = b * PAD_NOTES + n
                    val inc = padInc[k]
                    // Two oscillators a few cents apart: their slow beat is the movement.
                    val p1 = wrap(padPhase[2 * k] + inc)
                    val p2 = wrap(padPhase[2 * k + 1] + inc * DETUNE)
                    padPhase[2 * k] = p1
                    padPhase[2 * k + 1] = p2
                    sum += GameSynth.sine(p1) + GameSynth.sine(p2) + 0.25f * GameSynth.sine(p1 * 2f)
                }
                pad += sum * g
            }
            pad *= PAD_AMP * (0.82f + 0.18f * GameSynth.sine(lfo))

            var pluck = 0f
            for (v in 0 until PLUCKS) {
                if (pPeak[v] <= 0f) continue
                if (pAttack[v] > 0) {
                    pAttack[v]--
                    pEnv[v] = pPeak[v] * (1f - pAttack[v].toFloat() / attackFrames)
                } else {
                    pEnv[v] *= pDecay[v]
                    if (pEnv[v] < 1e-5f) {
                        pPeak[v] = 0f
                        continue
                    }
                }
                val p = wrap(pPhase[v] + pInc[v])
                pPhase[v] = p
                val tone = GameSynth.sine(p) + 0.40f * GameSynth.sine(p * 2f) + 0.14f * GameSynth.sine(p * 3f)
                pluck += pEnv[v] * tone
            }

            // One damped echo stands in for a room: each repeat is duller than the last.
            echoLp += (echo[echoAt] - echoLp) * ECHO_DAMP
            echo[echoAt] = pluck + pad * 0.3f + echoLp * ECHO_FEEDBACK
            echoAt++
            if (echoAt >= echo.size) echoAt = 0
            out[i] = (pluck + pad + echoLp * ECHO_WET) * TRIM
        }
    }

    /** One eighth note: the bar's chord on its first, the melody's note if it has one. */
    private fun tick() {
        if (step == 0) {
            val want = song
            playing = if (want in SONGS.indices) SONGS[want] else null
            loop++
        }
        val s = playing
        if (s == null) {
            untilTick = sampleRate / 8
            return
        }
        untilTick = (s.beatS * 0.5f * sampleRate).toInt()
        val bar = step / 8
        val root = Character.digit(s.chords[bar], 36)
        if (step % 8 == 0) {
            bank = 1 - bank
            for (n in 0 until PAD_NOTES) {
                padInc[bank * PAD_NOTES + n] = hz(s.padMidi + degree(s, root + PAD_STACK[n])) / sampleRate
            }
            pluck(s.padMidi - 12 + degree(s, root), 0.20f, BASS_S)
        }
        // A quiet inner voice on the off-beats keeps the bar moving under a held melody note.
        if (step % 8 == 4) pluck(s.padMidi + 12 + degree(s, root + 2), 0.045f, NOTE_S)
        if (step % 8 == 6) pluck(s.padMidi + 12 + degree(s, root + 4), 0.035f, NOTE_S)
        // Loops run A, B, A, then one of pad alone: the piece breathes before it comes round.
        val line = when (loop % 4) {
            1, 3 -> s.a
            2 -> s.b
            else -> null
        }
        if (line != null) {
            val d = Character.digit(line[step], 36)
            if (d >= 0) pluck(s.leadMidi + degree(s, d), if (step % 4 == 0) 0.15f else 0.11f, NOTE_S)
        }
        step = (step + 1) % 64
    }

    private fun pluck(midi: Int, amp: Float, ringS: Float) {
        var v = 0
        var quietest = Float.MAX_VALUE
        for (k in 0 until PLUCKS) {
            if (pPeak[k] <= 0f) {
                v = k
                break
            }
            if (pEnv[k] < quietest) {
                quietest = pEnv[k]
                v = k
            }
        }
        pPhase[v] = 0f
        pInc[v] = hz(midi) / sampleRate
        pPeak[v] = amp
        pEnv[v] = 0f
        pAttack[v] = attackFrames
        pDecay[v] = exp(DECAY_LN / (ringS * sampleRate))
    }

    private fun degree(s: Song, d: Int): Int = s.scale[d % 7] + 12 * (d / 7)

    private fun hz(midi: Int): Float = 440f * 2f.pow((midi - 69) / 12f)

    private fun wrap(p: Float): Float = if (p >= 1f) p - 1f else p

    private companion object {
        const val BANKS = 2
        const val PAD_NOTES = 4
        const val PLUCKS = 8

        /** A triad with its root doubled an octave up, in scale degrees over the bar's root. */
        val PAD_STACK = intArrayOf(0, 2, 4, 7)

        /** Seconds one chord takes to give way to the next. */
        const val CROSSFADE_S = 1.6f
        const val DETUNE = 1.0035f
        const val LFO_HZ = 0.11f
        const val PAD_AMP = 0.016f

        /** A note's rise, and the seconds it rings to -60 dB: a melody note, then a bass note. */
        const val ATTACK_S = 0.006f
        const val NOTE_S = 2.6f
        const val BASS_S = 4.0f
        val DECAY_LN = ln(0.001f)

        const val ECHO_S = 0.43f
        const val ECHO_FEEDBACK = 0.42f
        const val ECHO_DAMP = 0.30f
        const val ECHO_WET = 0.45f

        const val TRIM = 0.9f
    }
}
