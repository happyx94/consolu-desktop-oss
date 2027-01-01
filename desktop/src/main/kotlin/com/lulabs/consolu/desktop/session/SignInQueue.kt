package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.JumpHops
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.service.Prompt
import java.util.concurrent.ConcurrentHashMap

/**
 * 1.18.0: Connect all with hosts that ask for a password. Prompts are shown one at a time, and a server ends a login
 * nobody answers (OpenSSH's LoginGraceTime, 2 minutes by default), so a host that dialled at once and waited behind
 * other questions could fail before its own question even showed. The first host that will ask dials now; each later
 * one dials once the one before it is done with its sign-in (answered, connected, failed or closed), or after
 * [MAX_WAIT_MS] at most. Hosts signing in with a key or a saved password never wait. Pure; EDT ([SessionEngine.openAll]).
 */
class SignInQueue {
    private val held = ArrayDeque<String>()
    private var current: String? = null
    private var since = 0L

    /** Tab [id] waits its turn. */
    fun hold(id: String) { held.addLast(id) }

    /** Tab [id] dialled now and will ask: the next waiting one goes after it. */
    fun start(id: String, now: Long) { current = id; since = now }

    /** Someone is asking (not [past] its sign-in yet) or waiting: a new host that asks has to wait too. */
    fun busy(past: (String) -> Boolean): Boolean = held.isNotEmpty() || current?.let { !past(it) } == true

    fun idle(): Boolean = current == null && held.isEmpty()

    /** The tabs still waiting, in order. */
    fun waiting(): List<String> = held.toList()

    /**
     * The tab to dial now, or null. [past] = that tab is done with its sign-in; [stillHeld] = still waiting to dial (a
     * tab the user closed, or opened and so dialled, leaves the queue).
     */
    fun next(now: Long, past: (String) -> Boolean, stillHeld: (String) -> Boolean): String? {
        held.removeAll { !stillHeld(it) }
        val c = current
        if (c != null && !past(c) && now - since < MAX_WAIT_MS) return null
        val n = held.removeFirstOrNull()
        current = n; since = now
        return n
    }

    companion object {
        /** A sign-in that is still going after this long doesn't hold up the rest. */
        const val MAX_WAIT_MS = 60_000L

        /**
         * [h] will ask for a password or other answers: Ask every time, or a password that isn't saved ([saved]).
         * 1.19.0: a jump host on the way counts too ([lookup] finds saved hops): each host behind a jump host that asks
         * signs in to that hop on its own, so those hosts have to take turns as well. Every route of a multi-route host
         * is looked at, since Auto pick may dial any of them.
         */
        fun asks(h: Host, lookup: ((String) -> Host?)? = null, saved: (String) -> Boolean): Boolean {
            if (ownAsks(h, saved)) return true
            for (r in h.routes) {
                if (r.route !is Route.Jump) continue
                val hops = JumpHops.flatten(h, lookup, r.route) as? JumpHops.Result.Ok ?: continue
                if (hops.hops.any { ownAsks(it.host, saved) }) return true
            }
            return false
        }

        private fun ownAsks(h: Host, saved: (String) -> Boolean): Boolean = when (val a = h.auth) {
            is HostAuth.AskEveryTime -> true
            is HostAuth.Password -> !saved(a.secretRef)
            is HostAuth.Key -> false
        }
    }
}

/**
 * 1.18.0: what [PromptCenter] remembers about the questions it showed. Pure (tests in SignInQueueTest).
 *  - A host key the user just trusted answers every other open question about the very same key (hosts behind one new
 *    jump host each ask for its key: that is asked once now), and the ones that come in during the next [TRUST_MS].
 *  - Which sessions asked for a password or answers, so [SignInQueue] knows when one is done asking.
 */
class PromptBook {
    private val trusted = ConcurrentHashMap<String, Long>()
    private val asked = ConcurrentHashMap.newKeySet<String>()

    private fun keyOf(p: Prompt.HostKey) = p.knownHostId + "\n" + p.keyType + "\n" + p.fingerprint

    /** [p] came in: true = the user trusted this very key a moment ago, so it can be accepted without asking. */
    fun offered(p: Prompt, now: Long): Boolean {
        if (p is Prompt.Password || p is Prompt.KeyboardInteractive) asked.add(p.session.id)
        if (p !is Prompt.HostKey) return false
        val at = trusted[keyOf(p)] ?: return false
        return now - at <= TRUST_MS
    }

    /**
     * The user trusted [p]. 1.19.0: recorded first, before the caller takes its snapshot of the open questions, so a
     * question about the same key that comes in meanwhile is either in the snapshot or sees the key as trusted.
     */
    fun markTrusted(p: Prompt.HostKey, now: Long) {
        trusted[keyOf(p)] = now
        trusted.entries.removeIf { now - it.value > TRUST_MS }
    }

    /** The other open questions in [open] about the same key as [p], to accept with it. */
    fun sameKey(p: Prompt.HostKey, open: List<Prompt>): List<Prompt.HostKey> =
        open.filterIsInstance<Prompt.HostKey>().filter { it !== p && !it.isDone && keyOf(it) == keyOf(p) }

    /** The user trusted [p]: the other open questions in [open] about the same key, to accept with it. */
    fun trust(p: Prompt.HostKey, open: List<Prompt>, now: Long): List<Prompt.HostKey> {
        markTrusted(p, now)
        return sameKey(p, open)
    }

    /** [p] is a host key question whose key was trusted in the last [TRUST_MS] (checked again after it was queued). */
    fun trustedNow(p: Prompt, now: Long): Boolean {
        if (p !is Prompt.HostKey) return false
        val at = trusted[keyOf(p)] ?: return false
        return now - at <= TRUST_MS
    }

    /** Session [sid] asked for a password or answers, and none of those is still open in [open]. */
    fun answered(sid: String, open: List<Prompt>): Boolean =
        sid in asked && open.none { !it.isDone && it.session.id == sid && (it is Prompt.Password || it is Prompt.KeyboardInteractive) }

    fun forget(sid: String) { asked.remove(sid) }

    companion object {
        const val TRUST_MS = 2 * 60_000L
    }
}
