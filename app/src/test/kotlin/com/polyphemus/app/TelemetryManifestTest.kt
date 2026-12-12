package com.polyphemus.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** MediaPipe ships Google's datatransport uploader; these removals are all that keep it inert. */
class TelemetryManifestTest {

    @Test
    fun `the datatransport backend and schedulers are removed from the merged manifest`() {
        val file = File(System.getProperty("user.dir"), "src/main/AndroidManifest.xml")
        assertTrue("cannot find the main manifest at ${file.absolutePath}", file.isFile)
        val doc = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(file)
        val removed = listOf("service", "receiver").flatMap { tag ->
            val nodes = doc.getElementsByTagName(tag)
            (0 until nodes.length).map { nodes.item(it) as Element }
        }.filter { it.getAttributeNS(TOOLS_NS, "node") == "remove" }
            .map { it.getAttributeNS(ANDROID_NS, "name") }
            .toSet()
        assertEquals(REMOVED, removed.filter { it.startsWith(DATATRANSPORT) }.toSet())
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val TOOLS_NS = "http://schemas.android.com/tools"
        const val DATATRANSPORT = "com.google.android.datatransport."
        val REMOVED = setOf(
            "${DATATRANSPORT}runtime.backends.TransportBackendDiscovery",
            "${DATATRANSPORT}runtime.scheduling.jobscheduling.JobInfoSchedulerService",
            "${DATATRANSPORT}runtime.scheduling.jobscheduling.AlarmManagerSchedulerBroadcastReceiver",
        )
    }
}
