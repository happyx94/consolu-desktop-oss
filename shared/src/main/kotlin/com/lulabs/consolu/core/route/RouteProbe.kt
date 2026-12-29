package com.lulabs.consolu.core.route

import com.lulabs.consolu.core.model.RouteOption
import com.lulabs.consolu.core.net.ConnectError
import com.lulabs.consolu.core.net.StreamTransport
import com.lulabs.consolu.core.net.Timeouts
import com.lulabs.consolu.core.net.TransportFactory

/*
 * Consolu 1.3.0 (lane C83-B, fix106): the real Auto-pick probe. Opens the route's transport exactly as a connect would
 * (TCP for Direct / a jump route's first hop; the Access WebSocket — the upgrade path — for Cloudflare Access) and waits
 * for the server's "SSH-" identification line, then closes. Never authenticates, never sends a byte of SSH.
 *
 * Cloudflare Access answers that prove the edge and the app are there but need a (new) sign-in (login redirect, expired
 * token, rejected token, 403) count as ANSWERED: the real connect then handles the sign-in. Tunnel down, origin down,
 * 404 / unexpected answers, DNS / TCP / TLS failures and timeouts count as failed.
 */
class RouteProbe(
    /** The transport for [RouteOption] (null = can't be probed: counted as failed with code "error"). */
    private val factoryFor: (RouteOption) -> TransportFactory?,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) : RouteProber {

    companion object {
        /** Access codes that mean "the edge answered for this app; a sign-in is needed" — reachable. */
        val ACCESS_ANSWERED = setOf("access_login_required", "access_expired", "access_token_rejected", "access_denied")
        private const val MAX_BANNER_BYTES = 4096
    }

    override fun probe(opt: RouteOption, timeoutMs: Long, cancelled: () -> Boolean): ProbeResult {
        val t0 = clock()
        fun ms() = clock() - t0
        val factory = try { factoryFor(opt) } catch (e: Exception) { null } ?: return ProbeResult(false, ms(), "error", "no transport")
        val budget = timeoutMs.coerceIn(100L, Int.MAX_VALUE.toLong()).toInt()
        val t: StreamTransport = try {
            factory.open(Timeouts(connectMs = budget, handshakeMs = budget), null)
        } catch (e: ConnectError) {
            return if (e.code in ACCESS_ANSWERED) ProbeResult(true, ms(), e.code, "access answered")
            else ProbeResult(false, ms(), e.code, e.javaClass.simpleName)
        } catch (e: Exception) {
            return ProbeResult(false, ms(), "error", e.javaClass.simpleName)
        }
        try {
            if (cancelled()) return ProbeResult(false, ms(), "cancelled", null)
            val left = (timeoutMs - ms()).coerceAtLeast(50L).toInt()
            t.setReadTimeoutMs(left)
            return if (readsSshBanner(t.input) { ms() >= timeoutMs || cancelled() }) ProbeResult(true, ms(), null, "banner")
            else ProbeResult(false, ms(), "no_banner", null)
        } catch (e: java.net.SocketTimeoutException) {
            return ProbeResult(false, ms(), "timeout", null)
        } catch (e: Exception) {
            return ProbeResult(false, ms(), "no_banner", e.javaClass.simpleName)
        } finally {
            try { t.close() } catch (_: Exception) {}
        }
    }

    /** RFC 4253 §4.2: the server may send other lines first; the identification line starts with "SSH-". */
    internal fun readsSshBanner(input: java.io.InputStream, giveUp: () -> Boolean): Boolean {
        var n = 0
        var lineStart = true
        val head = StringBuilder()
        while (n < MAX_BANNER_BYTES && !giveUp()) {
            val b = input.read()
            if (b < 0) return false
            n++
            if (lineStart) head.append(b.toChar())
            if (lineStart && head.length == 4) {
                if (head.toString() == "SSH-") return true
                lineStart = false
            }
            if (b == '\n'.code) { lineStart = true; head.setLength(0) }
        }
        return false
    }
}
