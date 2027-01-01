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
 * Back from a nested session: the lines ssh prints when it ends ("Connection to web2 closed.", "… closed by remote
 * host.", "Timeout, server web2 not responding.", "client_loop: send disconnect: Broken pipe", "Received disconnect
 * from …"), the ones it prints when it couldn't get in ("ssh: Could not resolve hostname…", "Permission denied
 * (publickey)", "Host key verification failed."; only right after the ssh, or naming a machine we went to: the same
 * errors from git or scp inside don't count), mosh's "[mosh is exiting.]", telnet's "Connection closed by foreign
 * host.", or a report from home. A line naming a machine further out closes everything opened from it.
 * A clicked path printed while away only says where it is, with a button to open it here anyway, so a wrong guess
 * costs one click. Pure + synchronized; [PathFilter] reads [away] when it links a line.
 */
class NestedShell {
    /**
     * One machine the shell went into: [host] as typed (or as first reported), [reported] = the name its own folder
     * reports give. The newest signal names the machine ([away]): a report from inside, or the next ssh typed there.
     */
    private class Level(val host: String, var reported: String? = null)
    private val stack = ArrayList<Level>()
    private val line = StringBuilder()
    /** The line was changed by keys a log can't replay (history, completion, cursor moves): read the screen instead. */
    private var edited = false
    /** Enter presses since the innermost ssh was typed (0 = ssh is still connecting: its errors are its own). */
    private var entersSincePush = 0
    /** The line just before was a session-end line too (ssh prints two for one disconnect): the host it named. */
    private var lastEnd: End? = null
    /** 1.16.0 review: session ends seen in output the terminal hasn't drawn yet ([settle] applies them). */
    private val pending = ArrayList<End>()

    /** The other machine the shell is on, innermost first, or null when it's this tab's own. */
    @Synchronized fun away(): String? = stack.lastOrNull()?.let { it.reported ?: it.host }

    /** A new shell on this tab (connect, reconnect), or the user said they're back home: back home. */
    @Synchronized fun reset() { stack.clear(); pending.clear(); lastEnd = null; line.setLength(0); edited = false; entersSincePush = 0 }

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
                    entersSincePush++
                    if (cmd != null) sshTarget(cmd)?.let { if (stack.size < MAX_DEPTH) { stack.add(Level(it)); entersSincePush = 0 } }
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

    /**
     * A line the shell printed (no line break). [defer] = the terminal hasn't drawn it yet (it comes with the chunk
     * being read): a session end is kept until [settle], so paths printed before it in the same chunk still count as
     * printed on the other machine.
     */
    @Synchronized fun output(text: String, defer: Boolean = false) {
        if (stack.isEmpty() && pending.isEmpty()) { lastEnd = null; return }
        val e = endOf(text)
        val prev = lastEnd
        lastEnd = e
        if (e == null) return
        // "Connection to db closed by remote host." + "Connection to db closed.", "Received disconnect …" +
        // "Disconnected from …": one session, two lines
        if (prev != null && (e.host == null || prev.host == null || sameHost(e.host, prev.host))) return
        pending.add(e.copy(enters = entersSincePush))
        if (!defer) settle()
    }

    /** Applies the session ends [output] kept back (called before the terminal reads more output). */
    @Synchronized fun settle() {
        if (pending.isEmpty()) return
        for (e in pending) end(e)
        pending.clear()
    }

    private fun end(e: End) {
        if (stack.isEmpty()) return
        val h = e.host
        val at = if (h == null) -1 else stack.indexOfLast { sameHost(h, it.host) || (it.reported != null && sameHost(h, it.reported!!)) }
        if (at < 0 && e.failed) {
            // an error from ssh that never got in: its own when nothing was typed since (still connecting), or it names
            // a machine we went to. Otherwise it's from a program inside (git, scp, rsync): nothing ended.
            // (password tries end this way too: then the notice's "I'm back" button clears it)
            if (e.enters > 0) return
        }
        // the named machine and anything opened from it; a name we don't know (an ssh config alias): the innermost
        val from = if (at >= 0) at else stack.size - 1
        while (stack.size > from) stack.removeAt(stack.size - 1)
        entersSincePush = 1
    }

    /**
     * A folder report (OSC 7). [own] = it names this tab's machine (or names none), [host] = the machine it names.
     * A report that clearly names home ends every nested session; one naming another machine means you're there.
     * A report without a host (or `localhost`) proves nothing.
     */
    @Synchronized fun report(own: Boolean, host: String?) {
        val h = host?.trim()?.takeIf { it.isNotEmpty() }
        if (own) {
            if (h != null && !h.equals("localhost", ignoreCase = true)) { stack.clear(); pending.clear() }
            return
        }
        val top = stack.lastOrNull()
        when {
            top == null -> stack.add(Level(h ?: "?", reported = h))
            h == null -> Unit
            top.reported == null || sameHost(h, top.reported!!) -> top.reported = h
            // the innermost machine already reported another name: this is one more level in (an ssh we didn't see typed)
            stack.size < MAX_DEPTH -> stack.add(Level(h, reported = h))
            else -> top.reported = h
        }
    }

    /** A line that ends a session: the machine it names (if any), whether it's a failed login / connect. */
    internal data class End(val host: String?, val failed: Boolean, val user: String? = null, val enters: Int = 0)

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

        /** Lines ssh / mosh / telnet print when a nested session ends (group 1 = the machine, when named). */
        private val ENDS = listOf(
            Regex("""^Connection to (\S+) closed(?: by remote host)?\.$"""),
            Regex("""^Connection closed by (?:foreign host|(\S+)(?: port \d+)?)\.?$"""),
            Regex("""^packet_write_wait: Connection to (\S+)(?: port \d+)?: .+$"""),
            Regex("""^client_loop: send disconnect: .+$"""),
            Regex("""^Timeout, server (\S+) not responding\.$"""),
            Regex("""^Received disconnect from (\S+)(?: port \d+)?:.*$"""),
            Regex("""^Disconnected from (?:(?:authenticating |invalid )?user \S+ )?(\S+) port \d+$"""),
            Regex("""^\[mosh is exiting\.]$"""),
        )
        /** Lines ssh prints when it couldn't get in (group 1 = the machine; a `user@` before it in [DENIED]). */
        private val FAILS = listOf(
            Regex("""^ssh: connect to host (\S+) port \d+: .*"""),
            Regex("""^ssh: Could not resolve hostname (\S+?): .*"""),
            Regex("""^Host key verification failed\.$"""),
        )
        private val DENIED = Regex("""^(?:([^\s@]+)@)?(\S+): Permission denied \(.+\)\.?$""")

        /** The session-end line [text] is, or null. Pure. */
        internal fun endOf(text: String): End? {
            val t = text.trim()
            if (t.length > 300) return null
            for (r in ENDS) r.matchEntire(t)?.let { m -> return End(m.groupValues.getOrNull(1)?.takeIf { it.isNotEmpty() }, failed = false) }
            for (r in FAILS) r.matchEntire(t)?.let { m -> return End(m.groupValues.getOrNull(1)?.takeIf { it.isNotEmpty() }, failed = true) }
            DENIED.matchEntire(t)?.let { m -> return End(m.groupValues[2], failed = true, user = m.groupValues[1].takeIf { it.isNotEmpty() }) }
            return null
        }

        /** A line ssh / mosh / telnet prints when a nested session ends or never started. Pure. */
        fun endsSession(text: String): Boolean = endOf(text) != null

        /** Same machine: case aside, `web2` = `web2.example.com` (short names compared; addresses whole). */
        internal fun sameHost(a: String, b: String): Boolean {
            fun short(h: String) = h.trim().lowercase().trimEnd('.').let { if (it.firstOrNull()?.isDigit() == true || ':' in it) it else it.substringBefore('.') }
            return short(a) == short(b)
        }
    }
}
