package com.polyphemus.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

class MedicationPlanTest {
    private val berlin = ZoneId.of("Europe/Berlin")

    private fun med(vararg times: Int, weekdays: Int = MedicationSchedule.EVERY_DAY, from: Long = 0L, id: Long = 1L) = Medication(
        id = id, clientId = "c$id", name = "m", dose = null, note = null,
        schedule = MedicationSchedule.of(times.toList(), weekdays), active = true, remind = true,
        scheduleFromMs = from, createdAtMs = 0L, updatedAtMs = 0L,
    )

    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int, zone: ZoneId) =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    /** Drives the alarm loop the app runs: ring at next(), post due(), mark handled. */
    private fun ring(
        meds: List<Medication>,
        fromMs: Long,
        toMs: Long,
        zone: (Long) -> ZoneId,
    ): List<Pair<Long, Long>> {
        var handled = MedicationPlan.localOf(fromMs, zone(fromMs))
        var now = fromMs
        val fired = ArrayList<Pair<Long, Long>>()
        repeat(10_000) {
            val z = zone(now)
            val at = MedicationPlan.next(meds, handled, now, z) ?: return fired
            if (at > toMs) return fired
            now = at
            val z2 = zone(now)
            MedicationPlan.due(meds, handled, now, z2).forEach { (m, s) -> fired += m.id to s.atMs }
            val nowLocal = MedicationPlan.localOf(now, z2)
            check(nowLocal.isAfter(handled)) { "rang at $nowLocal without passing $handled: the alarm would spin" }
            handled = nowLocal
        }
        error("the alarm loop did not settle")
    }

    @Test
    fun `a slot in a DST gap rings once, at the shifted wall time`() {
        val s = MedicationSchedule.of(listOf(2 * 60 + 30), MedicationSchedule.EVERY_DAY).slotsOn(LocalDate.of(2026, 3, 29), berlin)
        assertEquals(1, s.size)
        assertEquals(LocalDateTime.of(2026, 3, 29, 3, 30), s[0].local)
        val fired = ring(listOf(med(150)), ms(2026, 3, 28, 12, 0, berlin), ms(2026, 3, 30, 12, 0, berlin)) { berlin }
        assertEquals(listOf(ms(2026, 3, 29, 3, 30, berlin), ms(2026, 3, 30, 2, 30, berlin)), fired.map { it.second })
    }

    @Test
    fun `a slot in a DST overlap rings once, on the first pass`() {
        val fired = ring(listOf(med(150)), ms(2026, 10, 24, 12, 0, berlin), ms(2026, 10, 26, 12, 0, berlin)) { berlin }
        val first = ZonedDateTime.of(LocalDateTime.of(2026, 10, 25, 2, 30), berlin).toInstant().toEpochMilli()
        assertEquals(listOf(first, ms(2026, 10, 26, 2, 30, berlin)), fired.map { it.second })
    }

    @Test
    fun `starting inside the repeated hour rings the slot once and does not spin`() {
        val start = ZonedDateTime.of(LocalDateTime.of(2026, 10, 25, 2, 10), berlin).withLaterOffsetAtOverlap()
            .toInstant().toEpochMilli()
        val handled = MedicationPlan.localOf(start, berlin)
        val later = ZonedDateTime.of(LocalDateTime.of(2026, 10, 25, 2, 30), berlin).withLaterOffsetAtOverlap()
            .toInstant().toEpochMilli()
        assertEquals(later, MedicationPlan.next(listOf(med(150)), handled, start, berlin))
        val fired = ring(listOf(med(150)), start, start + 3_600_000L) { berlin }
        val slot = ZonedDateTime.of(LocalDateTime.of(2026, 10, 25, 2, 30), berlin).toInstant().toEpochMilli()
        assertEquals(listOf(slot), fired.map { it.second })
    }

    @Test
    fun `flying west after the 08 00 dose does not ring it again`() {
        val dubai = ZoneId.of("Asia/Dubai")
        val london = ZoneId.of("Europe/London")
        val landed = ms(2026, 12, 7, 5, 0, london)
        val fired = ring(listOf(med(480)), ms(2026, 12, 7, 6, 0, dubai), ms(2026, 12, 8, 12, 0, london)) {
            if (it < landed) dubai else london
        }
        assertEquals(listOf(ms(2026, 12, 7, 8, 0, dubai), ms(2026, 12, 8, 8, 0, london)), fired.map { it.second })
    }

    @Test
    fun `flying east past a slot rings it once on arrival`() {
        val dubai = ZoneId.of("Asia/Dubai")
        val london = ZoneId.of("Europe/London")
        val handled = LocalDateTime.of(2026, 12, 7, 7, 0)
        val arrive = ms(2026, 12, 7, 20, 0, dubai)
        val due = MedicationPlan.due(listOf(med(480)), handled, arrive, dubai)
        assertEquals(listOf(ms(2026, 12, 7, 8, 0, dubai)), due.map { it.second.atMs })
        assertEquals(arrive, MedicationPlan.next(listOf(med(480)), handled, arrive, dubai))
        assertTrue(MedicationPlan.due(listOf(med(480)), handled, ms(2026, 12, 7, 6, 0, london), london).isEmpty())
    }

    @Test
    fun `a clock set back rings nothing twice`() {
        val handled = LocalDateTime.of(2026, 12, 7, 9, 0)
        val back = ms(2026, 12, 7, 7, 0, berlin)
        assertTrue(MedicationPlan.due(listOf(med(480)), handled, back, berlin).isEmpty())
        assertEquals(ms(2026, 12, 8, 8, 0, berlin), MedicationPlan.next(listOf(med(480)), handled, back, berlin))
    }

    @Test
    fun `several missed slots post only the newest`() {
        val due = MedicationPlan.due(
            listOf(med(480, 720, 1200)), LocalDateTime.of(2026, 12, 7, 7, 0), ms(2026, 12, 7, 21, 0, berlin), berlin,
        )
        assertEquals(listOf(ms(2026, 12, 7, 20, 0, berlin)), due.map { it.second.atMs })
    }

    @Test
    fun `slots before the schedule took effect never ring`() {
        val from = ms(2026, 12, 7, 9, 0, berlin)
        val due = MedicationPlan.due(
            listOf(med(480, from = from)), LocalDateTime.of(2026, 12, 7, 7, 0), ms(2026, 12, 7, 10, 0, berlin), berlin,
        )
        assertTrue(due.isEmpty())
    }

    @Test
    fun `the weekday mask picks the days`() {
        val mondays = 1 shl (DayOfWeek.MONDAY.value - 1)
        val m = med(480, weekdays = mondays)
        val next = MedicationPlan.nextDue(m, ms(2026, 12, 8, 12, 0, berlin), berlin)
        assertEquals(ms(2026, 12, 14, 8, 0, berlin), next?.atMs)
    }

    @Test
    fun `as needed, archived or muted medications never ring`() {
        val handled = LocalDateTime.of(2026, 12, 7, 7, 0)
        val now = ms(2026, 12, 7, 9, 0, berlin)
        val meds = listOf(med(), med(480).copy(active = false), med(480).copy(remind = false))
        assertTrue(MedicationPlan.due(meds, handled, now, berlin).isEmpty())
        assertNull(MedicationPlan.next(meds, handled, now, berlin))
        assertNull(MedicationPlan.nextDue(med(), now, berlin))
    }

    @Test
    fun `adherence counts taken slots against scheduled ones from the later start`() {
        val from = ms(2026, 12, 5, 0, 0, berlin)
        val m = med(480, 1200, from = ms(2026, 12, 6, 12, 0, berlin))
        val now = ms(2026, 12, 7, 21, 0, berlin)
        fun intake(at: Long?, status: String) = MedicationIntake(0, "", 1, at, at ?: now, 60, status, null, 0)
        val intakes = listOf(
            intake(ms(2026, 12, 6, 20, 0, berlin), IntakeStatus.TAKEN),
            intake(ms(2026, 12, 7, 8, 0, berlin), IntakeStatus.SKIPPED),
            intake(ms(2026, 12, 7, 20, 0, berlin), IntakeStatus.TAKEN),
            intake(null, IntakeStatus.TAKEN),
        )
        val a = MedicationPlan.adherence(m, intakes, from, now, berlin)!!
        assertEquals(Adherence(2, 3, m.scheduleFromMs), a)
        assertNull(MedicationPlan.adherence(med(), intakes, from, now, berlin))
    }

    @Test
    fun `the schedule decodes what it encodes, dropping junk`() {
        val s = MedicationSchedule.decode("1200, 480,x,480,9999", 0xFF)
        assertEquals(listOf(480, 1200), s.timesMin)
        assertEquals(MedicationSchedule.EVERY_DAY, s.weekdays)
        assertEquals("480,1200", s.encodeTimes())
    }
}
