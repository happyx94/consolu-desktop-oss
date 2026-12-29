package com.lulabs.consolu.desktop.ssh

import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.power.ImportPlan
import com.lulabs.consolu.core.power.ImportWarning
import com.lulabs.consolu.core.power.MatchCriterion
import com.lulabs.consolu.core.power.SshConfigBlock
import com.lulabs.consolu.core.power.SshConfigParser
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 0.1.18: `Match host` / `Match originalhost` / `Match all` blocks in a real ~/.ssh/config (with Include, wildcards and
 * `!` negation) feed HostName, User, Port, IdentityFile and ProxyJump in OpenSSH's first-value-wins order; Match blocks
 * that test exec / user / localuser / canonical / final / tagged stay skipped and are still listed as such.
 */
class SshConfigMatchTest {
    private lateinit var root: File
    private lateinit var ssh: File
    private var n = 0

    @Before fun setUp() {
        root = Files.createTempDirectory("c18-match").toFile()
        ssh = File(root, ".ssh").apply { mkdirs() }
    }

    @After fun tearDown() { root.deleteRecursively() }

    private fun planOf(config: String): ImportPlan {
        File(ssh, "config").writeText(config)
        val p = SshConfigFiles.plan(emptyList(), emptyList(), ssh) { "id" + (++n) }
        assertNotNull(p)
        return p!!
    }

    private fun ImportPlan.h(a: String) = item(a)!!.host
    private fun ImportPlan.skipped() = warnings.count { it.code == ImportWarning.MATCH_SKIPPED }

    @Test fun matchGivesHostNameToAnAliasWithoutOne() {
        val p = planOf(
            """
            Host nas
              User admin

            Match originalhost nas
              HostName nas.home.example.net
              Port 2222
            """.trimIndent(),
        )
        assertEquals("nas.home.example.net", p.h("nas").hostname)
        assertEquals(2222, p.h("nas").port)
        assertEquals("admin", p.h("nas").username)
        assertEquals(0, p.skipped())
    }

    @Test fun firstValueWinsAcrossHostAndMatchInFileOrder() {
        val p = planOf(
            """
            Match host web*
              User early
            Host web1
              HostName web1.example.com
              User late
              Port 2201
            Match all
              Port 9999
              User fallback
            Host db
              HostName db.example.com
            """.trimIndent(),
        )
        // `Match host web*` tests the alias here (no HostName yet) and comes first → its User wins.
        assertEquals("early", p.h("web1").username)
        assertEquals(2201, p.h("web1").port)
        // `Match all` sits before Host db in the file → its values win over nothing set later.
        assertEquals("fallback", p.h("db").username)
        assertEquals(9999, p.h("db").port)
    }

    @Test fun matchHostTestsTheHostNameObtainedSoFar() {
        val p = planOf(
            """
            Host box
              HostName box.lab.example.org
            Host other
              HostName 192.0.2.7
            Match host *.lab.example.org
              User labuser
              IdentityFile ~/.ssh/id_lab
            Match host box
              Port 2022
            """.trimIndent(),
        )
        assertEquals("labuser", p.h("box").username)
        assertTrue(p.item("box")!!.warnings.any { it.code == ImportWarning.KEY_FILE && it.detail == "~/.ssh/id_lab" })
        // `Match host box` no longer matches: box's host name is box.lab.example.org by then (originalhost would).
        assertEquals(22, p.h("box").port)
        assertEquals("", p.h("other").username)
    }

    @Test fun negationInPatternListAndNegatedCriterion() {
        val p = planOf(
            """
            Host gw a b c
            Match originalhost *,!gw
              ProxyJump gw
            Match !originalhost a,b
              Port 2200
            Match host gw
              HostName gw.example.net
              User jump
            Host *
              User everyone
            """.trimIndent(),
        )
        assertEquals("gw.example.net", p.h("gw").hostname)
        assertEquals("jump", p.h("gw").username)
        assertTrue(p.h("gw").route is Route.Direct)
        assertEquals(2200, p.h("gw").port)
        for (a in listOf("a", "b", "c")) {
            val r = p.h(a).route
            assertTrue("$a jumps through gw", r is Route.Jump)
            assertEquals(listOf(p.h("gw").id), (r as Route.Jump).via)
            assertEquals("everyone", p.h(a).username)
        }
        assertEquals(22, p.h("a").port)
        assertEquals(22, p.h("b").port)
        assertEquals(2200, p.h("c").port)
    }

    @Test fun includeUnderMatchIsConditionalAndIncludedMatchWorks() {
        File(ssh, "config.d").mkdirs()
        File(ssh, "config.d/lab.conf").writeText("Match originalhost lab-*\n  HostName %h.lab.example.org\n  User lab\n")
        File(ssh, "prod-opts").writeText("Port 2244\nUser prod\n")
        val p = planOf(
            """
            Include config.d/*.conf
            Host lab-01 lab-02 prod-01
            Match originalhost prod-*
              Include prod-opts
            Host prod-01
              HostName prod-01.example.com
            """.trimIndent(),
        )
        assertEquals("lab-01.lab.example.org", p.h("lab-01").hostname)
        assertEquals("lab", p.h("lab-02").username)
        assertEquals("prod-01.example.com", p.h("prod-01").hostname)
        assertEquals(2244, p.h("prod-01").port)
        assertEquals("prod", p.h("prod-01").username)
        assertEquals(22, p.h("lab-01").port)
    }

    @Test fun unsupportedCriteriaStaySkippedAndListed() {
        val p = planOf(
            """
            Host a
              User dev
            Match exec "test -f /tmp/x"
              HostName a-exec.example.com
            Match user root
              Port 1
            Match localuser me host a
              Port 2
            Match canonical all
              Port 3
            Match final host a
              Port 4
            Match tagged work
              Port 5
            Match host a
              HostName a.example.com
            """.trimIndent(),
        )
        assertEquals("a.example.com", p.h("a").hostname)
        assertEquals(22, p.h("a").port)
        assertEquals(6, p.skipped())
        val msg = ImportWarning(ImportWarning.MATCH_SKIPPED, null, "").message(false)
        assertTrue(msg, msg.contains("exec"))
        assertTrue(ImportWarning(ImportWarning.MATCH_SKIPPED, null, "").message(true).contains("Match"))
    }

    @Test fun includeInsideSkippedMatchIsSkipped() {
        File(ssh, "x.conf").writeText("Host hidden\n  HostName hidden.example.com\n")
        val p = planOf("Match exec true\n  Include x.conf\nHost shown\n  User u\n")
        assertNull(p.item("hidden"))
        assertEquals("u", p.h("shown").username)
    }

    @Test fun criterionParsing() {
        assertNull(MatchCriterion.parse(emptyList()))
        assertNull(MatchCriterion.parse(listOf("host")))
        assertNull(MatchCriterion.parse(listOf("all", "host", "a")))
        assertNull(MatchCriterion.parse(listOf("!all")))
        assertNull(MatchCriterion.parse(listOf("Exec", "true")))
        assertEquals("all", MatchCriterion.parse(listOf("ALL"))!!.single().toString())
        val c = MatchCriterion.parse(listOf("Host", "a,*.b,!c.b", "!originalhost", "x"))!!
        assertEquals(listOf("host a,*.b,!c.b", "!originalhost x"), c.map { it.toString() })
        val cfg = SshConfigParser.parse("Match host a\n  Port 1\nMatch exec x\n  Port 2\n")
        assertEquals(listOf(SshConfigBlock.Kind.MATCH_OK, SshConfigBlock.Kind.MATCH), cfg.blocks.map { it.kind })
        assertTrue(cfg.blocks[0].appliesTo("a"))
        assertFalse(cfg.blocks[0].appliesTo("z", "z"))
        assertTrue(cfg.blocks[0].appliesTo("z", "A"))
        assertFalse(cfg.blocks[1].appliesTo("a"))
    }

    @Test fun matchDoesNotInventHosts() {
        val p = planOf("Match host ghost\n  HostName ghost.example.com\nHost real\n  User r\n")
        assertEquals(listOf("real"), p.items.map { it.alias })
    }
}
