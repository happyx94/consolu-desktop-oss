package com.lulabs.consolu.desktop.ssh

import com.lulabs.consolu.core.fwd.ForwardErrors
import com.lulabs.consolu.core.fwd.ForwardState
import com.lulabs.consolu.core.fwd.ForwardStatus
import com.lulabs.consolu.core.model.AccessAuth
import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.RouteOption
import com.lulabs.consolu.desktop.fwd.ForwardGlance
import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.desktop.session.AuthKindLite
import com.lulabs.consolu.desktop.session.ConnectFeedback
import com.lulabs.consolu.desktop.session.ConnectTarget
import com.lulabs.consolu.desktop.ui.hosts.matches
import com.lulabs.consolu.service.ConnectStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.13.0: Copy SSH command, word-by-word host search, the name-lookup stage, the split panel's rows. */
class SshCommandTest {
    private fun host(id: String, name: String, hn: String, user: String, port: Int = 22, route: Route = Route.Direct,
                     fwd: List<ForwardSpec> = emptyList(), group: String? = null, tags: List<String> = emptyList()) =
        Host(id = id, name = name, hostname = hn, port = port, username = user, route = route, forwards = fwd, group = group, tags = tags)

    private val bastion = host("b1", "bastion", "bastion.example.com", "ops", port = 2201)
    private val edge = host("e1", "edge", "edge.example.com", "gw")
    private val inner = host("i1", "inner", "inner.internal", "ops", route = Route.Jump(listOf("e1")))   // itself behind edge
    private val cfHop = host("c1", "cf", "localhost", "me", route = Route.CloudflareAccess("ssh.example.com", AccessAuth.BrowserSignIn))
    private val lookup: (String) -> Host? = { id -> listOf(bastion, edge, inner, cfHop).firstOrNull { it.id == id } }

    @Test fun direct() {
        assertEquals("ssh deploy@web-1.example.com", SshCommand.of(host("h", "web", "web-1.example.com", "deploy"), lookup))
        assertEquals("ssh -p 2222 deploy@10.0.0.5", SshCommand.of(host("h", "", "10.0.0.5", "deploy", 2222), lookup))
        assertEquals("ssh root@fe80::1", SshCommand.of(host("h", "", "fe80::1", "root"), lookup))   // ssh takes a bare v6 target
    }

    @Test fun jumpHostsBecomeDashJ() {
        val h = host("h", "db", "db.internal", "pg", route = Route.Jump(listOf("b1", "ssh://admin@[fd00::2]:2022")))
        assertEquals("ssh -J ops@bastion.example.com:2201,admin@[fd00::2]:2022 pg@db.internal", SshCommand.of(h, lookup))
    }

    @Test fun nestedJumpChainIsExpandedAsDialled() {
        val h = host("h", "db", "db.internal", "pg", route = Route.Jump(listOf("i1")))
        assertEquals("ssh -J gw@edge.example.com,ops@inner.internal pg@db.internal", SshCommand.of(h, lookup))
    }

    @Test fun routesSshCantExpressGiveNothing() {
        assertNull("a deleted hop", SshCommand.of(host("h", "", "db.internal", "pg", route = Route.Jump(listOf("gone"))), lookup))
        assertNull("a hop behind Access", SshCommand.of(host("h", "", "db.internal", "pg", route = Route.Jump(listOf("c1"))), lookup))
    }

    @Test fun theRouteThatIsDialled() {
        val r2 = RouteOption(id = "r2", hostname = "203.0.113.9", port = 2222)
        val h = host("h", "", "10.0.0.5", "u").copy(routeId = "r1", altRoutes = listOf(r2))
        assertEquals("ssh u@10.0.0.5", SshCommand.of(h, lookup))
        assertEquals("ssh -p 2222 u@203.0.113.9", SshCommand.of(h, lookup, routeId = "r2"))         // the tab's route (Connect via)
        assertEquals("ssh -p 2222 u@203.0.113.9", SshCommand.of(h.copy(pinnedRouteId = "r2"), lookup)) // a pinned route
    }

    @Test fun accessRouteUsesCloudflared() {
        val h = host("h", "lab", "localhost", "me", port = 2222, route = Route.CloudflareAccess("ssh.example.com", AccessAuth.BrowserSignIn))
        assertEquals("ssh -o 'ProxyCommand=cloudflared access ssh --hostname %h' me@ssh.example.com", SshCommand.of(h, lookup))
    }

    @Test fun forwardsThatStartOnConnectOnly() {
        val f = listOf(
            ForwardSpec("a", ForwardKind.LOCAL, 5432, "127.0.0.1", 5432, autoStart = true),
            ForwardSpec("b", ForwardKind.LOCAL, 8080, "::1", 80, autoStart = true),
            ForwardSpec("c", ForwardKind.DYNAMIC, 1080, autoStart = true),
            ForwardSpec("d", ForwardKind.LOCAL, 9000, "127.0.0.1", 9000, autoStart = false))
        assertEquals("ssh -L 5432:127.0.0.1:5432 -L 8080:[::1]:80 -D 1080 u@h.example", SshCommand.of(host("h", "", "h.example", "u", fwd = f), lookup))
    }

    @Test fun idnAndOddUserNames() {
        assertEquals("ssh u@xn--bcher-kva.example", SshCommand.of(host("h", "", "bücher.example", "u"), lookup))
        assertEquals("ssh 'CORP user@h.example'", SshCommand.of(host("h", "", "h.example", "CORP user"), lookup))
        assertEquals("ssh 'a${'$'}b@h.example'", SshCommand.of(host("h", "", "h.example", "a${'$'}b"), lookup))     // no shell expansion
        assertEquals("'it'\\''s'", SshCommand.q("it's"))
    }

    @Test fun searchMatchesEveryWordAnywhere() {
        val db = host("1", "db-1", "10.0.0.7", "pg", group = "prod", tags = listOf("postgres"))
        val web = host("2", "web-1", "10.0.0.8", "deploy", group = "prod")
        val dev = host("3", "db-dev", "10.1.0.7", "pg", group = "dev")
        val all = listOf(db, web, dev)
        assertEquals(listOf(db), all.filter { matches(it, "prod db") })
        assertEquals(listOf(db), all.filter { matches(it, "db prod") })       // any order
        assertEquals(listOf(db), all.filter { matches(it, "prod\u3000db") })  // the full-width space a Chinese IME types
        assertEquals(listOf(db, dev), all.filter { matches(it, "  pg   db ") })
        assertEquals(listOf(db), all.filter { matches(it, "postgres 10.0") })
        assertEquals(all, all.filter { matches(it, "") })
        assertFalse(matches(web, "prod db"))                                   // negative control: one word missing
        assertTrue(matches(web, "deploy@10.0.0.8"))                            // the old one-field match still works
    }

    @Test fun searchStaysFastWithManyHosts() {
        val many = (1..2000).map { i -> host("$i", "srv-$i", "10.${i / 250}.${i % 250}.1", "u$i", group = if (i % 2 == 0) "prod" else "dev", tags = listOf("t${i % 7}")) }
        repeat(3) { many.filter { matches(it, "prod srv-1") } }   // warm up
        val t0 = System.nanoTime()
        val n = many.count { matches(it, "prod srv-1 t3") }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("2000 hosts searched in $ms ms", ms < 1_000) // generous: a busy CI runner; typical is a few ms
        assertTrue(n > 0)
    }

    @Test fun slowNameLookupSaysSo() {
        val prev = I18n.lang
        try {
            I18n.lang = I18n.Lang.EN
            val t = ConnectTarget("web-1.example.com", 22, "deploy", null, null, null, AuthKindLite.KEY, saved = true, direct = true)
            assertEquals("Looking up web-1.example.com…", ConnectFeedback.stageText(ConnectStage.DNS, t))
            assertEquals("Connecting to web-1.example.com:22…", ConnectFeedback.stageText(ConnectStage.TCP, t))
            assertEquals("Connecting to 10.0.0.5:22…", ConnectFeedback.stageText(ConnectStage.DNS, t.copy(host = "10.0.0.5")))   // no lookup for an address
            assertEquals("Connecting to web-1.example.com:22…", ConnectFeedback.stageText(ConnectStage.DNS, t.copy(direct = false))) // a jump host's lookup isn't this name
            assertEquals("Direct route", true, ConnectFeedback.target(host("h", "", "a.example", "u"), null, { null }, { null }).direct)
            assertEquals("Jump route", false, ConnectFeedback.target(host("h", "", "a.example", "u", route = Route.Jump(listOf("b1"))), null, { null }, { null }).direct)
            I18n.lang = I18n.Lang.ZH_TW
            assertEquals("正在查詢 web-1.example.com 的位址…", ConnectFeedback.stageText(ConnectStage.DNS, t))
        } finally { I18n.lang = prev }
    }

    @Test fun splitPanelListsASharedForwardOnce() {
        val spec = ForwardSpec("a", ForwardKind.LOCAL, 5432, "127.0.0.1", 5432, autoStart = true)
        fun st(s: ForwardState, code: String? = null) = ForwardStatus(spec, s, 0, 0, 0, 0, code, null)
        val other = ForwardSpec("b", ForwardKind.LOCAL, 6000, "127.0.0.1", 6000)
        val rows = listOf("p1" to st(ForwardState.LISTENING), "p2" to st(ForwardState.STOPPED), "p3" to st(ForwardState.FAILED, ForwardErrors.PORT_IN_USE),
            "p2" to ForwardStatus(other, ForwardState.STOPPED, 0, 0, 0, 0, null, null))
        assertEquals(listOf("p1" to "a", "p2" to "b"), ForwardGlance.shown(rows).map { it.first to it.second.spec.id })
        // nothing on: every pane's row stays (a failure that isn't the port being held is kept too)
        val off = listOf("p1" to st(ForwardState.STOPPED), "p2" to st(ForwardState.FAILED, ForwardErrors.OPEN_FAILED))
        assertEquals(off, ForwardGlance.shown(off))
        val failedElse = listOf("p1" to st(ForwardState.LISTENING), "p2" to st(ForwardState.FAILED, ForwardErrors.BIND_DENIED))
        assertEquals(failedElse, ForwardGlance.shown(failedElse))
        assertEquals("the badge follows the same rule", "!", ForwardGlance.of(failedElse.map { it.second }).badge)
        assertEquals("1", ForwardGlance.of(rows.map { it.second }).badge)
        // a holder still starting counts as on
        val starting = listOf("p1" to st(ForwardState.STARTING), "p2" to st(ForwardState.STOPPED))
        assertEquals(listOf("p1"), ForwardGlance.shown(starting).map { it.first })
    }
}
