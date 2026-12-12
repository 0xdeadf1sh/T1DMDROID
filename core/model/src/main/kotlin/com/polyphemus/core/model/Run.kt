package com.polyphemus.core.model

/** The twin's endless runner; cosmetic only, never touches the fail-closed path. */

/** [Intro] is the hand-off from the panel and the camera's fly-in; [Countdown] precedes a run. */
enum class RunPhase { Intro, Countdown, Running, Paused, Crashed }

/** [Tap] resumes a paused run; [Restart] begins again from a menu. */
enum class RunInput { Left, Right, Jump, Slide, Tap, Pause, Restart }

/** The body the run passes through, in order, then round again. */
enum class RunStage { Vessel, Heart, Brain }

/** One leaderboard row; [atMs] is when the run ended and names the row. */
data class RunScore(val name: String, val score: Int, val atMs: Long)

/** What the screen answers with sound and haptics; [Bump] is a lane change refused. */
enum class RunEvent { Count, Go, Lane, Bump, Jump, Land, Slide, Pickup, Crash, Milestone }

/** What the panel hands over when a run begins; colours are rgb, lengths decimetres. */
class RunSpec(
    /** The `twin_body.bin` and `twin_anim.bin` assets. */
    val body: ByteArray,
    val anim: ByteArray,
    val seed: Long,
    /** The panel's own shaders, so its body and backdrop are drawn from one source. */
    val fullscreenVs: String,
    val backdropFs: String,
    val bodyVs: String,
    val bodyFs: String,
    /** Morph weights, then the pose on screen: pitch, yaw, roll per bone and a root shift. */
    val weights: FloatArray,
    val poseEuler: FloatArray,
    val poseShift: FloatArray,
    /** The panel's camera in its own frame, and the clock its body shader runs on. */
    val eye: FloatArray,
    val lookY: Float,
    val fovDeg: Float,
    val timeS: Float,
    val bg: FloatArray,
    val primary: FloatArray,
    val secondary: FloatArray,
    val accent: FloatArray,
    val width: Int,
    val height: Int,
)

/** [panel] above 0: the panel draws its own frame first, and this one cross-fades over it. */
data class RunFrame(
    val phase: RunPhase,
    val score: Int,
    val pickups: Int,
    /** The countdown's number while [phase] is [RunPhase.Countdown]. */
    val count: Int,
    val stage: RunStage,
    val panel: Float,
    val events: List<RunEvent>,
)

/** Mono 16-bit little-endian PCM at [rate] Hz. */
class RunSound(val rate: Int, val pcm: ByteArray)

/** What the last frame cost; the times are CPU-side and leave out the GPU's own work. */
data class RunStats(
    val draws: Int,
    val triangles: Int,
    val instances: Int,
    val sparks: Int,
    val stepUs: Int,
    val drawUs: Int,
)

/** The player's switches for a run; [stats] lays the frame's cost over the game. */
data class RunPrefs(val music: Boolean = true, val effects: Boolean = true, val stats: Boolean = false)
