package com.lulabs.consolu.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.InetAddress
import java.net.NoRouteToHostException

/** 0.1.17: a failed connect to a NAME says which address the name was dialled on. */
class DialerTriedLabelTest {
    private fun ip(s: String) = InetAddress.getByName(s)

    @Test fun nameGetsItsAddress() {
        assertEquals("mini (203.0.113.9)", Dialer.triedLabel("mini", ip("203.0.113.9")))
        assertEquals("mini (fd7a:115c:a1e0::1)", Dialer.triedLabel("mini", ip("fd7a:115c:a1e0::1")))
        assertEquals("localhost (::1)", Dialer.triedLabel("localhost", ip("::1")))
    }

    @Test fun compactV6() {
        assertEquals("::1", Dialer.compactV6("0:0:0:0:0:0:0:1"))
        assertEquals("2001:db8::5", Dialer.compactV6("2001:db8:0:0:0:0:0:5"))
        assertEquals("2001:db8:0:1::5", Dialer.compactV6("2001:db8:0:1:0:0:0:5"))
        assertEquals("fe80::", Dialer.compactV6("fe80:0:0:0:0:0:0:0"))
        assertEquals("1:2:3:4:5:6:7:8", Dialer.compactV6("1:2:3:4:5:6:7:8"))
        assertEquals("203.0.113.9", Dialer.compactV6("203.0.113.9"))
    }

    @Test fun ipLiteralStaysAsIs() {
        assertEquals("192.0.2.6", Dialer.triedLabel("192.0.2.6", ip("192.0.2.6")))
        assertEquals("fe80::1", Dialer.triedLabel("fe80::1", ip("fe80::1")))
    }

    @Test fun refusedAndUnreachableMessagesNameTheAddress() {
        val r = Dialer.classify(ConnectException("Connection refused (ECONNREFUSED)"), Dialer.triedLabel("mini", ip("203.0.113.9")), 22, 5)
        assertEquals("mini (203.0.113.9):22 refused the connection.", r.message)
        assertEquals("refused", (r as NetError).code)
        val u = Dialer.classify(NoRouteToHostException("No route to host"), Dialer.triedLabel("mini", ip("203.0.113.9")), 22, 5)
        assertTrue(u.message!!, u.message!!.startsWith("No route to mini (203.0.113.9)."))
    }

    @Test fun realRefusedDialNamesTheResolvedAddress() {
        // a closed loopback port: "localhost" resolves on every machine, and nothing listens on port 1
        val e = runCatching { Dialer.dial("localhost", 1, Timeouts(connectMs = 3000), StepClock(null)) }.exceptionOrNull()
        assertTrue("dial should fail", e != null)
        val msg = generateSequence(e) { it.cause }.mapNotNull { it.message }.firstOrNull { it.contains("refused") } ?: e!!.toString()
        assertTrue(msg, msg.contains("localhost (") && msg.contains("):1 refused"))
    }
}
