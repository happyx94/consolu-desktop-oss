package com.lulabs.consolu.desktop.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryPureTest {
    private fun rec(n: String, t: Int, d: Dns.Data) = Dns.Record(n, t, 1, 120, d)

    // ------------------------------------------------------------------------------------------------ mDNS resolve

    @Test fun mdnsHostsFromBrowseAnswers() {
        val r = listOf(
            rec("_ssh._tcp.local", Dns.TYPE_PTR, Dns.Data.Ptr("Lab Box._ssh._tcp.local")),
            rec("Lab Box._ssh._tcp.local", Dns.TYPE_SRV, Dns.Data.Srv(0, 0, 2222, "lab-box.local")),
            rec("Lab Box._ssh._tcp.local", Dns.TYPE_TXT, Dns.Data.Txt(listOf("u=deploy"))),
            rec("lab-box.local", Dns.TYPE_A, Dns.Data.A("10.0.0.7")),
            rec("_workstation._tcp.local", Dns.TYPE_PTR, Dns.Data.Ptr("lab-box [aa:bb:cc:dd:ee:ff]._workstation._tcp.local")),
            rec("lab-box [aa:bb:cc:dd:ee:ff]._workstation._tcp.local", Dns.TYPE_SRV, Dns.Data.Srv(0, 0, 9, "lab-box.local")),
            rec("_workstation._tcp.local", Dns.TYPE_PTR, Dns.Data.Ptr("nas [00:11:22:33:44:55]._workstation._tcp.local")),
            rec("nas [00:11:22:33:44:55]._workstation._tcp.local", Dns.TYPE_SRV, Dns.Data.Srv(0, 0, 9, "nas.local")),
            rec("nas.local", Dns.TYPE_A, Dns.Data.A("10.0.0.8")),
        )
        val hosts = MdnsResolve.hosts(r).associateBy { it.hostname }
        assertEquals(2, hosts.size)
        val lab = hosts.getValue("lab-box.local")
        assertEquals("Lab Box", lab.name); assertEquals("10.0.0.7", lab.ip); assertEquals(2222, lab.port); assertEquals("deploy", lab.user)
        assertEquals(setOf(MdnsSession.SSH, MdnsSession.WORKSTATION), lab.services)
        val nas = hosts.getValue("nas.local")
        assertEquals("nas", nas.name); assertNull(nas.port); assertNull(nas.user)
    }

    @Test fun pendingAsksForMissingSrvAndA() {
        val r = listOf(
            rec("_ssh._tcp.local", Dns.TYPE_PTR, Dns.Data.Ptr("a._ssh._tcp.local")),
            rec("_ssh._tcp.local", Dns.TYPE_PTR, Dns.Data.Ptr("b._ssh._tcp.local")),
            rec("b._ssh._tcp.local", Dns.TYPE_SRV, Dns.Data.Srv(0, 0, 22, "b.local")),
        )
        val p = MdnsResolve.pending(r)
        assertEquals(listOf("a._ssh._tcp.local"), p.instances)
        assertEquals(listOf("b.local"), p.targets)
    }

    @Test fun reverseNamesAndLabels() {
        val m = MdnsResolve.reverseNames(listOf(rec("7.0.0.10.in-addr.arpa", Dns.TYPE_PTR, Dns.Data.Ptr("lab-box.local")),
            rec("_ssh._tcp.local", Dns.TYPE_PTR, Dns.Data.Ptr("x._ssh._tcp.local"))))
        assertEquals(mapOf("10.0.0.7" to "lab-box"), m)
        assertEquals("box", MdnsResolve.instanceLabel("box [aa:bb:cc:dd:ee:ff]._workstation._tcp.local", MdnsSession.WORKSTATION))
        assertEquals("My Mac", MdnsResolve.instanceLabel("My Mac._sftp-ssh._tcp.local", MdnsSession.SFTP))
    }

    // ------------------------------------------------------------------------------------------------ adapters / CIDR

    private fun ip(s: String) = Ipv4.parse(s)!!
    private fun ad(name: String, addr: String, prefix: Int, up: Boolean = true, loop: Boolean = false, virtual: Boolean = false) =
        AdapterInfo(name, name, up, loop, virtual, listOf(Ipv4Net(ip(addr), prefix)))

    @Test fun adapterFiltering() {
        val all = listOf(
            ad("Wi-Fi", "192.168.1.23", 24),
            ad("Ethernet 2", "192.168.1.40", 24),                                  // same /24: swept once
            ad("vEthernet (WSL)", "172.20.112.1", 20, virtual = true),
            ad("Tailscale", "100.101.102.103", 32, virtual = true),
            ad("Loopback", "127.0.0.1", 8, loop = true),
            ad("Ethernet 3", "10.0.5.9", 16, up = false),
            ad("Public NIC", "203.0.113.5", 24),                                   // not private: never swept
            ad("APIPA", "169.254.10.10", 16),
            AdapterInfo("lab", "lab", true, false, false, listOf(Ipv4Net(ip("100.64.1.1"), 10), Ipv4Net(ip("10.9.8.7"), 8))),
        )
        val t = Adapters.targets(all)
        assertEquals(listOf("Wi-Fi", "lab"), t.map { it.adapter.name })
        assertEquals("10.9.8.7", t[1].own.text)
        assertEquals(Ipv4Range(ip("10.9.8.1"), ip("10.9.8.254")), t[1].range)      // /8 capped to the own /24
    }

    @Test fun virtualLabelsMatchNetReader() {
        for (l in listOf("vEthernet (Default Switch) Hyper-V Virtual Ethernet Adapter", "VirtualBox Host-Only Ethernet Adapter", "VMware Network Adapter VMnet8", "docker0", "br-1a2b3c4d", "veth12ab"))
            assertTrue(l, com.lulabs.consolu.desktop.net.NetReader.isVirtualLabel(l))
        for (l in listOf("Tailscale Tunnel", "WireGuard Tunnel", "wg0", "tun0"))
            assertTrue(l, com.lulabs.consolu.desktop.net.NetReader.isVpnLabel(l))
        assertTrue(!com.lulabs.consolu.desktop.net.NetReader.isVirtualLabel("Intel(R) Wi-Fi 6E AX211 160MHz"))
    }

    @Test fun cidrCapping() {
        assertEquals(Ipv4Range(ip("192.168.1.1"), ip("192.168.1.254")), Ipv4.sweepRange(ip("192.168.1.23"), 24))
        assertEquals(Ipv4Range(ip("192.168.7.1"), ip("192.168.7.254")), Ipv4.sweepRange(ip("192.168.7.9"), 16))
        assertEquals(Ipv4Range(ip("10.0.0.129"), ip("10.0.0.190")), Ipv4.sweepRange(ip("10.0.0.130"), 26))
        assertNull(Ipv4.sweepRange(ip("10.0.0.1"), 31)); assertNull(Ipv4.sweepRange(ip("10.0.0.1"), 32))
        assertEquals(254, Ipv4.sweepRange(ip("10.1.2.3"), 8)!!.size)
        assertEquals(253, Ipv4.sweepRange(ip("10.1.2.3"), 24)!!.hosts(exclude = ip("10.1.2.3")).size)
        assertNull(Ipv4.parse("1.2.3")); assertNull(Ipv4.parse("1.2.3.256")); assertNull(Ipv4.parse("01.2.3.4")); assertNull(Ipv4.parse("a.b.c.d"))
        assertTrue(Ipv4.isPrivate(ip("172.31.255.1"))); assertTrue(!Ipv4.isPrivate(ip("172.32.0.1"))); assertTrue(Ipv4.isTailnet(ip("100.127.0.1")))
    }

    // ------------------------------------------------------------------------------------------------ banner

    @Test fun bannerParsingAndOsHints() {
        val u = SshBanner.parse("SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13.5\r\n")!!
        assertEquals("OpenSSH_9.6p1", u.software); assertEquals("Ubuntu-3ubuntu13.5", u.comment)
        assertEquals("Ubuntu", u.osHint); assertEquals("OpenSSH 9.6p1", u.product)
        assertEquals("Debian", SshBanner.parse("SSH-2.0-OpenSSH_9.2p1 Debian-2+deb12u3")!!.osHint)
        assertEquals("Raspberry Pi OS", SshBanner.parse("SSH-2.0-OpenSSH_8.4p1 Raspbian-5+deb11u3")!!.osHint)
        assertEquals("Windows", SshBanner.parse("SSH-2.0-OpenSSH_for_Windows_9.5")!!.osHint)
        assertEquals("OpenSSH 9.5", SshBanner.parse("SSH-2.0-OpenSSH_for_Windows_9.5")!!.product)
        assertEquals("FreeBSD", SshBanner.parse("SSH-2.0-OpenSSH_9.7 FreeBSD-20240806")!!.osHint)
        val d = SshBanner.parse("SSH-2.0-dropbear_2022.83")!!
        assertEquals("Embedded", d.osHint); assertEquals("Dropbear 2022.83", d.product)
        val mac = SshBanner.parse("SSH-2.0-OpenSSH_9.8")!!
        assertNull(mac.osHint); assertEquals("OpenSSH 9.8", mac.product)
        assertEquals("1.99", SshBanner.parse("SSH-1.99-Cisco-1.25")!!.protoVersion)
        assertNull(SshBanner.parse("SSH-1.5-old"))
        assertNull(SshBanner.parse("HTTP/1.1 400 Bad Request"))
        assertNull(SshBanner.parse("SSH-2.0-"))
    }

    @Test fun bannerReadSkipsPreambleAndRejectsOthers() {
        fun read(s: String) = SshBanner.read(s.byteInputStream())
        assertEquals("OpenSSH_9.6p1", read("Welcome\r\nSSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13\r\n")?.software)
        assertNull(read("HTTP/1.1 400 Bad Request\r\n\r\n"))
        assertNull(read("220 smtp ready\r\n"))
        assertNull(read(""))
        assertNull(read("x".repeat(4000)))
    }

    // ------------------------------------------------------------------------------------------------ tailscale

    private val statusJson = """
        {"Version":"1.78.1","BackendState":"Running","MagicDNSSuffix":"tail1234.ts.net",
         "Self":{"HostName":"this-pc","DNSName":"this-pc.tail1234.ts.net.","OS":"windows","TailscaleIPs":["100.64.0.1"],"Online":true},
         "Peer":{
          "nodekey:aa":{"HostName":"build-box","DNSName":"build-box.tail1234.ts.net.","OS":"linux","TailscaleIPs":["100.70.1.2","fd7a:115c:a1e0::1"],"Online":true,"Tags":["tag:server"],"sshHostKeys":["ssh-ed25519 AAAA"]},
          "nodekey:bb":{"HostName":"Phone","DNSName":"phone.tail1234.ts.net.","OS":"android","TailscaleIPs":["100.70.1.3"],"Online":true},
          "nodekey:cc":{"HostName":"old","DNSName":"old.tail1234.ts.net.","OS":"linux","TailscaleIPs":["100.70.1.4"],"Online":false},
          "nodekey:dd":{"HostName":"nodns","DNSName":"","OS":"macOS","TailscaleIPs":["fd7a:115c:a1e0::9","100.70.1.9"],"Online":true}
         }}
    """.trimIndent()

    @Test fun tailscaleStatusParsing() {
        val p = Tailscale.parse(statusJson)
        assertEquals(listOf("build-box", "nodns", "phone"), p.map { it.shortName })
        val b = p[0]
        assertEquals("build-box.tail1234.ts.net", b.dnsName); assertEquals("100.70.1.2", b.ip); assertEquals(listOf("tag:server"), b.tags)
        assertTrue(b.tailscaleSsh); assertEquals("build-box.tail1234.ts.net", b.address)
        assertEquals("100.70.1.9", p[1].ip); assertEquals("100.70.1.9", p[1].address)
        assertEquals(false, p[2].tailscaleSsh)
        assertEquals(emptyList<TailnetPeer>(), Tailscale.parse(statusJson.replace("\"Running\"", "\"Stopped\"")))
        assertEquals(emptyList<TailnetPeer>(), Tailscale.parse("not json"))
        assertEquals(emptyList<TailnetPeer>(), Tailscale.parse("{\"BackendState\":\"NeedsLogin\"}"))
        assertEquals("macOS", Tailscale.osLabel("macOS")); assertEquals("Linux", Tailscale.osLabel("linux")); assertNull(Tailscale.osLabel(""))
    }

    @Test fun tailscaleLocate() {
        val have = setOf("C:\\Program Files\\Tailscale\\tailscale.exe")
        val f = Tailscale.locate(mapOf("PATH" to "C:\\Windows;C:\\Tools"), "Windows 11") { it.path in have }
        assertEquals("C:\\Program Files\\Tailscale\\tailscale.exe", f?.path)
        // File() uses the host separator, so compare as File (this test also runs on the Windows CI runner).
        val want = java.io.File("/opt/ts", "tailscale")
        val g = Tailscale.locate(mapOf("PATH" to "/usr/local/sbin:/opt/ts"), "Linux") { it == want }
        assertEquals(want, g)
        assertNull(Tailscale.locate(mapOf("PATH" to "/x"), "Linux") { false })
    }

    // ------------------------------------------------------------------------------------------------ merge / dedupe

    private fun hit(ip: String, banner: String = "SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13.5", port: Int = 22) = SshHit(ip, port, SshBanner.parse(banner)!!)

    @Test fun mergeNamesHintsAndTailnet() {
        val peers = Tailscale.parse(statusJson)
        val out = FoundMerge.merge(
            hits = listOf(hit("10.0.0.20"), hit("10.0.0.7", "SSH-2.0-OpenSSH_9.8", 2222), hit("10.0.0.9", "SSH-2.0-dropbear_2022.83")),
            mdns = listOf(MdnsHost("Lab Box", "lab-box.local", "10.0.0.7", 2222, "deploy", setOf(MdnsSession.SSH))),
            reverse = mapOf("10.0.0.20" to "build-box"),
            peers = peers, tailnetSsh = setOf("100.70.1.9"))
        val byName = out.associateBy { it.name }
        // 0.1.18: "phone" (online peer, no SSH line on 22) is no longer listed
        assertEquals(listOf("Lab Box", "10.0.0.9", "build-box", "nodns"), out.map { it.name })
        val lab = byName.getValue("Lab Box")
        assertEquals(2222, lab.port); assertEquals("deploy", lab.user); assertEquals("OpenSSH 9.8", lab.hint); assertTrue(!lab.tailnet)
        val build = byName.getValue("build-box")                     // LAN row that is also the tailnet peer
        assertEquals("10.0.0.20", build.address); assertTrue(build.tailnet); assertEquals("build-box.tail1234.ts.net", build.tailnetAddress)
        assertEquals("Ubuntu", build.hint)
        assertEquals("Embedded", byName.getValue("10.0.0.9").hint)
        val nodns = byName.getValue("nodns")
        assertTrue(nodns.tailnet && nodns.sshOpen); assertEquals("100.70.1.9", nodns.address); assertEquals("macOS", nodns.hint)
        assertNull(byName["phone"])
    }

    @Test fun dedupeAgainstSavedHosts() {
        val peers = Tailscale.parse(statusJson)
        val found = FoundMerge.merge(listOf(hit("10.0.0.20"), hit("10.0.0.21")), listOf(MdnsHost("Lab Box", "lab-box.local", "10.0.0.21", 22, null, setOf(MdnsSession.SSH))),
            mapOf("10.0.0.20" to "build-box"), peers, setOf("100.70.1.9", "100.70.1.3"))
        fun host(addr: String) = com.lulabs.consolu.core.model.Host(id = addr, name = addr, hostname = addr, username = "u")
        // saved by MagicDNS name → the LAN row (same machine) and nothing else goes
        assertEquals(listOf("Lab Box", "nodns", "phone"), FoundDedupe.filter(found, listOf(host("build-box.tail1234.ts.net"))).map { it.name })
        // saved by IP (100.x) of a tailnet-only peer
        assertEquals(listOf("build-box", "Lab Box", "phone"), FoundDedupe.filter(found, listOf(host("100.70.1.9"))).map { it.name })
        // saved by .local name, by bare MagicDNS short name, by LAN IP (trailing dot / case ignored)
        assertEquals(4, found.size)
        assertEquals(listOf("build-box", "nodns", "phone"), FoundDedupe.filter(found, listOf(host("LAB-BOX.local."))).map { it.name })
        assertEquals(listOf("build-box", "Lab Box", "nodns"), FoundDedupe.filter(found, listOf(host("phone"))).map { it.name })
        assertEquals(listOf("Lab Box", "nodns", "phone"), FoundDedupe.filter(found, listOf(host("10.0.0.20"))).map { it.name })
        assertEquals(4, FoundDedupe.filter(found, listOf(host("localhost"))).size)
    }

    @Test fun cleanResolverNames() {
        assertEquals("box", Discovery.cleanName("box.lan.", "10.0.0.2"))
        assertEquals("nas", Discovery.cleanName("NAS.local".lowercase(), "10.0.0.2"))
        assertEquals("pi", Discovery.cleanName("pi.home.arpa", "10.0.0.2"))
        assertEquals("srv.example.com", Discovery.cleanName("srv.example.com", "10.0.0.2"))
        assertNull(Discovery.cleanName("10.0.0.2", "10.0.0.2")); assertNull(Discovery.cleanName(null, "x")); assertNull(Discovery.cleanName(".local", "x"))
    }
}
