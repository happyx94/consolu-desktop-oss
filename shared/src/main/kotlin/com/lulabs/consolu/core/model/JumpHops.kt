package com.lulabs.consolu.core.model

/**
 * Desktop 0.1.21: a jump chain as it is dialled. [Route.Jump.via] holds, in order, either a saved host's id or an inline
 * hop `ssh://user@host:port` ([Route.Jump.INLINE_PREFIX]; user and port optional). A saved hop whose own route is Jump
 * brings its own chain along (OpenSSH's ProxyJump does the same), so the dialled chain is the flattened one:
 *
 *     T via [B, ssh://ops@edge:2200]   B via [A]   →   A → B → edge → T
 *
 * Rules, checked here once for the editor, the importer and every connect attempt: at least one hop; at most
 * [Route.Jump.MAX_HOPS] hops once flattened; no host is its own hop, directly or through another hop (a loop); no hop
 * twice; every saved hop still exists; every inline hop parses. Pure Kotlin (no network, no stores).
 *
 * Old readers: a build before 0.1.21 reads an inline entry as an id it can't find ("jump host was deleted") and a nested
 * hop as "a jump host can't use a jump chain": it refuses to connect, never dials a different path.
 */
object JumpHops {
    /** One hop of a flattened chain. [entry] = the [Route.Jump.via] string it came from; [host] = the saved host, or for an inline hop a stand-in (id = [entry]). */
    data class Hop(val entry: String, val host: Host, val inline: Boolean)

    enum class Problem { NO_HOPS, TOO_MANY, SELF, LOOP, DUPLICATE, UNKNOWN_HOP, BAD_INLINE }

    sealed class Result {
        data class Ok(val hops: List<Hop>) : Result()
        /**
         * [detail] = the offending entry (id or inline text) or the hop count; [name] = a display name for messages; [hopNumber] = 1-based
         * position in the flattened chain when known. 1.0.0: [owner] = the saved hop whose own chain holds the problem (null = the
         * target's own list), [slot] = 1-based position in the target's own list of the entry that brought [owner] in.
         */
        data class Err(val problem: Problem, val detail: String, val name: String, val hopNumber: Int? = null,
                       val owner: Host? = null, val slot: Int? = null) : Result()
    }

    fun isInline(entry: String): Boolean = entry.startsWith(Route.Jump.INLINE_PREFIX, ignoreCase = true)

    /** `user@host:port` (or `host`, `[v6]:port`) → the via entry `ssh://…`; null when it doesn't parse as one host. */
    fun inlineEntry(text: String): String? {
        val t = text.trim().removePrefix(Route.Jump.INLINE_PREFIX)
        if (t.isEmpty() || t.contains('/') || t.contains('?') || t.contains('#')) return null
        val p = QuickConnect.parse(Route.Jump.INLINE_PREFIX + t) as? QuickConnect.Result.Ok ?: return null
        return Route.Jump.INLINE_PREFIX + QuickConnect.format(p.target.username, p.target.hostname, p.target.port)
    }

    /** The parsed target of an inline entry, or null. */
    fun parseInline(entry: String): QuickTarget? {
        if (!isInline(entry)) return null
        val rest = entry.substring(Route.Jump.INLINE_PREFIX.length)
        if (rest.isEmpty() || rest.contains('/') || rest.contains('?') || rest.contains('#')) return null
        return (QuickConnect.parse(Route.Jump.INLINE_PREFIX + rest) as? QuickConnect.Result.Ok)?.target
    }

    /**
     * The stand-in host an inline hop is dialled as: Direct to its address, the user it names (else [owner]'s), "ask"
     * auth (agent keys, then a password / keyboard-interactive prompt that names the hop), [owner]'s keep-alive.
     */
    fun inlineHost(entry: String, owner: Host?): Host? {
        val t = parseInline(entry) ?: return null
        return Host(id = entry, name = "", hostname = t.hostname, port = t.port, username = t.username ?: owner?.username.orEmpty(),
            route = Route.Direct, auth = HostAuth.AskEveryTime, keepAliveSec = owner?.keepAliveSec)
    }

    /** "user@host:port" for an inline entry (what the editor and messages show), else the entry unchanged. */
    fun label(entry: String): String = parseInline(entry)?.toString() ?: entry

    /** A via entry → its host: a saved host through [lookup], or an inline stand-in. */
    fun resolve(entry: String, owner: Host?, lookup: ((String) -> Host?)?): Host? =
        if (isInline(entry)) inlineHost(entry, owner) else lookup?.invoke(entry)

    /** A hop's server address (user ignored), for the duplicate check. */
    private fun addrOf(h: Host): String = KnownHost.idForDirect(h.hostname, h.port)

    /** [target]'s route as dialled ([route] = the route to flatten; default the target's own). */
    fun flatten(target: Host, lookup: ((String) -> Host?)?, route: Route = target.route): Result {
        val r = route as? Route.Jump ?: return Result.Ok(emptyList())
        if (r.via.isEmpty()) return Result.Err(Problem.NO_HOPS, "", target.displayName)
        // a chain longer than the cap can't be fixed by flattening: refuse before any lookups
        if (r.via.size > Route.Jump.MAX_HOPS) return Result.Err(Problem.TOO_MANY, r.via.size.toString(), target.displayName)
        val out = ArrayList<Hop>()
        // 1.0.0: for each hop in [out], the host whose list it came from and the target-list slot that brought it in
        val owners = ArrayList<Host>()
        val slots = ArrayList<Int>()
        val path = ArrayList<String>().apply { add(target.id) }
        val names = ArrayList<String>().apply { add(target.displayName) }
        fun expand(owner: Host, via: List<String>, topSlot: Int): Result.Err? {
            val nested = owner.takeIf { it !== target }
            for ((k, entry) in via.withIndex()) {
                val slot = if (nested == null) k + 1 else topSlot
                if (isInline(entry)) {
                    val h = inlineHost(entry, owner) ?: return Result.Err(Problem.BAD_INLINE, entry, label(entry), out.size + 1, nested, slot.takeIf { nested != null })
                    out += Hop(entry, h, inline = true); owners += owner; slots += slot
                } else {
                    if (entry == target.id) {
                        return if (nested == null) Result.Err(Problem.SELF, entry, target.displayName, out.size + 1)
                        else Result.Err(Problem.LOOP, entry, target.displayName + " → " + owner.displayName + " → " + target.displayName, out.size + 1, nested, slot)
                    }
                    val i = path.indexOf(entry)
                    if (i >= 0) return Result.Err(Problem.LOOP, entry, (names.subList(i, names.size) + names[i]).joinToString(" → "), out.size + 1, nested, slot.takeIf { nested != null })
                    val h = lookup?.invoke(entry) ?: return Result.Err(Problem.UNKNOWN_HOP, entry, entry, out.size + 1, nested, slot.takeIf { nested != null })
                    val inner = h.route as? Route.Jump
                    if (inner != null) {
                        if (inner.via.isEmpty()) return Result.Err(Problem.NO_HOPS, entry, h.displayName, out.size + 1, h, slot)
                        path += entry; names += h.displayName
                        expand(h, inner.via, slot)?.let { return it }
                        path.removeAt(path.size - 1); names.removeAt(names.size - 1)
                    }
                    out += Hop(entry, h, inline = false); owners += owner; slots += slot
                }
                if (out.size > Route.Jump.MAX_HOPS) return Result.Err(Problem.TOO_MANY, out.size.toString(), target.displayName)
            }
            return null
        }
        expand(target, r.via, 0)?.let { return it }
        // no hop twice: saved hops by id; an inline hop by address, against the target, the other inline hops and every
        // saved hop (0.1.21 review: typing the target's or a saved hop's own address as an inline hop is the same server twice)
        val seenIds = HashSet<String>()
        val inlineAddrs = HashSet<String>()
        val savedAddrs = HashSet<String>()
        val targetAddr = addrOf(target)
        val firstAt = HashMap<String, Int>() // id or address → first index in [out]
        for ((i, h) in out.withIndex()) {
            val addr = addrOf(h.host)
            val earlier = (if (h.inline) null else firstAt[h.entry]) ?: firstAt[addr]
            if (!h.inline) firstAt.putIfAbsent(h.entry, i)
            firstAt.putIfAbsent(addr, i)
            val dup = if (h.inline) {
                addr == targetAddr || addr in savedAddrs || !inlineAddrs.add(addr)
            } else {
                savedAddrs += addr
                !seenIds.add(h.entry) || addr in inlineAddrs
            }
            if (dup) {
                // the copy that came in through a saved hop's own chain names that hop (this one first, else the earlier one)
                val by = listOfNotNull(i, earlier).firstOrNull { owners[it] !== target }
                val o = by?.let { owners[it] }
                return Result.Err(Problem.DUPLICATE, h.entry, if (h.inline) label(h.entry) else h.host.displayName, i + 1, o, by?.let { slots[it] })
            }
        }
        return Result.Ok(out)
    }

    /** The flattened hops of [target], or empty when the chain has a problem (for UIs that only display it). */
    fun hopsOrEmpty(target: Host, lookup: ((String) -> Host?)?, route: Route = target.route): List<Hop> =
        (flatten(target, lookup, route) as? Result.Ok)?.hops.orEmpty()
}
