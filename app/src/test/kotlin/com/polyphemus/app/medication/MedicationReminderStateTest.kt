package com.polyphemus.app.medication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class MedicationReminderStateTest {

    @Test
    fun `the handled mark round-trips and a damaged one reads as absent`() {
        val t = LocalDateTime.of(2026, 3, 29, 3, 30)
        assertEquals(t, MedicationReminders.decodeHandled(MedicationReminders.encodeHandled(t)))
        assertNull(MedicationReminders.decodeHandled("yesterday"))
        assertNull(MedicationReminders.decodeHandled(null))
    }

    @Test
    fun `snoozes round-trip and a damaged entry drops alone`() {
        val s = listOf(Snooze(3, 1_000L, 2_000L), Snooze(7, 5_000L, 6_000L))
        assertEquals(s, MedicationReminders.decodeSnoozes(MedicationReminders.encodeSnoozes(s)))
        assertEquals(listOf(Snooze(7, 5_000L, 6_000L)), MedicationReminders.decodeSnoozes("3:x:2;7:5000:6000;;"))
        assertEquals(emptyList<Snooze>(), MedicationReminders.decodeSnoozes(null))
    }

    @Test
    fun `the reminder channel is not a glucose alarm channel`() {
        assertEquals(false, MedicationReminders.CHANNEL.startsWith("t1dm.alerts"))
    }
}
