package com.lulabs.consolu.core.route

import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.RouteCondition
import com.lulabs.consolu.core.model.RouteOption

/**
 * Consolu 1.3.1 (lane C84-B, user report finding 4): Host edit's Test route for a multi-route host tests EVERY route, in
 * priority order, at most [cap] at a time. Pure (no android.*): the Activity feeds results in, draws [lines] and asks
 * [summary] for the head line and whether Trust is offered.
 *
 * Per route: answered or not (ms, the dial/step code), the host-key verdict (judged for the HOST's own identity, as a
 * connect does), and whether Auto would pick it on this network right now ([conditionHolds] — tested anyway, the user
 * asked). A Jump route isn't dialled here (a route test can't go through hops): "checked when you connect".
 *
 * Trust: offered only when no route saw a CHANGED key, at least one saw a NEW key, and every key seen is the same one;
 * one Trust then writes that key once, for the host's identity (host:<id>) — it covers all routes.
 */
class RouteTestAll(val routes: List<RouteOption>, net: NetSnapshot, val cap: Int = 2,
                   /** 1.3.2 (C85-B, user report 1.3.1 finding 4): a Jump route whose first hop is no longer a saved host. */
                   missingHop: (RouteOption) -> Boolean = { false }) {

    enum class State { PENDING, RUNNING, OK, FAIL, JUMP }
    enum class Key { NONE, MATCH, NEW, CHANGED }

    class Line(val index: Int, val opt: RouteOption, val conditionHolds: Boolean, val condition: RouteCondition,
               /** 1.3.2 (C85-B): a Jump route with a deleted hop = FAIL "jump_missing" from the start (counts as tested). */
               val hopMissing: Boolean = false,
               /** 1.3.2 (C85-B, item 1b): "On Wi-Fi network…" only: on a saved Wi-Fi (true), known other Wi-Fi (false), name unreadable (null). */
               val ssidMatch: Boolean? = null) {
        var state: State = if (hopMissing) State.FAIL else if (opt.route is Route.Jump) State.JUMP else State.PENDING
        var ms: Long = 0
        var code: String? = if (hopMissing) "jump_missing" else null
        var key: Key = Key.NONE
        var fingerprint: String? = null
    }

    val lines: List<Line> = routes.mapIndexed { i, o ->
        Line(i, o, RouteRules.holds(o, net), RouteRules.effectiveCondition(o), o.route is Route.Jump && missingHop(o), RouteRules.ssidMatch(o, net))
    }

    /** The routes to start now (priority order, never more than [cap] running). Marks them RUNNING. */
    fun next(): List<Line> {
        val running = lines.count { it.state == State.RUNNING }
        val out = lines.filter { it.state == State.PENDING }.take((cap - running).coerceAtLeast(0))
        for (l in out) l.state = State.RUNNING
        return out
    }

    /** Route [index] finished. [key] / [fingerprint] when a host key was received. */
    fun done(index: Int, ok: Boolean, ms: Long, code: String?, key: Key, fingerprint: String?) {
        val l = lines[index]
        if (l.state != State.RUNNING) return
        l.state = if (ok) State.OK else State.FAIL
        l.ms = ms; l.code = code; l.key = key; l.fingerprint = fingerprint
    }

    /** Stop: a running / pending route is marked FAIL with code "cancelled" (nothing more starts). */
    fun cancel() { for (l in lines) if (l.state == State.RUNNING || l.state == State.PENDING) { l.state = State.FAIL; l.code = "cancelled" } }

    val finished: Boolean get() = lines.none { it.state == State.RUNNING || it.state == State.PENDING }

    data class Summary(
        val tested: Int,
        val answered: Int,
        /** The first route (priority order) whose key differs from the trusted one; then no Trust anywhere. */
        val changedOn: RouteOption?,
        /** The routes showed more than one distinct key (and none is CHANGED): no Trust. */
        val keysDiffer: Boolean,
        /** The one key Trust would write (some route saw it as NEW, every route saw the same key), else null. */
        val trustFingerprint: String?,
    ) {
        val allAnswered: Boolean get() = tested > 0 && answered == tested
    }

    fun summary(): Summary {
        val dialled = lines.filter { it.state != State.JUMP }
        val answered = dialled.count { it.state == State.OK }
        val changed = lines.firstOrNull { it.key == Key.CHANGED }?.opt
        val fps = lines.mapNotNull { it.fingerprint }.distinct()
        val differ = changed == null && fps.size > 1
        val trust = if (changed == null && !differ && fps.size == 1 && lines.any { it.key == Key.NEW }) fps[0] else null
        return Summary(dialled.size, answered, changed, differ, trust)
    }

    /** One line per route for logs / tests (no hostnames): `r2 ok 38ms key=NEW auto=no`. */
    fun describe(): List<String> = lines.map { l ->
        val st = when (l.state) { State.OK -> "ok"; State.FAIL -> "fail"; State.JUMP -> "jump"; State.RUNNING -> "running"; State.PENDING -> "pending" }
        "${l.opt.id} $st ${l.ms}ms${l.code?.let { " code=$it" } ?: ""} key=${l.key} auto=${if (l.conditionHolds) "yes" else "no"}"
    }
}
