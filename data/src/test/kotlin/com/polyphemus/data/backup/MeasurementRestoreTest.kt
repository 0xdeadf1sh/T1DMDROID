package com.polyphemus.data.backup

import com.polyphemus.data.db.EventTombstoneEntity
import com.polyphemus.data.db.MeasurementEntity
import com.polyphemus.data.db.TOMBSTONE_KIND_MEASUREMENT
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.StringWriter

/** ArchiveReader's merge rules via the codec; ArchiveRoundTripTest runs them on Room. */
class MeasurementRestoreTest {

    /** The repository's write rules, held in memory. */
    private class Phone {
        val rows = LinkedHashMap<String, MeasurementEntity>()
        val tombs = HashMap<String, EventTombstoneEntity>()

        fun log(cid: String, ts: Long, v: Double, now: Long) {
            rows[cid] = MeasurementEntity(0, cid, "weight", ts, 0, v, null, null, "manual", now)
        }

        fun edit(cid: String, ts: Long, now: Long) {
            rows[cid] = rows.getValue(cid).copy(tsMs = ts, updatedAtMs = now)
        }

        fun delete(cid: String, now: Long): MeasurementEntity {
            val r = rows.remove(cid)!!
            tombs[cid] = EventTombstoneEntity(
                cid, TOMBSTONE_KIND_MEASUREMENT, r.tsMs, 0, maxOf(now, r.updatedAtMs + 1), now,
            )
            return r
        }

        fun undo(r: MeasurementEntity) {
            val stamp = tombs.remove(r.clientId)?.updatedAt ?: Long.MIN_VALUE
            rows[r.clientId] = r.copy(updatedAtMs = maxOf(r.updatedAtMs, stamp + 1))
        }

        fun archive(): List<String> {
            val sw = StringWriter()
            val w = Archive.RecordWriter(sw)
            rows.values.forEach { Archive.write(w, it) }
            tombs.values.forEach { Archive.write(w, it) }
            return sw.toString().lines().filter { it.isNotBlank() }
        }

        fun restore(lines: List<String>) {
            val objs = lines.map { Archive.json.parseToJsonElement(it).jsonObject }
            val fileTombs = objs.filter { it.tag() == Archive.T_TOMBSTONE }.map(Archive::readTombstone)
            for (t in fileTombs) {
                if ((tombs[t.clientId]?.updatedAt ?: Long.MIN_VALUE) < t.updatedAt) tombs[t.clientId] = t
            }
            val incoming = objs.filter { it.tag() == Archive.T_MEASUREMENT }.map(Archive::readMeasurement)
            val held = rows.keys.toHashSet()
            val deletions = tombs.mapValues { it.value.updatedAt }
            Archive.freshMeasurements(held, deletions, incoming).forEach { rows[it.clientId] = it }
            for (t in fileTombs) {
                val live = rows[t.clientId] ?: continue
                if (Archive.retires(live.updatedAtMs, t.updatedAt)) rows.remove(t.clientId)
            }
        }
    }

    @Test
    fun `a row deleted after the archive stays deleted on restore`() {
        val p = Phone()
        p.log("a", 1_000, 70.0, now = 1_000)
        p.log("b", 2_000, 71.0, now = 2_000)
        val old = p.archive()
        p.delete("a", now = 5_000)
        p.restore(old)
        assertEquals(setOf("b"), p.rows.keys)
    }

    @Test
    fun `an edit that moved the instant does not re-add the old row`() {
        val p = Phone()
        p.log("a", 1_000, 70.0, now = 1_000)
        val old = p.archive()
        p.edit("a", 9_000, now = 9_500)
        p.restore(old)
        assertEquals(1, p.rows.size)
        assertEquals(9_000L, p.rows.getValue("a").tsMs)
    }

    @Test
    fun `an undone delete survives an archive taken while it was deleted`() {
        val p = Phone()
        p.log("a", 1_000, 70.0, now = 1_000)
        val gone = p.delete("a", now = 5_000)
        val mid = p.archive()
        p.undo(gone)
        assertNull(p.tombs["a"])
        p.restore(mid)
        assertEquals(setOf("a"), p.rows.keys)
    }

    @Test
    fun `restoring the same archive twice adds nothing the second time`() {
        val src = Phone()
        src.log("a", 1_000, 70.0, now = 1_000)
        src.log("b", 2_000, 71.0, now = 2_000)
        val file = src.archive()
        val p = Phone()
        p.restore(file)
        p.restore(file)
        assertEquals(setOf("a", "b"), p.rows.keys)
    }

    @Test
    fun `an archive from before cid restores once, however often it is read`() {
        val src = Phone()
        src.log("x", 1_000, 70.0, now = 1_000)
        val file = src.archive().map { it.replace(Regex("\"cid\":\"[^\"]*\","), "") }
        val p = Phone()
        p.restore(file)
        p.restore(file)
        assertEquals(listOf(Archive.legacyMeasurementId("weight", 1_000)), p.rows.keys.toList())
        p.delete(p.rows.keys.single(), now = 5_000)
        p.restore(file)
        assertEquals(emptySet<String>(), p.rows.keys)
    }
}
