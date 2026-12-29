package com.lulabs.consolu.desktop.discovery

import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** An SSH identification line (RFC 4253 §4.2): `SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13.5`. */
data class SshBanner(val raw: String, val protoVersion: String, val software: String, val comment: String) {
    /** "OpenSSH 9.6p1" / "Dropbear 2022.83" / the software token as sent. */
    val product: String get() {
        Regex("^(?i)OpenSSH(?:_for_Windows)?_([0-9][0-9A-Za-z.]*)").find(software)?.let { return "OpenSSH " + it.groupValues[1] }
        Regex("^(?i)dropbear_([0-9][0-9.]*)").find(software)?.let { return "Dropbear " + it.groupValues[1] }
        return software
    }

    /** OS / device family when the banner names it, else null. */
    val osHint: String? get() {
        val all = "$software $comment"
        return when {
            Regex("(?i)OpenSSH_for_Windows").containsMatchIn(software) -> "Windows"
            Regex("(?i)Raspbian").containsMatchIn(all) -> "Raspberry Pi OS"
            Regex("(?i)Ubuntu").containsMatchIn(all) -> "Ubuntu"
            Regex("(?i)Debian").containsMatchIn(all) -> "Debian"
            Regex("(?i)FreeBSD").containsMatchIn(all) -> "FreeBSD"
            Regex("(?i)NetBSD").containsMatchIn(all) -> "NetBSD"
            Regex("(?i)OpenBSD").containsMatchIn(all) -> "OpenBSD"
            Regex("(?i)^ROSSSH").containsMatchIn(software) -> "MikroTik"
            Regex("(?i)^Cisco").containsMatchIn(software) -> "Cisco"
            Regex("(?i)^dropbear").containsMatchIn(software) -> "Embedded"
            else -> null
        }
    }

    companion object {
        /** Parses one identification line; null when it isn't one (an HTTP or other service on the port). */
        fun parse(line: String): SshBanner? {
            val l = line.trimEnd('\r', '\n')
            if (!l.startsWith("SSH-") || l.length > 255) return null
            val rest = l.removePrefix("SSH-")
            val dash = rest.indexOf('-'); if (dash <= 0) return null
            val proto = rest.substring(0, dash)
            if (proto != "2.0" && proto != "1.99") return null
            val sw = rest.substring(dash + 1)
            val sp = sw.indexOf(' ')
            val software = if (sp < 0) sw else sw.substring(0, sp)
            if (software.isEmpty() || software.any { it.code < 0x21 || it.code > 0x7e }) return null
            return SshBanner(l, proto, software, if (sp < 0) "" else sw.substring(sp + 1).trim())
        }

        /**
         * Reads the server's identification line. Servers may send other lines first (RFC 4253 §4.2), so up to 8 lines /
         * 2 KB are read until one starts with "SSH-". Null when none arrives (non-SSH service, or nothing within the
         * socket's read timeout).
         */
        fun read(input: InputStream): SshBanner? {
            val line = StringBuilder(); var total = 0; var lines = 0
            while (total < 2048 && lines < 8) {
                val c = try { input.read() } catch (_: Exception) { return null }
                if (c < 0) return null
                total++
                if (c == '\n'.code) {
                    val s = line.toString(); line.setLength(0); lines++
                    if (s.startsWith("SSH-")) return parse(s)
                    continue
                }
                line.append(c.toChar())
                if (line.length > 255) return null
            }
            return null
        }
    }
}

/** A host answering on an SSH port. */
data class SshHit(val ip: String, val port: Int, val banner: SshBanner)

/**
 * Stop switch + progress for one scan (0.1.18). [cancel] makes every phase return at once and closes the probe sockets
 * still open, so Stop / turning the Settings switch off ends all network traffic right away (nothing is sent after).
 */
class ScanControl(@Volatile var onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }) {
    private val stop = java.util.concurrent.atomic.AtomicBoolean()
    private val open: MutableSet<AutoCloseable> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    val cancelled: Boolean get() = stop.get()

    fun cancel() {
        if (!stop.compareAndSet(false, true)) return
        for (c in open.toList()) runCatching { c.close() }
        open.clear()
    }

    /** Registers [c] to be closed by [cancel]; false (and [c] closed) when the scan was already cancelled. */
    fun track(c: AutoCloseable): Boolean {
        open.add(c)
        if (stop.get()) { open.remove(c); runCatching { c.close() }; return false }
        return true
    }

    fun untrack(c: AutoCloseable) { open.remove(c) }
}

/**
 * TCP connect sweep: one plain connect per address (≈300 ms timeout, 64 at a time), then the server's identification
 * line within 1 s; a port that accepts but sends no SSH line is not an SSH server and is dropped. Sockets are closed
 * right after the line (nothing is sent). The whole sweep stops at its time budget.
 */
object SshSweep {
    const val CONNECT_MS = 300
    const val BANNER_MS = 1000
    const val CONCURRENCY = 64

    /** [ip]:[port] when it sends an SSH identification line (`SSH-2.0-…`, or `SSH-1.99-…` = also SSH-2); else null. */
    fun probe(ip: String, port: Int, connectMs: Int = CONNECT_MS, bannerMs: Int = BANNER_MS, control: ScanControl? = null): SshHit? {
        if (control?.cancelled == true) return null
        val s = Socket()
        if (control != null && !control.track(s)) return null
        return try {
            s.use {
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(ip, port), connectMs)
                s.soTimeout = bannerMs
                SshBanner.read(s.getInputStream())?.let { SshHit(ip, port, it) }
            }
        } catch (_: Exception) { null } finally { control?.untrack(s) }
    }

    /** True when [ip]:[port] accepts a TCP connection within [connectMs] (no banner read). */
    fun open(ip: String, port: Int, connectMs: Int): Boolean = try {
        Socket().use { s -> s.connect(InetSocketAddress(ip, port), connectMs); true }
    } catch (_: Exception) { false }

    /**
     * Probes [targets] ([concurrency] at a time) until all answered, [budgetMs] ran out or [control] was cancelled;
     * [control]'s progress hears (done, total) after each address. Results in target order.
     */
    fun sweep(targets: List<Pair<String, Int>>, budgetMs: Long = 4500, concurrency: Int = CONCURRENCY,
              connectMs: Int = CONNECT_MS, bannerMs: Int = BANNER_MS, control: ScanControl? = null): List<SshHit> {
        if (targets.isEmpty() || control?.cancelled == true) return emptyList()
        val pool = Executors.newFixedThreadPool(concurrency.coerceIn(1, targets.size), daemonThreads("consolu-sweep"))
        val cs = java.util.concurrent.ExecutorCompletionService<Pair<Int, SshHit?>>(pool)
        return try {
            targets.forEachIndexed { i, (ip, port) -> cs.submit(Callable { i to probe(ip, port, connectMs, bannerMs, control) }) }
            val got = arrayOfNulls<SshHit>(targets.size)
            val deadline = System.nanoTime() + budgetMs * 1_000_000
            var done = 0
            while (done < targets.size && control?.cancelled != true) {
                val left = deadline - System.nanoTime()
                if (left <= 0) break
                val f = cs.poll(minOf(left, 100_000_000L), TimeUnit.NANOSECONDS) ?: continue
                done++
                runCatching { f.get() }.getOrNull()?.let { (i, h) -> got[i] = h }
                control?.onProgress?.invoke(done, targets.size)
            }
            if (control?.cancelled == true) emptyList() else got.filterNotNull()
        } finally { pool.shutdownNow() }
    }

    internal fun daemonThreads(prefix: String): ThreadFactory {
        val n = AtomicInteger()
        return ThreadFactory { r -> Thread(r, "$prefix-${n.incrementAndGet()}").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }
    }
}
