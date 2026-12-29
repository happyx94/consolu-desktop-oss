package com.lulabs.consolu.power

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostField
import com.lulabs.consolu.core.model.JumpHops
import com.lulabs.consolu.core.model.ModelJson
import com.lulabs.consolu.core.model.ParseErrorCode
import com.lulabs.consolu.core.model.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Desktop 0.1.21: jump chains: inline hops, nested hops flattened, loops, the cap, validate() and the JSON round trip. */
class JumpHopsTest {
    private fun h(id: String, route: Route = Route.Direct, hostname: String = "$id.example") =
        Host(id = id, name = id, hostname = hostname, username = "u", route = route)

    private fun lookupOf(vararg hs: Host): (String) -> Host? = { id -> hs.firstOrNull { it.id == id } }

    @Test fun inlineEntriesParseAndNormalise() {
        assertEquals("ssh://ops@edge.example:2200", JumpHops.inlineEntry("ops@edge.example:2200"))
        assertEquals("ssh://ops@edge.example:2200", JumpHops.inlineEntry("  ssh://ops@EDGE.example:2200 "))
        val e = JumpHops.inlineEntry("bastion.example")!!
        assertTrue(JumpHops.isInline(e))
        assertEquals("bastion.example", JumpHops.parseInline(e)!!.hostname)
        assertEquals(22, JumpHops.parseInline(e)!!.port)
        val v6 = JumpHops.inlineEntry("root@[2001:db8::7]:2222")!!
        assertEquals("2001:db8::7", JumpHops.parseInline(v6)!!.hostname)
        assertEquals(2222, JumpHops.parseInline(v6)!!.port)
        // negative controls
        assertNull(JumpHops.inlineEntry(""))
        assertNull(JumpHops.inlineEntry("two hosts"))
        assertNull(JumpHops.inlineEntry("host/path"))
        assertNull(JumpHops.inlineEntry("host:99999"))
        assertFalse(JumpHops.isInline("0b4f6c1e-uuid"))
        assertEquals("ops@edge.example:2200", JumpHops.label("ssh://ops@edge.example:2200"))
    }

    @Test fun nestedHopsFlattenInDialOrder() {
        val a = h("a"); val b = h("b", Route.Jump(listOf("a"))); val c = h("c", Route.Jump(listOf("b")))
        val t = h("t", Route.Jump(listOf("c", "ssh://x@inner:2201")))
        val r = JumpHops.flatten(t, lookupOf(a, b, c)) as JumpHops.Result.Ok
        assertEquals(listOf("a", "b", "c", "ssh://x@inner:2201"), r.hops.map { it.entry })
        assertEquals(listOf(false, false, false, true), r.hops.map { it.inline })
    }

    @Test fun loopsAreRefusedDirectlyAndThroughOtherHops() {
        val t = h("t", Route.Jump(listOf("t")))
        assertEquals(JumpHops.Problem.SELF, (JumpHops.flatten(t, lookupOf(t)) as JumpHops.Result.Err).problem)
        // t → b → t
        val t2 = h("t2", Route.Jump(listOf("b"))); val b = h("b", Route.Jump(listOf("t2")))
        val e2 = JumpHops.flatten(t2, lookupOf(t2, b)) as JumpHops.Result.Err
        assertEquals(JumpHops.Problem.LOOP, e2.problem)
        assertEquals("t2 → b → t2", e2.name)
        // a loop among hops that doesn't include the target: t3 → x → y → x
        val t3 = h("t3", Route.Jump(listOf("x"))); val x = h("x", Route.Jump(listOf("y"))); val y = h("y", Route.Jump(listOf("x")))
        val e3 = JumpHops.flatten(t3, lookupOf(t3, x, y)) as JumpHops.Result.Err
        assertEquals(JumpHops.Problem.LOOP, e3.problem)
        assertEquals("x → y → x", e3.name)
        // negative control: a diamond-free chain of the same hosts is fine
        val y2 = h("y", Route.Direct)
        assertTrue(JumpHops.flatten(t3, lookupOf(t3, x, y2)) is JumpHops.Result.Ok)
    }

    @Test fun theCapCountsFlattenedHopsAndDuplicatesAreRefused() {
        val hs = (1..6).map { h("h$it") }
        val five = h("t", Route.Jump(hs.take(5).map { it.id }))
        assertTrue(JumpHops.flatten(five, lookupOf(*hs.toTypedArray())) is JumpHops.Result.Ok)
        val six = h("t", Route.Jump(hs.map { it.id }))
        assertEquals(JumpHops.Problem.TOO_MANY, (JumpHops.flatten(six, lookupOf(*hs.toTypedArray())) as JumpHops.Result.Err).problem)
    }

    @Test fun capWithNesting() {
        val hs = (1..6).map { h("h$it") }
        val nest3 = h("n", Route.Jump(hs.take(3).map { it.id }))
        val ok = h("t", Route.Jump(listOf("n", "h4"))) // h1 h2 h3 n h4 = 5
        assertTrue(JumpHops.flatten(ok, lookupOf(*(hs + nest3).toTypedArray())) is JumpHops.Result.Ok)
        val over = h("t", Route.Jump(listOf("n", "h4", "h5"))) // 6
        assertEquals(JumpHops.Problem.TOO_MANY, (JumpHops.flatten(over, lookupOf(*(hs + nest3).toTypedArray())) as JumpHops.Result.Err).problem)
        // a hop reached twice (once in a nested chain, once directly)
        val dup = h("t", Route.Jump(listOf("n", "h1")))
        assertEquals(JumpHops.Problem.DUPLICATE, (JumpHops.flatten(dup, lookupOf(*(hs + nest3).toTypedArray())) as JumpHops.Result.Err).problem)
        // two inline hops to the same address (user aside) are a duplicate too
        val dup2 = h("t", Route.Jump(listOf("ssh://a@edge", "ssh://b@edge:22")))
        assertEquals(JumpHops.Problem.DUPLICATE, (JumpHops.flatten(dup2, lookupOf()) as JumpHops.Result.Err).problem)
    }

    /** 0.1.21 review: an inline hop at the target's address, or at a saved hop's address, is the same server twice. */
    @Test fun sameAddressInlineHopsAreDuplicates() {
        val a = h("a") // a.example:22
        fun err(t: Host) = JumpHops.flatten(t, lookupOf(a)) as? JumpHops.Result.Err
        val atTarget = h("t", Route.Jump(listOf("ssh://x@t.example")))
        assertEquals(JumpHops.Problem.DUPLICATE, err(atTarget)?.problem)
        assertTrue("${err(atTarget)?.name}", err(atTarget)!!.name.contains("x@t.example"))
        assertEquals(JumpHops.Problem.DUPLICATE, err(h("t", Route.Jump(listOf("a", "ssh://u@a.example:22"))))?.problem)
        assertEquals(JumpHops.Problem.DUPLICATE, err(h("t", Route.Jump(listOf("ssh://u@A.example", "a"))))?.problem)
        // the same error (and message) as a hop listed twice
        val v = h("t", Route.Jump(listOf("a", "ssh://u@a.example"))).validate(lookupOf(a))
        assertTrue(v.toString(), v.any { it.field == HostField.ROUTE && it.error.code == ParseErrorCode.JUMP_DUPLICATE })
        // negative controls: another port is another server; two saved hosts at one address stay allowed
        assertTrue(JumpHops.flatten(h("t", Route.Jump(listOf("a", "ssh://u@a.example:2200"))), lookupOf(a)) is JumpHops.Result.Ok)
        assertTrue(JumpHops.flatten(h("t", Route.Jump(listOf("ssh://u@t.example:2200"))), lookupOf()) is JumpHops.Result.Ok)
        val s1 = h("s1", hostname = "same.example"); val s2 = h("s2", hostname = "same.example")
        assertTrue(JumpHops.flatten(h("t", Route.Jump(listOf("s1", "s2"))), lookupOf(s1, s2)) is JumpHops.Result.Ok)
    }

    /** 0.1.21 review: an inline hop inside a saved hop's chain takes that hop's user and keep-alive, not the target's. */
    @Test fun nestedInlineHopTakesItsOwnersDefaults() {
        val b = Host(id = "b", name = "b", hostname = "b.example", username = "bob", keepAliveSec = 30, route = Route.Jump(listOf("ssh://edge.example")))
        val t = Host(id = "t", name = "t", hostname = "t.example", username = "tom", keepAliveSec = 5, route = Route.Jump(listOf("b", "ssh://top.example")))
        val hops = (JumpHops.flatten(t, lookupOf(b)) as JumpHops.Result.Ok).hops
        assertEquals(listOf("ssh://edge.example", "b", "ssh://top.example"), hops.map { it.entry })
        assertEquals("bob", hops[0].host.username); assertEquals(30, hops[0].host.keepAliveSec)
        // a top-level inline hop still takes the target's
        assertEquals("tom", hops[2].host.username); assertEquals(5, hops[2].host.keepAliveSec)
        // a user typed in the entry wins
        val b2 = b.copy(route = Route.Jump(listOf("ssh://ops@edge.example")))
        assertEquals("ops", (JumpHops.flatten(t, lookupOf(b2)) as JumpHops.Result.Ok).hops[0].host.username)
    }

    @Test fun validateReportsChainProblemsOnTheRouteField() {
        val t2 = h("t2", Route.Jump(listOf("b"))); val b = h("b", Route.Jump(listOf("t2")))
        val errs = t2.validate(lookupOf(t2, b))
        assertTrue(errs.toString(), errs.any { it.field == HostField.ROUTE && it.error.code == ParseErrorCode.JUMP_LOOP })
        val bad = h("t", Route.Jump(listOf("ssh://")))
        assertTrue(bad.validate().any { it.error.code == ParseErrorCode.JUMP_BAD_INLINE })
        // nested hop: valid now (it was refused before 0.1.21)
        val a = h("a"); val n = h("n", Route.Jump(listOf("a"))); val t = h("t", Route.Jump(listOf("n")))
        assertEquals(emptyList<Any>(), t.validate(lookupOf(a, n, t)).filter { it.field == HostField.ROUTE })
        // an inline-only chain validates without any saved hosts
        assertEquals(emptyList<Any>(), h("t", Route.Jump(listOf("ssh://ops@edge:2200"))).validate(lookupOf()).filter { it.field == HostField.ROUTE })
        // the messages exist in both languages
        assertTrue(ParseErrorCode.JUMP_LOOP.en.isNotBlank() && ParseErrorCode.JUMP_LOOP.zhTW.isNotBlank())
        assertTrue(ParseErrorCode.JUMP_TOO_MANY.en.contains("5"))
        // hopIds (the "used as a hop" guard on delete) never lists inline entries
        assertEquals(listOf("n"), h("x", Route.Jump(listOf("n", "ssh://a@b"))).hopIds())
    }

    @Test fun chainsRoundTripThroughJsonAndOldSingleJumpLoads() {
        val t = h("t", Route.Jump(listOf("a", "ssh://ops@edge.example:2200", "b")))
        fun rt(x: Host): Host = ModelJson.hostFromJson(com.lulabs.consolu.core.model.JsonObj(com.lulabs.consolu.core.model.Json.parseObject(com.lulabs.consolu.core.model.Json.write(ModelJson.hostToJson(x)))))
        val back = rt(t)
        assertEquals(t.route, back.route)
        // a 0.4-era host with one hop: the same "via" field, read as a 1-hop chain
        val old = h("old", Route.Jump(listOf("bastion")))
        val json = com.lulabs.consolu.core.model.Json.write(ModelJson.hostToJson(old))
        assertTrue(json, json.contains("\"via\":[\"bastion\"]"))
        assertEquals(listOf("bastion"), (rt(old).route as Route.Jump).via)
    }
}
