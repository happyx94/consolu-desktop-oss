package com.lulabs.consolu.desktop.fwd

import com.lulabs.consolu.core.model.ForwardSpec

/**
 * 1.19.0: a web address printed in an SSH tab that points at the server itself: `http://localhost:5173/` from a dev
 * server, `http://127.0.0.1:8888/?token=…` from Jupyter, `http://0.0.0.0:8000/` from a Python server. Opened as it is,
 * the browser on this PC would look for it on this PC. Ctrl+click instead opens it through a port forward to the
 * server (an existing one to the same port is reused), the way an editor's remote mode does. Pure (LocalWebLinkTest).
 */
object LocalWebLink {
    /** Hosts that mean "the server itself" in a printed address. */
    private val SELF = setOf("localhost", "127.0.0.1", "0.0.0.0", "::1", "::", "[::1]", "[::]", "ip6-localhost")

    /** [host] (as printed, or a forward's destination) is the server itself. */
    fun isServerItself(host: String?): Boolean {
        val h = host?.trim()?.lowercase()?.removeSuffix(".") ?: return false
        return h in SELF || h.endsWith(".localhost") || loopback4(h)
    }

    /** 1.20.0 (review N5): 127.x.y.z with every part 0–255 (127.999.0.1 isn't an address). */
    private fun loopback4(h: String): Boolean {
        val p = h.split('.')
        return p.size == 4 && p[0] == "127" && p.all { it.length in 1..3 && it.all(Char::isDigit) && it.toInt() <= 255 }
    }

    /**
     * 1.20.0 (review N6): an address split by hand, not by java.net.URI, which turns down a `|`, `{`, `^` or a raw space
     * in the query (some dev tools print those): scheme, host (without brackets), port (-1 = none) and the rest (path,
     * query, fragment) exactly as printed. Null when it isn't scheme://host….
     */
    internal class Parts(val scheme: String, val host: String, val port: Int, val rest: String)

    internal fun parts(url: String): Parts? {
        val m = Regex("""^([A-Za-z][A-Za-z0-9+.-]*)://([^/?#]*)(.*)$""", RegexOption.DOT_MATCHES_ALL).find(url.trim()) ?: return null
        val auth = m.groupValues[2].substringAfterLast('@')
        val host: String; val portText: String?
        if (auth.startsWith("[")) {
            val close = auth.indexOf(']'); if (close < 0) return null
            host = auth.substring(1, close)
            val after = auth.substring(close + 1)
            portText = if (after.isEmpty()) null else if (after.startsWith(":")) after.substring(1) else return null
        } else {
            val colons = auth.count { it == ':' }
            if (colons > 1) { host = auth; portText = null }   // a bare IPv6 address isn't valid in a URL; taken as printed
            else { host = auth.substringBefore(':'); portText = if (colons == 1) auth.substringAfter(':') else null }
        }
        if (host.isEmpty()) return null
        val port = when {
            portText.isNullOrEmpty() -> -1
            portText.length <= 5 && portText.all(Char::isDigit) -> portText.toInt()
            else -> return null
        }
        return Parts(m.groupValues[1].lowercase(), host.lowercase(), port, m.groupValues[3])
    }

    /** The server's port [url] points at when it is a web address on the server itself, else null. */
    fun serverPort(url: String): Int? {
        val u = parts(url) ?: return null
        val scheme = u.scheme
        if (scheme != "http" && scheme != "https") return null
        if (!isServerItself(u.host)) return null
        // 1.21.0 (review N6): port 0 is no port (a server printing :0 hasn't been given one yet); not port 80
        if (u.port == 0) return null
        val p = if (u.port > 0) u.port else if (scheme == "https") 443 else 80
        return p.takeIf { it in 1..65535 }
    }

    /**
     * Where the forward goes on the server: the host as printed (a dev server listening on ::1 only is reached at
     * localhost, one on 127.0.0.1 only at 127.0.0.1), except that "all addresses" (0.0.0.0, ::) becomes localhost.
     */
    fun destHost(url: String): String {
        val h = parts(url)?.host ?: return "localhost"
        // a *.localhost name goes to the server's own resolver as printed, which could send it anywhere: plain localhost
        return when { h == "0.0.0.0" || h == "::" || h.endsWith(".localhost") -> "localhost"; else -> h }
    }

    /**
     * [url] with its address changed to 127.0.0.1:[bindPort] on this PC (where the forward listens); path, query and
     * fragment stay as printed. Not "localhost": a browser may try ::1 first, and another app on this PC could be there.
     */
    fun onThisPc(url: String, bindPort: Int): String {
        val u = parts(url) ?: return "http://127.0.0.1:$bindPort/"
        return u.scheme + "://127.0.0.1:" + bindPort + u.rest
    }

    /**
     * The port to listen on here: the server's own port when it is free on this PC (the address then reads the same),
     * else the next free one from there (from 8000 for a port below [ForwardSpec.MIN_BIND_PORT]); null when none of
     * [TRIES] is free. [taken] = ports this app already listens on; [free] = nothing else on this PC listens there.
     */
    fun pickBind(want: Int, taken: Set<Int>, free: (Int) -> Boolean): Int? {
        val start = if (want >= ForwardSpec.MIN_BIND_PORT) want else 8000
        for (p in start until minOf(65536, start + TRIES)) if (p !in taken && free(p)) return p
        return null
    }

    const val TRIES = 50

    /** Nothing listens on 127.0.0.1:[port] here (binding it a moment says so). */
    fun freeHere(port: Int): Boolean = try {
        java.net.ServerSocket().use { s -> s.reuseAddress = false; s.bind(java.net.InetSocketAddress(java.net.InetAddress.getByName("127.0.0.1"), port)); true }
    } catch (_: Exception) { false }
}
