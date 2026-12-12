package com.polyphemus.link

import com.polyphemus.link.crypto.InMemoryLinkStores
import com.polyphemus.link.crypto.LoopbackLinkSessionFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LowPowerSuspendTest {

    @Test fun `low power sends one flagged frame then suspends the pusher`() = runBlocking<Unit> {
        val link = FakePeripheral(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), extended = false)
        val air = FakeAir(link)
        val codec = FakeCodec()
        var low = false
        val hub = LinkHub(
            centralProvider = { FakeCentral(air) },
            sessionFactory = LoopbackLinkSessionFactory(),
            stores = InMemoryLinkStores(),
            codec = codec,
            glanceSource = { testGlance },
            extendedSource = FakeSources,
            lowPower = { low },
            dispatchers = testDispatchers,
            config = LinkConfig(enabled = true, autoConnect = false),
        )
        val scope = CoroutineScope(SupervisorJob() + testDispatchers.default)
        hub.start(scope)

        hub.beginPairing()
        awaitValue { hub.pairing.value?.takeIf { it.phase == LinkPhase.AWAIT_SAS } }
        hub.confirmSas(null)
        awaitValue { hub.devices.value.singleOrNull()?.takeIf { it.lastPushMs != null } }
        assertEquals("a plain peripheral takes the outlook and glance only", listOf(7, 1), link.kinds())

        hub.tick(1_000L)
        awaitValue { hub.devices.value.single().takeIf { it.lastPushMs == 1_000L } }
        assertEquals(4, link.records.size)
        assertFalse("normal frame must not set LOW_POWER", codec.glances[link.records[3][1].toInt()].status.lowPowerSuspending)

        low = true
        hub.tick(2_000L)
        awaitValue { hub.devices.value.single().takeIf { it.phase == LinkPhase.SUSPENDED_LOW_POWER } }
        assertEquals(listOf(7, 1, 7, 1, 7, 1), link.kinds())
        assertTrue(
            "final low-power frame must set LOW_POWER bit",
            codec.glances[link.records[5][1].toInt()].status.lowPowerSuspending,
        )

        hub.tick(3_000L)
        delay(300)
        assertEquals("pusher must stay idle while suspended", 6, link.records.size)

        scope.coroutineContext[Job]?.cancel()
    }
}
