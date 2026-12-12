package com.polyphemus.analyze.pipeline

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkTest {
    @Test
    fun `Wi-Fi and Ethernet count as unmetered, behind a VPN too`() {
        assertEquals(NetState.UNMETERED, netState(NetCaps(wifi = true)))
        assertEquals(NetState.UNMETERED, netState(NetCaps(ethernet = true)))
        assertEquals(NetState.UNMETERED, netState(NetCaps(notMetered = true)))
        assertEquals(NetState.UNMETERED, netState(NetCaps(vpn = true, wifi = true)))
    }

    @Test
    fun `mobile data is metered, with or without a VPN`() {
        assertEquals(NetState.METERED, netState(NetCaps(cellular = true)))
        assertEquals(NetState.METERED, netState(NetCaps(vpn = true, cellular = true)))
        assertEquals(NetState.METERED, netState(null))
    }

    @Test
    fun `a VPN that shows no underlying transport is named as the cause`() {
        assertEquals(NetState.VPN_UNKNOWN, netState(NetCaps(vpn = true)))
    }
}
