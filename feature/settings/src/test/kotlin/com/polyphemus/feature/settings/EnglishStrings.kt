package com.polyphemus.feature.settings

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** The default `values/` text, keyed by R.string id, so JVM tests resolve without a device. */
internal object EnglishStrings {
    private val byId: Map<Int, String> by lazy {
        val file = File(System.getProperty("user.dir"), "src/main/res/values/strings.xml")
        check(file.isFile) { "cannot find strings.xml at ${file.absolutePath}" }
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val byName = HashMap<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as Element
            byName[el.getAttribute("name")] = unescape(el.textContent)
        }
        R.string::class.java.fields.mapNotNull { f ->
            byName[f.name]?.let { f.getInt(null) to it }
        }.toMap()
    }

    operator fun get(id: Int): String = byId[id] ?: error("no English text for string id $id")

    private fun unescape(s: String): String =
        s.replace("\\n", "\n").replace("\\'", "'").replace("\\\"", "\"")
}
