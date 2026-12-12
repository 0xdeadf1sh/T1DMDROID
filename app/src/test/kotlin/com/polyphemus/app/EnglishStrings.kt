package com.polyphemus.app

import com.polyphemus.core.model.UiText
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** The default `values/` English, read from source: JVM tests have R ids but no Resources. */
object EnglishStrings {
    private val SOURCES = listOf(
        "com.polyphemus.app.R" to "src/main/res/values/strings.xml",
        "com.polyphemus.feature.settings.R" to "../feature/settings/src/main/res/values/strings.xml",
        "com.polyphemus.feature.health.R" to "../feature/health/src/main/res/values/strings.xml",
    )

    private val strings = HashMap<Int, String>()
    private val plurals = HashMap<Int, Map<String, String>>()

    init {
        val dir = System.getProperty("user.dir")
        for ((rClass, path) in SOURCES) {
            val file = File(dir, path)
            if (!file.isFile) continue
            val stringIds = ids("$rClass\$string")
            val pluralIds = ids("$rClass\$plurals")
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = doc.documentElement.childNodes
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as? Element ?: continue
                val name = el.getAttribute("name")
                when (el.tagName) {
                    "string" -> stringIds[name]?.let { strings[it] = unescape(el.textContent) }
                    "plurals" -> pluralIds[name]?.let { id ->
                        val items = el.getElementsByTagName("item")
                        plurals[id] = (0 until items.length).associate {
                            val item = items.item(it) as Element
                            item.getAttribute("quantity") to unescape(item.textContent)
                        }
                    }
                }
            }
        }
    }

    private fun ids(className: String): Map<String, Int> =
        runCatching { Class.forName(className).fields.associate { it.name to it.getInt(null) } }
            .getOrDefault(emptyMap())

    private fun unescape(raw: String): String {
        val s = raw.trim().let { if (it.length >= 2 && it.startsWith('"') && it.endsWith('"')) it.drop(1).dropLast(1) else it }
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                out.append(if (s[i + 1] == 'n') '\n' else s[i + 1])
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    fun get(id: Int, vararg args: Any): String {
        val text = strings[id] ?: error("no English string for id $id")
        return if (args.isEmpty()) text else String.format(Locale.US, text, *resolveArgs(args.toList()))
    }

    fun plural(id: Int, count: Int, vararg args: Any): String {
        val forms = plurals[id] ?: error("no English plurals for id $id")
        val text = (if (count == 1) forms["one"] else null) ?: forms.getValue("other")
        return String.format(Locale.US, text, *resolveArgs(args.toList()))
    }

    fun resolve(text: UiText): String = when (text) {
        is UiText.Res -> get(text.id, *text.args.toTypedArray())
        is UiText.Plural -> plural(text.id, text.count, *text.args.toTypedArray())
        is UiText.Raw -> text.text
        is UiText.Join -> text.parts.joinToString(text.separator) { resolve(it) }
    }

    private fun resolveArgs(args: List<Any>): Array<Any> =
        Array(args.size) { i -> args[i].let { if (it is UiText) resolve(it) else it } }
}
