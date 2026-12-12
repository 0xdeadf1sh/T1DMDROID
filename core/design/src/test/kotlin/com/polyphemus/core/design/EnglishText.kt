package com.polyphemus.core.design

import com.polyphemus.core.model.UiText
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** Resolves [UiText] against this module's default strings.xml, without Android. */
internal object EnglishText {
    private val strings = HashMap<String, String>()
    private val plurals = HashMap<String, Map<String, String>>()

    init {
        val file = File(System.getProperty("user.dir"), "src/main/res/values/strings.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val root = doc.documentElement
        val nodes = root.childNodes
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val name = el.getAttribute("name")
            when (el.tagName) {
                "string" -> strings[name] = unescape(el.textContent)
                "plurals" -> {
                    val items = el.getElementsByTagName("item")
                    plurals[name] = (0 until items.length).associate {
                        val item = items.item(it) as Element
                        item.getAttribute("quantity") to unescape(item.textContent)
                    }
                }
            }
        }
    }

    private val stringNames = R.string::class.java.fields.associate { it.getInt(null) to it.name }
    private val pluralNames = R.plurals::class.java.fields.associate { it.getInt(null) to it.name }

    private fun unescape(s: String) = s.replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n")

    fun en(text: UiText): String = when (text) {
        is UiText.Res -> {
            val s = strings.getValue(stringNames.getValue(text.id))
            if (text.args.isEmpty()) s else s.format(*args(text.args))
        }
        is UiText.Plural -> {
            val forms = plurals.getValue(pluralNames.getValue(text.id))
            val s = if (text.count == 1) forms["one"] ?: forms.getValue("other") else forms.getValue("other")
            s.format(*args(text.args))
        }
        is UiText.Raw -> text.text
        is UiText.Join -> text.parts.joinToString(text.separator) { en(it) }
    }

    private fun args(list: List<Any>): Array<Any> = list.map { if (it is UiText) en(it) else it }.toTypedArray()
}

internal fun en(text: UiText): String = EnglishText.en(text)

@JvmName("enOrNull")
internal fun en(text: UiText?): String? = text?.let { EnglishText.en(it) }
