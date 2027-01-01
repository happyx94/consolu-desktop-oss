package com.lulabs.consolu.desktop.term

/**
 * 1.16.0: is the shell in this tab inside another ssh session right now? Paths printed there are on that other
 * machine, so a Ctrl+click must not open the file of the same name on this tab's server.
 *
 * Two signals, both cheap and local (no extra round trip to the server):
 *  - the command you run: Enter on a line that starts an interactive `ssh` (also `autossh`, `mosh`, `telnet`, with
 *    `sudo` in front) pushes that machine. The line is what you typed since the last Enter; when it was edited in ways
 *    a key log can't follow (history, Tab completion, arrows), the command on the cursor's row after the prompt.
 *    `ssh host uptime` (a one-off command), `ssh -N`, `-f`, `-V`, `-G`, `-O`, `-Q`, `-W` don't count: no shell there.
 *  - the shell's own folder reports (OSC 7, from shells set up with Settings → Terminal → Copy for bash / zsh): a
 *    report naming another machine means you're on it; one from this tab's machine means you're back.
 * Back from a nested session: the line ssh prints when it ends ("Connection to web2 closed."), the ones it prints when
 * it couldn't get in ("ssh: Could not resolve hostname…", "Permission denied (publickey)", "Host key verification
 * failed."), mosh's "[mosh is exiting.]", telnet's "Connection closed by foreign host.", or a report from home.
 * A clicked path printed while away only says where it is, with a button to open it here anyway, so a wrong guess
 * costs one click. Pure + synchronized; [PathFilter] reads [away] when it links a line.
 */
class NestedShell {
    private val stack = ArrayList<String>()
    private var reportedAway: String? = null
    private val line = StringBuilder()
    /** The line was changed by keys a log can't replay (history, completion, cursor moves): read the screen instead. */
    private var edited = false

    /** The other machine the shell is on, innermost first, or null when it's this tab's own. */
    @Synchronized fun away(): String? = reportedAway ?: stack.lastOrNull()

    /** A new shell on this tab (connect, reconnect): back home. */
    @Synchronized fun reset() { stack.clear(); reportedAway = null; line.setLength(0); edited = false }

    /**
     * Keys typed into the shell (as sent). [screen] = the text of the cursor's row, read only when Enter comes after
     * edits. [fullScreen] = a full-screen program (vim, less) has the screen: its keys are not shell commands.
     */
    @Synchronized fun typed(text: String, fullScreen: Boolean, screen: () -> String?) {
        if (fullScreen) { line.setLength(0); edited = false; return }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\r' || c == '\n' -> {
                    val cmd = if (edited) commandOnScreen(screen() ?: "") else line.toString()
                    line.setLength(0); edited = false
                    if (cmd != null) sshTarget(cmd)?.let { if (stack.size < MAX_DEPTH) stack.add(it) }
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                }
                c == '\u007f' || c == '\b' -> if (line.isNotEmpty()) line.setLength(line.length - 1)
                c == '\u0003' || c == '\u0015' -> { line.setLength(0); edited = false } // Ctrl+C, Ctrl+U: an empty line
                c == '\u001b' || c == '\t' || c.isISOControl() -> edited = true
                else -> if (line.length < MAX_LINE) line.append(c) else edited = true
            }
            i++
        }
    }

    /** A line the shell printed (no line break). */
    @Synchronized fun output(text: String) {
        if (stack.isEmpty() && reportedAway == null) return
        if (endsSession(text)) {
            // the session that ended was the innermost one, whichever signal saw it start
            reportedAway = null
            if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
        }
    }

    /**
     * A folder report (OSC 7). [own] = it names this tab's machine (or names none), [host] = the machine it names.
     * A report that clearly names home ends every nested session; one naming another machine means you're there.
     */
    @Synchronized fun report(own: Boolean, host: String?) {
        if (!own) { reportedAway = host?.takeIf { it.isNotBlank() } ?: reportedAway ?: "?"; return }
        reportedAway = null
        if (!host.isNullOrBlank() && !host.equals("localhost", ignoreCase = true)) stack.clear()
    }

    companion object {
        private const val MAX_LINE = 1_024
        private const val MAX_DEPTH = 16
        private val SSH_LIKE = setOf("ssh", "autossh", "mosh", "telnet")
        /** ssh options that take a value (`-p 22`, `-p22`); autossh adds -M. */
        private const val SSH_ARG = "BbcDEeFIiJLlmOoPpQRSWwM"
        /** ssh options after which there is no remote shell to be in. */
        private const val SSH_NO_SHELL = "NfGVOQW"
        private val ENV = Regex("""^[A-Za-z_][A-Za-z0-9_]*=.*""")
        private val SUDO_ARG = setOf("-u", "-g", "-h", "-p", "-C", "-D", "-r", "-t", "-U", "-T")

        /**
         * The machine [cmd] opens an interactive session on, or null when it doesn't. Pure.
         * `ssh -p 2222 ops@web2.example.com` → "web2.example.com"; `ssh web2 uptime` → null; `sudo ssh -t db top` → "db".
         */
        fun sshTarget(cmd: String): String? {
            val tokens = cmd.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
            var i = 0
            while (i < tokens.size) {
                val t = tokens[i]
                when {
                    ENV.matches(t) -> i++
                    t == "sudo" || t == "doas" -> {
                        i++
                        while (i < tokens.size && tokens[i].startsWith("-")) { if (tokens[i] in SUDO_ARG) i++; i++ }
                    }
                    t == "exec" || t == "command" || t == "nohup" || t == "time" -> i++
                    else -> break
                }
            }
            if (i >= tokens.size) return null
            val word = tokens[i].substringAfterLast('/').substringAfterLast('\\').lowercase().removeSuffix(".exe")
            if (word !in SSH_LIKE) return null
            i++
            var tty = false
            var dest: String? = null
            if (word == "ssh" || word == "autossh") {
                while (i < tokens.size) {
                    val t = tokens[i]
                    if (t == "--") { i++; break }
                    if (!t.startsWith("-") || t.length < 2) break
                    var k = 1
                    while (k < t.length) {
                        val o = t[k]
                        if (o in SSH_NO_SHELL) return null
                        if (o == 't') tty = true
                        if (o in SSH_ARG) { if (k == t.length - 1) i++; break }
                        k++
                    }
                    i++
                }
                dest = tokens.getOrNull(i) ?: return null
                if (i + 1 < tokens.size && !tty) return null // `ssh host command`: runs and comes back, no shell
            } else {
                // mosh / telnet: the first word that isn't an option (mosh's options are --name=value)
                while (i < tokens.size && tokens[i].startsWith("-")) { if (word == "telnet" && tokens[i] in setOf("-l", "-n", "-b", "-e", "-X")) i++; i++ }
                dest = tokens.getOrNull(i) ?: return null
            }
            return hostOf(dest)
        }

        /** `ops@web2:2222`, `ssh://ops@web2:2222` → "web2"; a word that can't be a host → null. */
        private fun hostOf(dest: String): String? {
            var d = dest.removePrefix("ssh://").substringAfterLast('@')
            if (d.startsWith("[")) d = d.substringAfter('[').substringBefore(']')
            else if (d.count { it == ':' } == 1) d = d.substringBefore(':')
            d = d.trimEnd('/')
            if (d.isEmpty() || d.length > 255 || d.any { it.isWhitespace() || it.isISOControl() || it in "'\"`$;|&<>()" }) return null
            return d
        }

        /** Where a command starts after a prompt: `$ `, `# `, `% `, `> `, `❯ `, `» `, `λ `, or after `&&`, `;`, `||`. */
        private val CMD_START = Regex("""(?:^|[$#%>❯»λ]\s+|(?:&&|\|\||;)\s*)((?:(?:sudo|doas)\s+(?:-\S+\s+)*)?(?:\S*/)?(?:ssh|autossh|mosh|telnet)(?:\.exe)?\s.*)$""")

        /** The ssh-like command on a screen row (a prompt and the command after it), or null. Pure. */
        fun commandOnScreen(row: String): String? = CMD_START.find(row.trimEnd())?.groupValues?.get(1)

        private val ENDS = listOf(
            Regex("""^Connection to \S+ closed\.$"""),
            Regex("""^Connection closed by (?:foreign host|\S+(?: port \d+)?)\.?$"""),
            Regex("""^ssh: (?:Could not resolve hostname|connect to host) .+"""),
            Regex("""^\S+: Permission denied \(.+\)\.?$"""),
            Regex("""^Host key verification failed\.$"""),
            Regex("""^\[mosh is exiting\.]$"""),
        )

        /** A line ssh / mosh / telnet prints when a nested session ends or never started. Pure. */
        fun endsSession(text: String): Boolean {
            val t = text.trim()
            if (t.length > 300) return false
            return ENDS.any { it.matches(t) }
        }
    }
}
