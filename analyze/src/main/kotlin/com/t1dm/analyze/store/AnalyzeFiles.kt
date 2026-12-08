package com.t1dm.analyze.store

import java.io.File

/** App-private layout of the feature's files (docs/ANALYZE.md, Storage). */
class AnalyzeFiles(val root: File) {
    val client = File(root, "client")
    val server = File(root, "server")
    val models = File(root, "models")
    val layouts = File(root, "layouts")
    val sealedSecret = File(client, "secret.key.enc")
    val clientLayout = File(client, "layout.txt")
    private val uploaded = File(server, "uploaded")
    private val committed = File(client, "committed")

    fun hasKeySet(): Boolean =
        sealedSecret.isFile && clientLayout.isFile && File(client, "cc.bin").isFile && File(client, "public.key").isFile

    fun partFile(part: String): File = File(server, PART_FILES.getValue(part))

    fun serverPartsPresent(): Boolean = PARTS.all { partFile(it).isFile }

    fun uploadedParts(): Set<String> =
        if (uploaded.isFile) uploaded.readLines().map { it.trim() }.filter { it in PARTS }.toSet() else emptySet()

    fun markUploaded(part: String) {
        server.mkdirs()
        uploaded.writeText((uploadedParts() + part).joinToString("\n"))
    }

    fun clearUploaded() {
        uploaded.delete()
    }

    var isCommitted: Boolean
        get() = committed.isFile
        set(v) {
            if (v) committed.writeText("1") else committed.delete()
        }

    fun modelDir(id: String): File = File(models, id)

    fun prepareKeyDirs() {
        client.deleteRecursively()
        server.deleteRecursively()
        client.mkdirs()
        server.mkdirs()
    }

    fun dropServerParts() {
        server.deleteRecursively()
    }

    fun wipe() {
        root.deleteRecursively()
    }

    companion object {
        val PARTS = listOf("cc", "mult", "rot")
        private val PART_FILES = mapOf("cc" to "cc.bin", "mult" to "mult.key", "rot" to "rot.key")
    }
}
