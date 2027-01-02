package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.i18n.tr
import java.util.Locale

/**
 * 1.20.0: the server at a glance. Above the terminal, next to Files and Port forwards, the connected tab shows how busy
 * its server is: load, memory in use and how full the root disk is ("load 0.42 · mem 41% · disk 61%"), with the details
 * in the hover hint, so a full disk or a box that's swapping shows before the build fails. Only the tab in front asks,
 * every [EVERY_MS], on its own connection (one short command, no new sign-in), and not while Consolu isn't the window
 * in use. A server that doesn't answer in this shape (no /proc: Windows, macOS, BSD, a locked-down account) is asked
 * [MAX_MISSES] times, then only once every [RETRY_MS] (1.21.0; before, not again until a reconnect). Settings → Terminal
 * turns it off. Parsing and text are pure (ServerGlanceTest).
 */
object ServerGlance {
    /**
     * One command every common shell takes (sh, bash, zsh, fish, csh): no redirections, no variables. Each part starts
     * with its own marker line, so a login message or a missing file can't shift what is read. 1.21.0: the cores also
     * from /proc/cpuinfo (@P) for boxes without `nproc` (BusyBox, CentOS 6), and MemFree/Buffers/Cached for kernels
     * before 3.14 that have no MemAvailable. 1.22.0: Shmem too, so tmpfs (/dev/shm) in the page cache isn't read as free.
     */
    const val COMMAND = "echo @L; cat /proc/loadavg; echo @M; grep -E '^(MemTotal|MemAvailable|MemFree|Buffers|Cached|Shmem):' /proc/meminfo; " +
        "echo @C; nproc; echo @P; grep -c '^processor' /proc/cpuinfo; echo @D; df -Pk /"
    const val EVERY_MS = 15_000L
    /** How often the tab in front asks ([EVERY_MS]; checks make it shorter). */
    @Volatile var everyMs: Long = EVERY_MS
    const val TIMEOUT_MS = 8_000L
    const val MAX_OUTPUT = 16 * 1024
    const val MAX_MISSES = 3
    /** 1.21.0: after [MAX_MISSES] answers out of shape, one more try this often (a server can be fixed without a reconnect). */
    const val RETRY_MS = 5 * 60_000L
    @Volatile var retryMs: Long = RETRY_MS

    /** What was read: null = not known. Memory and disk sizes in KiB. */
    data class Glance(
        val load: Double? = null, val cpus: Int? = null,
        val memTotalKb: Long? = null, val memUsedKb: Long? = null,
        val diskPct: Int? = null, val diskFreeKb: Long? = null,
    ) {
        val memPct: Int? get() = if (memTotalKb != null && memUsedKb != null && memTotalKb > 0) ((memUsedKb * 100 + memTotalKb / 2) / memTotalKb).toInt().coerceIn(0, 100) else null
        val isEmpty: Boolean get() = load == null && memPct == null && diskPct == null
        val diskFull: Boolean get() = (diskPct ?: 0) >= 90
        val memFull: Boolean get() = (memPct ?: 0) >= 90
        val loadHigh: Boolean get() = load != null && cpus != null && cpus > 0 && load >= cpus * 1.5
        /** Worth a second look: memory or the disk 90 % or more, or load well above the cores there are. */
        val busy: Boolean get() = diskFull || memFull || loadHigh
    }

    /** The command's output read into a [Glance]; null when none of it was there. */
    fun parse(out: String): Glance? {
        val parts = HashMap<String, MutableList<String>>()
        var cur: MutableList<String>? = null
        for (raw in out.lineSequence()) {
            val line = raw.trim()
            if (line in MARKERS) { cur = parts.getOrPut(line) { ArrayList() }; continue }
            if (line.isNotEmpty()) cur?.add(line)
        }
        val load = parts["@L"]?.firstOrNull()?.split(Regex("\\s+"))?.firstOrNull()?.toDoubleOrNull()?.takeIf { it >= 0 && it < 100_000 }
        val mem = HashMap<String, Long>()
        for (l in parts["@M"].orEmpty()) {
            val f = l.split(Regex("\\s+"))
            val v = f.getOrNull(1)?.toLongOrNull() ?: continue
            if (v >= 0) mem[f[0].removeSuffix(":")] = v
        }
        val total = mem["MemTotal"]
        // kernels before 3.14 have no MemAvailable: free + buffers + page cache is the old way to read it. 1.22.0: the
        // page cache counts tmpfs (Shmem) too, which can't be dropped, so it's taken back out when the kernel says it
        val avail = mem["MemAvailable"] ?: mem["MemFree"]?.let { free ->
            free + (mem["Buffers"] ?: 0) + maxOf(0L, (mem["Cached"] ?: 0) - (mem["Shmem"] ?: 0))
        }
            ?.let { a -> if (total != null) minOf(a, total) else a }
        val used = if (total != null && avail != null && total > 0 && avail in 0..total) total - avail else null
        fun cores(key: String) = parts[key]?.firstOrNull()?.toIntOrNull()?.takeIf { it in 1..100_000 }
        val cpus = cores("@C") ?: cores("@P")
        var diskPct: Int? = null; var diskFree: Long? = null
        // df -P: one line per file system (a long device name never wraps); the last one is "/". Read from the right
        // (1.21.0), so a device name with a space in it (some FUSE mounts) still reads
        // 1.22.0: in a chroot or some OpenVZ/LXC containers df names the mount as the host sees it (/srv/chroot/x), so
        // no line ends in "/"; then the last line in shape is still df /'s own line
        // 1.23.0 (review N9): a mount point with a space in it (/srv/my chroot) is several fields too, so the capacity is
        // found as the last "NN%" field with three numbers before it, and the mount point is everything after it
        val dfLines = parts["@D"].orEmpty().mapNotNull { dfLine(it) }
        (dfLines.lastOrNull { it.mount == "/" } ?: dfLines.lastOrNull())?.let { d -> diskPct = d.pct; diskFree = d.free }
        // 1.20.0 review M1: a Linux answer has /proc (load or memory); df alone (macOS, BSD) isn't one, and on macOS
        // its "/" is the small sealed system volume anyway
        if (load == null && used == null) return null
        return Glance(load, cpus, total?.takeIf { used != null }, used, diskPct, diskFree)
    }

    private class DfLine(val pct: Int, val free: Long?, val mount: String)

    /** One line of `df -P`: its use %, free KB and mount point, or null when it isn't one (the header). */
    private fun dfLine(l: String): DfLine? {
        val f = l.trim().split(Regex("\\s+"))
        for (i in f.size - 2 downTo 4) {
            val p = f[i]
            if (!p.endsWith("%")) continue
            val pct = p.dropLast(1).toIntOrNull() ?: continue
            if ((i - 3 until i).any { f[it].toLongOrNull() == null }) continue
            return DfLine(pct.coerceIn(0, 100), f[i - 1].toLongOrNull(), f.subList(i + 1, f.size).joinToString(" "))
        }
        return null
    }

    /**
     * The short text above the terminal: "load 0.42 · mem 41% · disk 61%" (what is known). 1.21.0: [host] set = the
     * shell is inside another ssh right now, so the figures are named after the tab's own server ("web1: load …").
     */
    fun text(g: Glance, host: String? = null): String = listOfNotNull(
        g.load?.let { tr("glance.load", fmt(it)) },
        g.memPct?.let { tr("glance.mem", it) },
        g.diskPct?.let { tr("glance.disk", it) },
    ).joinToString(" · ").let { if (host != null) tr("glance.of", host, it) else it }

    /**
     * The hover hint: why it's amber (1.21.0), each figure in full, then how often it updates. [host] / [away] set = the
     * shell is on [away] (a nested ssh) and the figures are still [host]'s; the hint starts by saying so.
     */
    fun hint(g: Glance, host: String? = null, away: String? = null): String {
        val figures = listOfNotNull(
            g.load?.let { l -> if (g.cpus != null) tr("glance.hint.loadCores", fmt(l), g.cpus) else tr("glance.hint.load", fmt(l)) },
            if (g.memPct != null) tr("glance.hint.mem", gb(g.memUsedKb!!), gb(g.memTotalKb!!), g.memPct!!) else null,
            g.diskPct?.let { p -> if (g.diskFreeKb != null) tr("glance.hint.diskFree", p, gb(g.diskFreeKb)) else tr("glance.hint.disk", p) },
        ).joinToString(" · ").let { tr("glance.hint", it) }
        val why = reasons(g).joinToString(" · ")
        // 1.22.0: `ssh web1` from a web1 tab: "figures for web1, not web1" says nothing, so the lead is left out
        val lead = if (host != null && away != null && !sameHost(host, away)) tr("glance.hint.away", host, away) else null
        return listOfNotNull(lead, why.ifEmpty { null }, figures).joinToString(" · ")
    }

    /** [a] and [b] name the same server (case and a trailing dot don't count). */
    fun sameHost(a: String, b: String): Boolean = a.trim().trimEnd('.').equals(b.trim().trimEnd('.'), ignoreCase = true)

    /** 1.22.0: the tab's name as the nested-ssh prefix, cut to [PREFIX_MAX] so the figures after it still fit. */
    fun prefix(host: String): String = host.trim().let {
        if (it.length <= PREFIX_MAX) return@let it
        // 1.23.0 (review N7): never cut between the two halves of an emoji; 1.24.0: nor inside a flag or an emoji
        // joined from several (👨‍👩‍👧): the cut goes at the last whole character (grapheme) that fits
        val bi = java.text.BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(it) }
        var n = if (bi.isBoundary(PREFIX_MAX - 1)) PREFIX_MAX - 1 else bi.preceding(PREFIX_MAX - 1)
        // Java before 20 breaks inside joined emoji and flags, so step back over those by hand
        while (n > 0 && insideCluster(it, n)) n = bi.preceding(n)
        if (n <= 0) return@let it   // one character (a long joined emoji) longer than the room: keep the name whole
        it.take(n).trimEnd() + "…"
    }
    const val PREFIX_MAX = 16

    /** True when a cut at [i] would split a joined emoji (ZWJ), a skin tone or variation, or a two-letter flag. */
    internal fun insideCluster(s: String, i: Int): Boolean {
        if (i <= 0 || i >= s.length) return false
        val next = s.codePointAt(i)
        val prev = s.codePointBefore(i)
        if (next == 0x200D || prev == 0x200D || next == 0xFE0F || next in 0x1F3FB..0x1F3FF || next in 0xE0020..0xE007F) return true
        if (Character.getType(next) == Character.NON_SPACING_MARK.toInt() || Character.getType(next) == Character.ENCLOSING_MARK.toInt()) return true
        fun ri(c: Int) = c in 0x1F1E6..0x1F1FF
        if (ri(next) && ri(prev)) {
            var k = i; var count = 0
            while (k > 0 && ri(s.codePointBefore(k))) { count++; k -= Character.charCount(s.codePointBefore(k)) }
            return count % 2 == 1
        }
        return false
    }

    /** What makes [g] amber, most pressing first: a full disk stops builds, full memory swaps, load slows. */
    fun reasons(g: Glance): List<String> = listOfNotNull(
        if (g.diskFull) tr("glance.why.disk") else null,
        if (g.memFull) tr("glance.why.mem") else null,
        if (g.loadHigh) tr("glance.why.load") else null,
    )

    private fun fmt(d: Double) = String.format(Locale.ROOT, "%.2f", d)
    private fun gb(kb: Long) = String.format(Locale.ROOT, "%.1f", kb / 1024.0 / 1024.0)

    private val MARKERS = setOf("@L", "@M", "@C", "@P", "@D")

    /** Sessions whose server didn't answer in shape, how many times in a row, by session id. */
    private val misses = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** When each session last answered out of shape (monotonic ms), for the slow retry. */
    private val missedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** The last answer of each session, so switching back to a tab shows it at once. */
    private val last = java.util.concurrent.ConcurrentHashMap<String, Glance>()

    private val asking: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** True when no question is out for [sid] yet (and marks one as out); [end] when it's answered. */
    fun begin(sid: String): Boolean = asking.add(sid)
    fun end(sid: String) { asking.remove(sid) }

    /** [MAX_MISSES] answers out of shape in a row: nothing shows, and it's only asked again every [retryMs]. */
    fun gaveUp(sid: String): Boolean = (misses[sid] ?: 0) >= MAX_MISSES
    /** Gave up and the slow retry isn't due yet at [now] (monotonic ms): don't ask. */
    fun resting(sid: String, now: Long = System.nanoTime() / 1_000_000): Boolean =
        gaveUp(sid) && now - (missedAt[sid] ?: Long.MIN_VALUE / 2) < retryMs
    fun lastOf(sid: String): Glance? = last[sid]

    /** 1.22.0: which connection of [sid] a question went out on (bumped on every reconnect). */
    private val epochs = java.util.concurrent.ConcurrentHashMap<String, Int>()
    fun epochOf(sid: String): Int = epochs[sid] ?: 0

    /** 1.21.0: the session dropped and is reconnecting: start counting again (the server behind it may be another one). */
    fun reconnecting(sid: String) { misses.remove(sid); missedAt.remove(sid); epochs.merge(sid, 1, Int::plus) }
    /** The session is gone: drop what was kept for it. */
    fun forget(sid: String) {
        misses.remove(sid); missedAt.remove(sid); last.remove(sid); epochs.remove(sid)
        // 1.22.0: a question still out when the tab closed mustn't put its answer back
        if (gone.size > 2_000) gone.clear()
        gone.add(sid)
    }
    private val gone: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * Records one answer (null = refused or not in shape) and returns what to show. A timeout isn't recorded as a
     * miss (review S1): a busy server is when the glance matters most; pass [timedOut] = true and the last answer stays.
     * 1.22.0: [epoch] = [epochOf] when the question went out; an answer from before a reconnect isn't recorded.
     */
    fun record(sid: String, g: Glance?, timedOut: Boolean = false, now: Long = System.nanoTime() / 1_000_000, epoch: Int? = null): Glance? {
        if (sid in gone) return null
        if (epoch != null && epoch != epochOf(sid)) return last[sid]
        if (g == null && timedOut) return last[sid]
        if (misses.size > 2_000) { misses.clear(); missedAt.clear() }
        if (epochs.size > 2_000) epochs.clear()
        if (last.size > 2_000) last.clear()
        return if (g != null) { misses.remove(sid); missedAt.remove(sid); last[sid] = g; g }
        else { misses.merge(sid, 1, Int::plus); missedAt[sid] = now; if (gaveUp(sid)) last.remove(sid); last[sid] }
    }

    /** Forgets everything (tests). */
    internal fun clear() { misses.clear(); missedAt.clear(); last.clear(); asking.clear(); epochs.clear(); gone.clear() }
}
