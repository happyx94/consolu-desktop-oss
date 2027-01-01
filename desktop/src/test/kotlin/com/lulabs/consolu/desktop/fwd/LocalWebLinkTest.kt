package com.lulabs.consolu.desktop.fwd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.19.0: which printed addresses are the server itself, and how they open through a forward. */
class LocalWebLinkTest {
    @Test fun addressesOnTheServerItself() {
        assertEquals(5173, LocalWebLink.serverPort("http://localhost:5173/"))
        assertEquals(8888, LocalWebLink.serverPort("http://127.0.0.1:8888/lab?token=abc"))
        assertEquals(8000, LocalWebLink.serverPort("http://0.0.0.0:8000/"))
        assertEquals(3000, LocalWebLink.serverPort("http://[::1]:3000/"))
        assertEquals(80, LocalWebLink.serverPort("http://localhost/"))
        assertEquals(443, LocalWebLink.serverPort("https://localhost/"))
        assertEquals(4000, LocalWebLink.serverPort("http://app.localhost:4000/"))
        assertEquals(9000, LocalWebLink.serverPort("http://127.0.1.1:9000"))
        assertEquals(5173, LocalWebLink.serverPort("HTTP://LOCALHOST:5173/"))
    }

    @Test fun otherAddressesOpenAsTheyAre() {
        assertNull(LocalWebLink.serverPort("https://example.com/"))
        assertNull(LocalWebLink.serverPort("http://10.0.0.5:8080/"))
        assertNull(LocalWebLink.serverPort("http://localhost.example.com:8080/"))
        assertNull(LocalWebLink.serverPort("ftp://localhost/"))
        assertNull(LocalWebLink.serverPort("not a url"))
        assertFalse(LocalWebLink.isServerItself("127.0.0.1.example"))
        assertTrue(LocalWebLink.isServerItself("localhost."))
    }

    @Test fun whereItGoesOnTheServer() {
        assertEquals("localhost", LocalWebLink.destHost("http://localhost:5173/"))
        assertEquals("127.0.0.1", LocalWebLink.destHost("http://127.0.0.1:8888/"))
        assertEquals("localhost", LocalWebLink.destHost("http://0.0.0.0:8000/"))
        assertEquals("::1", LocalWebLink.destHost("http://[::1]:3000/"))
        assertEquals("localhost", LocalWebLink.destHost("http://[::]:3000/"))
        assertEquals("localhost", LocalWebLink.destHost("http://app.localhost:4000/")) // never the server's resolver
    }

    @Test fun theSameAddressOnThisPc() {
        assertEquals("http://127.0.0.1:8888/lab?token=a%20b#x", LocalWebLink.onThisPc("http://127.0.0.1:8888/lab?token=a%20b#x", 8888))
        assertEquals("http://127.0.0.1:8001/", LocalWebLink.onThisPc("http://0.0.0.0:8000/", 8001))
        assertEquals("https://127.0.0.1:8443", LocalWebLink.onThisPc("https://localhost", 8443))
    }

    /** 1.20.0 (review N5, N6): 127.x only with real parts; a query with characters java.net.URI turns down still works. */
    @Test fun looserAddressesAndStricterLoopback() {
        assertFalse(LocalWebLink.isServerItself("127.999.0.1"))
        assertTrue(LocalWebLink.isServerItself("127.255.0.1"))
        assertEquals(8080, LocalWebLink.serverPort("http://localhost:8080/search?q=a|b&x={1}^2"))
        assertEquals("http://127.0.0.1:8081/search?q=a|b&x={1}^2", LocalWebLink.onThisPc("http://localhost:8080/search?q=a|b&x={1}^2", 8081))
        assertEquals(3000, LocalWebLink.serverPort("http://user@localhost:3000/"))
        assertEquals("http://127.0.0.1:3000/", LocalWebLink.onThisPc("http://user@localhost:3000/", 3000))
        assertNull(LocalWebLink.serverPort("http://localhost:99999/"))
        assertNull(LocalWebLink.serverPort("http://localhost:80a/"))
    }

    @Test fun portHereIsTheServersWhenFree() {
        assertEquals(5173, LocalWebLink.pickBind(5173, emptySet()) { true })
        assertEquals(5174, LocalWebLink.pickBind(5173, setOf(5173)) { true })
        assertEquals(5175, LocalWebLink.pickBind(5173, emptySet()) { it >= 5175 })
        assertEquals(8000, LocalWebLink.pickBind(80, emptySet()) { true }) // below 1024: from 8000
        assertNull(LocalWebLink.pickBind(5173, emptySet()) { false })
        assertNull(LocalWebLink.pickBind(65535, setOf(65535)) { true })
    }

    /** 1.21.0 (review N6): port 0 isn't a port to forward (it used to become 80). */
    @Test fun portZeroIsNoAddress() {
        assertNull(LocalWebLink.serverPort("http://localhost:0/"))
        assertNull(LocalWebLink.serverPort("https://127.0.0.1:0/x"))
        assertEquals(80, LocalWebLink.serverPort("http://localhost/"))
    }

    /** 1.21.0: a link with | { } [ ] reaches the forward in its web form; the rest is kept as given. */
    @Test fun anEncodedLinkOpensThroughTheForward() {
        val u = com.lulabs.consolu.desktop.term.TermLinks.webForm("http://localhost:5173/api/{id}?filter[status]=open&q=a|b")
        assertEquals(5173, LocalWebLink.serverPort(u))
        assertEquals("http://127.0.0.1:5173/api/%7Bid%7D?filter%5Bstatus%5D=open&q=a%7Cb", LocalWebLink.onThisPc(u, 5173))
    }
}
