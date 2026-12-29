package com.lulabs.consolu.power

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.JumpHops
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.power.ImportPlan
import com.lulabs.consolu.core.power.ImportWarning
import com.lulabs.consolu.core.power.SshConfigImport
import com.lulabs.consolu.core.power.SshConfigParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Desktop 0.1.21: ssh_config ProxyJump / ProxyCommand chains (comma lists, user@host:port, aliases, none, Match, nesting, loops, the cap). */
class JumpImportTest {
    private fun plan(text: String, hosts: List<Host> = emptyList()): ImportPlan =
        SshConfigImport.plan(SshConfigParser.parse(text, "config", null), hosts, emptyList(), PowerFixtures.counter())

    private fun ImportPlan.route(alias: String): Route = item(alias)!!.host.route
    private fun ImportPlan.codes(alias: String): List<String> = item(alias)!!.warnings.map { it.code }
    private fun ImportPlan.via(alias: String): List<String> =
        (route(alias) as Route.Jump).via.map { id -> items.firstOrNull { it.host.id == id }?.alias ?: id }

    @Test fun commaChainWithAliasesAndUserHostPort() {
        val p = plan("""
            Host bastion
              HostName bastion.example.com
              User ops
            Host db
              HostName db.internal
              User app
              ProxyJump bastion,admin@relay.example.net:2200,bastion2
            Host bastion2
              HostName 10.1.0.2
              User ops
        """.trimIndent())
        assertEquals(listOf("bastion", "admin@relay.example.net:2200", "bastion2"), p.via("db"))
        val relay = p.item("admin@relay.example.net:2200")!!
        assertEquals("admin", relay.host.username); assertEquals(2200, relay.host.port); assertTrue(relay.fromProxyJump)
        assertEquals(listOf("bastion", "admin@relay.example.net:2200", "bastion2"), p.item("db")!!.chain)
        // selecting db alone brings its hops along
        val sel = p.resolve(listOf("db"))
        assertEquals(setOf("bastion", "admin@relay.example.net:2200", "bastion2"), sel.autoAdded.toSet())
    }

    @Test fun nestedHopsAndTheFlattenedCap() {
        val p = plan("""
            Host a
              HostName a.example.com
              User u
            Host b
              HostName b.example.com
              User u
              ProxyJump a
            Host c
              HostName c.example.com
              User u
              ProxyJump b
            Host t
              HostName t.internal
              User u
              ProxyJump c,x1.example.com,x2.example.com
            Host far
              HostName far.internal
              User u
              ProxyJump c,x1.example.com,x2.example.com,x3.example.com
        """.trimIndent())
        // t: a → b → c (c's own chain) → x1 → x2 = 5
        assertEquals(listOf("c", "x1.example.com", "x2.example.com"), p.via("t"))
        assertEquals(listOf("a", "b", "c", "x1.example.com", "x2.example.com"), p.item("t")!!.chain)
        // far: 6 once flattened → refused, connects directly with a note
        assertEquals(Route.Direct, p.route("far"))
        assertTrue(ImportWarning.JUMP_TOO_MANY in p.codes("far"))
        assertTrue(p.item("far")!!.downgraded)
        // six entries on one line: refused before lookups
        val six = plan("Host s\n  User u\n  ProxyJump h1,h2,h3,h4,h5,h6\n")
        assertTrue(six.items[0].warnings.any { it.code == ImportWarning.JUMP_TOO_MANY && it.detail == "6" })
    }

    @Test fun loopsThroughOtherHostsAreRefused() {
        val p = plan("""
            Host x
              HostName x.example.com
              User u
              ProxyJump y
            Host y
              HostName y.example.com
              User u
              ProxyJump z
            Host z
              HostName z.example.com
              User u
              ProxyJump x
        """.trimIndent())
        // some host in the cycle is cut (connects directly, with JUMP_LOOP); nothing saved goes in a loop
        assertTrue(p.items.any { ImportWarning.JUMP_LOOP in it.warnings.map { w -> w.code } })
        val byId = p.items.associate { it.host.id to it.host }
        for (it in p.items) assertTrue("${it.alias}: ${JumpHops.flatten(it.host, byId::get)}", JumpHops.flatten(it.host, byId::get) is JumpHops.Result.Ok)
    }

    @Test fun noneProxyCommandAndMatchBlocks() {
        val p = plan("""
            Host gw
              HostName gw.example.com
              User g
            Host plain
              HostName plain.example.com
              User u
              ProxyJump none
            Host viacmd
              HostName cmd.internal
              User u
              ProxyCommand ssh -W %h:%p gw
            Host app
              HostName app.corp.example
              User u
            Match host *.corp.example
              ProxyJump gw
            Match originalhost viacmd2
              ProxyCommand ssh -W %h:%p gw
            Host viacmd2
              HostName cmd2.internal
              User u
        """.trimIndent())
        assertEquals(Route.Direct, p.route("plain"))
        assertEquals(listOf("gw"), p.via("viacmd"))
        assertTrue(ImportWarning.PROXYCOMMAND_AS_JUMP in p.codes("viacmd"))
        // Match host (on the HostName set above it, as OpenSSH evaluates in order) applies ProxyJump too
        assertEquals(listOf("gw"), p.via("app"))
        assertEquals(listOf("gw"), p.via("viacmd2"))
        assertEquals(listOf("gw"), p.item("app")!!.chain)
    }

    @Test fun savedHostsAreReusedAsHops() {
        val saved = Host(id = "saved-1", name = "Office", hostname = "office.example.com", port = 22, username = "me")
        val p = plan("Host t\n  HostName t.lan\n  User me\n  ProxyJump me@office.example.com\n", listOf(saved))
        assertEquals(listOf("saved-1"), (p.route("t") as Route.Jump).via)
        assertEquals(listOf("Office"), p.item("t")!!.chain)
    }
}
