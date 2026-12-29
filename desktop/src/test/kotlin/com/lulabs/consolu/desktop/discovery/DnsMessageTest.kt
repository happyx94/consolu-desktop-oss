package com.lulabs.consolu.desktop.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DnsMessageTest {
    private fun hex(s: String): ByteArray = s.replace(Regex("\\s"), "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** A hand-built mDNS answer with compressed names (as Avahi / mDNSResponder send them). */
    private val fixture = hex("""
        0000 8400 0000 0001 0000 0002
        045f737368 045f746370 056c6f63616c 00
        000c 0001 00001194 0006 03626f78 c00c
        c027 0021 8001 00000078 000c 0000 0000 0016 03626f78 c016
        c03f 0001 8001 00000078 0004 c0a80114
    """)

    @Test fun decodesCompressedFixture() {
        val m = Dns.decode(fixture)
        assertTrue(m.isResponse)
        assertEquals(1, m.answers.size); assertEquals(2, m.additional.size)
        val ptr = m.answers[0]
        assertEquals("_ssh._tcp.local", ptr.name); assertEquals(Dns.TYPE_PTR, ptr.type); assertEquals(4500L, ptr.ttl)
        assertEquals(Dns.Data.Ptr("box._ssh._tcp.local"), ptr.data)
        val srv = m.additional[0]
        assertEquals("box._ssh._tcp.local", srv.name); assertEquals(Dns.CLASS_IN, srv.cls) // cache-flush bit stripped
        assertEquals(Dns.Data.Srv(0, 0, 22, "box.local"), srv.data)
        assertEquals("box.local", m.additional[1].name)
        assertEquals(Dns.Data.A("192.168.1.20"), m.additional[1].data)
    }

    @Test fun queryHasQuBitAndPlainName() {
        val q = Dns.encodeQuery(0x1234, listOf(Dns.Question("_ssh._tcp.local", Dns.TYPE_PTR)))
        assertEquals(0x12, q[0].toInt() and 255); assertEquals(0x34, q[1].toInt() and 255)
        assertEquals(0, q[2].toInt()); assertEquals(0, q[3].toInt())          // a query, no flags
        assertEquals(1, q[5].toInt())                                       // one question
        val back = Dns.decode(q)
        assertEquals(listOf(Dns.Question("_ssh._tcp.local", Dns.TYPE_PTR, unicastResponse = true)), back.questions)
        // class field = IN | QU (0x8001) right after the type
        assertEquals(0x80, q[q.size - 2].toInt() and 255); assertEquals(0x01, q[q.size - 1].toInt() and 255)
    }

    @Test fun roundTripAllTypesWithCompression() {
        val recs = listOf(
            Dns.Record("_ssh._tcp.local", Dns.TYPE_PTR, 1, 120, Dns.Data.Ptr("Lab Box._ssh._tcp.local")),
            Dns.Record("Lab Box._ssh._tcp.local", Dns.TYPE_SRV, 1, 120, Dns.Data.Srv(0, 0, 2222, "lab-box.local")),
            Dns.Record("Lab Box._ssh._tcp.local", Dns.TYPE_TXT, 1, 120, Dns.Data.Txt(listOf("u=deploy", "path=/"))),
            Dns.Record("lab-box.local", Dns.TYPE_A, 1, 120, Dns.Data.A("10.0.0.7")),
            Dns.Record("lab-box.local", Dns.TYPE_AAAA, 1, 120, Dns.Data.Aaaa("fe80:0:0:0:1:2:3:4")),
            Dns.Record("7.0.0.10.in-addr.arpa", Dns.TYPE_PTR, 1, 120, Dns.Data.Ptr("lab-box.local")),
        )
        val bytes = Dns.encode(Dns.Message(0, 0x8400, emptyList(), recs))
        // compression used: "_ssh._tcp.local" is written once, later names point back to it
        var pointers = 0; for (i in 12 until bytes.size - 1) if (bytes[i].toInt() and 0xC0 == 0xC0 && (bytes[i].toInt() and 255) != 0xFF) pointers++
        assertTrue("expected compression pointers", pointers >= 4)
        assertTrue(bytes.size < 200)
        val m = Dns.decode(bytes)
        assertEquals(recs.size, m.answers.size)
        assertEquals(recs.map { it.name }, m.answers.map { it.name })
        assertEquals(Dns.Data.Srv(0, 0, 2222, "lab-box.local"), m.answers[1].data)
        assertEquals("deploy", (m.answers[2].data as Dns.Data.Txt).value("u"))
        assertEquals("deploy", (m.answers[2].data as Dns.Data.Txt).value("U"))
        assertEquals(null, (m.answers[2].data as Dns.Data.Txt).value("path2"))
        assertEquals(Dns.Data.A("10.0.0.7"), m.answers[3].data)
        assertEquals(Dns.Data.Aaaa("fe80:0:0:0:1:2:3:4"), m.answers[4].data)
        assertEquals(Dns.Data.Ptr("lab-box.local"), m.answers[5].data)
    }

    @Test fun dotInsideInstanceLabelSurvives() {
        val r = Dns.Record("_ssh._tcp.local", Dns.TYPE_PTR, 1, 120, Dns.Data.Ptr("box\\.v2._ssh._tcp.local"))
        val m = Dns.decode(Dns.encode(Dns.Message(0, 0x8400, emptyList(), listOf(r))))
        assertEquals("box\\.v2._ssh._tcp.local", (m.answers[0].data as Dns.Data.Ptr).target)
        assertEquals("box.v2", MdnsResolve.instanceLabel("box\\.v2._ssh._tcp.local", MdnsSession.SSH))
    }

    @Test fun rejectsLoopsTruncationAndForwardPointers() {
        fun bad(b: ByteArray) { try { Dns.decode(b); fail("decoded garbage") } catch (_: Dns.FormatException) { } }
        bad(fixture.copyOf(fixture.size - 3))                                  // truncated A rdata
        bad(hex("0000 8400 0001 0000 0000 0000 c00c 000c 0001"))               // pointer to itself
        bad(hex("0000 8400 0001 0000 0000 0000 c020 000c 0001"))               // forward pointer
        bad(hex("0000 8400 0001 0000 0000 0000 05616263 00"))                  // label past end
        bad(hex("0000"))
    }

    @Test fun reverseName() {
        assertEquals("20.1.168.192.in-addr.arpa", Dns.reverseName("192.168.1.20"))
    }
}
