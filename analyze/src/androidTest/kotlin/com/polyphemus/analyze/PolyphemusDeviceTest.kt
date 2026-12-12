package com.polyphemus.analyze

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.polyphemus.analyze.client.BoundToken
import com.polyphemus.analyze.client.PolyphemusApi
import com.polyphemus.analyze.client.ServerConfig
import com.polyphemus.core.common.cleartextHostOf
import com.polyphemus.fhe.Fhe
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Keygen, upload, commit, one evaluation; args `polyphemus.url`, `.code`, `.set`, else skipped. */
@RunWith(AndroidJUnit4::class)
class PolyphemusDeviceTest {
    private val args = InstrumentationRegistry.getArguments()

    @Test
    fun keygenUploadCommitAndEvaluate(): Unit = runBlocking {
        val url = args.getString("polyphemus.url")
        val code = args.getString("polyphemus.code")
        assumeTrue(url != null && code != null)
        val set = args.getString("polyphemus.set") ?: "q128"
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.cacheDir, "polyphemus-device-test").apply {
            deleteRecursively()
            mkdirs()
        }
        var token: BoundToken? = null
        val api = PolyphemusApi({ ServerConfig(url!!, cleartextHostOf(url)) }, { token }, { false })
        val r = api.redeem(code!!)
        token = BoundToken(r.origin, r.token)
        val manifest = api.models()
        assertTrue(set in Fhe.paramSets)
        assertTrue(manifest.models.filter { it.available }.all { set in it.paramSets })

        val hdr = mutableMapOf<String, File>()
        for (id in listOf("face", "tongue")) {
            val m = manifest.models.first { it.id == id }
            val f = m.files.first { it.name == "heads_packed.hdr" }
            hdr[id] = File(dir, "$id.hdr").also { api.download(id, f, it) }
        }
        val others = AnalyzeController.SPECIALIST_LAYOUTS.map { (id, line) ->
            hdr[id] ?: File(dir, "$id.hdr").apply { writeText(line + "\n") }
        }
        val client = File(dir, "client").apply { mkdirs() }
        val server = File(dir, "server").apply { mkdirs() }

        runCatching { File("/proc/self/clear_refs").writeText("5") }
        val t0 = System.nanoTime()
        val sk = Fhe.keygen(client, server, set, hdr.getValue("face"), others)
        val keygenMs = (System.nanoTime() - t0) / 1_000_000
        val sizes = listOf("cc.bin", "mult.key", "rot.key").associateWith { File(server, it).length() }
        Log.i(TAG, "keygen $set: $keygenMs ms, VmHWM ${peakKb()} kB, parts $sizes")

        val t1 = System.nanoTime()
        for ((part, name) in listOf("cc" to "cc.bin", "mult" to "mult.key", "rot" to "rot.key")) {
            api.putKey(part, File(server, name))
        }
        val uploadMs = (System.nanoTime() - t1) / 1_000_000
        val id = AnalyzeController.newKeysId()
        val t2 = System.nanoTime()
        val c = api.commitKeys(id, set)
        val commitMs = (System.nanoTime() - t2) / 1_000_000
        Log.i(TAG, "upload $uploadMs ms, commit $commitMs ms")
        assertEquals("ready", c.keys)
        assertEquals(id, c.keysId)
        assertEquals(set, c.paramSet)
        assertEquals(set, api.me().paramSet)

        val ct = Fhe.encrypt(client, hdr.getValue("tongue"), "", DoubleArray(128))
        Log.i(TAG, "ciphertext ${ct.size} B, limit ${PolyphemusApi.CIPHERTEXT_LIMITS[set]}")
        val job = api.submit("tongue", set, ct)
        var st = api.job(job, 30)
        while (!st.finished) {
            delay(2_000)
            st = api.job(job, 30)
        }
        assertEquals(null, st.error)
        val y = Fhe.decrypt(client, sk, api.result(job), 8)
        sk.fill(0)
        api.deleteJob(job)
        api.deleteKeys()
        Log.i(TAG, "tongue y ${y.joinToString { "%.4f".format(it) }}")
        assertEquals(8, y.size)
        assertTrue(y.all { it.isFinite() })
        dir.deleteRecursively()
    }

    private fun peakKb(): Long? = runCatching {
        File("/proc/self/status").useLines { l -> l.first { it.startsWith("VmHWM:") }.split(Regex("\\s+"))[1].toLong() }
    }.getOrNull()

    private companion object {
        const val TAG = "PolyphemusDeviceTest"
    }
}
