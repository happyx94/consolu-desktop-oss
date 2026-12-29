package com.lulabs.consolu.fwdtest

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.KnownHost
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.net.ConnectError
import com.lulabs.consolu.core.ssh.HopTransport
import com.lulabs.consolu.core.ssh.SshError
import com.lulabs.consolu.service.ConnectFailure
import com.lulabs.consolu.service.FailureCause
import com.lulabs.consolu.service.JumpChain

/* Lu Labs (Consolu 0.4, lane net04): jump-chain planning / validation (P-5) and the per-leg error mapping. */

private fun h(id: String, route: Route = Route.Direct, hostname: String = "$id.example") =
    Host(id = id, name = id, hostname = hostname, username = "u", route = route)

private fun planErr(target: Host, all: List<Host>): ConnectFailure =
    expectThrows<ConnectFailure>("plan ${target.id}") { JumpChain.plan(target, { id -> all.firstOrNull { it.id == id } }) }

fun jumpChainTests() {
    T.check("jump.plan(order, ids, known-host ids)") {
        val bastion = h("bastion", Route.CloudflareAccess("ssh.example", com.lulabs.consolu.core.model.AccessAuth.BrowserSignIn), "bastion.internal")
        val inner = h("inner", hostname = "inner.lan")
        val target = h("db", Route.Jump(listOf("bastion", "inner")), "db.lan")
        val all = listOf(bastion, inner, target)
        val hops = JumpChain.plan(target) { id -> all.firstOrNull { it.id == id } }
        expectEq(listOf(1, 2), hops.map { it.index }, "index"); expectEq(listOf(2, 2), hops.map { it.count }, "count")
        expectEq(listOf("bastion", "inner"), hops.map { it.host.id }, "order")
        expectEq(KnownHost.idFor(bastion), hops[0].knownHostId, "hop 1 keeps its own route's known-host id")
        expectEq("inner.lan:22", hops[1].knownHostId, "later hops: hostname:port as seen through the chain")
        expectEq(emptyList<String>(), hops[0].viaIds, "hop 1 via nothing"); expectEq(listOf("bastion"), hops[1].viaIds, "hop 2 via hop 1")
        expectEq("bastion → inner", JumpChain.describe(hops), "describe")
        expect(!hops[0].toString().contains("bastion")) { "HopInfo.toString leaks a name: ${hops[0]}" }
        expectEq(emptyList<Any>(), JumpChain.plan(h("plain")) { null }, "non-jump = no hops")
    }
    T.check("jump.validation(netCodes)") {
        val a = h("a"); val b = h("b"); val c = h("c"); val d = h("d"); val e = h("e"); val f6 = h("f")
        val j = h("j", Route.Jump(listOf("a")))
        // 0.1.21: loops through other hops; a hop's own chain counts toward the cap
        val l1 = h("l1", Route.Jump(listOf("l2"))); val l2 = h("l2", Route.Jump(listOf("l1")))
        val big = h("big", Route.Jump(listOf("a", "b", "c", "d")))
        val all = listOf(a, b, c, d, e, f6, j, l1, l2, big)
        val cases = listOf(
            h("t1", Route.Jump(emptyList())) to "jump_no_hops",
            h("t2", Route.Jump(listOf("a", "b", "c", "d", "e", "f"))) to "jump_too_many",
            h("t3", Route.Jump(listOf("a", "t3"))) to "jump_self",
            h("t4", Route.Jump(listOf("a", "a"))) to "jump_duplicate",
            h("t5", Route.Jump(listOf("gone"))) to "jump_unknown_hop",
            h("t6", Route.Jump(listOf("l1"))) to "jump_loop",
            h("t8", Route.Jump(listOf("big", "e", "f"))) to "jump_too_many",
            h("t9", Route.Jump(listOf("j", "a"))) to "jump_duplicate",
            h("t10", Route.Jump(listOf("ssh://"))) to "jump_bad_inline",
        )
        for ((t, code) in cases) {
            val f = planErr(t, all + t)
            expectEq(FailureCause.JUMP_INVALID, f.reason, "$code cause"); expectEq(code, f.netCode, "${t.id} netCode")
            expectEq(FailureCause.JUMP_INVALID, ConnectFailure.causeForNetCode(code, false), "$code mapped")
        }
        expect(planErr(h("t6", Route.Jump(listOf("l1"))), all).message!!.contains("l1 → l2 → l1")) { "the loop is named" }
        // a host that reaches itself through another hop
        val back = h("back", Route.Jump(listOf("back2"))); val back2 = h("back2", Route.Jump(listOf("back")))
        expectEq("jump_loop", planErr(back, all + back + back2).netCode, "loop through another hop")
        expectEq(5, JumpChain.plan(h("t7", Route.Jump(listOf("a", "b", "c", "d", "e")))) { id -> all.firstOrNull { it.id == id } }.size, "5 hops allowed")
        expectEq(FailureCause.UNREACHABLE, ConnectFailure.causeForNetCode("jump_unreachable", false), "unreachable is retryable")
        expect(FailureCause.UNREACHABLE.retryable && !FailureCause.JUMP_INVALID.retryable) { "retry flags" }
    }
    T.check("jump.nested+inline(flattened plan, 0.1.21)") {
        val a = h("a", hostname = "a.lan"); val b = h("b", Route.Jump(listOf("a")), "b.lan")
        val all = listOf(a, b)
        val t = h("t", Route.Jump(listOf("b", "ssh://ops@edge.example:2200")), "t.lan")
        val hops = JumpChain.plan(t) { id -> all.firstOrNull { it.id == id } }
        expectEq(listOf("a", "b", "ssh://ops@edge.example:2200"), hops.map { it.host.id }, "a hop's own chain comes first, then the inline hop")
        expectEq(listOf(3, 3, 3), hops.map { it.count }, "count is the flattened length")
        expectEq("a.lan:22", hops[0].knownHostId, "hop 1 (a direct saved host)")
        expectEq("b.lan:22", hops[1].knownHostId, "hop 2 by address")
        expectEq("edge.example:2200", hops[2].knownHostId, "inline hop by address")
        expectEq("ops", hops[2].host.username, "inline user"); expectEq(2200, hops[2].host.port, "inline port")
        expect(hops[2].host.auth == com.lulabs.consolu.core.model.HostAuth.AskEveryTime) { "inline hop asks (agent keys, then a prompt)" }
        expectEq(listOf("a", "b"), hops[2].viaIds, "via entries before it")
        expectEq("a → b → ops@edge.example:2200", JumpChain.describe(hops), "describe")
        // an inline hop without a user takes the target's
        val t2 = h("t2", Route.Jump(listOf("ssh://edge.example")))
        expectEq("u", JumpChain.plan(t2) { null }.single().host.username, "inline user defaults to the target's")
    }
    T.check("jump.resolvedFirstHop(a multi-route first hop's pick is checked as dialled, 1.0.0)") {
        fun multi(id: String, alt: Route, altHost: String = "$id.vpn") = h(id, hostname = "$id.lan").copy(
            altRoutes = listOf(com.lulabs.consolu.core.model.RouteOption(id = "r2", label = "Office", route = alt, hostname = altHost)))
        val picks = ArrayList<String>()
        val pickAlt: (Host) -> Host = { x -> picks += x.id; x.via(x.altRoutes[0]) }
        fun lookupOf(all: List<Host>): (String) -> Host? = { id -> all.firstOrNull { it.id == id } }

        // a single-route first hop is never resolved; the lookup is the store's
        val b = h("b", hostname = "b.lan")
        val t0 = h("t0", Route.Jump(listOf("b")))
        val l0 = JumpChain.resolvedLookup(t0, lookupOf(listOf(b, t0)), pickAlt)
        expectEq(listOf("b"), JumpChain.plan(t0, l0).map { it.host.id }, "plain chain"); expectEq(emptyList<String>(), picks, "no pick for a single-route hop")

        // A's pick is a Jump route via b: b now goes first, A is reached through it at the picked route's address
        val a = multi("a", Route.Jump(listOf("b")))
        val t1 = h("t1", Route.Jump(listOf("a")))
        val hops = JumpChain.plan(t1, JumpChain.resolvedLookup(t1, lookupOf(listOf(a, b, t1)), pickAlt))
        expectEq(listOf("b", "a"), hops.map { it.host.id }, "the pick's own chain comes first")
        expectEq("a.vpn:22", hops[1].knownHostId, "A by the picked route's address"); expectEq(listOf("a"), picks, "A picked once")

        // the pick brings a new multi-route first hop: that one is picked too (Direct alt), once
        picks.clear()
        val c = multi("c", Route.Direct, "c.vpn")
        val a2 = multi("a2", Route.Jump(listOf("c")))
        val t2 = h("t2", Route.Jump(listOf("a2")))
        val hops2 = JumpChain.plan(t2, JumpChain.resolvedLookup(t2, lookupOf(listOf(a2, c, t2)), pickAlt))
        expectEq(listOf("c", "a2"), hops2.map { it.host.id }, "new first hop"); expectEq("c.vpn", hops2[0].host.hostname, "new first hop dialled at its pick")
        expectEq(listOf("a2", "c"), picks, "each first hop picked once")

        // negative: the pick goes back through the target = loop, named on the hop
        val back = multi("back", Route.Jump(listOf("t3")))
        val t3 = h("t3", Route.Jump(listOf("back")))
        val all3 = listOf(back, t3)
        expectEq(listOf("back"), JumpChain.plan(t3, lookupOf(all3)).map { it.host.id }, "stored chain alone is fine")
        val f3 = expectThrows<ConnectFailure>("loop through the pick") { JumpChain.plan(t3, JumpChain.resolvedLookup(t3, lookupOf(all3), pickAlt)) }
        expectEq("jump_loop", f3.netCode, "loop code"); expectEq("back", f3.hop?.host?.id, "the hop is named on the failure")
        expectEq(1, f3.hop?.index, "hop 1"); expect(f3.message!!.contains("back (route \"Office\")")) { "message names the hop and its pick: ${f3.message}" }

        // negative: the pick brings in a hop that is already in the chain = duplicate, named on the hop
        val dupA = multi("da", Route.Jump(listOf("b")))
        val t4 = h("t4", Route.Jump(listOf("da", "b")))
        expectEq(listOf("da", "b"), JumpChain.plan(t4, lookupOf(listOf(dupA, b, t4))).map { it.host.id }, "stored chain alone is fine")
        val f4 = expectThrows<ConnectFailure>("duplicate through the pick") {
            JumpChain.plan(t4, JumpChain.resolvedLookup(t4, lookupOf(listOf(dupA, b, t4)), pickAlt))
        }
        expectEq("jump_duplicate", f4.netCode, "dup code"); expectEq("da", f4.hop?.host?.id, "dup names the hop that brings it in")
        expectEq(1, f4.hop?.index, "slot of da in the target's list"); expectEq(2, f4.hop?.count, "of 2")
        // only the FIRST hop is resolved: a multi-route hop later in the list is reached at its route 1 address, no pick
        picks.clear()
        val t4b = h("t4b", Route.Jump(listOf("b", "da")))
        expectEq(listOf("b", "da"), JumpChain.plan(t4b, JumpChain.resolvedLookup(t4b, lookupOf(listOf(dupA, b, t4b)), pickAlt)).map { it.host.id }, "later hop as stored")
        expectEq(emptyList<String>(), picks, "no pick for a later hop")

        // negative: the pick goes through a deleted host
        val gone = multi("g", Route.Jump(listOf("deleted")))
        val t5 = h("t5", Route.Jump(listOf("g")))
        val f5 = expectThrows<ConnectFailure>("deleted through the pick") { JumpChain.plan(t5, JumpChain.resolvedLookup(t5, lookupOf(listOf(gone, t5)), pickAlt)) }
        expectEq("jump_unknown_hop", f5.netCode, "unknown code"); expectEq("g", f5.hop?.host?.id, "names g")
        expect(f5.message!!.contains("Jump host g (route")) { "message: ${f5.message}" }
        // a problem in the target's own list carries no hop (the card names the target)
        expectEq(null, planErr(h("t6", Route.Jump(listOf("nope"))), listOf()).hop, "own-list problem: no hop")
    }
    T.check("jump.legError(refusal → jump wording)") {
        val r1: ConnectError = HopTransport.legError(SshError.ChannelRefused("forwarded connection", 1))
        expect(r1 is SshError.JumpProhibited) { "reason 1 → JumpProhibited: $r1" }
        expectEq("jump_prohibited", r1.code, "code")
        val r2 = HopTransport.legError(SshError.ChannelRefused("forwarded connection", 2))
        expect(r2 is SshError.JumpUnreachable && r2.reason == 2) { "reason 2 → JumpUnreachable(2): $r2" }
        val f = HopTransport.legError(SshError.ChannelFailed("forwarded connection"))
        expect(f is SshError.JumpUnreachable && f.reason == 0) { "channel failed → JumpUnreachable(0)" }
        val nc = SshError.NotConnected()
        expect(HopTransport.legError(nc) === nc) { "the hop's own end passes through" }
    }
    T.check("jump.onHop(attribution kept once)") {
        val hop = JumpChain.plan(h("t", Route.Jump(listOf("a")))) { h("a") }.single()
        val f = ConnectFailure(FailureCause.AUTH_FAILED, "denied", null, netCode = "auth_failed").onHop(hop)
        expectEq(hop, f.hop, "hop set"); expectEq(FailureCause.AUTH_FAILED, f.reason, "cause kept"); expectEq("auth_failed", f.netCode, "netCode kept")
        expect(f.message!!.startsWith("Jump host 1/1")) { "message: ${f.message}" }
        val other = JumpChain.plan(h("t2", Route.Jump(listOf("b", "c")))) { id -> h(id) }[1]
        expect(f.onHop(other) === f) { "first attribution wins" }
    }
}
