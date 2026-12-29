package com.lulabs.consolu.service

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.JumpHops
import com.lulabs.consolu.core.model.KnownHost
import com.lulabs.consolu.core.model.Route

/**
 * Lu Labs (Consolu) 0.4 (lane net04, spec P-5): plans a [Route.Jump] target's hop chain before any network
 * traffic. Pure Kotlin, JVM-tested (test/jvm/fwd JumpChainTests).
 *
 * Rules ([JumpHops.flatten], the same as Host.validate's, re-checked at every attempt because hops can be edited or deleted
 * after the target was saved): 1..[Route.Jump.MAX_HOPS] hops once flattened; no loop; no hop twice; every saved hop exists.
 *
 * Known-host ids (P-5): hop 1 is reached over ITS route, so its key is trusted under [KnownHost.idFor] (an Access hop:
 * "cf:<access hostname>"); hops 2..n are reached by direct-tcpip to their hostname:port, so their keys (whatever their own
 * saved route says) are trusted under [KnownHost.idForDirect]. The target's id is KnownHost.idFor(target), which for a
 * Jump target is idForDirect(hostname, port) too.
 */
object JumpChain {
    /**
     * The hops of [target] in order (flattened, 0.1.21: a saved hop that uses Jump itself brings its chain; inline
     * `ssh://user@host:port` hops become stand-in hosts), or throws [ConnectFailure] with reason [FailureCause.JUMP_INVALID].
     */
    @Throws(ConnectFailure::class)
    fun plan(target: Host, lookup: ((String) -> Host?)?): List<HopInfo> {
        val jump = target.route as? Route.Jump ?: return emptyList()
        val hops = when (val f = JumpHops.flatten(target, lookup)) {
            is JumpHops.Result.Ok -> f.hops
            is JumpHops.Result.Err -> {
                // 1.0.0: a problem inside a saved hop's own chain (e.g. the route its Auto pick chose this time) names that hop:
                // the failure carries it, so the card reads "Couldn't reach <hop> (hop i of n)" with the chain hint below
                val o = f.owner
                val at = o?.let { HopInfo(index = f.slot ?: 1, count = jump.via.size.coerceAtLeast(f.slot ?: 1), host = it, knownHostId = KnownHost.idFor(it)) }
                val who = o?.let { hopName(it) }
                throw when (f.problem) {
                    JumpHops.Problem.NO_HOPS -> invalid("jump_no_hops", if (f.detail.isEmpty()) "No jump hosts are set for ${target.displayName}" else "Jump host ${who ?: f.name} has no jump hosts set", at)
                    JumpHops.Problem.TOO_MANY -> invalid("jump_too_many", "${target.displayName} goes through ${f.detail} jump hosts; Consolu allows ${Route.Jump.MAX_HOPS}")
                    JumpHops.Problem.SELF -> invalid("jump_self", "${target.displayName} is set as its own jump host")
                    JumpHops.Problem.LOOP -> invalid("jump_loop", "The jump hosts of ${target.displayName} go in a loop: ${f.name}" + (who?.let { " (through jump host $it)" } ?: ""), at)
                    JumpHops.Problem.DUPLICATE -> invalid("jump_duplicate", "${f.name} is in the chain of ${target.displayName} twice" + (who?.let { " (jump host $it brings it in again)" } ?: ""), at)
                    JumpHops.Problem.UNKNOWN_HOP -> invalid("jump_unknown_hop", if (who != null) "Jump host $who of ${target.displayName} goes through a host that was deleted"
                        else "Jump host ${f.hopNumber ?: "?"} of ${target.displayName} was deleted", at)
                    JumpHops.Problem.BAD_INLINE -> invalid("jump_bad_inline", if (who != null) "Jump host $who of ${target.displayName} has a jump host that isn't a user@host:port address"
                        else "Jump host ${f.hopNumber ?: "?"} of ${target.displayName} isn't a user@host:port address", at)
                }
            }
        }
        val entries = hops.map { it.entry }
        return hops.mapIndexed { i, h ->
            HopInfo(
                index = i + 1,
                count = hops.size,
                host = h.host,
                knownHostId = if (i == 0) KnownHost.idFor(h.host) else KnownHost.idForDirect(h.host.hostname, h.host.port),
                viaIds = entries.subList(0, i).toList(),
            )
        }
    }

    /** A hop's name for messages; a per-attempt route pick (Host.via) adds its route label: `bastion (route "Office")`. */
    private fun hopName(h: Host): String = h.displayName + (h.routeLabel.takeIf { h.keyIdentity != null && it.isNotBlank() }?.let { " (route \"$it\")" } ?: "")

    /**
     * 1.0.0: the hop lookup a connect attempt dials with. Every saved hop is read as stored, except a multi-route hop that
     * ends up FIRST in the flattened chain: that one is replaced by [resolve] (its Auto / pinned pick, asked once per
     * hop). A pick can be a Jump route, which brings its own chain and so a different first hop; that hop is resolved in
     * turn, until the first hop is settled. [plan] then runs on this lookup, so every chain rule is checked on the chain
     * exactly as it will be dialled, right before the first hop is dialled.
     */
    fun resolvedLookup(target: Host, lookup: (String) -> Host?, resolve: (Host) -> Host): (String) -> Host? {
        if (target.route !is Route.Jump) return lookup
        val picked = HashMap<String, Host>()
        val current: (String) -> Host? = { id -> picked[id] ?: lookup(id) }
        repeat(Route.Jump.MAX_HOPS + 1) {
            val first = (JumpHops.flatten(target, current) as? JumpHops.Result.Ok)?.hops?.firstOrNull() ?: return current
            if (first.inline || first.entry in picked) return current
            val h = lookup(first.entry) ?: return current
            if (!h.isMultiRoute) return current
            picked[first.entry] = resolve(h)
        }
        return current
    }

    private fun invalid(code: String, message: String, hop: HopInfo? = null) =
        ConnectFailure(FailureCause.JUMP_INVALID, message, null, netCode = code, hop = hop)

    /** "bastion → inner" (names in order), for [ServerInfoKeys.JUMP_VIA]. */
    fun describe(hops: List<HopInfo>): String = hops.joinToString(" → ") { it.label }
}
