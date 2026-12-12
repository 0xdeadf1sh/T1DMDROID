package com.polyphemus.feature.game

import com.polyphemus.core.design.HapticCue
import com.polyphemus.core.design.HapticMixer
import com.polyphemus.core.model.CarState
import com.polyphemus.core.model.RunState
import kotlin.math.abs
import kotlin.math.min

/** Reused in place; the frame path allocates nothing. */
internal class FeelFrame {
    /** Sustained haptic amplitude in `[0, 1]`. */
    var bed = 0f

    /** Graininess in `[0, 1]` — the surface, not its loudness. */
    var texture = 0f

    /** Engine voice level in `[0, 1]`. */
    var engine = 0f

    var cue: HapticCue? = null
    var cueIntensity = 0f
    var sfx: GameSfx? = null
    var sfxIntensity = 0f

    fun clearEvents() {
        cue = null
        cueIntensity = 0f
        sfx = null
        sfxIntensity = 0f
    }
}

/** Edges, not levels: a landing from !airborne alone would fire every frame the car sat still. */
internal class FeelTracker {
    private val out = FeelFrame()
    private var airborne = false
    private var run = RunState.Running
    private var bumping = false
    private var seeded = false

    fun observe(s: CarState): FeelFrame {
        out.clearEvents()

        val speed = min(1f, abs(s.vx) / SPEED_FULL_MS)
        val rev = ((s.rpm - IDLE_RPM) / (MAX_RPM - IDLE_RPM)).coerceIn(0f, 1f)

        // Engine plus ground; the ground only while the wheels are on it and turning.
        val motor = (ENGINE_IDLE_BED + (ENGINE_FULL_BED - ENGINE_IDLE_BED) * rev) *
            (0.62f + 0.38f * s.throttleApplied.coerceIn(0f, 1f))
        val ground = s.roughness.coerceIn(0f, 1f) * TERRAIN_BED * speed
        out.bed = if (s.airborne || s.run != RunState.Running) 0f else min(1f, motor + ground)
        out.texture = if (s.airborne) 0f else (s.roughness.coerceIn(0f, 1f) * speed)
        out.engine = if (s.run == RunState.Running) 1f else 0f

        if (!seeded) {
            seeded = true
            airborne = s.airborne
            run = s.run
            bumping = s.impactImpulse > BUMP_IMPULSE
            return out
        }

        // Terminal first, exclusively: a crash IS a landing, both put an Impact in Shock's window.
        if (s.run != run) {
            val was = run
            run = s.run
            airborne = s.airborne
            bumping = s.impactImpulse > BUMP_IMPULSE
            if (was == RunState.Running && s.run == RunState.Crashed) {
                out.cue = HapticCue.Shock
                out.cueIntensity = 1f
                out.sfx = GameSfx.Crash
                out.sfxIntensity = 1f
            }
            return out
        }

        val landed = airborne && !s.airborne
        airborne = s.airborne

        // A bump the suspension takes without the wheels ever leaving; the commonest impact.
        val bump = s.impactImpulse > BUMP_IMPULSE
        val bumped = bump && !bumping
        bumping = bump

        if (landed || bumped) {
            val hit = impactIntensity(s.impactImpulse)
            out.cue = HapticCue.Impact
            out.cueIntensity = hit
            // Touchdown only: a wheels-down bump re-arms several times a second, reads as tapping.
            if (landed) {
                out.sfx = GameSfx.Landing
                out.sfxIntensity = hit
            }
        }
        return out
    }

    internal companion object {
        /** REACHABLE rev range: rev spans [0,1] over what the car can do, not the tuning rail. */
        const val IDLE_RPM = 800f
        const val MAX_RPM = TOP_RPM

        /** Where ground texture reaches full strength; above it roughness saturates on its own. */
        const val SPEED_FULL_MS = 6f

        const val ENGINE_IDLE_BED = 0.10f
        const val ENGINE_FULL_BED = 0.52f
        const val TERRAIN_BED = 0.55f

        /** Newton-seconds above the car's own weight; peaks past 100 on a 10 m/s landing. */
        const val BUMP_IMPULSE = 45f

        /** Half-intensity impulse for the saturating curve. */
        const val IMPACT_HALF = 140f

        /** Even the gentlest touchdown is felt; only its scale varies. */
        const val IMPACT_FLOOR = 0.28f

        /** Impulse -> cue amplitude, saturating; a hyperbola, decade-wide interesting range. */
        fun impactIntensity(impulse: Float): Float {
            if (!impulse.isFinite() || impulse <= 0f) return IMPACT_FLOOR
            val k = impulse / (impulse + IMPACT_HALF)
            return (IMPACT_FLOOR + (1f - IMPACT_FLOOR) * k).coerceIn(0f, 1f)
        }
    }
}

/** Narrower than GameFeel on purpose: lifecycle verbs (release) belong to the composition. */
internal interface FeelSink {
    fun frame(s: CarState)

    fun hold()

    /** The score paid out this frame. */
    fun award(event: ScoreEvent) = Unit

    /** A pad threw the car. */
    fun launch() = Unit

    companion object {
        val None = object : FeelSink {
            override fun frame(s: CarState) = Unit
            override fun hold() = Unit
        }
    }
}

/** release is the alarm interlock: BOTH surfaces at once, vibrator handed back, not lowered. */
internal class GameFeel(
    private val audio: GameAudio?,
    private val haptics: HapticMixer,
) : FeelSink, GameSenses {
    private val tracker = FeelTracker()

    /** The run of canisters: how many in a row, and when the last was taken. Game thread only. */
    private var chain = 0
    private var lastCanNs = 0L

    /** Game thread only. */
    override fun frame(s: CarState) {
        val f = tracker.observe(s)
        haptics.bed(f.bed, f.texture)
        f.cue?.let { haptics.cue(it, f.cueIntensity) }

        val synth = audio?.synth ?: return
        synth.rpm = s.rpm
        synth.load = s.throttleApplied
        synth.engine = f.engine
        f.sfx?.let { synth.trigger(it, f.sfxIntensity) }
    }

    /** Silence both layers without giving the surface back. */
    override fun hold() {
        haptics.bed(0f)
        audio?.let { it.synth.engine = 0f }
    }

    /** Game thread only. A canister is a tick; a trick the chime, louder; the finish its own. */
    override fun award(event: ScoreEvent) {
        val synth = audio?.synth
        when (event) {
            ScoreEvent.None -> Unit
            ScoreEvent.Nitro -> {
                haptics.cue(HapticCue.Blip, 0.6f)
                // One inside the window steps up, wrapping past the top; a gap starts over.
                val now = System.nanoTime()
                chain = if (now - lastCanNs <= CHAIN_NS) (chain + 1) % COIN_STEPS else 0
                lastCanNs = now
                synth?.coinStep = chain
                synth?.trigger(GameSfx.Coin, 0.7f)
            }
            ScoreEvent.Jump, ScoreEvent.Air, ScoreEvent.Flip -> {
                haptics.cue(HapticCue.Blip, 1f)
                // A trick rings the top of the scale, whatever the run stands at.
                synth?.coinStep = COIN_STEPS - 1
                synth?.trigger(GameSfx.Coin, 1f)
            }
            ScoreEvent.Finish -> {
                haptics.cue(HapticCue.Blip, 1f)
                synth?.trigger(GameSfx.Holed, 1f)
            }
        }
    }

    override fun launch() {
        haptics.cue(HapticCue.Blip, 1f)
        audio?.synth?.trigger(GameSfx.Bounce, 1f)
    }

    /** An alarm is up: hand the actuator back. */
    override fun release() {
        hold()
        haptics.release()
        audio?.release()
    }

    override fun resume() {
        haptics.resume()
        audio?.resume()
    }

    /** The mixer and the track are closed by their own composition scopes. */
    override fun close() {
        hold()
        haptics.release()
        audio?.release()
    }

    companion object {
        /** Longest gap between two canisters of one run. */
        private const val CHAIN_NS = 500_000_000L

        /** For a device that refused an `AudioTrack` and has no vibrator. */
        val None = GameFeel(null, HapticMixer.None)
    }
}
