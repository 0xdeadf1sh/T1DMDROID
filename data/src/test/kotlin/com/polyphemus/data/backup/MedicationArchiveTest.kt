package com.polyphemus.data.backup

import com.polyphemus.data.db.MedicationEntity
import com.polyphemus.data.db.MedicationIntakeEntity
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter

class MedicationArchiveTest {

    private fun render(write: (Archive.RecordWriter) -> Unit): String {
        val sw = StringWriter()
        write(Archive.RecordWriter(sw))
        return sw.toString()
    }

    private fun parse(line: String) = Archive.json.parseToJsonElement(line.trim()).jsonObject

    private val med = MedicationEntity(
        id = 9, clientId = "med-1", name = "Metformin \"XR\"", dose = "500 mg", note = null, timesMin = "480,1200",
        weekdays = 0x1F, active = true, remind = false, scheduleFromMs = 1_000L, createdAtMs = 900L, updatedAtMs = 1_100L,
    )

    private fun intake(cid: String, at: Long, ua: Long = at) = MedicationIntakeEntity(
        id = 4, clientId = cid, medicationId = 9, scheduledMs = at, atMs = at + 60_000L, tzOffsetMin = 240,
        status = "taken", note = "with food", updatedAtMs = ua,
    )

    @Test
    fun `a medication round-trips whole except its rowid`() {
        val line = render { Archive.write(it, med) }
        assertTrue(line.startsWith("{\"t\":\"medication\""))
        assertFalse(line.contains("\"n\""))
        assertEquals(med.copy(id = 0), Archive.readMedication(parse(line)))
    }

    @Test
    fun `an intake carries its medication by cid, not by rowid`() {
        val i = intake("i-1", 5_000L)
        val line = render { Archive.write(it, i, "med-1") }
        assertFalse(line.contains("\"medicationId\""))
        val (mcid, back) = Archive.readMedicationIntake(parse(line))
        assertEquals("med-1", mcid)
        assertEquals(i.copy(id = 0, medicationId = 0), back)
        val asNeeded = i.copy(scheduledMs = null)
        assertEquals(asNeeded.copy(id = 0, medicationId = 0), Archive.readMedicationIntake(parse(render { Archive.write(it, asNeeded, "m") })).second)
    }

    @Test
    fun `an intake record missing its medication is refused`() {
        val line = render { Archive.write(it, intake("i-1", 5_000L), "med-1") }.replace(",\"mcid\":\"med-1\"", "")
        assertTrue(runCatching { Archive.readMedicationIntake(parse(line)) }.isFailure)
    }

    @Test
    fun `restore drops deleted, held and orphan intakes and maps the rest to local ids`() {
        val ids = mapOf("med-1" to 42L)
        val held = hashSetOf("held")
        val deletions = mapOf("gone" to 9_000L, "undone" to 1_000L)
        val incoming = listOf(
            "med-1" to intake("fresh", 1_000L),
            "med-1" to intake("held", 2_000L),
            "med-1" to intake("gone", 3_000L, ua = 3_000L),
            "med-1" to intake("undone", 4_000L, ua = 4_000L),
            "other" to intake("orphan", 5_000L),
            "med-1" to intake("fresh", 1_000L),
        )
        val fresh = Archive.freshIntakes(ids, held, deletions, incoming)
        assertEquals(listOf("fresh", "undone"), fresh.map { it.clientId })
        assertTrue(fresh.all { it.medicationId == 42L })
    }

    @Test
    fun `a medication deleted here stays deleted unless the archive's copy is newer`() {
        val older = med.copy(clientId = "gone", updatedAtMs = 1_100L)
        val newer = med.copy(clientId = "edited", updatedAtMs = 5_000L)
        val deletions = mapOf("gone" to 2_000L, "edited" to 2_000L)
        val live = Archive.freshMedications(deletions, listOf(med, older, newer))
        assertEquals(listOf("med-1", "edited"), live.map { it.clientId })
    }
}
