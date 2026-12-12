package com.polyphemus.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackersTest {

    private val manual = MeasurementType.entries.map { it.key }

    @Test
    fun `nothing switched leaves every manual tracker off and medications on`() {
        assertEquals(setOf(Trackers.MEDICATIONS), Trackers.resolve(emptyMap()))
        assertEquals(setOf(Trackers.MEDICATIONS), Trackers.resolve(Trackers.decode(null)))
        assertTrue(manual.none { Trackers.defaultOn(it) })
    }

    @Test
    fun `an explicit switch survives a round trip, on or off`() {
        val choices = mapOf("weight" to true, "spo2" to true, Trackers.MEDICATIONS to false)
        val back = Trackers.decode(Trackers.encode(choices))
        assertEquals(choices, back)
        assertEquals(setOf("weight", "spo2"), Trackers.resolve(back))
    }

    @Test
    fun `a manual tracker switched on then off reads as off`() {
        val raw = Trackers.encode(Trackers.decode(Trackers.encode(mapOf("ketone" to true))) + ("ketone" to false))
        assertEquals(setOf(Trackers.MEDICATIONS), Trackers.resolve(Trackers.decode(raw)))
    }

    @Test
    fun `unknown ids and malformed entries read as never switched`() {
        assertEquals(mapOf("weight" to true), Trackers.decode("weight=1,bogus=1,sleep,ldl=2,=1"))
        assertTrue(Trackers.decode("").isEmpty())
    }

    @Test
    fun `camera pulse and respiration chart with their manual trackers off`() {
        val on = Trackers.resolve(emptyMap())
        assertTrue(TwinVital.MEASURED.values.none { it.key in on })
        fun row(type: MeasurementType, source: String, ts: Long, v: Double) =
            Measurement(0, type.key, ts, 0, v, null, null, source, ts)
        val rows = listOf(
            row(MeasurementType.PULSE, MeasurementSource.CAMERA, 1, 61.0),
            row(MeasurementType.PULSE, MeasurementSource.MANUAL, 2, 70.0),
            row(MeasurementType.RESPIRATION, MeasurementSource.CAMERA, 3, 14.0),
        )
        val series = TwinVital.cameraSeries(rows)
        assertEquals(listOf(1L to 61.0), series[TwinVital.HEART_RATE.key])
        assertEquals(listOf(3L to 14.0), series[TwinVital.RESP_RATE.key])
    }

    @Test
    fun `the old whole-set key carries medications over and nothing else`() {
        assertEquals(setOf(Trackers.MEDICATIONS), Trackers.resolve(Trackers.fromLegacy("weight,sleep,medications")))
        assertEquals(emptySet<String>(), Trackers.resolve(Trackers.fromLegacy("weight,blood_pressure")))
        assertEquals(emptySet<String>(), Trackers.resolve(Trackers.fromLegacy("")))
    }
}
