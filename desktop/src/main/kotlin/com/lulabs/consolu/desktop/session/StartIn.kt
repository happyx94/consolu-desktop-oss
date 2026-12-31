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
     * ` cd -- '<path>'` for a plain absolute path, else null. The leading space keeps it out of the history of shells
     * that skip space-prefixed lines (bash with ignorespace, zsh with HIST_IGNORE_SPACE).
     */
    fun cdLine(path: String?): String? {
        val p = path ?: return null
        if (!p.startsWith("/") || p.length > MAX_PATH || p.any { it.isISOControl() }) return null
        return " cd -- " + quote(p)
    }

    /** Everything to type, each line ended with CR; "" = nothing. Pure (StartInTest). */
    fun text(dir: String?, startup: String?, tmux: Boolean, sameFolder: Boolean): String {
        if (tmux) return ""
        val sb = StringBuilder()
        if (sameFolder) cdLine(dir)?.let { sb.append(it).append('\r') }
        cleanStartupCommand(startup)?.let { sb.append(it).append('\r') }
        return sb.toString()
    }
}
