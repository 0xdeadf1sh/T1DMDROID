package com.polyphemus.ui.graph

import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** The shipped English, read from this module's strings.xml so tests hold no second copy. */
internal val EN_GRAPH_TEXT: GraphText by lazy {
    val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/res/values/strings.xml"))
    val nodes = doc.getElementsByTagName("string")
    val s = (0 until nodes.length).associate { i ->
        val e = nodes.item(i) as org.w3c.dom.Element
        e.getAttribute("name") to e.textContent.replace("\\'", "'")
    }
    GraphText(
        carb = s.getValue("graph_carb"),
        ins = s.getValue("graph_ins"),
        exr = s.getValue("graph_exr"),
        steps = s.getValue("graph_steps"),
        local = s.getValue("graph_local"),
        model = s.getValue("graph_model"),
        legendSmoothed = s.getValue("graph_legend_smoothed"),
        legendRaw = s.getValue("graph_legend_raw"),
        modelTag = s.getValue("graph_model_tag"),
        modelNa = s.getValue("graph_model_na"),
        axisDate = s.getValue("graph_axis_date"),
        ordinals = listOf("graph_ordinal_1", "graph_ordinal_2", "graph_ordinal_3", "graph_ordinal_n")
            .map(s::getValue),
        locale = Locale.ENGLISH,
    )
}
