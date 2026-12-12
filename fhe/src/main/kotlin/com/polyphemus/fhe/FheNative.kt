package com.polyphemus.fhe

/** OpenFHE failure, message from the native side. */
class FheException(message: String) : RuntimeException(message)

/** JNI face of `libpolyphemus_fhe.so`, loaded by [Fhe]; OpenFHE has global state, so use [Fhe]. */
internal object FheNative {
    @JvmStatic external fun keygen(
        clientDir: String,
        serverDir: String,
        paramSet: String,
        primaryLayout: String,
        otherLayouts: Array<String>,
    ): ByteArray

    @JvmStatic external fun paramSets(): Array<String>

    @JvmStatic external fun encrypt(clientDir: String, layout: String, contract: String, x: DoubleArray): ByteArray

    @JvmStatic external fun decrypt(clientDir: String, secretKey: ByteArray, ciphertext: ByteArray, outputs: Int): DoubleArray

    @JvmStatic external fun rotationIndices(layout: String): IntArray
}
