package com.polyphemus.sync.nightscout

import com.polyphemus.core.model.UiText
import com.polyphemus.data.db.OutboxEntity
import com.polyphemus.data.db.OutboxKind
import com.polyphemus.data.db.OutboxState
import com.polyphemus.sync.DrainConfig
import com.polyphemus.sync.FakeOutboxDao
import com.polyphemus.sync.OutboxRequest
import com.polyphemus.sync.QueueDrainer
import com.polyphemus.sync.R
import com.polyphemus.sync.RecordingBridge
import com.polyphemus.sync.SyncRequest
import com.polyphemus.sync.SyncResponse
import com.polyphemus.sync.TestDispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NightscoutOfflineTest {

    private val dispatchers = TestDispatchers()

    private fun row(id: Long) = OutboxEntity(
        kind = OutboxKind.NIGHTSCOUT,
        dedupKey = "ns:treat:cid-$id",
        payload = NsJson.encodeToString(
            OutboxRequest.serializer(),
            OutboxRequest("POST", "/api/v1/treatments", """[{"eventType":"Carb Correction","created_at":"2026-08-17T23:53:20+03:00","carbs":20,"notes":"cid-$id"}]"""),
        ).toByteArray(),
        createdAtMs = 10,
        attempts = 0,
        nextAttemptMs = 0,
        state = OutboxState.PENDING,
    )

    // maxAgeMs far below the clock: a pass that ran at all would evict every row.
    private fun drainer(dao: FakeOutboxDao, bridge: RecordingBridge, offline: () -> Boolean) = QueueDrainer(
        dao, { null }, dispatchers,
        DrainConfig(baseBackoffMs = 1_000, jitterFrac = 0.0, maxAgeMs = 1_000),
        { 10_000_000L }, { 0.0 }, bridge, { null }, { offline() },
    )

    @Test
    fun `offline runs no pass, so nothing is sent, backed off or evicted`() = runTest {
        val dao = FakeOutboxDao()
        repeat(3) { dao.enqueue(row(it + 1L)) }
        val bridge = RecordingBridge({ SyncResponse(200, ByteArray(0)) })

        val result = drainer(dao, bridge) { true }.drainOnce()

        assertTrue(bridge.requests.isEmpty())
        assertEquals(3, result.remaining)
        assertEquals(3, dao.count())
        for (id in 1L..3L) {
            val r = dao.byId(id)!!
            assertEquals(OutboxState.PENDING, r.state)
            assertEquals(0, r.attempts)
        }
    }

    @Test
    fun `switching offline mid-pass releases the rows without counting an attempt`() = runTest {
        val dao = FakeOutboxDao()
        repeat(3) { dao.enqueue(row(it + 1L)) }
        val bridge = RecordingBridge({ throw NightscoutOfflineException() })

        val result = QueueDrainer(
            dao, { null }, dispatchers, DrainConfig(baseBackoffMs = 1_000, jitterFrac = 0.0),
            { 10_000L }, { 0.0 }, bridge, { null }, { false },
        ).drainOnce()

        assertEquals(1, bridge.requests.size)
        assertEquals(0, result.dropped)
        assertEquals(0, result.retried)
        assertEquals(3, dao.count())
        for (id in 1L..3L) {
            val r = dao.byId(id)!!
            assertEquals(OutboxState.PENDING, r.state)
            assertEquals(0, r.attempts)
            assertEquals(0L, r.nextAttemptMs)
        }
    }

    @Test
    fun `the client refuses before the wire and the probe says offline`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("[]"))
            val client = OkHttpNightscoutClient(
                config = {
                    val url = server.url("/")
                    NightscoutConfig(url.toString().trimEnd('/'), "deadbeef", url.host)
                },
                dispatchers = dispatchers,
                offline = { true },
            )
            val refused = runCatching {
                client.execute(SyncRequest("POST", "/api/v1/entries", "[]".toByteArray()))
            }.exceptionOrNull()
            assertTrue(refused is NightscoutOfflineException)
            assertEquals(UiText.res(R.string.sync_probe_offline), client.probe())
            val treatment = """[{"eventType":"Carb Correction","created_at":"2026-08-17T23:53:20+03:00","carbs":20}]"""
            assertEquals(false, client.alreadyPosted(SyncRequest("POST", "/api/v1/treatments", treatment.toByteArray())))
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}
