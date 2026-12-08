package com.t1dm.fhe

/** OpenFHE failure, message from the native side. */
class FheException(message: String) : RuntimeException(message)

/** JNI face of `libt1dm_fhe.so`; OpenFHE keeps global state, so callers go through [Fhe]. */
internal object FheNative {
    init {
        System.loadLibrary("t1dm_fhe")
    }

    @JvmStatic external fun keygen(clientDir: String, serverDir: String, primaryLayout: String, otherLayouts: Array<String>): ByteArray

    @JvmStatic external fun encrypt(clientDir: String, layout: String, contract: String, x: DoubleArray): ByteArray

    @JvmStatic external fun decrypt(clientDir: String, secretKey: ByteArray, ciphertext: ByteArray, outputs: Int): DoubleArray

    @JvmStatic external fun rotationIndices(layout: String): IntArray
}
