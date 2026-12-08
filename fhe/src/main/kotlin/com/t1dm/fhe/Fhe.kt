package com.t1dm.fhe

import java.io.File

/** Client side of the CKKS exchange (POLYPHEMUS docs/contract.md §5-6). Blocking; call off main. */
interface CkksClient {
    /** Writes the key set to both dirs (docs/ANALYZE.md); returns the secret key, kept nowhere. */
    fun keygen(clientDir: File, serverDir: File, primaryLayout: File, otherLayouts: List<File>): ByteArray

    /** Refuses on a contract, rotation-coverage or year-rule mismatch. */
    fun encrypt(clientDir: File, layout: File, contract: String, x: DoubleArray): ByteArray

    fun decrypt(clientDir: File, secretKey: ByteArray, ciphertext: ByteArray, outputs: Int): DoubleArray

    fun rotationIndices(layout: File): IntArray
}

/** The process's one OpenFHE: its context registry is global, so calls are serialised. */
object Fhe : CkksClient {
    private val lock = Any()

    override fun keygen(clientDir: File, serverDir: File, primaryLayout: File, otherLayouts: List<File>): ByteArray =
        synchronized(lock) {
            FheNative.keygen(
                clientDir.absolutePath,
                serverDir.absolutePath,
                primaryLayout.absolutePath,
                otherLayouts.map { it.absolutePath }.toTypedArray(),
            )
        }

    override fun encrypt(clientDir: File, layout: File, contract: String, x: DoubleArray): ByteArray =
        synchronized(lock) { FheNative.encrypt(clientDir.absolutePath, layout.absolutePath, contract, x) }

    override fun decrypt(clientDir: File, secretKey: ByteArray, ciphertext: ByteArray, outputs: Int): DoubleArray =
        synchronized(lock) { FheNative.decrypt(clientDir.absolutePath, secretKey, ciphertext, outputs) }

    override fun rotationIndices(layout: File): IntArray =
        synchronized(lock) { FheNative.rotationIndices(layout.absolutePath) }
}
