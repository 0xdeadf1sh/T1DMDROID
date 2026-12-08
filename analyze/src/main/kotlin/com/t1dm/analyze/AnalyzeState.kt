package com.t1dm.analyze

import com.t1dm.analyze.face.FaceResult
import com.t1dm.analyze.specialist.TaskResult

enum class Step { DOWNLOAD, KEYGEN, UPLOAD, COMMIT, EMBED, ENCRYPT, QUEUED, EVALUATING, DECRYPTING }

data class Progress(val step: Step, val done: Long = 0, val total: Long = 0, val part: String? = null)

enum class Fail {
    OFF, OFFLINE, NO_SERVER, CLEARTEXT, METERED, SIGNED_OUT, BAD_CODE, RATE_LIMITED, NO_JOBS, TOO_MANY,
    NO_KEYS, NO_FACE, FACE_SMALL, EMBEDDER_MISMATCH, PACK, UNAVAILABLE, SERVER, NETWORK, JOB_FAILED, INTERNAL,
}

data class Failure(val kind: Fail, val detail: String = "")

/** NONE: no key set; LOCAL: generated, not committed; READY: the server holds it. */
enum class Keys { NONE, LOCAL, READY }

/** [reason] null and [available] true: runnable once keys are ready. */
data class ModelState(val id: String, val available: Boolean, val reason: Fail?)

sealed interface Outcome {
    data class Face(val result: FaceResult) : Outcome
    data class Specialist(val model: String, val token: String, val tasks: List<TaskResult>) : Outcome
}

data class AnalyzeState(
    val signedIn: Boolean = false,
    val jobsLeft: Int? = null,
    val keys: Keys = Keys.NONE,
    val uploaded: Set<String> = emptySet(),
    val models: List<ModelState> = emptyList(),
    /** The face model's revealable groups, once its metadata is on the phone. */
    val revealable: List<String> = emptyList(),
    val progress: Progress? = null,
    val error: Failure? = null,
    val outcome: Outcome? = null,
) {
    val busy: Boolean get() = progress != null
}
