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
     * Nothing is typed before the shell is ready, or a login prompt (a second factor, "update? [Y/n]", a read in a
     * profile) would eat the line, and readline would echo it twice:
     *  - the folder waits for the new shell's own exact report (OSC 7): that proves a shell that reports folders sits at
     *    a prompt. Skipped when it already reports that folder; dropped after [CD_WAIT_MS] with no report.
     *  - 1.5.0: after that report the shell is still drawing its prompt; the cd goes once the output has been quiet for
     *    [PROMPT_QUIET_MS] (at the latest [PROMPT_CAP_MS] after the report). 1.6.0: [Step.cdDir] tells the terminal to
     *    take that prompt and the cd line off the screen once the shell reports the new folder
     *    ([com.lulabs.consolu.desktop.term.PromptMarks]).
     *  - Run on connect then goes at once, or (no folder to wait for) after the first output and [RUN_QUIET_MS] of
     *    quiet, at the latest [RUN_CAP_MS] after the shell opened.
     */
    data class Pending(val dir: String?, val run: String?, val since: Long, val reportedAt: Long = 0L)
    /** What to type now ("" = nothing) and what still waits (null = done); [cdDir] = the folder a cd in [type] goes to. */
    data class Step(val type: String, val next: Pending?, val cdDir: String? = null)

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

    /** A clock tick; [lastOutput] = when the shell last printed (0 = not yet). */
    fun onTick(p: Pending, now: Long, lastOutput: Long): Step {
        if (p.dir != null) {
            if (p.reportedAt <= 0) return Step("", if (now - p.since >= CD_WAIT_MS) p.copy(dir = null) else p)
            val quiet = lastOutput > 0 && now - lastOutput >= PROMPT_QUIET_MS
            if (!quiet && now - p.reportedAt < PROMPT_CAP_MS) return Step("", p)
            val sb = StringBuilder()
            val cd = cdLine(p.dir)
            cd?.let { sb.append(it).append('\r') }
            p.run?.let { sb.append(it).append('\r') }
            // only a quiet prompt is cleared afterwards: at the cap the shell may still be printing (it stays, as typed)
            return Step(sb.toString(), null, if (cd != null && quiet) p.dir else null)
        }
        val run = p.run ?: return Step("", null)
        val quiet = lastOutput > 0 && now - lastOutput >= RUN_QUIET_MS
        return if (quiet || now - p.since >= RUN_CAP_MS) Step(run + "\r", null) else Step("", p)
    }
}
