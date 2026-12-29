package com.lulabs.consolu.desktop.ssh

import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.power.ImportWarning
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 0.1.17: real-world ~/.ssh/config shapes → the address each imported host dials (HostName, never the alias when a
 * HostName applies; first value wins like ssh_config). Found because an imported host dialled its alias.
 */
class SshConfigAddressTest {
    private lateinit var root: File
    private lateinit var ssh: File
    private var n = 0

    @Before fun setUp() {
        root = Files.createTempDirectory("c17-cfg").toFile()
        ssh = File(root, ".ssh").apply { mkdirs() }
    }

    @After fun tearDown() { root.deleteRecursively() }

    private fun planOf(config: String): com.lulabs.consolu.core.power.ImportPlan {
        File(ssh, "config").writeText(config)
        return assertNotNullPlan(SshConfigFiles.plan(emptyList(), emptyList(), ssh) { "id" + (++n) })
    }

    private fun assertNotNullPlan(p: com.lulabs.consolu.core.power.ImportPlan?): com.lulabs.consolu.core.power.ImportPlan { assertNotNull(p); return p!! }

    @Test fun tailnetHostNameIsTheAddressNotTheAlias() {
        val p = planOf("Host mini\n  HostName mini.tailnet-0000.ts.net\n  User dev\n  IdentityFile ~/.ssh/id_ed25519\n")
        val h = p.item("mini")!!.host
        assertEquals("mini.tailnet-0000.ts.net", h.hostname)
        assertEquals("dev", h.username)
        assertEquals(22, h.port)
        assertEquals("mini", h.name)
    }

    @Test fun noHostNameMeansTheAliasIsTheAddress() {
        // ssh itself dials the alias then; the import card shows whether this PC can find it (lookups)
        val p = planOf("Host mini\n  User dev\n")
        assertEquals("mini", p.item("mini")!!.host.hostname)
    }

    @Test fun keywordsAreCaseInsensitiveWithEqualsTabsCrlfAndBom() {
        val p = planOf("\uFEFFhost a\r\n\thostname=192.0.2.1\r\nHOST b\r\n  HOSTNAME   b.example.net\r\n  PORT=2222\r\nHost c\r\n  Hostname = c.example.net\r\n  user\tops\r\n")
        assertEquals("192.0.2.1", p.item("a")!!.host.hostname)
        assertEquals("b.example.net", p.item("b")!!.host.hostname)
        assertEquals(2222, p.item("b")!!.host.port)
        assertEquals("c.example.net", p.item("c")!!.host.hostname)
        assertEquals("ops", p.item("c")!!.host.username)
    }

    @Test fun firstValueWins() {
        val p = planOf(
            """
            Host web
              HostName 192.0.2.10
              User alice
            Host web
              HostName 192.0.2.99
              User bob
            Host *
              HostName 192.0.2.250
              User nobody
              Port 2200
            """.trimIndent(),
        )
        val h = p.item("web")!!.host
        assertEquals("192.0.2.10", h.hostname)
        assertEquals("alice", h.username)
        assertEquals(2200, h.port) // only Host * sets Port
    }

    @Test fun wildcardBeforeTheHostOverridesLikeSsh() {
        // ssh_config: the first obtained value is used, so a Host * HostName at the top wins (an odd but real config)
        val p = planOf("Host *\n  User everyone\nHost box\n  HostName box.example.net\n  User late\n")
        assertEquals("box.example.net", p.item("box")!!.host.hostname)
        assertEquals("everyone", p.item("box")!!.host.username)
    }

    @Test fun wildcardBlocksGiveDefaultsAndPercentH() {
        val p = planOf("Host nas pi\n  User admin\nHost *.lan\n  HostName %h.example.org\nHost printer.lan\n  User lp\n")
        assertEquals(setOf("nas", "pi", "printer.lan"), p.items.map { it.alias }.toSet())
        assertEquals("nas", p.item("nas")!!.host.hostname)
        assertEquals("pi", p.item("pi")!!.host.hostname)
        assertEquals("admin", p.item("pi")!!.host.username)
        assertEquals("printer.lan.example.org", p.item("printer.lan")!!.host.hostname)
    }

    @Test fun severalAliasesOnOneHostLineShareTheHostName() {
        val p = planOf("Host box box-lan\n  HostName 192.0.2.5\n  User dev\n")
        assertEquals("192.0.2.5", p.item("box")!!.host.hostname)
        assertEquals("192.0.2.5", p.item("box-lan")!!.host.hostname)
    }

    @Test fun negatedPatternKeepsTheDefaultOff() {
        val p = planOf("Host *.example.net !bastion.example.net\n  HostName jump-target\nHost bastion.example.net\n  User ops\n")
        assertEquals("bastion.example.net", p.item("bastion.example.net")!!.host.hostname)
    }

    @Test fun includeRelativeHomeAndAbsoluteWithHostNameInside() {
        File(ssh, "conf.d").mkdirs()
        File(ssh, "conf.d/tail.conf").writeText("Host mini\n  HostName mini.tailnet-0000.ts.net\n  User dev\n")
        File(ssh, "home.conf").writeText("Host srv\n  HostName 192.0.2.7\n")
        val abs = File(root, "elsewhere.conf").apply { writeText("Host abs\n  HostName abs.example.com\n") }
        val p = planOf("Include conf.d/*.conf\nInclude ~/.ssh/home.conf\nInclude ${abs.absolutePath}\nHost local\n  HostName 192.0.2.8\n")
        assertEquals("mini.tailnet-0000.ts.net", p.item("mini")!!.host.hostname)
        assertEquals("dev", p.item("mini")!!.host.username)
        assertEquals("192.0.2.7", p.item("srv")!!.host.hostname)
        assertEquals("abs.example.com", p.item("abs")!!.host.hostname)
        assertEquals("192.0.2.8", p.item("local")!!.host.hostname)
    }

    @Test fun includeInsideAHostBlockOnlyAppliesToIt() {
        File(ssh, "mini-opts").writeText("HostName mini.tailnet-0000.ts.net\nPort 2022\n")
        val p = planOf("Host mini\n  Include mini-opts\nHost other\n  User x\n")
        assertEquals("mini.tailnet-0000.ts.net", p.item("mini")!!.host.hostname)
        assertEquals(2022, p.item("mini")!!.host.port)
        assertEquals("other", p.item("other")!!.host.hostname)
        assertEquals(22, p.item("other")!!.host.port)
    }

    @Test fun hostNameUnderMatchIsSkippedAndSaidSo() {
        val p = planOf("Host mini\n  User dev\nMatch host mini exec \"true\"\n  HostName mini.tailnet-0000.ts.net\n")
        assertEquals("mini", p.item("mini")!!.host.hostname)
        assertTrue(p.warnings.any { it.code == ImportWarning.MATCH_SKIPPED })
    }

    @Test fun jumpHostRouteKeepsTheTargetsHostName() {
        val p = planOf("Host bastion\n  HostName bastion.example.net\n  User ops\nHost inner\n  HostName 10.0.0.5\n  ProxyJump bastion\n  User dev\n")
        val inner = p.item("inner")!!.host
        assertEquals("10.0.0.5", inner.hostname)
        assertTrue(inner.route is Route.Jump)
    }

    // ------------------------------------------------------------------ lookups (the import card's "This PC finds it")

    @Test fun lookupsReportWhereThisPcFindsEachAddress() {
        val p = planOf("Host mini\n  User dev\nHost web\n  HostName web.example.net\nHost ip\n  HostName 192.0.2.9\nHost bastion\n  HostName b.example.net\nHost inner\n  HostName 10.0.0.5\n  ProxyJump bastion\n")
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        val looks = SshConfigFiles.lookups(p, 2000) { name ->
            asked.add(name)
            when (name) { "web.example.net" -> listOf("203.0.113.5"); "b.example.net" -> listOf("203.0.113.6"); else -> throw java.net.UnknownHostException(name) }
        }
        assertNull(looks.getValue("mini").addresses)
        assertEquals("mini", looks.getValue("mini").hostname)
        assertEquals(listOf("203.0.113.5"), looks.getValue("web").addresses)
        assertTrue("an IP literal isn't looked up", "ip" !in looks)
        assertTrue("a jump-routed target is reached by its hop, not looked up here", "inner" !in looks)
        assertTrue("192.0.2.9" !in asked && "10.0.0.5" !in asked)
    }

    @Test fun lookupsStopAtTheTimeout() {
        val p = planOf("Host slow\n  HostName slow.example.net\nHost fast\n  HostName fast.example.net\n")
        val t0 = System.nanoTime()
        val looks = SshConfigFiles.lookups(p, 400) { name -> if (name.startsWith("slow")) { Thread.sleep(5000); listOf("x") } else listOf("203.0.113.7") }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("took $ms ms", ms < 2500)
        assertNull(looks.getValue("slow").addresses)
        assertEquals(listOf("203.0.113.7"), looks.getValue("fast").addresses)
    }
}
