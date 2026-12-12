package com.polyphemus.feature.analyze

import com.polyphemus.analyze.Fail
import com.polyphemus.analyze.face.FaceMeta
import com.polyphemus.analyze.specialist.SkinMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LabelsTest {
    private fun up(rel: String): File =
        generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, rel) }.first { it.exists() }

    private val meta = FaceMeta.parse(up("analyze/src/test/resources/face/heads_packed.json").readText())

    private fun strings(dir: String): Map<String, String> =
        Regex("""<string name="([a-z0-9_]+)">(.*?)</string>""")
            .findAll(up("feature/analyze/src/main/res/$dir/strings.xml").readText())
            .associate { it.groupValues[1] to it.groupValues[2] }

    @Test
    fun `ids outside the fixed vocabularies become sentence-case text`() {
        assertEquals("Future group", idLabel("future_group"))
        assertEquals("MEL", idLabel("MEL"))
        assertEquals("Esotropia", idLabel("esotropia"))
        assertNull(groupText("future_group"))
    }

    @Test
    fun `every face group and specialist group of face-v2_1 has a string in all four locales`() {
        assertEquals(40, meta.groups.size)
        assertTrue(meta.groups.containsAll(meta.specGroups))
        val locales = listOf("values", "values-de", "values-fr", "values-tr").associateWith { strings(it) }
        for (g in meta.groups) {
            assertNotNull(g, groupText(g))
            locales.forEach { (dir, s) -> assertTrue("$dir: $g", !s["analyze_group_$g"].isNullOrBlank()) }
        }
    }

    @Test
    fun `English group labels keep their acronyms`() {
        val en = strings("values")
        assertEquals("HIV/AIDS", en["analyze_group_hiv_aids"])
        assertEquals("COPD/chronic respiratory", en["analyze_group_copd_chronic_resp"])
        assertEquals("Motor neuron disease/ALS", en["analyze_group_motor_neuron_als"])
        assertEquals("GI cancer", en["analyze_group_cancer_gi"])
        assertEquals("Pituitary/adrenal", en["analyze_group_pituitary_adrenal"])
        assertEquals("Strabismus", en["analyze_group_eye_strabismus"])
    }

    @Test
    fun `face result headings set the entered values apart from the outputs in all four locales`() {
        val keys = listOf("analyze_res_entered", "analyze_res_output", "analyze_age_photo", "analyze_res_age")
        for (dir in listOf("values", "values-de", "values-fr", "values-tr")) {
            val s = strings(dir)
            val texts = keys.map { s[it] }
            texts.forEachIndexed { i, t -> assertTrue("$dir: ${keys[i]}", !t.isNullOrBlank()) }
            assertEquals(dir, keys.size, texts.toSet().size)
        }
        assertEquals("Entered", strings("values")["analyze_res_entered"])
    }

    @Test
    fun `every fixed vocabulary entry has a string`() {
        SkinMeta.SITES.forEach { assertNotNull(it, siteText(it)) }
        listOf("White", "Black", "Latino_Hispanic", "East Asian", "Southeast Asian", "Indian", "Middle Eastern")
            .forEach { assertNotNull(it, raceText(it)) }
        val tasks = listOf(
            "dr_grade", "normal", "dr", "dr_referable", "glaucoma", "glaucoma_referable", "amd", "cataract", "myopia_path",
            "hypertensive", "rvo", "erm", "drusen", "optic_disc", "tessellation", "csr", "laser", "pseudophakia", "red_eye",
            "pterygium", "keratitis", "corneal_opacity", "strabismus", "anemia", "hb", "keratitis_type", "strabismus_type",
            "malignant", "dx", "melanocytic", "white_coating", "yellow_coating", "peeled_coating", "red", "red_dots",
            "cracked", "tooth_marked",
        )
        tasks.forEach { assertNotNull(it, taskText(it)) }
        assertNull(taskText("future_task"))
    }

    @Test
    fun `every failure line exists in all four locales and names no raw code`() {
        val en = strings("values").filterKeys { it.startsWith("analyze_fail_") || it.startsWith("analyze_job_") }
        assertTrue(en.size > 40)
        for (dir in listOf("values-de", "values-fr", "values-tr")) {
            val s = strings(dir)
            en.keys.forEach { assertTrue("$dir: $it", !s[it].isNullOrBlank()) }
        }
        val raw = Regex("""\b[1-5][0-9][0-9]\b|[a-z]+_[a-z]+""")
        en.forEach { (k, v) -> assertNull("$k: $v", raw.find(v)) }
        val jobs = listOf("fast_unreachable", "keys_replaced", "no_keyset", "revoked", "cancelled", "bad_ciphertext")
        val distinct = Fail.entries.map { failText(it) } + jobs.map { jobFailText(it) }
        assertEquals(Fail.entries.size + jobs.size, distinct.toSet().size)
        assertEquals(failText(Fail.JOB_FAILED), jobFailText("future_error"))
    }
}
