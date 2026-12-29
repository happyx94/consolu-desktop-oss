package com.lulabs.consolu.desktop.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface

/**
 * Build-host integration (CONSOLU_E2E=1 plus a throwaway docker network set up by the lane script, see the env vars):
 *  - SSH sweep over that /24: a fake OpenSSH banner (port 22), a plain TCP listener that is NOT SSH, a real sshd,
 *    and a fake banner on 2222 that only mDNS advertises;
 *  - mDNS: a responder in this JVM on the bridge (group 224.0.0.251, test port 15353) answering browse, SRV/TXT/A and
 *    reverse PTR with legacy-unicast replies to the query's ephemeral port, exactly what the app's one-shot queries need.
 * Nothing outside that network (and loopback) is touched.
 */
class DiscoveryE2E {
    private val env = System.getenv()
    private fun need(k: String): String { val v = env[k]; assumeTrue("$k not set", !v.isNullOrBlank()); return v!! }

    @Test fun realTestBedAnswersAsSsh() {
        assumeTrue(env["CONSOLU_E2E"] == "1")
        val ip = need("CONSOLU_TESTBED_IP")
        val hit = SshSweep.probe(ip, 22)
        assertNotNull("test-bed sshd banner", hit)
        assertTrue(hit!!.banner.software.startsWith("OpenSSH"))
    }

    @Test fun nonSshPortIsRejected() {
        assumeTrue(env["CONSOLU_E2E"] == "1")
        assertNull(SshSweep.probe(need("CONSOLU_DISC_HTTP"), 22))
        assertNull(SshSweep.probe(need("CONSOLU_DISC_GW").let { it.substringBeforeLast('.') + ".250" }, 22)) // nothing there
    }

    @Test fun fullScanOverDockerSubnetWithMdns() {
        assumeTrue(env["CONSOLU_E2E"] == "1")
        val gw = need("CONSOLU_DISC_GW"); val fake = need("CONSOLU_DISC_SSH"); val http = need("CONSOLU_DISC_HTTP")
        val sshd = need("CONSOLU_DISC_SSHD"); val alt = need("CONSOLU_DISC_SSH2222")
        val ni = NetworkInterface.getByInetAddress(InetAddress.getByName(gw))
        assertNotNull("bridge interface for $gw", ni)
        val adapter = AdapterInfo(ni.name, "Test LAN", true, false, false, listOf(Ipv4Net(Ipv4.parse(gw)!!, 24)), ni)
        val group = InetSocketAddress(InetAddress.getByName("224.0.0.251"), 15353)
        Responder(ni, group, mapOf("lab-box.local" to alt), mapOf(sshd to "real-sshd.local")).use { r ->
            val t0 = System.currentTimeMillis()
            val found = Discovery.scan(Discovery.Options(mdns = true, tailscale = false, mdnsTarget = group), listOf(adapter))
            val ms = System.currentTimeMillis() - t0
            println("discovery e2e: ${found.size} found in $ms ms, responder saw ${r.queries} queries from ports ${r.ports}")
            val byAddr = found.associateBy { it.address }
            assertEquals("Ubuntu", byAddr[fake]?.hint)
            assertTrue("non-SSH listener must not be listed", http !in byAddr)
            assertTrue("own address not listed", gw !in byAddr)
            assertEquals("real-sshd", byAddr[sshd]?.name)                       // mDNS reverse lookup
            assertTrue(byAddr[sshd]!!.hint!!.startsWith("OpenSSH"))
            val lab = byAddr[alt]
            assertNotNull("mDNS-advertised port 2222 probed", lab)
            assertEquals("Lab Box", lab!!.name); assertEquals(2222, lab.port); assertEquals("deploy", lab.user)
            assertTrue("queries came from ephemeral ports, never 5353", r.ports.isNotEmpty() && 5353 !in r.ports && 15353 !in r.ports)
            assertTrue("scan took $ms ms", ms < 9000)
        }
    }

    /** Minimal mDNS responder for the test (joins the group on [ni] at the test port; replies unicast to the asker). */
    private class Responder(ni: NetworkInterface, group: InetSocketAddress, val ssh: Map<String, String>, val reverse: Map<String, String>) : AutoCloseable {
        private val sock = MulticastSocket(group.port).apply { joinGroup(group, ni); soTimeout = 200 }
        @Volatile private var stop = false
        @Volatile var queries = 0
        val ports: MutableSet<Int> = java.util.Collections.synchronizedSet(HashSet())
        private val th = Thread {
            val buf = ByteArray(9000)
            while (!stop) {
                try {
                    val p = DatagramPacket(buf, buf.size); sock.receive(p)
                    val m = Dns.decode(buf.copyOf(p.length)); if (m.isResponse) continue
                    queries++; ports.add(p.port)
                    val ans = ArrayList<Dns.Record>()
                    for (q in m.questions) {
                        for ((host, ip) in ssh) {
                            val inst = "Lab Box._ssh._tcp.local"
                            when {
                                q.name == MdnsSession.SSH && q.type == Dns.TYPE_PTR -> ans += listOf(
                                    Dns.Record(MdnsSession.SSH, Dns.TYPE_PTR, 1, 10, Dns.Data.Ptr(inst)),
                                    // SRV + TXT only; the A record comes from a follow-up question (exercises the second round)
                                    Dns.Record(inst, Dns.TYPE_SRV, 1, 10, Dns.Data.Srv(0, 0, 2222, host)),
                                    Dns.Record(inst, Dns.TYPE_TXT, 1, 10, Dns.Data.Txt(listOf("u=deploy"))))
                                q.name == host && q.type == Dns.TYPE_A -> ans += Dns.Record(host, Dns.TYPE_A, 1, 10, Dns.Data.A(ip))
                            }
                        }
                        for ((ip, name) in reverse) if (q.name == Dns.reverseName(ip) && q.type == Dns.TYPE_PTR) ans += Dns.Record(q.name, Dns.TYPE_PTR, 1, 10, Dns.Data.Ptr(name))
                    }
                    if (ans.isEmpty()) continue
                    // legacy unicast reply (RFC 6762 §6.7): same ID, questions echoed, sent to the asker's port
                    val out = Dns.encode(Dns.Message(m.id, 0x8400, m.questions.map { it.copy(unicastResponse = false) }, ans))
                    sock.send(DatagramPacket(out, out.size, p.socketAddress))
                } catch (_: java.net.SocketTimeoutException) { } catch (_: Exception) { if (stop) break }
            }
        }.apply { isDaemon = true; start() }
        override fun close() { stop = true; th.join(1000); sock.close() }
    }
}
