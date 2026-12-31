package com.lulabs.consolu.desktop.term

import com.jediterm.terminal.TtyConnector
import com.jediterm.terminal.model.TerminalLine
import com.jediterm.terminal.model.TerminalTextBuffer

/**
 * 1.6.0: where prompts and command output sit in the terminal, measured in step with the emulator.
 *
 * The shell's own reports mark the spots: its folder report (OSC 7 and friends) and OSC 133 A come right before a
 * prompt is drawn, OSC 133 C right before a command's output and OSC 133 D right after it. [MarkWatch] hands the
 * emulator the output only up to the end of such a report and, on the emulator's next read (by then it has drawn
 * everything before the report), asks where the cursor is. A spot is the [TerminalLine] the cursor is on, so it keeps
 * pointing at the right text while the screen scrolls into the scrollback.
 *
 * Used for:
 *  - Jump to previous / next command (the prompts),
 *  - Copy last output (between C and D),
 *  - the quiet cd of a new pane: once the shell reports the folder Consolu sent it to, the cursor goes back to where the
 *    prompt before the cd started and the rest of the screen is cleared, so the shell draws its new prompt there. This
 *    works for any prompt (two lines, a blank line first, prompts that redraw themselves shorter after Enter) because
 *    nothing is counted: the spot was measured. When the spot can't be found on the screen any more, nothing is cleared.
 */
class PromptMarks {
    /** A spot: the line the cursor was on, its screen row (0 = top) and column (0 = left edge), and the screen width. */
    class Spot(val line: TerminalLine, val row: Int, val col: Int, val width: Int)

    private val prompts = ArrayDeque<TerminalLine>()
    private var outStart: Spot? = null
    private var lastOutput: Pair<Spot, Spot>? = null
    private var lastReport: Spot? = null
    private var tidy: Tidy? = null

    /**
     * An armed quiet cd: [typed] = the cd line as typed, [prompts] = how many prompts were known then; [outStart] /
     * [output] = where the cd's own output started, and whether there was any (null = the shell doesn't mark commands).
     */
    private class Tidy(val dir: String, val typed: String, val from: Spot, val until: Long, val keep: Pair<Spot, Spot>?, val prompts: Int) {
        var outStart: Spot? = null
        var output: Boolean? = null
    }

    /** What the emulator just passed (see [MarkWatch]). */
    sealed class Hit {
        data class Report(val path: String) : Hit()
        object PromptStart : Hit()
        object OutputStart : Hit()
        object OutputEnd : Hit()
    }

    /**
     * The emulator has drawn everything up to [hit]; the cursor is at [at] (null = unknown). Returns what to hand the
     * emulator before the rest of the output ("" = nothing). Emulator thread.
     */
    @Synchronized fun passed(hit: Hit, at: Spot?, now: Long = System.currentTimeMillis()): String {
        if (at == null) return ""
        return when (hit) {
            is Hit.Report -> {
                val t = tidy
                tidy = null
                val out = if (t != null && now <= t.until && t.dir == hit.path && onlyTheCd(t, at)) tidyText(t.from, at) else ""
                if (out.isNotEmpty()) {
                    // the new prompt is drawn where the old one began: that line stays the prompt's spot
                    lastReport = t!!.from
                    // the cd's own (empty) output isn't "the last output"
                    lastOutput = t.keep
                    // prompts marked in the rows that are about to be cleared (133 A sent before the report) go too
                    while (prompts.size > t.prompts) prompts.removeLast()
                } else {
                    lastReport = at
                    addPrompt(at.line)
                }
                out
            }
            Hit.PromptStart -> { addPrompt(at.line); "" }
            Hit.OutputStart -> { outStart = at; tidy?.let { t -> t.outStart = at }; "" }
            Hit.OutputEnd -> {
                outStart?.let { lastOutput = it to at }; outStart = null
                tidy?.let { t -> t.output = t.outStart?.let { a -> !(a.line === at.line && a.col == at.col) } }
                ""
            }
        }
    }

    private fun addPrompt(l: TerminalLine) {
        if (prompts.lastOrNull() === l) return
        prompts.addLast(l)
        while (prompts.size > MAX_PROMPTS) prompts.removeFirst()
    }

    /**
     * The quiet cd: Consolu types `cd '<dir>'` into a shell sitting at the prompt that began at the last report.
     * When the shell next reports [dir] (the cd worked) within [ms], that prompt and the cd line are taken off the screen.
     */
    @Synchronized fun armTidy(dir: String, typed: String = "cd '$dir'", ms: Long = TIDY_MS, now: Long = System.currentTimeMillis()): Boolean {
        val from = lastReport ?: return false
        tidy = Tidy(dir, typed.trim(), from, now + ms, lastOutput, prompts.size)
        return true
    }

    /**
     * Nothing but the old prompt and the cd line would be cleared: when the shell marks commands, the cd printed
     * nothing (a direnv / nvm / chpwd message stays); otherwise the text right above the cursor ends with the cd line.
     */
    private fun onlyTheCd(t: Tidy, at: Spot): Boolean {
        t.output?.let { return !it }
        val screen = screenLine ?: return false
        var row = -1
        for (r in at.row downTo maxOf(0, at.row - MAX_TIDY_ROWS)) if (screen(r) === t.from.line) { row = r; break }
        if (row < 0) return false
        val sb = StringBuilder()
        for (r in row until at.row) {
            val l = screen(r) ?: return false
            val text = l.text.replace("\uE000", "")
            if (l.isWrapped) sb.append(text) else sb.append(text.trimEnd()).append('\n')
        }
        return sb.toString().trimEnd().endsWith(t.typed)
    }

    /** A new connection in the same terminal: what the old one started doesn't pair with the new one's marks. */
    @Synchronized fun newSession() { outStart = null; tidy = null; lastReport = null }

    /** Forgets prompts no longer in the buffer ([present] = by identity). */
    @Synchronized fun prunePrompts(present: (TerminalLine) -> Boolean) { prompts.retainAll { present(it) } }

    /** Prompt lines, oldest first (EDT; the caller looks them up in the buffer). */
    @Synchronized fun promptLines(): List<TerminalLine> = prompts.toList()

    @Synchronized fun lastOutput(): Pair<Spot, Spot>? = lastOutput

    @Synchronized fun hasOutput(): Boolean = lastOutput != null

    /**
     * The buffer was rewrapped into new [TerminalLine]s: each spot moves to the line now holding the same character.
     * [map] = for each old line, which unwrapped line it was part of and how many characters into it it started;
     * [locate] (unwrapped line, characters into it) = the new spot there, or null when it's gone.
     */
    @Synchronized internal fun remap(map: Map<TerminalLine, Pair<Int, Int>>, locate: (Int, Int) -> Spot?) {
        fun move(sp: Spot?): Spot? {
            sp ?: return null
            val (logical, off) = map[sp.line] ?: return sp
            return locate(logical, off + sp.col) ?: sp
        }
        val ps = prompts.toList(); prompts.clear()
        for (p in ps) {
            val o = map[p] ?: continue
            locate(o.first, o.second)?.let { sp -> if (prompts.lastOrNull() !== sp.line) prompts.addLast(sp.line) }
        }
        outStart = move(outStart)
        lastOutput = lastOutput?.let { (a, z) -> move(a)!! to move(z)!! }
        lastReport = move(lastReport)
        tidy = tidy?.let { t -> Tidy(t.dir, t.typed, move(t.from)!!, t.until, t.keep?.let { (a, z) -> move(a)!! to move(z)!! }, t.prompts).also { n -> n.outStart = move(t.outStart); n.output = t.output } }
    }

    @Synchronized private fun lines(): List<TerminalLine> =
        prompts + listOfNotNull(outStart?.line, lastOutput?.first?.line, lastOutput?.second?.line, lastReport?.line, tidy?.from?.line, tidy?.keep?.first?.line, tidy?.keep?.second?.line, tidy?.outStart?.line)

    companion object {
        const val MAX_PROMPTS = 2_000

        /**
         * Runs [resize] (JediTerminal.resize, which rewraps the buffer) with [marks] following along. Holds the buffer
         * lock throughout so no output lands in between. Lines are found again by their position in the text: which
         * unwrapped line (counted from the top of the scrollback) and how many characters into it.
         */
        fun resizing(marks: PromptMarks, b: TerminalTextBuffer, cursorRow: () -> Int, resize: () -> Unit) {
            b.lock()
            try {
                val want = java.util.IdentityHashMap<TerminalLine, Boolean>().apply { marks.lines().forEach { put(it, true) } }
                val oldW = b.width
                val map = java.util.IdentityHashMap<TerminalLine, Pair<Int, Int>>()
                // counted from the cursor's unwrapped line: a full scrollback drops lines at the top while rewrapping
                var cursorLogical = 0
                if (want.isNotEmpty()) {
                    val cr = cursorRow()
                    var logical = -1; var off = 0; var prevWrapped = false
                    for (r in -b.historyLinesCount until b.height) {
                        val l = b.getLine(r)
                        if (!prevWrapped) { logical++; off = 0 } else off += oldW
                        if (r == cr) cursorLogical = logical
                        if (want.containsKey(l)) map[l] = logical to off
                        prevWrapped = l.isWrapped
                    }
                    for (k in map.keys.toList()) map[k] = map[k]!!.let { (lg, o) -> (lg - cursorLogical) to o }
                }
                resize()
                if (map.isEmpty()) return
                // after: where each unwrapped line starts now
                val starts = ArrayList<Int>()
                var prevWrapped = false
                val cr = cursorRow()
                var cursorNow = 0
                for (r in -b.historyLinesCount until b.height) {
                    val l = b.getLine(r)
                    if (!prevWrapped) starts.add(r)
                    if (r == cr) cursorNow = starts.size - 1
                    prevWrapped = l.isWrapped
                }
                val newW = b.width
                marks.remap(map) { rel, chars ->
                    val logical = cursorNow + rel
                    val start = starts.getOrNull(logical) ?: return@remap null
                    val end = starts.getOrNull(logical + 1) ?: b.height
                    val row = (start + chars / newW).coerceAtMost(end - 1)
                    Spot(b.getLine(row), row, (chars - (row - start) * newW).coerceAtLeast(0), newW)
                }
            } finally { b.unlock() }
        }

        const val MAX_TIDY_ROWS = 12
        const val TIDY_MS = 5_000L

        /**
         * The buffer rows ([first] = -history … [end] exclusive) of [lines], in order, by identity; lines that left the
         * buffer (dropped from the scrollback, or replaced when the width changed) are skipped. Pure.
         */
        fun rowsOf(lines: List<TerminalLine>, first: Int, end: Int, line: (Int) -> TerminalLine?): List<Int> {
            if (lines.isEmpty()) return emptyList()
            val want = java.util.IdentityHashMap<TerminalLine, Boolean>().apply { lines.forEach { put(it, true) } }
            val out = ArrayList<Int>()
            for (r in first until end) line(r)?.let { if (want.containsKey(it)) out.add(r) }
            return out
        }

        /** The prompt row to jump to from [ref]: the nearest one above ([dir] < 0) or below; null when there is none. Pure. */
        fun jumpTarget(rows: List<Int>, ref: Int, dir: Int): Int? =
            if (dir < 0) rows.lastOrNull { it < ref } else rows.firstOrNull { it > ref }

        /**
         * The text from [from] to [to] (exclusive), with wrapped rows joined and each row's trailing spaces dropped,
         * without the trailing line break; null when either end isn't in the buffer any more. Pure.
         */
        fun textBetween(from: Spot, to: Spot, first: Int, end: Int, line: (Int) -> TerminalLine?): String? {
            var a = -1; var z = -1
            for (r in first until end) {
                val l = line(r) ?: continue
                if (a < 0 && l === from.line) a = r
                if (l === to.line) { z = r; if (a >= 0) break }
            }
            if (a < 0 || z < a) return null
            val sb = StringBuilder()
            for (r in a..z) {
                val l = line(r) ?: return null
                var t = l.text
                val s0 = if (r == a) from.col.coerceAtMost(t.length) else 0
                val e0 = if (r == z) to.col.coerceIn(s0, maxOf(s0, t.length)) else t.length
                t = t.substring(s0, minOf(e0, t.length)).replace("\uE000", "")
                if (r == z) { sb.append(t.trimEnd()); break }
                if (l.isWrapped) sb.append(t) else sb.append(t.trimEnd()).append('\n')
            }
            return sb.toString().trimEnd('\n', ' ')
        }

        /** n of a [tidyText] result (ESC [ n A …), 0 for "". */
        fun rowsUp(s: String): Int = Regex("^\u001b\\[(\\d+)A").find(s)?.groupValues?.get(1)?.toIntOrNull() ?: 0

        /**
         * Cursor up to where the prompt began, column 0, clear to the end of the screen; "" when that spot isn't safe:
         * the prompt didn't start at the left edge, the width changed, the spot's line isn't on the screen above the
         * cursor any more (scrolled away, or the screen was redrawn), or it is more than [MAX_TIDY_ROWS] rows up. Pure.
         */
        fun tidyText(from: Spot, at: Spot, screen: (Int) -> TerminalLine? = { null }): String {
            if (from.col != 0 || from.width != at.width) return ""
            var row = -1
            for (r in at.row downTo maxOf(0, at.row - MAX_TIDY_ROWS)) if (screen(r) === from.line) { row = r; break }
            if (row < 0) return ""
            val n = at.row - row
            return if (n <= 0) "" else "\u001b[${n}A\r\u001b[J"
        }
    }

    private fun tidyText(from: Spot, at: Spot): String = tidyText(from, at) { r -> screenLine?.invoke(r) }

    /** The line at screen row r (emulator thread, set by [MarkWatch]). */
    @Volatile internal var screenLine: ((Int) -> TerminalLine?)? = null
}

/**
 * [c] whose output reaches the emulator in pieces that end right after each shell report [PromptMarks] cares about,
 * so the cursor can be read once the emulator has drawn up to it (on its next read, which comes only when it's done
 * with the piece). Anything [PromptMarks.passed] returns goes to the emulator first. Read on the emulator thread.
 * [where] = the cursor now (null when unknown); [line] = the line at a screen row.
 * With [atomically] (runs a block under the buffer lock) and [clearUp] (cursor up n rows, to the left edge, clear to
 * the end of the screen, on the terminal itself), the quiet cd's clearing is measured and done in one step, so a
 * resize can't come in between; without them it is handed to the emulator as escape sequences.
 */
class MarkWatch(
    val c: TtyConnector,
    private val marks: PromptMarks,
    private val where: () -> PromptMarks.Spot?,
    line: (Int) -> TerminalLine?,
    private val atomically: ((() -> Unit) -> Unit)? = null,
    private val clearUp: ((Int) -> Unit)? = null,
) : TtyConnector by c {
    private val buf = CharArray(8192)
    private var at = 0
    private var end = 0
    private var hit: PromptMarks.Hit? = null
    private var inject: CharArray = CharArray(0)
    private var injectAt = 0
    private val scanner = OscScanner { ev ->
        if (ev is OscScanner.Event.Cwd && !ev.fromTitle) hit = PromptMarks.Hit.Report(ev.path)
    }.also { s ->
        s.onMark = { k ->
            when (k) {
                'A' -> hit = PromptMarks.Hit.PromptStart
                'C' -> hit = PromptMarks.Hit.OutputStart
                'D' -> hit = PromptMarks.Hit.OutputEnd
            }
        }
    }
    private var pendingHit: PromptMarks.Hit? = null

    init { marks.screenLine = line }

    override fun read(buf: CharArray, offset: Int, length: Int): Int {
        pendingHit?.let { h ->
            pendingHit = null
            if (h is PromptMarks.Hit.Report && atomically != null && clearUp != null) {
                try {
                    atomically.invoke {
                        val n = PromptMarks.rowsUp(marks.passed(h, where()))
                        if (n > 0) clearUp.invoke(n)
                    }
                } catch (_: Throwable) { }
            } else {
                val s = try { marks.passed(h, where()) } catch (_: Throwable) { "" }
                if (s.isNotEmpty()) { inject = s.toCharArray(); injectAt = 0 }
            }
        }
        if (injectAt < inject.size && length > 0) {
            val n = minOf(length, inject.size - injectAt)
            System.arraycopy(inject, injectAt, buf, offset, n)
            injectAt += n
            return n
        }
        if (at >= end) {
            val n = c.read(this.buf, 0, this.buf.size)
            if (n <= 0) return n
            at = 0; end = n
        }
        var i = at
        val stop = minOf(end, at + length)
        while (i < stop) {
            try { scanner.feed(this.buf[i]) } catch (_: Throwable) { }
            i++
            val h = hit
            if (h != null) { hit = null; pendingHit = h; break }
        }
        val n = i - at
        System.arraycopy(this.buf, at, buf, offset, n)
        at = i
        return n
    }

    override fun ready(): Boolean = pendingHit != null || injectAt < inject.size || at < end || c.ready()
    // a Java default method: `by c` would not forward it (see ReconnectBreak.Prefixed)
    override fun resize(termSize: com.jediterm.core.util.TermSize) = c.resize(termSize)

    companion object {
        /** The cursor of a JediTerm terminal as a [PromptMarks.Spot] (its cursor is 1-based). */
        fun spot(b: TerminalTextBuffer, cursorX: Int, cursorY: Int): PromptMarks.Spot? {
            val row = cursorY - 1
            if (row < 0 || row >= b.height || b.isUsingAlternateBuffer) return null
            return PromptMarks.Spot(b.getLine(row), row, (cursorX - 1).coerceAtLeast(0), b.width)
        }
    }
}
