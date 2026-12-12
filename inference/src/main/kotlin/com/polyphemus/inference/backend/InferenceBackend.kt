package com.polyphemus.inference.backend

import com.polyphemus.core.model.BackendId
import com.polyphemus.core.model.ModelDescriptor
import java.io.File
import java.nio.FloatBuffer

data class BackendCaps(
    /** Additive-float struct mask, never a bool one. */
    val maskIsExternalStruct: Boolean = true,
)

/** Direct buffers at 0: `patches (1,T,PATCH_DIM)` z-space, additive `mask`. */
class GraphTensors(
    val patches: FloatBuffer,
    val mask: FloatBuffer,
    val t: Int,
    val patchDim: Int,
    val nHorizon: Int,
)

/** [headRaw] flat `P·S·7` `(patch,step,level)`; [timeLogits] `(P,nBins)`; [hidden] `(T,DIM)`. */
class GraphOutput(
    val headRaw: FloatArray,
    val timeLogits: FloatArray? = null,
    val hidden: FloatArray? = null,
)

/** Closed via [InferenceBackend.close]. */
interface LoadedModel {
    val id: String
    val caps: BackendCaps
}

/** [run] is blocking and MUST be called on the single-thread `inference` dispatcher. */
interface InferenceBackend {
    val id: BackendId
    val caps: BackendCaps

    /** The graph starts from normalized patches; the weights are baked into [pte]. */
    fun load(desc: ModelDescriptor, pte: File): LoadedModel

    fun run(m: LoadedModel, x: GraphTensors): GraphOutput

    fun close(m: LoadedModel)
}
