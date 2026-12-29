package com.lulabs.consolu.service

import com.lulabs.consolu.core.cf.AccessCredential
import com.lulabs.consolu.core.cf.AccessTransportFactory
import com.lulabs.consolu.core.model.AccessAuth
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.KnownHost
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.RouteCondition
import com.lulabs.consolu.core.model.RouteOption
import com.lulabs.consolu.core.net.TcpTransport
import com.lulabs.consolu.core.net.TransportFactory
import com.lulabs.consolu.core.route.NetSnapshot
import com.lulabs.consolu.core.route.NetTransport
import com.lulabs.consolu.core.route.RoutePick
import com.lulabs.consolu.core.route.RoutePicker
import com.lulabs.consolu.core.route.RouteProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Consolu 1.3.0 (lane C83-B, fix106) multi-route bed IT: the real RoutePicker + RouteProbe (TCP banner probe for Direct,
 * the Access WebSocket upgrade for Cloudflare) against the test bed, then a real login over the winning route.
 * Runs ON the bed host only (:shared:integrationTest), same credentials-by-path as NetSshConnectorIT (Testbed object).
 *  A: route 1 = Direct to an unroutable private address (ALWAYS) + route 2 = the Cloudflare bed route → route 2 wins
 *     inside route 1's timeout + Access time, and the pick log shows both routes.
 *  B: route 1 = the bed's direct address, deliberately SLOWER (its transport opens after a delay longer than
 *     the measured Cloudflare probe) + route 2 = Cloudflare → both answer, r2 answers first, route 1 still wins
 *     (priority beats speed; C83-C, rev-vc94 SHOULD-4).
 * Logins pin the bed's host keys (Testbed.HOST_FPS): any other key = MISMATCH, never accepted (C83-C).
 */
class MultiRouteIT {
    private val noCancel = CancelCheck { false }
    private val wifi = NetSnapshot(setOf(NetTransport.WIFI), emptyList(), 0L)

    private fun cred(): AccessCredential {
        val t = Testbed.serviceToken()
        return AccessCredential.ServiceToken(String(t.clientId), String(t.clientSecret))
    }

    /** C83-C: ACCEPT only the bed's own host keys; anything else is a hard MISMATCH (the login then fails). */
    private class PinnedCallbacks(private val inner: ScriptedCallbacks) : ConnectCallbacks by inner {
        override fun verifyHostKey(keyType: String, publicKeyBlob: ByteArray): HostKeyVerdict {
            inner.verifyHostKey(keyType, publicKeyBlob)
            return if (inner.seenFingerprint in Testbed.HOST_FPS) HostKeyVerdict.ACCEPT else HostKeyVerdict.MISMATCH
        }
    }

    /** C83-C: route 1 made slower — its transport opens [delayMs] late (the probe's clock runs meanwhile). */
    private fun slowed(f: TransportFactory, delayMs: Long) = TransportFactory { t, l -> Thread.sleep(delayMs); f.open(t, l) }

    private fun factory(opt: RouteOption): TransportFactory? = when (val r = opt.route) {
        Route.Direct -> TcpTransport.factory(opt.hostname, opt.port)
        is Route.CloudflareAccess -> AccessTransportFactory(r.accessHostname, cred())
        is Route.Jump -> null
    }

    private fun host(r1Host: String, r1Port: Int) = Host(
        id = "it-mr", name = "", hostname = r1Host, port = r1Port, username = "consolu", auth = HostAuth.Key("k"),
        routeId = "r1", routeLabel = "Home LAN", routeCondition = RouteCondition.ALWAYS,
        altRoutes = listOf(RouteOption(id = "r2", label = "Cloudflare", hostname = Testbed.CF_HOST, port = 22,
            route = Route.CloudflareAccess(Testbed.CF_HOST, AccessAuth.ServiceToken("it-token")))),
    )

    private fun loginOver(h: Host, opt: RouteOption, tag: String) {
        val m = Testbed.key("id_ed25519")
        val cb = ScriptedCallbacks(verdict = HostKeyVerdict.MISMATCH, key = m, access = { rejected -> if (rejected) null else Testbed.serviceToken() })
        val target = h.via(opt)
        val c = NetSshConnector.connect(ConnectRequest(target, KnownHost.idFor(h), keepAliveSec = 0), PinnedCallbacks(cb), noCancel)
        try {
            assertTrue("host key ${cb.seenFingerprint}", cb.seenFingerprint in Testbed.HOST_FPS)
            val (out, exit) = Testbed.runToExit(c.openShell(ShellRequest(80, 24)), "echo $tag-\$((6*7)); exit 3")
            assertTrue(out.takeLast(200), out.contains("$tag-42"))
            assertEquals(3, exit.exitStatus)
        } finally {
            c.close()
            m.wipe()
        }
    }

    @Test fun unreachableLanFallsBackToCloudflare() {
        val logs = CopyOnWriteArrayList<String>()
        val picker = RoutePicker(log = { logs += it; println("  log: $it") })
        val h = host("10.255.255.1", 22)
        assertEquals("multi-route id", "host:it-mr", KnownHost.idFor(h))
        val t0 = System.nanoTime()
        val p = picker.pick(h, wifi, RouteProbe({ factory(it) }))
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("  A: pick=${p.javaClass.simpleName} in $ms ms")
        assertTrue("chosen: $p", p is RoutePick.Chosen)
        p as RoutePick.Chosen
        assertEquals("r2", p.opt.id)
        assertEquals(RoutePick.How.PROBED, p.how)
        val a1 = p.attempts.first { it.opt.id == "r1" }
        assertTrue("r1 failed: ${a1.result}", a1.result?.ok == false)
        println("  A: r1 ${a1.result}; r2 ${p.attempts.first { it.opt.id == "r2" }.result}")
        assertTrue("within route-1 timeout + Access timeout: $ms", ms <= picker.directTimeoutMs + picker.accessTimeoutMs + 1000)
        val line = logs.single()
        assertTrue(line, line.contains("r1:fail") && line.contains("r2:ok") && line.contains("winner=r2"))
        loginOver(h, p.opt, "mrA")
    }

    @Test fun bothAnswerRouteOneWins() {
        val logs = CopyOnWriteArrayList<String>()
        val picker = RoutePicker(log = { logs += it; println("  log: $it") })
        val h = host(Testbed.HOST, Testbed.PORT)
        // how long the Cloudflare probe takes right now → route 1 is delayed past it (inside route 1's own timeout)
        val cfAlone = RouteProbe({ factory(it) }).probe(h.routes[1], picker.accessTimeoutMs) { false }
        assertTrue("cf probe: $cfAlone", cfAlone.ok)
        val delay = (cfAlone.ms + 600).coerceIn(700L, picker.directTimeoutMs - 300)
        println("  B: cf probe alone ${cfAlone.ms} ms → route 1 delayed $delay ms")
        val prober = RouteProbe({ o -> factory(o)?.let { if (o.id == "r1") slowed(it, delay) else it } })
        val t0 = System.nanoTime()
        val p = picker.pick(h, wifi, prober)
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("  B: pick=${p.javaClass.simpleName} in $ms ms")
        assertTrue("chosen: $p", p is RoutePick.Chosen)
        p as RoutePick.Chosen
        val r1 = p.attempts.first { it.opt.id == "r1" }.result
        val r2 = p.attempts.first { it.opt.id == "r2" }.result
        println("  B: r1 $r1; r2 $r2")
        assertEquals("r1", p.opt.id)
        assertTrue("r1 ok: $r1", r1?.ok == true)
        // the proof that priority beat speed: route 2 answered, and sooner than route 1 (counting the stagger)
        assertTrue("r2 answered: $r2", r2?.ok == true)
        assertTrue("r2 finished first: r1=${r1?.ms} r2=${r2?.ms}+${picker.staggerMs}", r2!!.ms + picker.staggerMs < r1!!.ms)
        val line = logs.single()
        assertTrue(line, line.contains("r1:ok") && line.contains("r2:ok") && line.contains("winner=r1"))
        loginOver(h, p.opt, "mrB")
    }

    /**
     * 1.3.1 (C84-B, user report finding 3): "Connect via…" (forced route 2): no probe, one route_pick line marked mode=forced
     * (host id, network, every route's condition result; never a hostname), then a real login over route 2.
     */
    @Test fun forcedRouteLogsModeForced() {
        val logs = CopyOnWriteArrayList<String>()
        val picker = RoutePicker(log = { logs += it; println("  log: $it") })
        val h = host("10.255.255.1", 22)
        val c = picker.forced(h, h.routes[1], wifi)
        assertEquals("r2", c.opt.id)
        val line = logs.single()
        assertTrue(line, line.startsWith("route_pick host=it-mr net=0 cond=[r1:") && line.endsWith("forced=r2 winner=r2 ms=0 mode=forced"))
        assertTrue(line, !line.contains(Testbed.CF_HOST) && !line.contains("10.255.255.1"))
        loginOver(h, c.opt, "mrF")
    }

    @Test fun cfProbeAloneAnswers() {
        // CONTROL for case A: the Access probe by itself answers (so A's r2 win is the probe, not luck).
        val opt = host("10.255.255.1", 22).routes[1]
        val r = RouteProbe({ factory(it) }).probe(opt, RoutePicker().accessTimeoutMs) { false }
        println("  C: cf probe alone $r")
        assertTrue("$r", r.ok)
    }
}
