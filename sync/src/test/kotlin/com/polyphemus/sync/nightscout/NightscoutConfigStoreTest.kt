package com.polyphemus.sync.nightscout

import com.polyphemus.sync.TokenStore
import javax.crypto.AEADBadTagException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class NightscoutConfigStoreTest {

    /** A restored blob whose Keystore key stayed on the old phone: unwrap fails until re-saved. */
    private class RestoredTokenStore : TokenStore {
        private val map = HashMap<String, String>()
        private val unreadable = hashSetOf(NightscoutKeys.SECRET_ID)
        override suspend fun get(profileId: String): String? {
            if (profileId in unreadable) throw AEADBadTagException("Tag mismatch")
            return map[profileId]
        }
        override suspend fun put(profileId: String, token: String) {
            unreadable.remove(profileId)
            map[profileId] = token
        }
        override suspend fun remove(profileId: String) {
            unreadable.remove(profileId)
            map.remove(profileId)
        }
        override suspend fun clearAll() {
            unreadable.clear()
            map.clear()
        }
    }

    private fun store(tokens: TokenStore): NightscoutConfigStore {
        val kv = HashMap<String, String>()
        kv[NightscoutKeys.URL] = "https://ns.example"
        kv[NightscoutKeys.ENABLED] = "1"
        return NightscoutConfigStore(
            getKv = { kv[it] },
            putKv = { k, v, _ -> kv[k] = v },
            tokens = tokens,
        )
    }

    @Test
    fun `an undecryptable secret reads as absent, not a crash`() = runTest {
        val s = store(RestoredTokenStore())
        assertNull(s.current())
        assertFalse(s.hasSecret())
    }

    private class PlainTokenStore : TokenStore {
        private val map = HashMap<String, String>()
        override suspend fun get(profileId: String): String? = map[profileId]
        override suspend fun put(profileId: String, token: String) { map[profileId] = token }
        override suspend fun remove(profileId: String) { map.remove(profileId) }
        override suspend fun clearAll() = map.clear()
    }

    private fun kvStore(kv: HashMap<String, String>) =
        NightscoutConfigStore(getKv = { kv[it] }, putKv = { k, v, _ -> kv[k] = v }, tokens = PlainTokenStore(), clock = { 0L })

    @Test
    fun `an install already on plain http keeps that host, once`() = runTest {
        val kv = hashMapOf(NightscoutKeys.URL to "http://NS.lan:1337")
        val s = kvStore(kv)
        assertEquals("ns.lan", s.cleartextHost())
        s.save("http://ns.lan:1337", "", enabled = true, nowMs = 0L, allowCleartext = false)
        assertNull(s.cleartextHost())
    }

    @Test
    fun `a new install gets no opt-in from migration`() = runTest {
        val kv = HashMap<String, String>()
        val s = kvStore(kv)
        assertNull(s.cleartextHost())
        kv[NightscoutKeys.URL] = "http://ns.lan"
        assertNull(s.cleartextHost())
    }

    @Test
    fun `the opt-in is bound to the saved host`() = runTest {
        val s = kvStore(HashMap())
        s.save("http://ns.lan/", "hunter2hunter2", enabled = true, nowMs = 0L, allowCleartext = true)
        assertEquals("ns.lan", s.current()?.cleartextHost)
        s.save("https://ns.example", "", enabled = true, nowMs = 0L, allowCleartext = true)
        assertNull(s.current()?.cleartextHost)
    }

    @Test
    fun `remove forgets the server and keeps the migration done`() = runTest {
        val kv = HashMap<String, String>()
        val tokens = PlainTokenStore()
        val s = NightscoutConfigStore(getKv = { kv[it] }, putKv = { k, v, _ -> kv[k] = v }, tokens = tokens)
        s.save("http://ns.lan/", "hunter2hunter2", enabled = true, nowMs = 0L, allowCleartext = true)
        kv[NightscoutKeys.LAST_SENT] = "123"

        s.remove(nowMs = 1L)

        assertNull(s.current())
        assertFalse(s.enabled())
        assertFalse(s.hasSecret())
        assertNull(tokens.get(NightscoutKeys.SECRET_ID))
        assertEquals("", s.url())
        assertNull(s.cleartextHost())
        assertEquals("", kv[NightscoutKeys.LAST_SENT])
        assertEquals("1", kv[NightscoutKeys.CLEARTEXT_MIGRATED])
    }

    @Test
    fun `a new secret overwrites the undecryptable one`() = runTest {
        val s = store(RestoredTokenStore())
        s.save("https://ns.example", "hunter2hunter2", enabled = true, nowMs = 0L)
        assertEquals(sha1Hex("hunter2hunter2"), s.current()?.secretSha1)
    }
}
