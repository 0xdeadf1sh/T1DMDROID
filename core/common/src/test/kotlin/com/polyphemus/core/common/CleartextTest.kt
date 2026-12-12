package com.polyphemus.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleartextTest {

    @Test
    fun `only plain http has a cleartext host`() {
        assertEquals("ns.lan", cleartextHostOf("HTTP://NS.lan:1337/"))
        assertEquals("192.168.1.5", cleartextHostOf(" http://192.168.1.5 "))
        assertNull(cleartextHostOf("https://ns.example"))
        assertNull(cleartextHostOf("ftp://ns.example"))
        assertNull(cleartextHostOf("not a url"))
        assertNull(cleartextHostOf(""))
    }

    @Test
    fun `a server address needs http or https and a host`() {
        assertTrue(serverUrlValid("https://polyphemus.health"))
        assertTrue(serverUrlValid(" HTTP://192.168.1.5:7800/ "))
        assertTrue(serverUrlValid("https://host.example/api"))
        assertFalse(serverUrlValid(""))
        assertFalse(serverUrlValid("polyphemus.health"))
        assertFalse(serverUrlValid("ftp://host.example"))
        assertFalse(serverUrlValid("https://"))
        assertFalse(serverUrlValid("https://bad host"))
        assertFalse(serverUrlValid("https://polyphemus.health@evil.example"))
        assertFalse(serverUrlValid("https://user:pw@host.example"))
        assertFalse(serverUrlValid("https://host.example/?x"))
        assertFalse(serverUrlValid("https://host.example/api?x=1"))
        assertFalse(serverUrlValid("https://host.example#a"))
        assertTrue(serverUrlValid("https://[::1]:7800"))
        assertTrue(serverUrlValid("http://host.example:65535"))
        assertFalse(serverUrlValid("http://host.example:"))
        assertFalse(serverUrlValid("http://host.example:/api"))
        assertFalse(serverUrlValid("http://host.example:0"))
        assertFalse(serverUrlValid("http://host.example:65536"))
    }

    @Test
    fun `https always passes, http only to the opted-in host`() {
        assertTrue(transportAllowed("https://ns.example", null))
        assertTrue(transportAllowed("HTTPS://ns.example", "other"))
        assertFalse(transportAllowed("http://ns.lan", null))
        assertFalse(transportAllowed("http://ns.lan", "evil.lan"))
        assertTrue(transportAllowed("http://NS.lan:80", "ns.lan"))
        assertFalse(transportAllowed("ftp://ns.lan", "ns.lan"))
        assertFalse(transportAllowed("garbage", "garbage"))
    }
}
