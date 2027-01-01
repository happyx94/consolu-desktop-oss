package com.lulabs.consolu.desktop.term

/**
 * 1.22.0: "Tell me when text shows". The pane watches its output for one piece of text (a log line such as
 * "Server started", "BUILD SUCCESSFUL" or "Connection refused") and says so once, the first time it arrives, then stops
 * watching. It reads the output as the server sends it, with colour and other escape sequences taken out, so text a
 * program coloured still matches; case doesn't matter. A match counts as soon as the text is complete on its line (a
 * prompt such as "Password:" that ends without a line break counts too).
 *
 * A line holding what the user just typed (the shell's echo of `grep started`) doesn't count: the text has to come
 * from the output. Pure and synchronized: [feed] runs on the reader thread, the rest on the UI thread (TextWatchTest).
 */
class TextWatch {
    /** What's being watched for, as the user wrote it; null = nothing. */
    @Volatile var needle: String? = null
        private set
    private var lower: String = ""

    private enum class S { TEXT, ESC, ESC_ONE, CSI, OSC, OSC_ESC, STR, STR_ESC }
    private var s = S.TEXT
    /** Characters inside the current escape sequence: one that never ends (garbled output) gives up after [SEQ_MAX]. */
    private var seq = 0
    private val line = StringBuilder()
    private var cr = false
    private val typed = StringBuilder()
    /** Enter was typed: the typed line is cleared at the next line break of the output (after its echo). */
    private var entered = false

    /** Starts watching for [text] (cleaned by [clean]); returns what is watched for, or null when [text] is empty. */
    @Synchronized fun watch(text: String): String? {
        val t = clean(text) ?: return null
        needle = t; lower = low(t)
        return t
    }

    @Synchronized fun stop() { needle = null; lower = "" }

    /** A new shell on this pane (connect, reconnect): whatever was half a line or half a sequence is dropped. */
    @Synchronized fun reset() { s = S.TEXT; seq = 0; line.setLength(0); cr = false; typed.setLength(0); entered = false }

    /** What the user typed into the shell (as sent), so the echo of a typed line isn't taken for output. */
    @Synchronized fun typed(text: String) {
        for (c in text) when {
            c == '\r' || c == '\n' -> entered = true
            c == '\b' || c == '\u007f' -> if (typed.isNotEmpty()) typed.setLength(typed.length - 1)
            c == '\u0003' || c == '\u0015' -> { typed.setLength(0); entered = false } // Ctrl+C, Ctrl+U
            c.isISOControl() -> {}
            else -> { if (typed.length >= CAP) typed.delete(0, CAP / 2); typed.append(c.lowercaseChar()) }
        }
    }

    fun feed(text: String): String? { val a = text.toCharArray(); return feed(a, 0, a.size) }

    /** Output from the server; returns the watched text the moment it shows (once: watching stops then), else null. */
    @Synchronized fun feed(chars: CharArray, off: Int, len: Int): String? {
        var hit: String? = null
        for (i in off until off + len) {
            val c = chars[i]
            if (s != S.TEXT) {
                // CAN / SUB cancel a sequence; one that runs on and on (garbled output) is given up on, so a stray byte
                // can't stop the watch for good
                if (c == '\u0018' || c == '\u001a' || ++seq > SEQ_MAX) { s = S.TEXT; seq = 0; continue }
            }
            when (s) {
                // 8-bit C1 controls (U+0080..U+009F) aren't read as sequence starts: in UTF-8 output they're almost
                // always mis-decoded text (cp1252), and the terminal itself doesn't treat them as controls either
                S.TEXT -> when (c) {
                    '\u001b' -> { s = S.ESC; seq = 0 }
                    else -> if (text(c) && hit == null) hit = check()
                }
                S.ESC -> s = when (c) {
                    '[' -> S.CSI
                    ']' -> S.OSC
                    'P', 'X', '^', '_' -> S.STR
                    '(', ')', '*', '+', '-', '.', '/', '#', '%', ' ' -> S.ESC_ONE
                    '\u001b' -> S.ESC
                    else -> S.TEXT
                }
                S.ESC_ONE -> s = S.TEXT
                S.CSI -> if (c in '\u0040'..'\u007e') s = S.TEXT else if (c == '\u001b') s = S.ESC
                S.OSC -> when (c) { '\u0007', '\u009c' -> s = S.TEXT; '\u001b' -> s = S.OSC_ESC }
                S.OSC_ESC -> s = if (c == '\\') S.TEXT else if (c == ']') S.OSC else S.TEXT
                S.STR -> when (c) { '\u009c' -> s = S.TEXT; '\u001b' -> s = S.STR_ESC }
                S.STR_ESC -> s = if (c == '\\') S.TEXT else S.STR
            }
        }
        return hit
    }

    /** One printed character; true when it was added to the line (worth a [check]). */
    private fun text(c: Char): Boolean {
        when {
            c == '\n' -> {
                cr = false; line.setLength(0)
                if (entered) { entered = false; typed.setLength(0) }
                return false
            }
            c == '\r' -> { cr = true; return false }
            c == '\b' -> { if (line.isNotEmpty()) line.setLength(line.length - 1); return false }
            c == '\t' -> {}
            c.isISOControl() -> return false
        }
        // a line redrawn with a bare carriage return (a progress bar) starts over
        if (cr) { cr = false; line.setLength(0) }
        if (line.length >= CAP) line.delete(0, CAP / 2)
        line.append(if (c == '\t') ' ' else c.lowercaseChar())
        return true
    }

    private fun check(): String? {
        val n = needle ?: return null
        if (lower.isEmpty() || line.length < lower.length || line[line.length - 1] != lower[lower.length - 1]) return null
        if (!endsWithLower()) return null
        // the shell's echo of what was just typed isn't output
        if (typed.indexOf(lower) >= 0) return null
        needle = null; lower = ""
        return n
    }

    private fun endsWithLower(): Boolean {
        val start = line.length - lower.length
        for (k in lower.indices) if (line[start + k] != lower[k]) return false
        return true
    }

    companion object {
        /** Longest text that can be watched for. */
        const val MAX = 200
        private const val CAP = 4096
        private const val SEQ_MAX = 4096

        /** [text] as it's watched for: one line, trimmed, at most [MAX] characters; null when nothing is left. */
        fun clean(text: String): String? =
            text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                ?.filter { !it.isISOControl() || it == '\t' }?.replace('\t', ' ')?.take(MAX)?.trim()?.ifEmpty { null }

        private fun low(t: String) = buildString(t.length) { for (c in t) append(c.lowercaseChar()) }
    }
}
