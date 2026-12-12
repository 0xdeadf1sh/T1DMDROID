package com.polyphemus.analyze.pipeline

import org.pytorch.executorch.EValue
import org.pytorch.executorch.Module
import org.pytorch.executorch.Tensor
import java.io.Closeable
import java.io.File

/** An ExecuTorch image embedder: [1, 3, S, S] float32 in, a 256-d unit vector out. */
class Embedder(pte: File, private val side: Int) : Closeable {
    private val module: Module

    init {
        require(pte.isFile) { "embedder missing: ${pte.name}" }
        module = Module.load(pte.absolutePath, Module.LOAD_MODE_MMAP_USE_MLOCK_IGNORE_ERRORS)
    }

    fun embed(chw: FloatArray): FloatArray {
        require(chw.size == 3 * side * side) { "tensor has ${chw.size} values, want ${3 * side * side}" }
        val out = module.forward(EValue.from(Tensor.fromBlob(chw, longArrayOf(1, 3, side.toLong(), side.toLong()))))
        require(out.isNotEmpty() && out[0].isTensor) { "embedder returned no tensor" }
        val z = out[0].toTensor().dataAsFloatArray
        require(z.size == DIM) { "embedder returned ${z.size} values, want $DIM" }
        require(z.all { it.isFinite() }) { "embedding is not finite" }
        return z
    }

    override fun close() {
        runCatching { module.destroy() }
    }

    companion object {
        const val DIM = 256
    }
}
