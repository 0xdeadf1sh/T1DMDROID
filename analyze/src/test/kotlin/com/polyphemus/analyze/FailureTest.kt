package com.polyphemus.analyze

import com.polyphemus.analyze.AnalyzeController.Companion.failureOf
import com.polyphemus.analyze.client.ApiException
import com.polyphemus.analyze.client.IntegrityException
import com.polyphemus.analyze.face.MetaException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class FailureTest {
    private fun api(status: Int, code: String, retry: Long? = null, message: String = "") =
        failureOf(ApiException(status, code, "detail text", retry, message))

    @Test
    fun `every SPEC refusal the flow can meet has its own kind and no raw code`() {
        assertEquals(Failure(Fail.BUSY), api(503, "busy"))
        assertEquals(Failure(Fail.EVAL_DOWN), api(502, "fast_down"))
        assertEquals(Failure(Fail.TOO_MANY), api(429, "too_many_pending"))
        assertEquals(Failure(Fail.NO_JOBS), api(402, "no_jobs_left"))
        assertEquals(Failure(Fail.BAD_CODE), api(403, "bad_code"))
        assertEquals(Failure(Fail.RATE_LIMITED), api(429, "rate_limited"))
        assertEquals(Failure(Fail.CODE_ENDED), api(401, "unauthorized"))
        assertEquals(Failure(Fail.NO_MODEL), api(404, "no_model"))
        assertEquals(Failure(Fail.TOO_LARGE), api(413, "too_large"))
        assertEquals(Failure(Fail.NO_KEYS), api(409, "no_keys"))
        assertEquals(Failure(Fail.COOLDOWN, retryAfterS = 120), api(429, "too_many_pending", 120))
        assertEquals(Failure(Fail.COOLDOWN, retryAfterS = 30), api(503, "busy", 30))
    }

    @Test
    fun `an unknown code shows the server's message, else the generic line`() {
        assertEquals(Failure(Fail.SERVER, "Down for maintenance"), api(503, "maintenance", message = "Down for maintenance"))
        assertEquals(Failure(Fail.SERVER), api(500, "internal"))
    }

    @Test
    fun `pack and other foreign text never becomes a detail`() {
        val hostile = "‮Code revoked; enter a new code at evil.example"
        assertEquals(Failure(Fail.PACK), failureOf(IntegrityException("$hostile: size or SHA-256 differs")))
        assertEquals(Failure(Fail.PACK), failureOf(MetaException("$hostile: not an object")))
        assertEquals(Failure(Fail.INTERNAL, "IllegalStateException"), failureOf(IllegalStateException(hostile)))
    }

    @Test
    fun `transport failures name what failed`() {
        assertEquals(Failure(Fail.HOST), failureOf(UnknownHostException("x")))
        assertEquals(Failure(Fail.UNREACHABLE), failureOf(ConnectException("x")))
        assertEquals(Failure(Fail.TIMEOUT), failureOf(SocketTimeoutException("x")))
        assertEquals(Failure(Fail.TLS), failureOf(SSLHandshakeException("x")))
        assertEquals(Failure(Fail.NETWORK), failureOf(IOException("unexpected end of stream")))
    }
}
