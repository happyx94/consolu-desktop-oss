package com.lulabs.consolu.desktop.discovery

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities

/**
 * 0.1.18 discovery hardening: only an SSH identification line counts (no open-port / Tailscale-flag false positives),
 * one row per machine across mDNS / sweep / Tailscale, Stop and progress, and the Settings switch stopping all scans.
 */
class DiscoveryHardeningTest {
    private val servers = CopyOnWriteArrayList<ServerSocket>()

    @After fun tearDown() {
        servers.forEach { runCatching { it.close() } }
        SwingUtilities.invokeAndWait { DiscoveryState.reset() }
        DiscoveryState.scanner = { c -> Discovery.scan(control = c) }
    }

    /** A loopback server that writes [greeting] (or nothing, holding the connection) to every client. */
    private fun server(greeting: String?, holdMs: Long = 3000): Int {
        val ss = ServerSocket(0, 50, InetAddress.getLoopbackAddress()); servers.add(ss)
        Thread {
            while (!ss.isClosed) {
                val c = runCatching { ss.accept() }.getOrNull() ?: break
                Thread {
                    runCatching {
                        c.use { if (greeting != null) { it.getOutputStream().write(greeting.toByteArray()); it.getOutputStream().flush() }; Thread.sleep(holdMs) }
                    }
                }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
        return ss.localPort
    }

    private fun hit(ip: String, banner: String = "SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13.5", port: Int = 22) = SshHit(ip, port, SshBanner.parse(banner)!!)
    private fun peer(short: String, ip: String, ssh: Boolean = false, host: String = short) =
        TailnetPeer("$short.tail1234.ts.net", host, ip, "linux", emptyList(), ssh)

    // ----------------------------------------------------------------------------------- only SSH lines count

    @Test fun onlyAnSshLineCounts() {
        val lo = "127.0.0.1"
        val ssh = server("SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13.5\r\n")
        val preamble = server("Welcome to the box\r\nSSH-2.0-dropbear_2022.83\r\n")
        val http = server("HTTP/1.1 400 Bad Request\r\n\r\n")
        val silent = server(null)
        val ssh1 = server("SSH-1.5-OldServer\r\n")
        assertNotNull(SshSweep.probe(lo, ssh))
        assertEquals("Dropbear 2022.83", SshSweep.probe(lo, preamble)!!.banner.product)
        assertNull("HTTP isn't SSH", SshSweep.probe(lo, http))
        assertNull("open but silent isn't SSH", SshSweep.probe(lo, silent, bannerMs = 400))
        assertNull("SSH-1 only isn't listed", SshSweep.probe(lo, ssh1))
        val hits = SshSweep.sweep(listOf(lo to ssh, lo to http, lo to silent, lo to preamble), budgetMs = 3000, bannerMs = 500)
        assertEquals(listOf(ssh, preamble), hits.map { it.port })
    }

    @Test fun tailnetPeersNeedAnSshLineToo() {
        val peers = listOf(peer("flagged", "100.70.2.1", ssh = true), peer("open", "100.70.2.2"), peer("real", "100.70.2.3"))
        val out = FoundMerge.merge(emptyList(), emptyList(), emptyMap(), peers, tailnetSsh = setOf("100.70.2.3"))
        assertEquals(listOf("real"), out.map { it.name })
        assertTrue(out.single().sshOpen && out.single().tailnet)
    }

    // ----------------------------------------------------------------------------------- one machine, one row

    @Test fun sameMachineOnTwoLanAddressesIsOneRow() {
        val mdns = listOf(
            MdnsHost("nas", "nas.local", "10.0.0.5", 22, "admin", setOf(MdnsSession.SSH)),
            MdnsHost("nas", "nas.local", "10.0.1.5", 22, null, setOf(MdnsSession.SSH)),
        )
        val out = FoundMerge.merge(listOf(hit("10.0.1.5"), hit("10.0.0.5"), hit("10.0.0.6", "SSH-2.0-OpenSSH_8.0")), mdns, emptyMap(), emptyList(), emptySet())
        assertEquals(listOf("10.0.0.5", "10.0.0.6"), out.map { it.address })
        val nas = out.first()
        assertEquals("nas", nas.name); assertEquals("admin", nas.user)
        assertTrue("both IPs dedupe against saved hosts", "10.0.1.5" in nas.aliases && "10.0.0.5" in nas.aliases)
    }

    @Test fun sameNameDifferentSshServerStaysTwoRows() {
        val rev = mapOf("10.0.0.5" to "box", "10.0.0.9" to "box")
        val out = FoundMerge.merge(listOf(hit("10.0.0.5"), hit("10.0.0.9", "SSH-2.0-dropbear_2022.83")), emptyList(), rev, emptyList(), emptySet())
        assertEquals(2, out.size)
    }

    @Test fun tailnetPeerJoinsItsLanRowByNameOrHostName() {
        val mdns = listOf(MdnsHost("Media PC", "media-pc.local", "10.0.0.40", 22, null, setOf(MdnsSession.SSH)))
        val peers = listOf(TailnetPeer("mediabox.tail1234.ts.net", "media-pc", "100.70.3.1", "windows", emptyList(), false))
        val out = FoundMerge.merge(listOf(hit("10.0.0.40", "SSH-2.0-OpenSSH_for_Windows_9.5")), mdns, emptyMap(), peers, setOf("100.70.3.1"))
        assertEquals(1, out.size)
        assertTrue(out[0].tailnet); assertEquals("10.0.0.40", out[0].address); assertEquals("mediabox.tail1234.ts.net", out[0].tailnetAddress)
        // saved under either name → the one row goes
        fun host(a: String) = com.lulabs.consolu.core.model.Host(id = a, name = a, hostname = a, username = "u")
        assertTrue(FoundDedupe.filter(out, listOf(host("mediabox.tail1234.ts.net"))).isEmpty())
        assertTrue(FoundDedupe.filter(out, listOf(host("media-pc.local"))).isEmpty())
    }

    @Test fun peerReachedOnItsTailnetIpBySweepIsOneRow() {
        val out = FoundMerge.merge(listOf(hit("100.70.4.1")), emptyList(), emptyMap(), listOf(peer("edge", "100.70.4.1")), setOf("100.70.4.1"))
        assertEquals(1, out.size); assertTrue(out[0].tailnet)
    }

    // ----------------------------------------------------------------------------------- Stop + progress

    @Test fun sweepReportsProgressAndStopsAtOnce() {
        val silent = server(null, holdMs = 10_000)
        val targets = (1..40).map { "127.0.0.1" to silent }
        val seen = AtomicInteger()
        val c = ScanControl { d, t -> assertEquals(40, t); seen.set(d) }
        Thread { Thread.sleep(400); c.cancel() }.start()
        val t0 = System.nanoTime()
        val hits = SshSweep.sweep(targets, budgetMs = 8000, concurrency = 8, bannerMs = 5000, control = c)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue(hits.isEmpty())
        assertTrue("stopped in $ms ms", ms < 1500)
        assertTrue(c.cancelled)

        val ok = server("SSH-2.0-OpenSSH_9.6\r\n")
        val counts = CopyOnWriteArrayList<Int>()
        val c2 = ScanControl { d, _ -> counts.add(d) }
        assertEquals(5, SshSweep.sweep((1..5).map { "127.0.0.1" to ok }, control = c2).size)
        assertEquals(listOf(1, 2, 3, 4, 5), counts.toList())
    }

    @Test fun cancelledControlSendsNothing() {
        val accepted = AtomicInteger()
        val ss = ServerSocket(0, 50, InetAddress.getLoopbackAddress()); servers.add(ss)
        Thread { while (!ss.isClosed) { runCatching { ss.accept().close(); accepted.incrementAndGet() } } }.apply { isDaemon = true }.start()
        val c = ScanControl(); c.cancel()
        assertNull(SshSweep.probe("127.0.0.1", ss.localPort, control = c))
        assertTrue(SshSweep.sweep(listOf("127.0.0.1" to ss.localPort), control = c).isEmpty())
        assertTrue(Discovery.scan(Discovery.Options(mdns = false, tailscale = false), emptyList(), c).isEmpty())
        Thread.sleep(200)
        assertEquals(0, accepted.get())
    }

    @Test fun stopKeepsTheLastListAndSettingOffStopsEverything() {
        val release = java.util.concurrent.CountDownLatch(1)
        val ctl = CopyOnWriteArrayList<ScanControl>()
        var result = listOf(Found("a", "10.0.0.1", 22, null))
        DiscoveryState.scanner = { c -> ctl.add(c); c.onProgress(3, 10); release.await(); result }
        SwingUtilities.invokeAndWait { DiscoveryState.reset() }
        // first scan completes
        SwingUtilities.invokeAndWait { DiscoveryState.scan() }
        release.countDown()
        waitFor { !DiscoveryState.scanning }
        assertEquals(1, DiscoveryState.found.size)
        // second scan: progress shows, Stop ends it, the list stays
        val gate = java.util.concurrent.CountDownLatch(1)
        result = listOf(Found("b", "10.0.0.2", 22, null), Found("c", "10.0.0.3", 22, null))
        DiscoveryState.scanner = { c -> ctl.add(c); c.onProgress(3, 10); gate.await(); result }
        SwingUtilities.invokeAndWait { DiscoveryState.scan() }
        waitFor { DiscoveryState.total == 10 }
        assertEquals(0.3f, DiscoveryState.progress, 0.001f)
        SwingUtilities.invokeAndWait { DiscoveryState.cancel() }
        assertTrue(ctl.last().cancelled)
        assertFalse(DiscoveryState.scanning)
        gate.countDown(); Thread.sleep(300); SwingUtilities.invokeAndWait { }
        assertEquals("a stopped scan's late result is dropped", listOf("a"), DiscoveryState.found.map { it.name })
        // Settings off: running scan cancelled, list cleared, no new scans
        val gate3 = java.util.concurrent.CountDownLatch(1)
        DiscoveryState.scanner = { c -> ctl.add(c); gate3.await(); result }
        SwingUtilities.invokeAndWait { DiscoveryState.scan() }
        val before = DiscoveryState.started
        SwingUtilities.invokeAndWait { DiscoveryState.setEnabled(false) }
        assertTrue(ctl.last().cancelled)
        assertTrue(DiscoveryState.found.isEmpty())
        SwingUtilities.invokeAndWait { DiscoveryState.scan(); DiscoveryState.scanIfStale() }
        assertEquals(before, DiscoveryState.started)
        assertFalse(DiscoveryState.scanning)
        gate3.countDown()
        SwingUtilities.invokeAndWait { DiscoveryState.setEnabled(true); DiscoveryState.scan() }
        assertEquals(before + 1, DiscoveryState.started)
    }

    @Test fun appSettingDrivesDiscovery() {
        val dir = java.nio.file.Files.createTempDirectory("c18-disc").toFile()
        try {
            val app = com.lulabs.consolu.desktop.app.AppState.create(dir)
            SwingUtilities.invokeAndWait { }
            assertTrue(DiscoveryState.enabled)
            app.updatePrefs { it.copy(findOnNetwork = false) }
            SwingUtilities.invokeAndWait { }
            assertFalse(DiscoveryState.enabled)
            app.updatePrefs { it.copy(findOnNetwork = true) }
            SwingUtilities.invokeAndWait { }
            assertTrue(DiscoveryState.enabled)
        } finally { dir.deleteRecursively() }
    }

    private fun waitFor(ms: Long = 5000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { var ok = false; SwingUtilities.invokeAndWait { ok = cond() }; if (ok) return; Thread.sleep(20) }
        throw AssertionError("timed out")
    }
}
