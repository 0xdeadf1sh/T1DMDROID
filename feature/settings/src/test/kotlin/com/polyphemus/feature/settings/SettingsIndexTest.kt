package com.polyphemus.feature.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source scan matches each screen's call sites to declared entries; catches bespoke controls. */
class SettingsIndexTest {

    @Test
    fun `ids are unique`() {
        val dupes = SettingsIndex.ALL.groupBy { it.id }.filterValues { it.size > 1 }.keys
        assertEquals("duplicate anchor ids", emptySet<String>(), dupes)
    }

    @Test
    fun `every entry is legible`() {
        SettingsIndex.ALL.forEach { knob ->
            assertTrue("blank id", knob.id.isNotBlank())
            assertTrue("${knob.id}: blank label", EnglishStrings[knob.label].isNotBlank())
            assertTrue("${knob.id}: blank section", EnglishStrings[knob.section].isNotBlank())
            assertTrue("${knob.id}: no subtitle", knob.subtitle != 0)
            assertTrue("${knob.id}: blank subtitle", EnglishStrings[knob.subtitle].isNotBlank())
            assertTrue("${knob.id}: no synonyms", knob.synonyms.isNotEmpty())
        }
    }

    @Test
    fun `every breadcrumb resolves`() {
        SettingsScreenKey.entries.forEach { assertTrue("$it: blank breadcrumb", EnglishStrings[it.breadcrumb].isNotBlank()) }
    }

    @Test
    fun `synonyms are lower-case, trimmed and distinct`() {
        SettingsIndex.ALL.forEach { knob ->
            knob.synonyms.forEach { s ->
                assertEquals("${knob.id}: synonym not normalised", s.lowercase().trim(), s)
                assertTrue("${knob.id}: blank synonym", s.isNotBlank())
            }
            assertEquals(
                "${knob.id}: repeated synonym",
                knob.synonyms.size,
                knob.synonyms.distinct().size,
            )
        }
    }

    @Test
    fun `every indexed screen carries at least one entry`() {
        val covered = SettingsIndex.ALL.map { it.screen }.toSet()
        val missing = SettingsScreenKey.entries.filter { it.indexed && it !in covered }
        assertEquals("screens with no index entry", emptyList<SettingsScreenKey>(), missing)
    }

    @Test
    fun `the hub itself is not indexed - its rows navigate, they do not tune`() {
        assertTrue(SettingsIndex.ALL.none { it.screen == SettingsScreenKey.ROOT })
    }

    @Test
    fun `the public flavor cannot reach biohacker mode through search`() {
        assertTrue(SettingsIndex.visible(true).any { it.screen == SettingsScreenKey.BIOHACKER_MODE })
        assertTrue(SettingsIndex.visible(false).none { it.screen == SettingsScreenKey.BIOHACKER_MODE })
        assertEquals(SettingsIndex.ALL.size - 1, SettingsIndex.visible(false).size)
    }

    @Test
    fun `every id resolves back through the lookup`() {
        SettingsIndex.ALL.forEach { assertEquals(it, SettingsIndex.byId(it.id)) }
        assertNotNull(SettingsIndex.byId("alerts.bypass_dnd"))
        assertEquals(null, SettingsIndex.byId("nope.not.a.knob"))
    }

    @Test
    fun `every anchoring call site on every screen has an index entry`() {
        val dir = screensDir()
        var checked = 0
        SCREEN_SOURCES.forEach { (screen, fileName) ->
            val expected = SettingsIndex.ALL.count { it.screen == screen && it.anchored }
            val actual = anchorCallSites(File(dir, fileName))
            assertEquals(
                "$fileName renders $actual anchored knob(s) but the index declares $expected for $screen",
                expected,
                actual,
            )
            checked++
        }
        assertEquals(SCREEN_SOURCES.size, checked)
    }

    @Test
    fun `screens declared knob-free render no anchored control`() {
        val dir = screensDir()
        KNOB_FREE_SOURCES.forEach { fileName ->
            assertEquals(
                "$fileName grew a knob but is registered as knob-free",
                0,
                anchorCallSites(File(dir, fileName)),
            )
        }
    }

    @Test
    fun `every source file in the package is accounted for`() {
        val known = SCREEN_SOURCES.values.toSet() + KNOB_FREE_SOURCES + INFRASTRUCTURE_SOURCES
        val present = screensDir().listFiles { f: File -> f.name.endsWith(".kt") }!!.map { it.name }.toSet()
        assertEquals("new source file - add it to the index map or the knob-free list", known, present)
    }

    @Test
    fun `a blank query yields nothing`() {
        assertTrue(search("").isEmpty())
        assertTrue(search("   ").isEmpty())
    }

    @Test
    fun `a query that matches nothing yields nothing`() {
        assertTrue(search("qwertyuiop").isEmpty())
    }

    @Test
    fun `half-remembered words find the right knob`() {
        assertTop("buzz", "display.haptics")
        assertTop("dnd", "alerts.bypass_dnd")
        // The urgent bands merely mention DND; the switch that decides it must win.
        assertTop("do not disturb", "alerts.bypass_dnd")
        assertTop("savgol", "graph.smoothing")
        assertTop("erase", "data.reset")
        assertTop("wallpaper", "display.background_opacity")
        assertTop("hypoglycaemia", "alarm.urgent_low")
        assertTop("stacking", "calc.rail_iob_ceiling")
        assertTop("rssi", "signal.weak_enabled")
        assertTop("factory reset", "data.reset")
        assertTop("e2e", "privacy.system_backup_e2e")
        assertTop("end-to-end", "privacy.system_backup_e2e")
        assertTop("encrypted cloud", "privacy.system_backup_e2e")
        assertTop("medication names", "privacy.med_hide_names")
        assertTop("pill", "privacy.med_hide_names")
        assertTop("pedometer", "privacy.record_steps")
        assertTop("record steps", "privacy.record_steps")
        assertTop("trackers", "trackers.list")
        assertTop("caffeine", "trackers.list")
        assertTop("keep captured faces", "polyphemus.keep_faces")
        assertTop("keep reports", "polyphemus.keep_reports")
        assertTop("language", "display.language")
        assertTop("csv", "data.export")
        assertTop("spreadsheet", "data.export")
        assertTop("clinician", "data.report")
        assertTop("health report", "data.report")
    }

    @Test
    fun `the insulin preset is picked per dose, so Settings does not index it`() {
        assertEquals(null, SettingsIndex.byId("curves.rapid_preset"))
        assertEquals(null, SettingsIndex.byId("curves.basal_preset"))
        for (brand in listOf("humalog", "novorapid", "fiasp", "lyumjev", "tresiba", "toujeo")) {
            assertTrue("$brand -> ${search(brand).map { it.id }}", search(brand).isEmpty())
        }
    }

    @Test
    fun `a1c finds the stats target band`() {
        val hits = search("a1c").map { it.id }
        assertTrue("a1c -> $hits", "display.target_low" in hits && "display.target_high" in hits)
    }

    @Test
    fun `risk finds the calculator objective`() {
        assertTrue("calc.objective" in search("risk").map { it.id })
        assertTrue("calc.objective" in search("kovatchev").map { it.id })
    }

    @Test
    fun `matching is case-insensitive`() {
        assertEquals(search("dnd").map { it.id }, search("DND").map { it.id })
        assertEquals(search("Savgol").map { it.id }, search("savgol").map { it.id })
    }

    @Test
    fun `a word prefix matches mid-label`() {
        val hits = search("vib").map { it.id }
        assertTrue("vib -> $hits", "alerts.warning_vibration" in hits && "alerts.critical_vibration" in hits)
    }

    @Test
    fun `multiple tokens narrow rather than widen`() {
        val low = search("low").map { it.id }
        val urgentLow = search("urgent low").map { it.id }
        assertEquals("alarm.urgent_low", urgentLow.first())
        assertTrue("a conjunction must not match more than its parts", urgentLow.size < low.size)
        assertTrue(urgentLow.all { it in low })
    }

    @Test
    fun `colliding labels are both reachable and separated by their subtitle`() {
        val hits = search("iob ceiling").map { it.id }
        assertTrue("iob ceiling -> $hits", "calc.rail_iob_ceiling" in hits && "calc.iob_ceiling_units" in hits)
        val rail = SettingsIndex.byId("calc.rail_iob_ceiling")!!
        val threshold = SettingsIndex.byId("calc.iob_ceiling_units")!!
        assertEquals(EnglishStrings[rail.label], EnglishStrings[threshold.label])
        assertTrue(
            "the two must not read identically",
            EnglishStrings[rail.subtitle] != EnglishStrings[threshold.subtitle],
        )
    }

    @Test
    fun `a label beats a passing mention in someone else's prose`() {
        assertEquals("alerts.snooze", search("snooze").first().id)
        assertEquals("graph.ceiling", search("ceiling").first().id)
    }

    private fun search(query: String): List<SettingsKnob> =
        searchSettings(query, SettingsIndex.ALL) { EnglishStrings[it] }

    private fun assertTop(query: String, expectedId: String) {
        val hits = search(query)
        assertTrue("\"$query\" found nothing", hits.isNotEmpty())
        assertEquals("\"$query\" ranked ${hits.map { it.id }}", expectedId, hits.first().id)
    }
}

/** Gradle runs unit tests with the module directory as the working directory. */
private fun screensDir(): File {
    val dir = File(System.getProperty("user.dir"), "src/main/kotlin/com/polyphemus/feature/settings")
    assertTrue("cannot find the settings sources at ${dir.absolutePath}", dir.isDirectory)
    return dir
}

private val BLOCK_COMMENT = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
private val LINE_COMMENT = Regex("""//[^\n]*""")

private val ANCHORING_CALL = Regex("""\b(IntStepper|DoubleStepper|ToggleRow|ChipPicker|DropdownPicker|SettingsAnchor)\s*\(""")

private fun anchorCallSites(file: File): Int {
    assertTrue("missing source file ${file.name}", file.isFile)
    val body = LINE_COMMENT.replace(BLOCK_COMMENT.replace(file.readText(), ""), "")
    return ANCHORING_CALL.findAll(body).count()
}

private val SCREEN_SOURCES = mapOf(
    SettingsScreenKey.DISPLAY to "DisplaySettingsScreen.kt",
    SettingsScreenKey.GRAPH to "GraphSettingsScreen.kt",
    SettingsScreenKey.ALARM_THRESHOLDS to "AlarmThresholdsScreen.kt",
    SettingsScreenKey.SIGNAL to "SignalSafetyScreen.kt",
    SettingsScreenKey.ALERTS to "AlertsSettingsScreen.kt",
    SettingsScreenKey.DEVICE_TEMP to "DeviceTempAlertScreen.kt",
    SettingsScreenKey.FORECAST to "ForecastSettingsScreen.kt",
    SettingsScreenKey.CALCULATOR to "CalculatorSettingsScreen.kt",
    SettingsScreenKey.CURVES to "CurveParamsScreen.kt",
    SettingsScreenKey.NIGHTSCOUT to "NightscoutSettingsScreen.kt",
    SettingsScreenKey.LINK to "LinkSettingsScreen.kt",
    SettingsScreenKey.POWER to "PowerSettingsScreen.kt",
    SettingsScreenKey.BACKGROUND to "BackgroundSettingsScreen.kt",
    SettingsScreenKey.PRIVACY to "PrivacySettingsScreen.kt",
    SettingsScreenKey.POLYPHEMUS to "PolyphemusSettingsScreen.kt",
    SettingsScreenKey.TRACKERS to "TrackersSettingsScreen.kt",
    SettingsScreenKey.DATA to "DataSettingsScreen.kt",
    SettingsScreenKey.CGM to "CgmSettingsScreen.kt",
    SettingsScreenKey.GAMES to "GameSettingsScreen.kt",
)

private val KNOB_FREE_SOURCES = setOf(
    "SettingsScreen.kt",
    "AboutScreen.kt",
    "BiohackerModeScreen.kt",
    "PermissionsScreen.kt",
)

private val INFRASTRUCTURE_SOURCES = setOf(
    "SettingsComponents.kt",
    "SettingsAnchors.kt",
    "SettingsIndex.kt",
    "SettingsSearch.kt",
)
