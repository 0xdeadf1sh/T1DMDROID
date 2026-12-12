package com.polyphemus.feature.health

import com.polyphemus.core.model.IntakeStatus
import com.polyphemus.core.model.Medication
import com.polyphemus.core.model.MedicationIntake
import com.polyphemus.core.model.MedicationSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class MedicationsTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val day = LocalDate.of(2026, 12, 7)

    private fun ms(h: Int, m: Int = 0) = ZonedDateTime.of(day.atTime(h, m), zone).toInstant().toEpochMilli()

    private fun med(id: Long, name: String, vararg times: Int, active: Boolean = true) = Medication(
        id = id, clientId = "c$id", name = name, dose = null, note = null,
        schedule = MedicationSchedule.of(times.toList(), MedicationSchedule.EVERY_DAY), active = active, remind = true,
        scheduleFromMs = 0, createdAtMs = 0, updatedAtMs = 0,
    )

    private fun intake(med: Long, slot: Long?, at: Long, status: String = IntakeStatus.TAKEN) =
        MedicationIntake(0, "", med, slot, at, 60, status, null, 0)

    @Test
    fun `today's doses run in ring order with their answers, archived ones left out`() {
        val meds = listOf(med(1, "B", 1200, 480), med(2, "A", 480), med(3, "Old", 600, active = false))
        val answer = intake(1, ms(8), ms(8, 5))
        val rows = doseRows(meds, listOf(answer), day, zone)
        assertEquals(listOf("A" to ms(8), "B" to ms(8), "B" to ms(20)), rows.map { it.med.name to it.slot.atMs })
        assertNull(rows[0].answer)
        assertEquals(answer, rows[1].answer)
    }

    @Test
    fun `as-needed doses count by local day`() {
        val m = med(5, "Ibuprofen")
        val list = listOf(
            intake(5, null, ms(9)),
            intake(5, null, ms(23, 30)),
            intake(5, null, ms(0, 0) - 60_000),
            intake(5, null, ms(10), IntakeStatus.SKIPPED),
            intake(6, null, ms(11)),
        )
        assertEquals(2, takenOn(m, list, day, zone))
    }

    @Test
    fun `a draft saves only with a name, and with a weekday when it has times`() {
        assertNull(MedicationDraft(name = "  ").toMedication(null))
        assertNull(MedicationDraft(name = "X", timesMin = listOf(480), weekdays = 0).toMedication(null))
        val asNeeded = MedicationDraft(name = " insulin ", weekdays = 0).toMedication(null)
        assertNotNull(asNeeded)
        assertEquals("insulin", asNeeded!!.name)
        val base = med(9, "Old", 480)
        val edited = MedicationDraft.of(base).copy(name = "New", dose = " 1 tablet ").toMedication(base)!!
        assertEquals(base.copy(name = "New", dose = "1 tablet"), edited)
    }

    @Test
    fun `the schedule reads as times, then days when not every day`() {
        assertEquals("08:00, 20:00", scheduleText(MedicationSchedule.of(listOf(1200, 480), 0x7F), Locale.ROOT))
        assertEquals("08:00 | Mon Wed", scheduleText(MedicationSchedule.of(listOf(480), 0b101), Locale.ENGLISH))
        assertEquals("", scheduleText(MedicationSchedule.of(emptyList(), 0x7F), Locale.ROOT))
    }
}
