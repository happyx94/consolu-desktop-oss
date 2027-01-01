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
        return h in SELF || h.endsWith(".localhost") || Regex("""127\.\d{1,3}\.\d{1,3}\.\d{1,3}""").matches(h)
    }

    /** The server's port [url] points at when it is a web address on the server itself, else null. */
    fun serverPort(url: String): Int? {
        val u = try { java.net.URI(url) } catch (_: Exception) { return null }
        val scheme = u.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (!isServerItself(u.host)) return null
        val p = if (u.port > 0) u.port else if (scheme == "https") 443 else 80
        return p.takeIf { it in 1..65535 }
    }

    /**
     * Where the forward goes on the server: the host as printed (a dev server listening on ::1 only is reached at
     * localhost, one on 127.0.0.1 only at 127.0.0.1), except that "all addresses" (0.0.0.0, ::) becomes localhost.
     */
    fun destHost(url: String): String {
        val h = try { java.net.URI(url).host } catch (_: Exception) { null }?.lowercase()?.removeSurrounding("[", "]") ?: return "localhost"
        // a *.localhost name goes to the server's own resolver as printed, which could send it anywhere: plain localhost
        return when { h == "0.0.0.0" || h == "::" || h.endsWith(".localhost") -> "localhost"; else -> h }
    }

    /**
     * [url] with its address changed to 127.0.0.1:[bindPort] on this PC (where the forward listens); path, query and
     * fragment stay as printed. Not "localhost": a browser may try ::1 first, and another app on this PC could be there.
     */
    fun onThisPc(url: String, bindPort: Int): String {
        val u = java.net.URI(url)
        return u.scheme.lowercase() + "://127.0.0.1:" + bindPort + (u.rawPath ?: "") + (u.rawQuery?.let { "?$it" } ?: "") + (u.rawFragment?.let { "#$it" } ?: "")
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
