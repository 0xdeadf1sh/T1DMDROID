package com.polyphemus.analyze.specialist

import com.polyphemus.analyze.AnalyzeController
import com.polyphemus.analyze.face.FaceMeta
import com.polyphemus.analyze.face.Sex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The packs as the server serves them, against rows of their `check_ref.json`. */
class SpecialistReferenceTest {
    private fun text(path: String) = javaClass.getResource(path)!!.readText()

    private fun meta(id: String) = SpecialistMeta.parse(text("/specialist/$id/heads_packed.json"))

    private fun rows(id: String) =
        Json.parseToJsonElement(text("/specialist/$id/reference.json")).jsonObject.getValue("rows").jsonArray.map { it.jsonObject }

    private fun JsonObject.doubles(k: String) = getValue(k).jsonArray.map { it.jsonPrimitive.double }

    @Test
    fun `every pack passes the checks the app runs before download and before submission`() {
        val expect = mapOf(
            "fundus" to Triple(448, "2d346708fac2436e", "3e4a5aedf92a7d38"),
            "eye" to Triple(384, "8437f5994e8c405a", "bc50a7afc6724f23"),
            "skin" to Triple(384, "ae3125e3c32e60d7", "a3013beb4342a081"),
            "tongue" to Triple(384, "42c8245b74fe671e", "faf72dc2cdfc123b"),
        )
        for (model in SpecialistModel.entries) {
            val m = meta(model.id)
            SpecialistMath.checkLayout(model, m)
            model.modalities.forEach { SpecialistMath.shown(m, it) }
            val (res, pte, proj) = expect.getValue(model.id)
            assertEquals(model.id, res, m.res)
            assertEquals(model.id, pte, m.embedderSha16)
            assertEquals(model.id, proj, m.projSha16)
            assertTrue(model.id, m.tta)
            assertEquals(model.id, if (model == SpecialistModel.SKIN) model.modalities.toSet() else emptySet<String>(), m.rotatable)
        }
    }

    @Test
    fun `header lines equal the metadata and the contract layouts used for absent packs`() {
        val layouts = AnalyzeController.SPECIALIST_LAYOUTS.toMap()
        for (model in SpecialistModel.entries) {
            val first = text("/specialist/${model.id}/heads_packed.hdr").lines().first()
            assertEquals(model.id, layouts.getValue(model.id), first)
            val m = meta(model.id)
            assertEquals(model.id, "v2 ${m.d} 4096 ${m.o} ${m.k} ${m.dCov}", first)
        }
    }

    @Test
    fun `input assembly reproduces the reference x after the projection`() {
        for (model in SpecialistModel.entries) {
            val m = meta(model.id)
            for ((i, row) in rows(model.id).withIndex()) {
                val e = DoubleArray(m.k) { it * 0.001 - 0.05 }
                val x = SpecialistMath.input(model, m, e, row.token(), row.skin())
                val where = "${model.id} row $i"
                assertEquals(where, m.d, x.size)
                for (j in 0 until m.k) assertEquals(where, e[j], x[j], 0.0)
                val cov = row.doubles("x_cov")
                assertEquals(where, m.dCov, cov.size)
                for (j in cov.indices) assertEquals("$where slot ${m.k + j}", cov[j], x[m.k + j], 1e-12)
            }
        }
    }

    @Test
    fun `decoding the reference outputs gives the reference values, masks included`() {
        for (model in SpecialistModel.entries) {
            val m = meta(model.id)
            for ((i, row) in rows(model.id).withIndex()) {
                val y = row.doubles("y").toDoubleArray()
                val got = SpecialistMath.decode(m, y, row.token()).associateBy { it.task }
                val want = row.getValue("decoded").jsonObject
                val where = "${model.id} row $i"
                assertEquals(where, want.filterValues { it !is JsonNull }.keys, got.keys)
                for ((task, v) in want) {
                    if (v is JsonNull) {
                        assertNull("$where $task", got[task])
                        continue
                    }
                    val ref = (v as JsonArray).map { it.jsonPrimitive.doubleOrNull!! }
                    val values = got.getValue(task).values.map { it.second }
                    assertEquals("$where $task", ref.size, values.size)
                    for (j in ref.indices) assertEquals("$where $task[$j]", ref[j], values[j], 1e-9)
                }
            }
        }
    }

    @Test
    fun `identity calibration is labelled raw where the contract says so`() {
        val eye = SpecialistMath.decode(meta("eye"), DoubleArray(32), "external").associateBy { it.task }
        assertEquals(false, eye.getValue("anemia").calibrated)
        assertEquals(false, eye.getValue("strabismus_type").calibrated)
        assertEquals(false, eye.getValue("hb").calibrated)
        assertEquals(true, eye.getValue("strabismus").calibrated)
    }

    @Test
    fun `face pack header and metadata agree`() {
        val m = FaceMeta.parse(text("/face/heads_packed.json"))
        val first = text("/face/heads_packed.hdr").lines().first().split(' ')
        assertEquals(listOf("v2", "${m.d}", "4096", "${m.o}", "${m.dEmbed}", "${m.dCov}"), first.take(6))
        assertTrue(first.contains("contract=${m.contract}"))
        assertTrue(first.contains("year_slot=${m.yearSlot}"))
        assertTrue(first.contains("year_hinge_slot=${m.yearHingeSlot}"))
        assertTrue(first.contains("year_max=${m.yearMax.toInt()}"))
    }

    private fun JsonObject.token() = getValue("token").jsonPrimitive.content

    private fun JsonObject.skin(): SkinMeta? {
        val s = this["skin"] as? JsonObject ?: return null
        val sex = when (s["sex"]?.jsonPrimitive?.contentOrNull) {
            "male" -> Sex.MALE
            "female" -> Sex.FEMALE
            else -> null
        }
        return SkinMeta(s.getValue("age").jsonPrimitive.double, sex, s.getValue("site").jsonPrimitive.content)
    }
}
