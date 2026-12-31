package com.lulabs.consolu.desktop.ssh

import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.JumpHops
import com.lulabs.consolu.core.model.QuickConnect
import com.lulabs.consolu.core.model.Route

/**
 * 1.13.0: "Copy SSH command" — the OpenSSH command line that reaches a saved host the way Consolu does, to paste into
 * WSL, a script, a README or another machine: the route that would be used ([routeId], else a pinned route, else route 1),
 * the whole jump chain as `-J` (nested hops expanded, as Consolu dials them), a Cloudflare Access route as cloudflared's
 * ProxyCommand, and the forwards that start on connect as `-L` / `-D`. Sign-in isn't part of it (keys live in Consolu's
 * vault; ssh uses its own keys or agent). Null when the route can't be written as one ssh command (a hop that is gone,
 * a loop, a hop behind Cloudflare Access). Pure (tested).
 */
object SshCommand {
    fun of(host: Host, lookup: (String) -> Host?, routeId: String? = null): String? {
        val opt = host.routeById(routeId) ?: host.routeById(host.pinnedRouteId) ?: host.primaryRoute
        val route = opt.route
        val args = ArrayList<String>()
        args.add("ssh")
        when (route) {
            is Route.CloudflareAccess -> { args.add("-o"); args.add(q("ProxyCommand=cloudflared access ssh --hostname %h")) }
            is Route.Jump -> {
                val r = JumpHops.flatten(host, lookup, route) as? JumpHops.Result.Ok ?: return null
                if (r.hops.any { it.host.route is Route.CloudflareAccess }) return null // nested Jump hops come expanded
                if (r.hops.isNotEmpty()) {
                    args.add("-J")
                    args.add(r.hops.joinToString(",") { h -> q(QuickConnect.format(h.host.username.trim().ifEmpty { null }, ascii(h.host.hostname), h.host.port)) })
                }
            }
            else -> {}
        }
        val name = if (route is Route.CloudflareAccess) ascii(route.accessHostname) else ascii(opt.hostname)
        if (route !is Route.CloudflareAccess && opt.port != QuickConnect.DEFAULT_PORT) { args.add("-p"); args.add(opt.port.toString()) }
        for (f in host.forwards.filter { it.autoStart }) when (f.kind) {
            ForwardKind.LOCAL -> { args.add("-L"); args.add(q("${f.bindPort}:${bracket(f.destHost)}:${f.destPort}")) }
            ForwardKind.DYNAMIC -> { args.add("-D"); args.add(f.bindPort.toString()) }
        }
        val user = host.username.trim()
        args.add(q(if (user.isEmpty()) name else "$user@$name"))
        return args.joinToString(" ")
    }

    /** An IDN name as ssh needs it (punycode); an IPv6 target stays bare (`user@fe80::1` is what ssh takes). */
    private fun ascii(h: String): String = QuickConnect.toAsciiHost(h) ?: h

    private fun bracket(h: String) = if (h.contains(':')) "[$h]" else h

    private val PLAIN = Regex("""[A-Za-z0-9@%+=:,./_\-\[\]]+""")

    /** A word as a POSIX shell takes it: as is when plain, else in single quotes (bash, zsh, WSL). */
    internal fun q(s: String): String = if (s.isNotEmpty() && PLAIN.matches(s)) s else "'" + s.replace("'", "'\\''") + "'"
}
