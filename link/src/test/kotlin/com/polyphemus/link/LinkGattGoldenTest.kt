package com.polyphemus.link

import org.junit.Assert.assertEquals
import org.junit.Test

/** [LinkGatt] against the UUIDs the Rust crate and polyphemus-kde are pinned to. */
class LinkGattGoldenTest {

    private val golden: String =
        requireNotNull(javaClass.getResource("/records_golden.json")) { "records_golden.json not on the test classpath" }
            .readText()

    @Test fun `UUIDs match the shared vectors`() {
        val body = Regex("\"gatt\"\\s*:\\s*\\[([^\\]]*)]").find(golden)!!.groupValues[1]
        val want = Regex("\"([0-9a-f-]+)\"").findAll(body).map { it.groupValues[1] }.toList()
        val have = listOf(LinkGatt.SERVICE, LinkGatt.KEX, LinkGatt.CONTROL, LinkGatt.PUSH, LinkGatt.STATUS)
        assertEquals(want, have.map { it.toString() })
    }
}
