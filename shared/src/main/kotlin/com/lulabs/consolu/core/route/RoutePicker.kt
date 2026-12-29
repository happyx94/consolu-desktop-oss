package com.lulabs.consolu.core.route

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.RouteOption

/*
 * Consolu 1.3.0 (lane C83-B, fix106): Auto pick for multi-route hosts ("happy eyeballs"). Pure Kotlin (no android.*,
 * no sockets: the probe itself is a [RouteProber] the service supplies; JVM tests use a fake).
 *
 *  - Routes whose condition fails on the current network are skipped (RouteRules.holds).
 *  - One eligible route (or a pinned route, or a single-route host): used without a probe — its real connect error is
 *    the error the user sees, exactly as before 1.3.
 *  - Several: route i's probe starts at i * [staggerMs] (or as soon as every route before it has failed); the
 *    HIGHEST-PRIORITY route that answers wins — a later route answering first waits until every earlier one has
 *    failed or timed out — and the remaining probes are cancelled.
 *  - The winner is cached per host for one network signature ([netKey]: default-network handle + transports + the
 *    phone's IPv4 addresses — with an always-on VPN the handle stays the same across Wi-Fi ↔ cellular, the rest doesn't)
 *    and one routes signature ([routesKey]: ids, targets, kinds, conditions, order — an edited host, or a reused route
 *    id, misses). A reconnect on the same network skips probing; [onNetworkChanged] drops every other network's
 *    entries; a failed attempt (network error or host-key mismatch) drops the host's entry ([invalidate]).
 *  - [pickFresh]: a default-network change while probing cancels that pick and picks again for the new network.
 */

/** One probe's outcome. [code] = lane net's dial code when known ("timeout", "refused", "unreachable", "dns", "no_banner"). */
data class ProbeResult(val ok: Boolean, val ms: Long, val code: String? = null, val message: String? = null)

fun interface RouteProber {
    /** Blocking; must give up after [timeoutMs] and return early once [cancelled] is true. */
    fun probe(opt: RouteOption, timeoutMs: Long, cancelled: () -> Boolean): ProbeResult
}

/** Why a route was not used, for the all-failed card: [skipped] = its condition failed (no probe ran). */
data class RouteAttempt(val opt: RouteOption, val skipped: Boolean, val result: ProbeResult?)

sealed class RoutePick {
    enum class How { SINGLE, PINNED, ONLY_ELIGIBLE, CACHED, PROBED }

    data class Chosen(val opt: RouteOption, val how: How, val attempts: List<RouteAttempt> = emptyList(), val ms: Long = 0) : RoutePick()

    /** No route can be used now: every eligible probe failed, or no condition held. [attempts] in priority order. */
    data class AllFailed(val attempts: List<RouteAttempt>, val ms: Long = 0) : RoutePick()

    object Cancelled : RoutePick()
}

class RoutePicker(
    val staggerMs: Long = STAGGER_MS,
    val directTimeoutMs: Long = DIRECT_TIMEOUT_MS,
    val accessTimeoutMs: Long = ACCESS_TIMEOUT_MS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /** One line per pick: host id, network handle, condition results, probe ms, winner. Never a hostname. */
    private val log: (String) -> Unit = {},
) {
    companion object {
        const val STAGGER_MS = 300L
        const val DIRECT_TIMEOUT_MS = 1_500L
        const val ACCESS_TIMEOUT_MS = 6_000L
        /** Extra time past a probe's own timeout before the picker counts it as timed out anyway. */
        const val GRACE_MS = 250L
    }

    private class Entry(val netKey: String, val routesKey: String, val routeId: String)

    private val cache = HashMap<String, Entry>() // host id → (network signature, routes signature, route id)
    private val cacheLock = Any()

    fun timeoutFor(opt: RouteOption): Long = if (opt.route is Route.CloudflareAccess) accessTimeoutMs else directTimeoutMs

    /** C83-C (rev-vc94 SHOULD-1): the cache's network key; null = unknown network (handle 0): nothing is cached. */
    fun netKey(net: NetSnapshot): String? {
        if (net.networkHandle == 0L) return null
        val t = net.transports.map { it.name }.sorted().joinToString("+")
        val a = net.ipv4.map { it.toString() }.distinct().sorted().joinToString(",")
        // 1.3.2 (C85-B, item 1b): + the Wi-Fi name state (its hash or unknown/denied/…, never the name)
        return "${net.networkHandle}|$t|$a|${net.wifi.keyWord}"
    }

    /** C83-C (rev-vc94 SHOULD-2): what makes a cached route id mean the same route (in memory only, never logged). */
    fun routesKey(host: Host): String = host.routes.joinToString(";") { o ->
        val r = o.route
        val kind = when (r) {
            is Route.CloudflareAccess -> "cf:" + r.accessHostname.lowercase()
            is Route.Jump -> "jump:" + r.via.joinToString(",")
            Route.Direct -> "direct"
        }
        "${o.id}|$kind|${o.hostname.lowercase()}:${o.port}|${o.condition?.key ?: "-"}|${o.subnet}" +
            // 1.3.2 (C85-B): the saved Wi-Fi names as hashes (an edited list misses; no name in the key)
            (if (o.ssids.isEmpty()) "" else "|" + o.ssids.mapNotNull { s -> WifiName.cleanSaved(s)?.let { WifiName.hashOf(it) } }.sorted().joinToString(","))
    }

    fun cachedRouteId(host: Host, net: NetSnapshot): String? = synchronized(cacheLock) {
        val k = netKey(net) ?: return null
        cache[host.id]?.takeIf { it.netKey == k && it.routesKey == routesKey(host) }?.routeId
    }

    /** The default network changed to [net]: entries of every other network go. */
    fun onNetworkChanged(net: NetSnapshot) = synchronized(cacheLock) {
        val k = netKey(net)
        cache.entries.removeAll { k == null || it.value.netKey != k }
    }

    /** A connect over the cached route failed (network error or host-key mismatch): probe again next time. */
    fun invalidate(hostId: String) { synchronized(cacheLock) { cache.remove(hostId) } }

    fun cacheSize(): Int = synchronized(cacheLock) { cache.size }

    /**
     * C83-C (rev-vc94 N2): [pick] on the network [snapshot] reads now; if the default network changes while it probes
     * ([netGeneration] moved), that pick is cancelled and run again for the new network (at most [maxRestarts] times;
     * then the last answer stands). [cancelled] (the caller's own cancel) still ends it with Cancelled.
     */
    fun pickFresh(host: Host, snapshot: () -> NetSnapshot, netGeneration: () -> Long, prober: RouteProber,
                  cancelled: () -> Boolean = { false }, maxRestarts: Int = 3): RoutePick {
        var n = 0
        while (true) {
            val gen = netGeneration()
            val net = snapshot()
            val moved = { netGeneration() != gen }
            val p = pick(host, net, prober) { cancelled() || (n < maxRestarts && moved()) }
            if (cancelled()) return RoutePick.Cancelled
            if (p is RoutePick.Cancelled && n < maxRestarts && moved()) { n++; log("route_pick host=${host.id} restart=network_changed mode=auto"); continue }
            val netFree = p is RoutePick.Chosen && (p.how == RoutePick.How.SINGLE || p.how == RoutePick.How.PINNED)
            if (p !is RoutePick.Cancelled && !netFree && n < maxRestarts && moved()) {
                // the network changed after the pick finished but before it was used: its cache entry is for the old network
                invalidate(host.id); n++; continue
            }
            return p
        }
    }

    /**
     * 1.3.1 (C84-B, user report finding 3): a "Connect via…" (forced) route writes the same route_pick line as Auto — host id,
     * network, every route's id + kind + condition result, winner, ms — marked `mode=forced` (Auto: `mode=auto`, a host's
     * pinned route: `mode=pinned`). No probe, no cache change. Never a hostname.
     */
    fun forced(host: Host, opt: RouteOption, net: NetSnapshot): RoutePick.Chosen {
        val conds = host.routes.joinToString(",") { "${it.id}:${RouteRules.kindWord(it)}:${RouteRules.conditionWord(it, net)}" }
        log("route_pick host=${host.id} net=${net.networkHandle} cond=[$conds] forced=${opt.id} winner=${opt.id} ms=0 mode=forced")
        return RoutePick.Chosen(opt, RoutePick.How.PINNED)
    }

    /** Picks the route for [host] on [net]. Blocking (runs on the attempt's worker thread). */
    fun pick(host: Host, net: NetSnapshot, prober: RouteProber, cancelled: () -> Boolean = { false }): RoutePick {
        val t0 = clock()
        val routes = host.routes
        if (routes.size == 1) return RoutePick.Chosen(routes[0], RoutePick.How.SINGLE)
        val conds = routes.joinToString(",") { "${it.id}:${RouteRules.kindWord(it)}:${RouteRules.conditionWord(it, net)}" }
        host.routeById(host.pinnedRouteId)?.let { pin ->
            log("route_pick host=${host.id} net=${net.networkHandle} cond=[$conds] pinned=${pin.id} winner=${pin.id} ms=0 mode=pinned")
            return RoutePick.Chosen(pin, RoutePick.How.PINNED)
        }
        // 1.3.2 (C85-B, item 1b): a route on its saved Wi-Fi goes first (RouteRules.raceOrder: no head start to wait for)
        val eligible = RouteRules.raceOrder(routes.filter { RouteRules.holds(it, net) }, net)
        val skippedAttempts = routes.filter { it !in eligible }.map { RouteAttempt(it, skipped = true, result = null) }
        if (eligible.isEmpty()) {
            log("route_pick host=${host.id} net=${net.networkHandle} cond=[$conds] winner=none reason=no_condition ms=0 mode=auto")
            return RoutePick.AllFailed(routes.map { RouteAttempt(it, skipped = true, result = null) })
        }
        cachedRouteId(host, net)?.let { id ->
            eligible.firstOrNull { it.id == id }?.let { c ->
                log("route_pick host=${host.id} net=${net.networkHandle} cond=[$conds] cached=${c.id} winner=${c.id} ms=0 mode=auto")
                return RoutePick.Chosen(c, RoutePick.How.CACHED)
            }
        }
        if (eligible.size == 1) {
            log("route_pick host=${host.id} net=${net.networkHandle} cond=[$conds] only=${eligible[0].id} winner=${eligible[0].id} ms=0 mode=auto")
            return RoutePick.Chosen(eligible[0], RoutePick.How.ONLY_ELIGIBLE, skippedAttempts)
        }
        val out = race(eligible, prober, cancelled)
        val ms = clock() - t0
        val probes = out.results.withIndex().joinToString(",") { (i, r) ->
            val o = eligible[i]
            when {
                r == null -> "${o.id}:cancelled"
                r.ok -> "${o.id}:ok:${r.ms}ms"
                else -> "${o.id}:fail:${r.ms}ms:${r.code ?: "error"}"
            }
        }
        val attempts = routes.map { o ->
            val i = eligible.indexOf(o)
            if (i < 0) RouteAttempt(o, skipped = true, result = null) else RouteAttempt(o, skipped = false, result = out.results[i])
        }
        if (cancelled()) { log("route_pick host=${host.id} net=${net.networkHandle} cond=[$conds] probes=[$probes] winner=cancelled ms=$ms mode=auto"); return RoutePick.Cancelled }
        val w = out.winner
        log("route_pick host=${host.id} net=${net.networkHandle} cond=[$conds] probes=[$probes] winner=${w?.let { eligible[it].id } ?: "none"} ms=$ms mode=auto")
        if (w == null) return RoutePick.AllFailed(attempts, ms)
        val opt = eligible[w]
        netKey(net)?.let { k -> synchronized(cacheLock) { cache[host.id] = Entry(k, routesKey(host), opt.id) } }
        return RoutePick.Chosen(opt, RoutePick.How.PROBED, attempts, ms)
    }

    private class RaceOut(val winner: Int?, val results: List<ProbeResult?>)

    /**
     * The race itself. Thread i waits until its start time (i * stagger) or until every route before it has failed, then
     * probes. The caller's thread decides: the lowest index that answered with every lower index failed / timed out.
     */
    private fun race(eligible: List<RouteOption>, prober: RouteProber, cancelled: () -> Boolean): RaceOut {
        val n = eligible.size
        val lock = Object()
        val results = arrayOfNulls<ProbeResult>(n)
        val startedAt = LongArray(n) { -1L }
        var decided = false
        val t0 = clock()
        fun failed(i: Int) = results[i]?.ok == false
        fun allBeforeFailed(i: Int) = (0 until i).all { failed(it) }
        val threads = (0 until n).map { i ->
            Thread({
                synchronized(lock) {
                    while (!decided && !cancelled() && !allBeforeFailed(i)) {
                        val wait = t0 + i * staggerMs - clock()
                        if (wait <= 0) break
                        try { lock.wait(wait) } catch (_: InterruptedException) { return@Thread }
                    }
                    if (decided || cancelled()) return@Thread
                    startedAt[i] = clock()
                }
                val r = try {
                    prober.probe(eligible[i], timeoutFor(eligible[i])) { synchronized(lock) { decided } || cancelled() || Thread.currentThread().isInterrupted }
                } catch (e: Throwable) {
                    ProbeResult(false, clock() - startedAt[i], "error", e.javaClass.simpleName)
                }
                synchronized(lock) {
                    if (results[i] == null) results[i] = r
                    lock.notifyAll()
                }
            }, "consolu-route-probe-$i").apply { isDaemon = true }
        }
        threads.forEach { it.start() }
        var winner: Int? = null
        synchronized(lock) {
            while (true) {
                if (cancelled()) break
                val now = clock()
                // a probe past its own timeout (+ grace) counts as timed out even if the prober hasn't returned
                for (i in 0 until n) {
                    val s = startedAt[i]
                    if (results[i] == null && s >= 0 && now - s >= timeoutFor(eligible[i]) + GRACE_MS) {
                        results[i] = ProbeResult(false, now - s, "timeout", null)
                    }
                }
                var decision: Int? = null
                var allDone = true
                for (i in 0 until n) {
                    val r = results[i]
                    if (r == null) { allDone = false; break }
                    if (r.ok) { decision = i; break }
                }
                if (decision != null) { winner = decision; break }
                if (allDone) break
                try { lock.wait(25) } catch (_: InterruptedException) { break }
            }
            decided = true
            lock.notifyAll()
        }
        for (i in 0 until n) if (results[i] == null) threads[i].interrupt()
        return RaceOut(winner, results.toList())
    }
}
