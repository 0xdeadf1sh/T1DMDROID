package com.polyphemus.inference

import com.polyphemus.core.model.UiText
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

internal const val MAX_ZIP_ENTRIES = 16
internal const val MAX_ZIP_BYTES = 1L shl 30

/** Null on success, else the refusal. Entries flatten to base names, so none escapes [into]. */
internal fun extractFlatZip(input: InputStream, into: File): UiText? {
    var total = 0L
    var count = 0
    ZipInputStream(input.buffered()).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            if (entry.isDirectory) continue
            val name = entry.name.substringAfterLast('/').substringAfterLast('\\')
            if (name.isEmpty() || name.startsWith(".")) continue
            if (++count > MAX_ZIP_ENTRIES) return UiText.plural(R.plurals.inference_import_too_many, MAX_ZIP_ENTRIES)
            val out = File(into, name)
            if (out.exists()) return UiText.res(R.string.inference_import_twice, name)
            out.outputStream().use { sink ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = zip.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_ZIP_BYTES) {
                        return UiText.res(R.string.inference_import_too_big, (MAX_ZIP_BYTES shr 20).toInt())
                    }
                    sink.write(buf, 0, n)
                }
            }
        }
    }
    return if (count == 0) UiText.res(R.string.inference_import_empty) else null
}
