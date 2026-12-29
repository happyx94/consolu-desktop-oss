package com.lulabs.consolu.desktop.ssh

/**
 * tmux helpers for the session strip: the quiet probe command (separate exec channel, no PTY), its output parsing,
 * and the attach command typed into the shell.
 */
object Tmux {
    /** 0.1.18: what [LIST_COMMAND] prints when the server has no tmux at all (never a session line: no ':'). */
    const val NO_TMUX = "@no-tmux"

    /**
     * Prints `name:attached:windows` per session (tmux names can't hold ':'; tmux escapes a tab in -F output, so no
     * tabs); `@no-tmux` when tmux is missing, nothing when it has no server (exit 0 either way). Run through `sh -c` so a
     * fish (< 4) login shell, which can't parse `{ …; }`, still gets an answer.
     */
    const val LIST_COMMAND = "sh -c 'command -v tmux >/dev/null 2>&1 || { echo $NO_TMUX; exit 0; }; tmux ls -F \"#{session_name}:#{session_attached}:#{session_windows}\" 2>/dev/null; true'"
    const val TIMEOUT_MS = 2_000L

    data class Session(val name: String, val attached: Int, val windows: Int)

    /** Parses [LIST_COMMAND]'s output; also accepts plain `tmux ls` lines ("main: 2 windows (created …) (attached)"). */
    fun parse(out: String): List<Session> = out.lineSequence().mapNotNull { raw ->
        val line = raw.trimEnd('\r')
        if (line.isBlank()) return@mapNotNull null
        val f = Regex("^(.+):(\\d+):(\\d+)$").find(line)
        if (f != null) {
            val name = f.groupValues[1]
            if (name.length > 200) null else Session(name, f.groupValues[2].toInt(), f.groupValues[3].toInt())
        } else {
            val m = Regex("^(.+?): (\\d+) windows?.*$").find(line) ?: return@mapNotNull null
            Session(m.groupValues[1], if (line.endsWith("(attached)")) 1 else 0, m.groupValues[2].toInt())
        }
    }.take(50).toList()

    /** `tmux attach -t '<name>'` with the name single-quoted for any POSIX shell (`'` → `'\''`). */
    fun attachCommand(name: String): String = "tmux attach -t '" + name.replace("'", "'\\''") + "'"

    /** true = [out] says the server has no tmux installed. */
    fun missing(out: String): Boolean = out.lineSequence().any { it.trimEnd('\r') == NO_TMUX }

    /**
     * 0.1.18 (review 4e): the probe is one exec channel per connect; this keeps it to what's useful. A server without
     * tmux is never asked again this run; a host probed in the last [REUSE_MS] (splits, duplicated / restored tabs of
     * the same host) reuses that answer. Thread-safe; [now] injectable for tests.
     */
    class ProbeCache(private val now: () -> Long = System::currentTimeMillis) {
        private class Entry(val at: Long, val list: List<Session>)
        private val noTmux = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        private val recent = java.util.concurrent.ConcurrentHashMap<String, Entry>()

        /** The answer to use without probing, or null = probe. */
        fun cached(hostKey: String): List<Session>? {
            if (hostKey in noTmux) return emptyList()
            val e = recent[hostKey] ?: return null
            return if (now() - e.at <= REUSE_MS) e.list else null
        }

        fun record(hostKey: String, out: String?, list: List<Session>) {
            if (out != null && missing(out)) noTmux += hostKey else if (out != null) recent[hostKey] = Entry(now(), list)
        }

        fun clear() { noTmux.clear(); recent.clear() }
    }

    const val REUSE_MS = 60_000L
    /** The probe waits this long after the shell is attached (it never competes with the login's own output). */
    const val DELAY_MS = 1_200L

    /** The cache key for a host: `user@host:port`, lowercase. */
    fun hostKey(user: String, hostname: String, port: Int) = "${user}@${hostname.lowercase()}:$port"

    /** Detached sessions first (those are the ones worth attaching), then by name. */
    fun order(list: List<Session>): List<Session> = list.sortedWith(compareBy({ it.attached > 0 }, { it.name.lowercase() }))
}
