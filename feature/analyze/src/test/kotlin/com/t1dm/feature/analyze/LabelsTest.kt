package com.t1dm.feature.analyze

import com.t1dm.analyze.specialist.SkinMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LabelsTest {
    @Test
    fun `open-ended ids become sentence-case text without underscores`() {
        assertEquals("Pituitary adrenal", idLabel("pituitary_adrenal"))
        assertEquals("Eye strabismus", idLabel("eye_strabismus"))
        assertEquals("MEL", idLabel("MEL"))
        assertEquals("Esotropia", idLabel("esotropia"))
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
}
