package com.polyphemus.analyze

import com.polyphemus.analyze.client.ParamSetInfo
import com.polyphemus.analyze.face.FaceCovariates
import com.polyphemus.analyze.face.FaceResult
import com.polyphemus.analyze.specialist.TaskResult
import com.polyphemus.analyze.store.KeyInfo

enum class Step {
    CONNECTING, WAIT_WIFI, WAIT_VPN, DOWNLOAD, KEYGEN, UPLOAD, WAIT_KEY_OP, COMMIT, EMBED, ENCRYPT, SUBMITTING, QUEUED, EVALUATING,
    DECRYPTING,
}

/** [part] is the key part index (1-based) during UPLOAD. */
data class Progress(val step: Step, val done: Long = 0, val total: Long = 0, val part: Int = 0)

enum class Fail {
    OFF, OFFLINE, NO_SERVER, CLEARTEXT, SIGNED_OUT, ORIGIN, BAD_CODE, RATE_LIMITED, NO_JOBS, TOO_MANY, COOLDOWN,
    BUSY, SLOW, KEY_OP_BUSY, JOB_SLOW, NO_KEYS, KEYS_MISMATCH, KEYS_LOST, KEYSTORE, PENDING, NO_FACE, FACE_SMALL, EMBEDDER_MISMATCH, PACK, UNAVAILABLE, NO_FHE,
    SERVER, NETWORK, JOB_FAILED, JOB_GONE, INTERNAL,
    NO_NETWORK, HOST, UNREACHABLE, TIMEOUT, TLS, EVAL_DOWN, CODE_ENDED, NO_MODEL, TOO_LARGE, BAD_URL, NO_LEVEL,
}

/** [detail]: cleaned server `message` (SERVER), job code (JOB_FAILED), else app-made text. */
data class Failure(val kind: Fail, val detail: String = "", val retryAfterS: Long? = null)

/** NONE: no key set; LOCAL: not committed; READY: on the server; LOST: secret key unusable. */
enum class Keys { NONE, LOCAL, READY, LOST }

/** [reason] null and [available] true: runnable once keys are ready. */
data class ModelState(val id: String, val available: Boolean, val reason: Fail?)

/** Which job a result belongs to; [resumed] when collected by Fetch, not right after submission. */
data class JobInfo(val model: String, val modality: String, val submittedAt: Long, val resumed: Boolean, val capture: String = "")

sealed interface Outcome {
    val job: JobInfo

    /** [cov]: the covariates stored with the job, which the result was computed and read with. */
    data class Face(val result: FaceResult, val cov: FaceCovariates, override val job: JobInfo) : Outcome
    data class Specialist(val model: String, val token: String, val tasks: List<TaskResult>, override val job: JobInfo) : Outcome
}

data class AnalyzeState(
    /** False when this build has no FHE library. */
    val supported: Boolean = true,
    val signedIn: Boolean = false,
    /** The origin the stored token was redeemed against; requests go nowhere else. */
    val boundOrigin: String? = null,
    val jobsLeft: Int? = null,
    val keys: Keys = Keys.NONE,
    val uploaded: Set<String> = emptySet(),
    val models: List<ModelState> = emptyList(),
    /** The face model's revealable groups, once its metadata is on the phone. */
    val revealable: List<String> = emptyList(),
    /** Charged jobs whose results are not yet collected. */
    val pending: Int = 0,
    /** An operation is running, with or without [progress]. */
    val running: Boolean = false,
    val progress: Progress? = null,
    val error: Failure? = null,
    /** The first pending job Fetch dropped or could not read; shown beside [error]. */
    val fetchError: Failure? = null,
    val outcome: Outcome? = null,
    val keysId: String? = null,
    val keyInfo: KeyInfo? = null,
    /** Parameter sets the picker offers, default first; empty until the manifest is read. */
    val levels: List<ParamSetInfo> = emptyList(),
    /** The level a new key set is made in. */
    val level: String? = null,
    /** `/v1/me` `param_set`: the ready key set's level; null when none is ready. */
    val serverLevel: String? = null,
    val serverLevelKnown: Boolean = false,
) {
    val busy: Boolean get() = running || progress != null
}
