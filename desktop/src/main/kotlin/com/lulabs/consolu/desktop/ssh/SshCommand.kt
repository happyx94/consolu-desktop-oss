package com.lulabs.consolu.desktop.ssh

import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.JumpHops
import com.lulabs.consolu.core.model.QuickConnect
import com.lulabs.consolu.core.model.Route

/**
 * 1.13.0: "Copy SSH command" — the OpenSSH command line that reaches a saved host the way Consolu does, to paste into
 * WSL, a script, a README or another machine: the route that would be used (a pinned route, else route 1), the jump
 * hosts as `-J`, a Cloudflare Access route as cloudflared's ProxyCommand, and the forwards that start on connect as
 * `-L` / `-D`. Sign-in isn't part of it (keys live in Consolu's vault; ssh uses its own keys or agent). Pure (tested).
 */
object SshCommand {
    fun of(host: Host, lookup: (String) -> Host?): String {
        val opt = host.routeById(host.pinnedRouteId) ?: host.primaryRoute
        val route = opt.route
        val args = ArrayList<String>()
        args.add("ssh")
        when (route) {
            is Route.CloudflareAccess -> {
                args.add("-o"); args.add("ProxyCommand=\"cloudflared access ssh --hostname %h\"")
            }
            is Route.Jump -> {
                val hops = route.via.map { e -> JumpHops.resolve(e, host, lookup)?.let { hop(it) } ?: JumpHops.label(e) }
                if (hops.isNotEmpty()) { args.add("-J"); args.add(hops.joinToString(",")) }
            }
            else -> {}
        }
        val name = if (route is Route.CloudflareAccess) ascii(route.accessHostname) else ascii(opt.hostname)
        if (route !is Route.CloudflareAccess && opt.port != QuickConnect.DEFAULT_PORT) { args.add("-p"); args.add(opt.port.toString()) }
        for (f in host.forwards.filter { it.autoStart }) when (f.kind) {
            ForwardKind.LOCAL -> { args.add("-L"); args.add("${f.bindPort}:${bracket(f.destHost)}:${f.destPort}") }
            ForwardKind.DYNAMIC -> { args.add("-D"); args.add(f.bindPort.toString()) }
        }
        val user = host.username.trim()
        args.add(if (user.isEmpty()) name else "${quoteUser(user)}@$name")
        return args.joinToString(" ")
    }

    /** A hop for -J: `user@host:port` (OpenSSH's form; IPv6 in brackets, port 22 left out). */
    private fun hop(h: Host): String {
        val r = h.routeById(h.pinnedRouteId) ?: h.primaryRoute
        val name = if (r.route is Route.CloudflareAccess) (r.route as Route.CloudflareAccess).accessHostname else r.hostname
        return QuickConnect.format(h.username.trim().ifEmpty { null }, ascii(name), if (r.route is Route.CloudflareAccess) QuickConnect.DEFAULT_PORT else r.port)
    }

    /** An IDN name as ssh needs it (punycode); an IPv6 target stays bare (`user@fe80::1` is what ssh takes). */
    private fun ascii(h: String): String = QuickConnect.toAsciiHost(h) ?: h

    private fun bracket(h: String) = if (h.contains(':')) "[$h]" else h

    /** A user name with characters a shell would split on is quoted (rare: domain users with a space). */
    private fun quoteUser(u: String) = if (u.any { it.isWhitespace() || it in "\"'`$&|;<>()" }) "\"" + u.replace("\"", "\\\"") + "\"" else u
}
