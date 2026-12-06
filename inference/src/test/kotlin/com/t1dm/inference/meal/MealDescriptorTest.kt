package com.t1dm.inference.meal

import com.t1dm.core.model.MealModelKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class MealDescriptorTest {
    private fun dish(label: String = """{"name":"Pizza","carbs_per_100g":26,"gi":60,"serving_g":200}""") = JSONObject(
        """{"format":1,"id":"dish-a","kind":"dish","artifact":"dish-a.pte",
            "input":{"size":224,"resize":256,"mean":[0.485,0.456,0.406],"std":[0.229,0.224,0.225]},
            "labels":[$label,{"name":"Steak","carbs_per_100g":0,"gi":null,"serving_g":250}]}""",
    )

    @Test
    fun parsesDish() {
        val d = MealDescriptor.parse(dish())
        assertEquals(MealModelKind.DISH, d.kind)
        assertEquals(2, d.labels.size)
        assertEquals(26.0, d.labels[0].carbsPer100g, 0.0)
        assertNull(d.labels[1].gi)
        assertEquals(256, d.resize)
    }

    @Test
    fun carbsNeedsNoLabels() {
        val d = MealDescriptor.parse(
            JSONObject(
                """{"format":1,"id":"c","kind":"carbs","artifact":"c.pte","output":{"max_g":250},
                    "input":{"size":224,"mean":[0,0,0],"std":[1,1,1]}}""",
            ),
        )
        assertEquals(MealModelKind.CARBS, d.kind)
        assertEquals(224, d.resize)
        assertEquals(250.0, d.maxG, 0.0)
    }

    @Test
    fun refusesCarbsOver100PerHundredGrams() {
        assertThrows(IllegalArgumentException::class.java) {
            MealDescriptor.parse(dish("""{"name":"X","carbs_per_100g":120,"gi":null,"serving_g":100}"""))
        }
    }

    @Test
    fun refusesArtifactPath() {
        val o = dish().put("artifact", "../x.pte")
        assertThrows(IllegalArgumentException::class.java) { MealDescriptor.parse(o) }
    }

    @Test
    fun refusesUnknownKind() {
        assertThrows(IllegalArgumentException::class.java) { MealDescriptor.parse(dish().put("kind", "bg")) }
    }
}
