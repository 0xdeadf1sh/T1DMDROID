package com.polyphemus.analyze.specialist

import com.polyphemus.analyze.face.FaceDecode
import com.polyphemus.analyze.face.MetaException
import com.polyphemus.analyze.face.Sex
import com.polyphemus.analyze.face.metaId
import com.polyphemus.analyze.image.Img
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

class SpecialistTest {
    /** Synthetic metadata in the shape of the real packs, with every task kind. */
    private val metaJson = """
        {"D":128,"O":16,"d_embed":115,"d_cov":13,"res":384,
         "tta":{"use":true,"views":"id,hflip,+rotatable:vflip,rot180;mean;l2",
                "rotatable_modalities":["dermoscopic","clinical","tbp"]},
         "inputs":{"embedding":[0,115],
                   "modality_one_hot":{"range":[115,118],"order":["dermoscopic","clinical","tbp"]},
                   "metadata":{"range":[118,128],"order":["age_z","age_known","sex_m","sex_f","site_acral",
                     "site_genital_oral","site_head_neck","site_upper","site_lower","site_trunk"]}},
         "embedder_pte_sha256_16":"ae3125e3c32e60d7","projection":{"sha256_16":"a3013beb4342a081"},
         "outputs":{"malignant":{"slice":[0,1],"kind":"binary"},
                    "dx":{"slice":[1,4],"kind":"categorical","classes":["MEL","NV","BCC"]},
                    "grade":{"slice":[4,7],"kind":"ordinal","levels":4},
                    "hb":{"slice":[7,8],"kind":"regression","mean":12.8,"sd":2.34}},
         "calibration":{"params":{"malignant":{"dermoscopic":[[2.0,-1.0]],"all":[[1.0,0.0]]},
                                  "dx":{"all":[2.0]},
                                  "grade":{"all":[[1.0,0.0],[1.0,0.0],[1.0,0.0]]}}},
         "output_masks":{"dermoscopic":["malignant","dx","grade","hb"],"tbp":["malignant"]}}
    """.trimIndent()

    @Test
    fun `metadata missing a key the decoder needs, or with an unknown kind, is refused`() {
        val broken = listOf(
            metaJson.replace(""""use":true,""", ""),
            metaJson.replace(""""rotatable_modalities":["dermoscopic","clinical","tbp"]""", """"r":[]"""),
            metaJson.replace(""""views":"id,hflip,+rotatable:vflip,rot180;mean;l2",""", ""),
            metaJson.replace(""""embedding":[0,115],""", ""),
            metaJson.replace(""""range":[115,118],""", ""),
            metaJson.replace(""""metadata":{"range":[118,128],""", """"metadata":{"""),
            metaJson.replace(""""output_masks":""", """"masks":"""),
            metaJson.replace(""","mean":12.8""", ""),
            metaJson.replace(""","sd":2.34""", ""),
            metaJson.replace(""","classes":["MEL","NV","BCC"]""", ""),
            metaJson.replace(""""kind":"binary"""", """"kind":"hazard""""),
            metaJson.replace(""","kind":"binary"}""", "}"),
            metaJson.replace(""""dx":{"all":[2.0]},""", ""),
            metaJson.replace(""""grade":{"all":[[1.0,0.0],[1.0,0.0],[1.0,0.0]]}""", """"grade":{"all":[[1.0,0.0]]}"""),
            metaJson.replace(""""calibration":{"params":""", """"calibration":{"p":"""),
        )
        broken.forEachIndexed { i, text ->
            assertNotEquals("case $i did not change the text", metaJson, text)
            assertThrows("case $i", MetaException::class.java) { SpecialistMeta.parse(text) }
        }
        val meta = SpecialistMeta.parse(metaJson)
        assertThrows(MetaException::class.java) { SpecialistMath.decode(meta, DoubleArray(16), "clinical") }
        val noAll = SpecialistMeta.parse(metaJson.replace(""","all":[[1.0,0.0]]""", ""))
        assertThrows(MetaException::class.java) { SpecialistMath.shown(noAll, "tbp") }
    }

    @Test
    fun `names that end up on screen must be short plain ids`() {
        val bidi = "‮evil"
        val extra = """"$bidi":{"slice":[8,9],"kind":"regression","mean":0,"sd":1},"""
        val broken = listOf(
            "outputs" to metaJson.replace(""""hb":{"slice"""", """$extra"hb":{"slice""""),
            "dx.classes" to metaJson.replace(""""classes":["MEL",""", """"classes":["${"M".repeat(41)}","""),
            "dx.classes" to metaJson.replace(""""classes":["MEL",""", """"classes":["a\nb","""),
            "calibration.params.dx" to metaJson.replace(""""dx":{"all":[2.0]}""", """"dx":{"all":[2.0],"x y ":[2.0]}"""),
            "output_masks" to metaJson.replace(""""tbp":["malignant"]}""", """"t<b>p":["malignant"]}"""),
            "output_masks.tbp" to metaJson.replace(""""tbp":["malignant"]}""", """"tbp":["malignant","$bidi"]}"""),
            "tta.rotatable_modalities" to metaJson.replace(""""rotatable_modalities":[""", """"rotatable_modalities":["$bidi","""),
            "inputs.modality_one_hot.order" to
                metaJson.replace(""""order":["dermoscopic",""", """"order":["dermo\u0000scopic","""),
            "inputs.metadata.order" to metaJson.replace(""""order":["age_z",""", """"order":["age z ","""),
        )
        val missed = broken.mapIndexedNotNull { i, (key, text) ->
            assertNotEquals("case $i did not change the text", metaJson, text)
            val e = runCatching { SpecialistMeta.parse(text) }.exceptionOrNull()
            "case $i: $e".takeIf { e !is MetaException || e.message != "$key holds an id that is not a short plain name" }
        }
        assertEquals(emptyList<String>(), missed)
        assertEquals("East Asian", metaId("East Asian", "race7"))
        assertEquals("cancer_head-neck.2", metaId("cancer_head-neck.2", "groups"))
        for (bad in listOf("", " a", "a  b", "á", "$bidi x", "a/b")) {
            assertThrows(bad, MetaException::class.java) { metaId(bad, "groups") }
        }
    }

    @Test
    fun `a layout or view recipe other than the app's is refused`() {
        SpecialistMath.checkLayout(SpecialistModel.SKIN, SpecialistMeta.parse(metaJson))
        val bad = mapOf(
            "swapped modality order" to metaJson.replace(
                """"order":["dermoscopic","clinical","tbp"]""", """"order":["clinical","dermoscopic","tbp"]""",
            ),
            "shifted modality range" to metaJson.replace(""""range":[115,118]""", """"range":[116,119]"""),
            "shifted metadata range" to metaJson.replace(""""range":[118,128]""", """"range":[117,127]"""),
            "metadata order" to metaJson.replace(""""age_z","age_known"""", """"age_known","age_z""""),
            "embedding range" to metaJson.replace(""""embedding":[0,115]""", """"embedding":[0,114]"""),
            "wrong D" to metaJson.replace(""""D":128""", """"D":129"""),
            "rotatable typo" to metaJson.replace(""""rotatable_modalities":["dermoscopic",""", """"rotatable_modalities":["dermoscopy","""),
            "rotatable missing a token" to metaJson.replace(""""rotatable_modalities":["dermoscopic","clinical","tbp"]""", """"rotatable_modalities":["dermoscopic","clinical"]"""),
            "rotatable extra token" to metaJson.replace(""""rotatable_modalities":["dermoscopic",""", """"rotatable_modalities":["external","dermoscopic","""),
            "view recipe" to metaJson.replace("id,hflip,+rotatable:vflip,rot180;mean;l2", "id,hflip;mean;l2"),
        )
        bad.forEach { (name, text) ->
            assertNotEquals("$name did not change the text", metaJson, text)
            assertThrows(name, MetaException::class.java) {
                SpecialistMath.checkLayout(SpecialistModel.SKIN, SpecialistMeta.parse(text))
            }
        }
        assertThrows(MetaException::class.java) { SpecialistMath.checkLayout(SpecialistModel.EYE, SpecialistMeta.parse(metaJson)) }
    }

    @Test
    fun `tasks are labelled calibrated only with non-identity parameters`() {
        val meta = SpecialistMeta.parse(metaJson)
        val r = SpecialistMath.decode(meta, DoubleArray(16), "dermoscopic").associateBy { it.task }
        assertTrue(r.getValue("malignant").calibrated)
        assertTrue(r.getValue("dx").calibrated)
        assertFalse(r.getValue("grade").calibrated)
        assertFalse(r.getValue("hb").calibrated)
        assertFalse(SpecialistMath.decode(meta, DoubleArray(16), "tbp").single().calibrated)
        val t1 = SpecialistMeta.parse(metaJson.replace(""""dx":{"all":[2.0]}""", """"dx":{"all":[1.0]}"""))
        assertFalse(SpecialistMath.decode(t1, DoubleArray(16), "dermoscopic").first { it.task == "dx" }.calibrated)
    }

    @Test
    fun `tongue framing is the centred square of the shorter side`() {
        val img = Img(5, 3, IntArray(15) { it })
        val sq = SpecialistPrep.centerSquare(img)
        assertEquals(3, sq.w)
        assertEquals(3, sq.h)
        assertEquals(listOf(1, 2, 3, 6, 7, 8, 11, 12, 13), sq.px.toList())
        val tall = SpecialistPrep.centerSquare(Img(2, 4, IntArray(8) { it }))
        assertEquals(listOf(2, 3, 4, 5), tall.px.toList())
    }

    @Test
    fun `projection is (z - mean) V`() {
        val k = 2
        val buf = ByteBuffer.allocate(8 * (256 + 256 * k)).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 256) buf.putDouble(0.5)
        for (i in 0 until 256) { buf.putDouble(1.0); buf.putDouble(i.toDouble()) }
        val p = Projection.parse(buf.array())
        assertEquals(2, p.k)
        val z = FloatArray(256) { if (it == 3) 1.5f else 0.5f }
        assertArrayEquals(doubleArrayOf(1.0, 3.0), p.apply(z), 1e-12)
    }

    @Test
    fun `skin input assembly per section 5`() {
        val meta = SpecialistMeta.parse(metaJson)
        val e = DoubleArray(115) { it / 100.0 }
        val x = SpecialistMath.input(SpecialistModel.SKIN, meta, e, "clinical", SkinMeta(87.0, Sex.FEMALE, "trunk"))
        assertEquals(128, x.size)
        for (i in 0 until 115) assertEquals(e[i], x[i], 0.0)
        assertArrayEquals(doubleArrayOf(0.0, 1.0, 0.0), x.copyOfRange(115, 118), 0.0)
        assertEquals(2.0, x[118], 1e-12)
        assertEquals(1.0, x[119], 0.0)
        assertArrayEquals(doubleArrayOf(0.0, 1.0), x.copyOfRange(120, 122), 0.0)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 1.0), x.copyOfRange(122, 128), 0.0)
        val none = SpecialistMath.input(SpecialistModel.SKIN, meta, e, "tbp", null)
        assertArrayEquals(DoubleArray(10), none.copyOfRange(118, 128), 0.0)
        assertEquals(-3.0, SpecialistMath.input(SpecialistModel.SKIN, meta, e, "tbp", SkinMeta(age = 0.0))[118], 0.0)
        for (age in listOf(455.0, -1.0, Double.NaN)) {
            org.junit.Assert.assertThrows("$age", IllegalArgumentException::class.java) {
                SpecialistMath.input(SpecialistModel.SKIN, meta, e, "tbp", SkinMeta(age = age))
            }
        }
    }

    @Test
    fun `decode applies calibration, running minimum and masks`() {
        val meta = SpecialistMeta.parse(metaJson)
        val y = DoubleArray(16)
        y[0] = 0.5
        y[1] = 2.0; y[2] = 0.0; y[3] = -2.0
        y[4] = -1.0; y[5] = 1.0; y[6] = -2.0
        y[7] = 0.5
        val r = SpecialistMath.decode(meta, y, "dermoscopic").associateBy { it.task }
        assertEquals(FaceDecode.sigmoid(2.0 * 0.5 - 1.0), r.getValue("malignant").values[0].second, 1e-12)
        val e = listOf(1.0, 0.0, -1.0).map { kotlin.math.exp(it) }
        assertEquals(e[0] / e.sum(), r.getValue("dx").values[0].second, 1e-12)
        assertEquals("MEL", r.getValue("dx").values[0].first)
        val g = r.getValue("grade")
        val p1 = FaceDecode.sigmoid(-1.0)
        assertEquals(listOf(p1, p1, FaceDecode.sigmoid(-2.0)), g.values.map { it.second })
        assertEquals(2 * p1 + FaceDecode.sigmoid(-2.0), g.expected!!, 1e-12)
        assertEquals(0.5 * 2.34 + 12.8, r.getValue("hb").values[0].second, 1e-12)
        assertNull(r.getValue("malignant").expected)
        assertEquals(listOf("malignant"), SpecialistMath.decode(meta, y, "tbp").map { it.task })
        assertEquals(FaceDecode.sigmoid(0.5), SpecialistMath.decode(meta, y, "tbp")[0].values[0].second, 1e-12)
    }

    @Test
    fun `views and aggregation`() {
        val img = Img(2, 2, intArrayOf(1, 2, 3, 4))
        assertEquals(listOf(listOf(1, 2, 3, 4), listOf(2, 1, 4, 3), listOf(1, 2, 3, 4), listOf(2, 1, 4, 3)),
            SpecialistPrep.views(img, "external", true, emptySet()).map { it.px.toList() })
        assertEquals(listOf(4, 3, 2, 1), SpecialistPrep.views(img, "dermoscopic", true, setOf("dermoscopic"))[3].px.toList())
        assertEquals(listOf(1, 2, 3, 4), SpecialistPrep.views(img, "dermoscopic", true, emptySet())[2].px.toList())
        assertEquals(1, SpecialistPrep.views(img, "tongue", false, emptySet()).size)
        val z = SpecialistMath.aggregate(listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)))
        assertEquals(1 / sqrt(2f), z[0], 1e-6f)
        assertEquals(1 / sqrt(2f), z[1], 1e-6f)
    }

    @Test
    fun `percentile, grey and components`() {
        assertEquals(9.91, SpecialistPrep.percentile(IntArray(11) { it }, 99.1), 1e-9)
        assertEquals(255, SpecialistPrep.grey(Img(1, 1, intArrayOf(Img.pack(255.0, 255.0, 255.0))))[0])
        assertEquals(76, SpecialistPrep.grey(Img(1, 1, intArrayOf(Img.pack(255.0, 0.0, 0.0))))[0])
        val m = BooleanArray(25)
        listOf(0, 6, 12, 4, 9).forEach { m[it] = true }
        val b = SpecialistPrep.largestComponent(m, 5, 5)!!
        assertEquals(SpecialistPrep.Box(0, 0, 3, 3, 3), b)
    }

    @Test
    fun `fundus crop pads the lit disc to a square`() {
        val w = 600
        val h = 400
        val px = IntArray(w * h) { i ->
            val x = i % w - 300.0
            val y = i / w - 200.0
            if (x * x + y * y < 150.0 * 150.0) Img.pack(200.0, 100.0, 50.0) else Img.pack(0.0, 0.0, 0.0)
        }
        val out = SpecialistPrep.fundusCrop(Img(w, h, px))
        assertEquals(out.w, out.h)
        assertEquals(true, out.w in 296..310)
    }
}
