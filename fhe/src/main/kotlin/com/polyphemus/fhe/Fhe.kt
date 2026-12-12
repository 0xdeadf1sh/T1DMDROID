package com.polyphemus.fhe

import java.io.File

/** CKKS client side (polyphemus-backend docs/contract.md §5-6). Blocking; call off main. */
interface CkksClient {
    /** False when this build carries no native library (built without the OpenFHE prefix). */
    val available: Boolean get() = true

    /** Parameter set ids `heads.hpp` knows, default first; empty without the native library. */
    val paramSets: List<String>

    /** Key set in [paramSet] to both dirs (docs/ANALYZE.md); returns the secret key. */
    fun keygen(
        clientDir: File,
        serverDir: File,
        paramSet: String,
        primaryLayout: File,
        otherLayouts: List<File>,
    ): ByteArray

    /** Refuses on a contract, rotation-coverage or year-rule mismatch. */
    fun encrypt(clientDir: File, layout: File, contract: String, x: DoubleArray): ByteArray

    fun decrypt(clientDir: File, secretKey: ByteArray, ciphertext: ByteArray, outputs: Int): DoubleArray

    fun rotationIndices(layout: File): IntArray
}

/** The process's one OpenFHE: its context registry is global, so calls are serialised. */
object Fhe : CkksClient {
    private val lock = Any()

    override val available: Boolean by lazy { runCatching { System.loadLibrary("polyphemus_fhe") }.isSuccess }

    private fun native(): FheNative {
        if (!available) throw FheException("libpolyphemus_fhe.so is not in this build")
        return FheNative
    }

    override val paramSets: List<String> by lazy {
        if (available) synchronized(lock) { FheNative.paramSets().toList() } else emptyList()
    }

    override fun keygen(
        clientDir: File,
        serverDir: File,
        paramSet: String,
        primaryLayout: File,
        otherLayouts: List<File>,
    ): ByteArray =
        synchronized(lock) {
            native().keygen(
                clientDir.absolutePath,
                serverDir.absolutePath,
                paramSet,
                primaryLayout.absolutePath,
                otherLayouts.map { it.absolutePath }.toTypedArray(),
            )
        }

    override fun encrypt(clientDir: File, layout: File, contract: String, x: DoubleArray): ByteArray =
        synchronized(lock) { native().encrypt(clientDir.absolutePath, layout.absolutePath, contract, x) }

    override fun decrypt(clientDir: File, secretKey: ByteArray, ciphertext: ByteArray, outputs: Int): DoubleArray =
        synchronized(lock) { native().decrypt(clientDir.absolutePath, secretKey, ciphertext, outputs) }

    override fun rotationIndices(layout: File): IntArray =
        synchronized(lock) { native().rotationIndices(layout.absolutePath) }
}
