package com.polyphemus.feature.twin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TwinSystemsTest {
    private fun asset(name: String): ByteArray =
        (File("src/main/assets/$name").takeIf { it.exists() } ?: File("feature/twin/src/main/assets/$name")).readBytes()

    private val body by lazy { TwinBody.parse(asset("twin_body.bin")) }
    private val systems by lazy { TwinSystem.parse(asset("twin_systems.bin")) }

    @Test fun `vessels, cord and nerves are there`() =
        assertEquals(listOf("vessels", "cord", "nerves"), systems.map { it.name })

    @Test fun `vessels carry arteries and veins, nerves only nerves`() {
        fun classes(name: String) = systems.first { it.name == name }.attrs.filterIndexed { i, _ -> i % 2 == 1 }.toSet()
        assertEquals(setOf(TwinSystem.ARTERY, TwinSystem.VEIN), classes("vessels"))
        assertEquals(setOf(TwinSystem.NERVE), classes("nerves"))
    }

    @Test fun `every system stays within the body's bounds`() {
        val lo = FloatArray(3) { a -> (a until body.neutral.size step 3).minOf { body.neutral[it] } }
        val hi = FloatArray(3) { a -> (a until body.neutral.size step 3).maxOf { body.neutral[it] } }
        for (s in systems) {
            val p = FloatArray(s.vertexCount * 3).also { s.positions(body.neutral, it) }
            for (v in 0 until s.vertexCount) for (a in 0 until 3) {
                assertTrue("${s.name} vertex $v axis $a at ${p[v * 3 + a]}", p[v * 3 + a] in lo[a] - 0.05f..hi[a] + 0.05f)
            }
            assertTrue(s.indices.all { (it.toInt() and 0xFFFF) < s.vertexCount })
        }
    }

    @Test fun `no system edge strays out of the skin below the neck`() {
        val p = body.neutral
        val n = FloatArray(p.size)
        val tri = body.indices.map { (it.toInt() and 0xFFFF) * 3 }
        for (t in tri.indices step 3) {
            val (a, b, c) = Triple(tri[t], tri[t + 1], tri[t + 2])
            val u = FloatArray(3) { p[b + it] - p[a + it] }
            val v = FloatArray(3) { p[c + it] - p[a + it] }
            val f = floatArrayOf(u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0])
            for (k in listOf(a, b, c)) for (i in 0 until 3) n[k + i] += f[i]
        }
        val neckY = body.bonePivots[body.boneIndex("neck01") * 3 + 1]
        for (s in systems) {
            val q = FloatArray(s.vertexCount * 3).also { s.positions(p, it) }
            val ix = s.indices.map { (it.toInt() and 0xFFFF) * 3 }
            val edges = if (s.lines) ix.chunked(2) else ix.chunked(3).flatMap { (a, b, c) -> listOf(listOf(a, b), listOf(b, c), listOf(c, a)) }
            var worst = -Float.MAX_VALUE
            for ((i, j) in edges) {
                val m = FloatArray(3) { (q[i + it] + q[j + it]) / 2 }
                if (m[1] >= neckY) continue
                var best = 0
                var bestD = Float.MAX_VALUE
                for (v in p.indices step 3) {
                    val d = (0 until 3).sumOf { ((m[it] - p[v + it]) * (m[it] - p[v + it])).toDouble() }.toFloat()
                    if (d < bestD) { bestD = d; best = v }
                }
                val len = kotlin.math.sqrt((0 until 3).sumOf { (n[best + it] * n[best + it]).toDouble() }).toFloat()
                worst = maxOf(worst, (0 until 3).sumOf { ((m[it] - p[best + it]) * n[best + it] / len).toDouble() }.toFloat())
            }
            assertTrue("${s.name}: an edge strays $worst dm out of the skin", worst < STRAY_DM)
        }
    }

    private companion object {
        /** dm; an edge strung across the armpit strayed 0.8. */
        const val STRAY_DM = 0.25f
    }
}
