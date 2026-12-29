package com.lulabs.consolu.desktop.ui

import com.lulabs.consolu.desktop.ui.hosts.AddressParse
import com.lulabs.consolu.desktop.ui.hosts.addressText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The host editor's Address field: one box for host, host:port or user@host:port. */
class AddressParseTest {
    @Test fun bareHostSetsNothingElse() {
        val p = AddressParse.of("web-1.example.com")
        assertEquals("web-1.example.com", p.host); assertNull(p.user); assertNull(p.port); assertNull(p.error)
    }

    @Test fun userHostPort() {
        val p = AddressParse.of("deploy@10.0.0.5:2222")
        assertEquals("10.0.0.5", p.host); assertEquals("deploy", p.user); assertEquals(2222, p.port)
    }

    @Test fun hostPortAndUserHost() {
        assertEquals(2222, AddressParse.of("localhost:2222").port)
        assertEquals("localhost", AddressParse.of("localhost:2222").host)
        val u = AddressParse.of("pi@raspberrypi.local")
        assertEquals("pi", u.user); assertNull(u.port); assertEquals("raspberrypi.local", u.host)
    }

    @Test fun ipv6Bracketed() {
        val p = AddressParse.of("[fe80::1]:22")
        assertEquals("fe80::1", p.host); assertEquals(22, p.port)
        assertEquals("[fe80::1]", addressText("fe80::1"))
        assertEquals("host", addressText("host"))
    }

    @Test fun sshUrlAndWhitespace() {
        val p = AddressParse.of("  ssh://ops@box.example.com:2200  ")
        assertEquals("box.example.com", p.host); assertEquals("ops", p.user); assertEquals(2200, p.port)
    }

    @Test fun blankIsEmptyAndBadPortIsAnError() {
        assertTrue(AddressParse.of("   ").empty)
        val bad = AddressParse.of("host:99999")
        assertNotNull(bad.error)
    }
}
