package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.i18n.tr
import java.util.Locale

/**
 * 1.20.0: the server at a glance. Above the terminal, next to Files and Port forwards, the connected tab shows how busy
 * its server is: load, memory in use and how full the root disk is ("load 0.42 · mem 41% · disk 61%"), with the details
 * in the hover hint, so a full disk or a box that's swapping shows before the build fails. Only the tab in front asks,
 * every [EVERY_MS], on its own connection (one short command, no new sign-in), and not while Consolu isn't the window
 * in use. A server that doesn't answer in this shape (no /proc: Windows, macOS, BSD, a locked-down account) is asked
 * [MAX_MISSES] times, then left alone. Settings → Terminal turns it off. Parsing and text are pure (ServerGlanceTest).
 */
object ServerGlance {
    /**
     * One command every common shell takes (sh, bash, zsh, fish, csh): no redirections, no variables. Each part starts
     * with its own marker line, so a login message or a missing file can't shift what is read.
     */
    const val COMMAND = "echo @L; cat /proc/loadavg; echo @M; grep -E '^(MemTotal|MemAvailable):' /proc/meminfo; echo @C; nproc; echo @D; df -Pk /"
    const val EVERY_MS = 15_000L
    /** How often the tab in front asks ([EVERY_MS]; checks make it shorter). */
    @Volatile var everyMs: Long = EVERY_MS
    const val TIMEOUT_MS = 8_000L
    const val MAX_OUTPUT = 16 * 1024
    const val MAX_MISSES = 3

    /** What was read: null = not known. Memory and disk sizes in KiB. */
    data class Glance(
        val load: Double? = null, val cpus: Int? = null,
        val memTotalKb: Long? = null, val memUsedKb: Long? = null,
        val diskPct: Int? = null, val diskFreeKb: Long? = null,
    ) {
        val memPct: Int? get() = if (memTotalKb != null && memUsedKb != null && memTotalKb > 0) ((memUsedKb * 100 + memTotalKb / 2) / memTotalKb).toInt().coerceIn(0, 100) else null
        val isEmpty: Boolean get() = load == null && memPct == null && diskPct == null
        /** Worth a second look: memory or the disk 90 % or more, or load well above the cores there are. */
        val busy: Boolean get() = (memPct ?: 0) >= 90 || (diskPct ?: 0) >= 90 || (load != null && cpus != null && cpus > 0 && load >= cpus * 1.5)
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
        var total: Long? = null; var avail: Long? = null
        for (l in parts["@M"].orEmpty()) {
            val f = l.split(Regex("\\s+"))
            val v = f.getOrNull(1)?.toLongOrNull() ?: continue
            when (f[0]) { "MemTotal:" -> total = v; "MemAvailable:" -> avail = v }
        }
        val used = if (total != null && avail != null && total > 0 && avail in 0..total) total - avail else null
        val cpus = parts["@C"]?.firstOrNull()?.toIntOrNull()?.takeIf { it in 1..100_000 }
        var diskPct: Int? = null; var diskFree: Long? = null
        // df -P: one line per file system (a long device name never wraps); the last one is "/"
        for (l in parts["@D"].orEmpty().asReversed()) {
            val f = l.split(Regex("\\s+"))
            if (f.size < 6 || !f[4].endsWith("%")) continue
            val pct = f[4].dropLast(1).toIntOrNull() ?: continue
            diskPct = pct.coerceIn(0, 100); diskFree = f[3].toLongOrNull()
            break
        }
        // 1.20.0 review M1: a Linux answer has /proc (load or memory); df alone (macOS, BSD) isn't one, and on macOS
        // its "/" is the small sealed system volume anyway
        if (load == null && used == null) return null
        return Glance(load, cpus, total?.takeIf { used != null }, used, diskPct, diskFree)
    }

    /** The short text above the terminal: "load 0.42 · mem 41% · disk 61%" (what is known). */
    fun text(g: Glance): String = listOfNotNull(
        g.load?.let { tr("glance.load", fmt(it)) },
        g.memPct?.let { tr("glance.mem", it) },
        g.diskPct?.let { tr("glance.disk", it) },
    ).joinToString(" · ")

    /** The hover hint: each figure in full, then how often it updates. */
    fun hint(g: Glance): String = listOfNotNull(
        g.load?.let { l -> if (g.cpus != null) tr("glance.hint.loadCores", fmt(l), g.cpus) else tr("glance.hint.load", fmt(l)) },
        if (g.memPct != null) tr("glance.hint.mem", gb(g.memUsedKb!!), gb(g.memTotalKb!!), g.memPct!!) else null,
        g.diskPct?.let { p -> if (g.diskFreeKb != null) tr("glance.hint.diskFree", p, gb(g.diskFreeKb)) else tr("glance.hint.disk", p) },
    ).joinToString(" · ").let { tr("glance.hint", it) }

    private fun fmt(d: Double) = String.format(Locale.ROOT, "%.2f", d)
    private fun gb(kb: Long) = String.format(Locale.ROOT, "%.1f", kb / 1024.0 / 1024.0)

    private val MARKERS = setOf("@L", "@M", "@C", "@D")

    /** Sessions whose server didn't answer in shape [MAX_MISSES] times in a row (no more asking), by session id. */
    private val misses = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** The last answer of each session, so switching back to a tab shows it at once. */
    private val last = java.util.concurrent.ConcurrentHashMap<String, Glance>()

    private val asking: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** True when no question is out for [sid] yet (and marks one as out); [end] when it's answered. */
    fun begin(sid: String): Boolean = asking.add(sid)
    fun end(sid: String) { asking.remove(sid) }

    fun gaveUp(sid: String): Boolean = (misses[sid] ?: 0) >= MAX_MISSES
    fun lastOf(sid: String): Glance? = last[sid]

    /**
     * Records one answer (null = refused or not in shape) and returns what to show. A timeout isn't recorded as a
     * miss (review S1): a busy server is when the glance matters most; pass [timedOut] = true and the last answer stays.
     */
    fun record(sid: String, g: Glance?, timedOut: Boolean = false): Glance? {
        if (g == null && timedOut) return last[sid]
        if (misses.size > 2_000) misses.clear()
        if (last.size > 2_000) last.clear()
        return if (g != null) { misses.remove(sid); last[sid] = g; g } else { misses.merge(sid, 1, Int::plus); last[sid] }
    }

    /** Forgets everything (tests). */
    internal fun clear() { misses.clear(); last.clear(); asking.clear() }
}
