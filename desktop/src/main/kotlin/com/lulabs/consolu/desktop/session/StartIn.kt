package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.core.model.cleanStartupCommand

/**
 * 1.4.0: what Consolu types into a new shell before you do.
 *  - Same folder: a pane made with Duplicate or Split, a tab reopened (at start or with Reopen closed tab) and a session
 *    that reconnected go back to the folder the shell last reported exactly (OSC 7 and friends; never a title guess, so
 *    a router or a shell without that report gets nothing typed). Settings → Terminal can turn it off.
 *  - The host's "Run on connect" line ([com.lulabs.consolu.core.model.Host.startupCommand]).
 * Neither happens while tmux auto-attach is on: tmux brings back its own windows and folders.
 */
object StartIn {
    const val MAX_PATH = 1024

    /** POSIX single quotes: `it's` → `'it'\''s'`. */
    fun quote(p: String): String = "'" + p.replace("'", "'\\''") + "'"

    /**
     * ` cd '<path>'` for a plain absolute path (it starts with /, so no `--` is needed, and shells without `--` work), else null. The leading space keeps it out of the history of shells
     * that skip space-prefixed lines (bash with ignorespace, zsh with HIST_IGNORE_SPACE).
     */
    fun cdLine(path: String?): String? {
        val p = path ?: return null
        if (!p.startsWith("/") || p.length > MAX_PATH || p.any { it.isISOControl() }) return null
        return " cd " + quote(p)
    }

    /**
     * 1.5.0: the cd line, plus a tail that takes the echoed line off the screen once the cd worked, so a new pane looks
     * like it simply opened there: `printf` moves the cursor up over the rows the prompt + line took ([col] = the
     * prompt's width in cells, [cols] = the terminal's width) and clears to the end; the shell then draws its prompt in
     * that place. Pure (StartInTest). Plain [cdLine] when the width isn't known, or the line would take more than
     * [MAX_HIDE_ROWS] rows (rather leave it than risk clearing rows above it). The leading space still keeps it out of
     * the history.
     */
    fun cdTyped(path: String?, col: Int, cols: Int): String? {
        val cd = cdLine(path) ?: return null
        if (cols < 20 || col < 0 || col >= cols || !surelySized(cd)) return cd
        var rows = 1
        repeat(3) { val w = col + cells(cd + hideTail(rows)); rows = ((w + cols - 1) / cols).coerceAtLeast(1) }
        val line = cd + hideTail(rows)
        return if (rows > MAX_HIDE_ROWS || (col + cells(line) + cols - 1) / cols != rows) cd else line
    }

    const val MAX_HIDE_ROWS = 3

    /** ` && printf '\033[2A\r\033[J'`: POSIX printf (bash, zsh, dash, fish 3+), octal escapes; only after a cd that worked. */
    fun hideTail(rows: Int): String = " && printf '\\033[${rows}A\\r\\033[J'"

    /** Terminal cells of [s]: East Asian wide characters take two. */
    fun cells(s: String): Int {
        var n = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            n += if (wide(cp)) 2 else 1
            i += Character.charCount(cp)
        }
        return n
    }

    /**
     * Whether [cells] is exact for [s]: combining marks, zero-width and format characters, and emoji (terminals
     * disagree on their width) could make it count a row too many, and clear a line that isn't ours.
     */
    fun surelySized(s: String): Boolean = s.codePoints().noneMatch { cp ->
        val t = Character.getType(cp)
        t == Character.NON_SPACING_MARK.toInt() || t == Character.ENCLOSING_MARK.toInt() || t == Character.COMBINING_SPACING_MARK.toInt() ||
            t == Character.FORMAT.toInt() || cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF
    }

    private fun wide(cp: Int): Boolean = cp in 0x1100..0x115F || cp in 0x2E80..0x303E || cp in 0x3041..0x33FF ||
        cp in 0x3400..0x4DBF || cp in 0x4E00..0x9FFF || cp in 0xA000..0xA4CF || cp in 0xAC00..0xD7A3 ||
        cp in 0xF900..0xFAFF || cp in 0xFE30..0xFE4F || cp in 0xFF00..0xFF60 || cp in 0xFFE0..0xFFE6 ||
        cp in 0x20000..0x3FFFD

    /**
     * Nothing is typed before the shell is ready, or a login prompt (a second factor, "update? [Y/n]", a read in a
     * profile) would eat the line, and readline would echo it twice:
     *  - the folder waits for the new shell's own exact report (OSC 7): that proves a shell that reports folders sits at
     *    a prompt. Skipped when it already reports that folder; dropped after [CD_WAIT_MS] with no report.
     *  - 1.5.0: after that report the shell is still drawing its prompt; the cd goes once the output has been quiet for
     *    [PROMPT_QUIET_MS] (at the latest [PROMPT_CAP_MS] after the report), so the prompt's width is known and the
     *    echoed line can be taken off the screen again ([cdTyped]).
     *  - Run on connect then goes at once, or (no folder to wait for) after the first output and [RUN_QUIET_MS] of
     *    quiet, at the latest [RUN_CAP_MS] after the shell opened.
     */
    data class Pending(val dir: String?, val run: String?, val since: Long, val reportedAt: Long = 0L)
    /** What to type now ("" = nothing) and what still waits (null = done). */
    data class Step(val type: String, val next: Pending?)

    const val CD_WAIT_MS = 5_000L
    const val RUN_QUIET_MS = 300L
    const val RUN_CAP_MS = 3_000L
    const val PROMPT_QUIET_MS = 120L
    const val PROMPT_CAP_MS = 1_000L

    /** What a new shell waits to type; null = nothing (tmux auto-attach brings back its own windows). Pure (StartInTest). */
    fun pending(dir: String?, startup: String?, tmux: Boolean, sameFolder: Boolean, now: Long): Pending? {
        if (tmux) return null
        val d = if (sameFolder) dir?.takeIf { cdLine(it) != null } else null
        val r = cleanStartupCommand(startup)
        return if (d == null && r == null) null else Pending(d, r, now)
    }

    /** The shell reported its folder exactly ([reported]) at [now]: it is at a prompt. */
    fun onReport(p: Pending, reported: String?, now: Long): Step {
        // a cd is needed: wait for the prompt to finish drawing (onTick)
        if (p.dir != null && p.dir != reported) return Step("", if (p.reportedAt > 0) p else p.copy(reportedAt = now))
        return Step(p.run?.let { it + "\r" } ?: "", null)
    }

    /**
     * A clock tick; [lastOutput] = when the shell last printed (0 = not yet); [col] / [cols] = the cursor's column (0 =
     * left edge; -1 = unknown) and the terminal's width, for [cdTyped].
     */
    fun onTick(p: Pending, now: Long, lastOutput: Long, col: Int = -1, cols: Int = 0): Step {
        if (p.dir != null) {
            if (p.reportedAt <= 0) return Step("", if (now - p.since >= CD_WAIT_MS) p.copy(dir = null) else p)
            val quiet = lastOutput > 0 && now - lastOutput >= PROMPT_QUIET_MS
            if (!quiet && now - p.reportedAt < PROMPT_CAP_MS) return Step("", p)
            val sb = StringBuilder()
            // at the cap the shell is still printing: where the cursor is can change before Enter, so no clearing then
            (if (quiet) cdTyped(p.dir, col, cols) else cdLine(p.dir))?.let { sb.append(it).append('\r') }
            p.run?.let { sb.append(it).append('\r') }
            return Step(sb.toString(), null)
        }
        val run = p.run ?: return Step("", null)
        val quiet = lastOutput > 0 && now - lastOutput >= RUN_QUIET_MS
        return if (quiet || now - p.since >= RUN_CAP_MS) Step(run + "\r", null) else Step("", p)
    }
}
