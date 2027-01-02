package com.lulabs.consolu.desktop.term

/**
 * 1.22.0: "Tell me when text shows". The pane watches its output for one piece of text (a log line such as
 * "Server started", "BUILD SUCCESSFUL" or "Connection refused") and says so once, the first time it arrives, then stops
 * watching. It reads the output as the server sends it, with colour and other escape sequences taken out, so text a
 * program coloured still matches; case doesn't matter. A match counts as soon as the text is complete on its line (a
 * prompt such as "Password:" that ends without a line break counts too).
 *
 * The line being typed at the prompt isn't output (1.23.0, review S1): while it's open (from the first key until Enter
 * and the first line break the output prints after it), a match doesn't count when what was typed holds the text, or
 * when the line was edited with keys that make the shell redraw it (↑ history, Tab completion, arrows, Ctrl+R …), since
 * the shell can then put the text on screen without it ever being typed. Commands sent for the user (snippets, Type into
 * all tabs, Start in) are recorded the same way, and each sent line stays held back until its own echo has shown. Pure and synchronized: [feed] runs on the reader thread, the rest on the UI
 * thread (TextWatchTest).
 */
class TextWatch {
    /** What's being watched for, as the user wrote it; null = nothing. */
    @Volatile var needle: String? = null
        private set
    /** 1.23.0: which watch this is (a new one each [watch]), so a hit can't clear a newer watch (review N1). */
    @Volatile var id: Long = 0
        private set
    private var lower: String = ""

    /** A text that showed, and which watch ([id]) it answers. */
    class Hit(val text: String, val id: Long)

    private enum class S { TEXT, ESC, ESC_ONE, CSI, OSC, OSC_ESC, STR, STR_ESC }
    private var s = S.TEXT
    /** Characters inside the current escape sequence: one that never ends (garbled output) gives up after a while. */
    private var seq = 0
    private val line = StringBuilder()
    private var cr = false

    /** One line typed and sent with Enter, not yet past its echo: what was typed, and whether it was edited. */
    private class Sent(val text: String, val edited: Boolean)
    /**
     * The output line so far as a whole, for spotting the echo of a sent line: unlike [line], a bare carriage return
     * doesn't start it over (a shell may redraw a long command line with one).
     */
    private val whole = StringBuilder()
    /** Output lines ended, and when, since the first line in [sent] became the first (the safety valve). */
    private var headLines = 0
    private var headSince = 0L
    /** The clock for the safety valve (ms); tests move it. */
    internal var now: () -> Long = System::currentTimeMillis
    /** The line being typed now (lowercased). */
    private val cur = StringBuilder()
    private var curOpen = false
    private var curEdited = false
    /**
     * Lines sent with Enter whose echo hasn't ended yet. The first one goes when an output line ends that holds what was
     * typed (its echo), or, for an edited line, any output line that isn't blank. An earlier line of a snippet can print
     * output first (readline holds typed-ahead lines back until the command before them ends), so not every line break
     * is an echo. A safety valve drops it after [HEAD_LINES] output lines or [HEAD_MS] anyway, so an echo missed (a
     * shell that doesn't echo, a wrapped line) can't hold matches back for good.
     */
    private val sent = ArrayDeque<Sent>()
    /** Inside a key's escape sequence (arrows, Alt+key …): 1 after ESC, 2 in ESC [ …, 3 one more char (ESC O x). */
    private var keyEsc = 0
    private var lastCr = false

    /** Starts watching for [text] (cleaned by [clean]); returns what is watched for, or null when [text] is empty. */
    @Synchronized fun watch(text: String): String? {
        val t = clean(text) ?: return null
        needle = t; lower = low(t); id++
        return t
    }

    @Synchronized fun stop() { needle = null; lower = "" }

    /** A new shell on this pane (connect, reconnect): whatever was half a line or half a sequence is dropped. */
    @Synchronized fun reset() {
        s = S.TEXT; seq = 0; line.setLength(0); whole.setLength(0); cr = false
        clearInput(); keyEsc = 0; lastCr = false
    }

    /** 1.23.0: the typed line is open (a key since the last Enter, or a sent line whose echo hasn't ended). Tests. */
    val inputOpen: Boolean @Synchronized get() = curOpen || sent.isNotEmpty()

    private fun clearInput() { cur.setLength(0); curOpen = false; curEdited = false; sent.clear() }

    /**
     * What goes to the shell as input (keys, pastes, snippets, Type into all tabs), as sent, so the shell's echo of it
     * isn't taken for output. [fullScreen] = a full-screen program (vim, less) has the screen: its keys don't edit a
     * shell line, so arrows and Tab there don't hold matches back.
     */
    @Synchronized fun typed(text: String, fullScreen: Boolean = false) {
        for (c in text) {
            val wasCr = lastCr
            lastCr = c == '\r'
            when (keyEsc) {
                1 -> { keyEsc = when (c) { '[' -> 2; 'O' -> 3; else -> 0 }; continue }
                2 -> { if (c in '\u0040'..'\u007e') keyEsc = 0; continue }
                3 -> { keyEsc = 0; continue }
            }
            when {
                c == '\n' && wasCr -> {}
                c == '\r' || c == '\n' -> {
                    if (sent.size >= MAX_SENT) { sent.removeFirst(); newHead() }
                    if (sent.isEmpty()) newHead()
                    sent.addLast(Sent(cur.toString().trim(), curEdited))
                    cur.setLength(0); curOpen = false; curEdited = false
                }
                c == '\b' || c == '\u007f' -> { curOpen = true; if (cur.isNotEmpty()) cur.setLength(cur.length - 1) }
                c == '\u0003' -> clearInput() // Ctrl+C: the line and what was running are gone
                c == '\u0015' -> { cur.setLength(0); curOpen = false; curEdited = false } // Ctrl+U: an empty line
                c == '\u001b' -> { keyEsc = 1; curOpen = true; if (!fullScreen) curEdited = true }
                // Tab (completion), Ctrl+R (history search), Ctrl+A / E / K / W / Y … change the line on screen
                c.isISOControl() -> { curOpen = true; if (!fullScreen) curEdited = true }
                else -> { curOpen = true; if (cur.length >= CAP) cur.delete(0, CAP / 2); cur.append(c.lowercaseChar()) }
            }
        }
    }

    fun feed(text: String): String? { val a = text.toCharArray(); return feed(a, 0, a.size) }

    /** Output from the server; returns the watched text the moment it shows (once: watching stops then), else null. */
    fun feed(chars: CharArray, off: Int, len: Int): String? = feedHit(chars, off, len)?.text

    /** [feed], with which watch the text answers. */
    @Synchronized fun feedHit(chars: CharArray, off: Int, len: Int): Hit? {
        var hit: Hit? = null
        for (i in off until off + len) {
            val c = chars[i]
            if (s != S.TEXT) {
                // CAN / SUB cancel a sequence; one that runs on and on (garbled output) is given up on, so a stray byte
                // can't stop the watch for good (1.23.0: a string such as an OSC 52 clipboard copy may be long, a CSI not)
                val max = if (s == S.OSC || s == S.OSC_ESC || s == S.STR || s == S.STR_ESC) STR_MAX else CSI_MAX
                if (c == '\u0018' || c == '\u001a') { s = S.TEXT; seq = 0; continue }
                // the char past the cap is read as text again (review N6)
                if (++seq > max) { s = S.TEXT; seq = 0 }
            }
            when (s) {
                // 8-bit C1 controls (U+0080..U+009F) in UTF-8 output are almost always mis-decoded text (cp1252), and
                // the terminal prints them as text, so they aren't sequence starts here either. The one it does act on
                // is U+009D (OSC): it reads a title from there, so that's skipped the same way.
                S.TEXT -> when (c) {
                    '\u001b' -> { s = S.ESC; seq = 0 }
                    '\u009d' -> { s = S.OSC; seq = 0 }
                    else -> if (text(c) && hit == null) hit = check()
                }
                S.ESC -> s = escNext(c)
                S.ESC_ONE -> s = S.TEXT
                S.CSI -> if (c in '\u0040'..'\u007e') s = S.TEXT else if (c == '\u001b') s = S.ESC
                S.OSC -> when (c) { '\u0007', '\u009c' -> s = S.TEXT; '\u001b' -> s = S.OSC_ESC }
                // 1.23.0 (review N3): an ESC that doesn't end the string starts a sequence of its own (an OSC left
                // open, then colour), so the char after it is read as the one after ESC
                S.OSC_ESC -> s = when (c) { '\\' -> S.TEXT; ']' -> S.OSC; else -> { seq = 0; escNext(c) } }
                S.STR -> when (c) { '\u009c' -> s = S.TEXT; '\u001b' -> s = S.STR_ESC }
                // ESC ESC inside a string is tmux's passthrough (an escaped ESC): still the string
                S.STR_ESC -> s = when (c) { '\\' -> S.TEXT; '\u001b' -> S.STR; else -> { seq = 0; escNext(c) } }
            }
        }
        return hit
    }

    /** The state after ESC and [c]. */
    private fun escNext(c: Char): S = when (c) {
        '[' -> S.CSI
        ']' -> S.OSC
        // DCS, SOS, PM, APC; 1.23.0 (review N4): GNU screen's title (ESC k title ESC \) too
        'P', 'X', '^', '_', 'k' -> S.STR
        '(', ')', '*', '+', '-', '.', '/', '#', '%', ' ' -> S.ESC_ONE
        '\u001b' -> S.ESC
        else -> S.TEXT
    }

    /** One printed character; true when it was added to the line (worth a [check]). */
    private fun text(c: Char): Boolean {
        when {
            c == '\n' -> {
                cr = false; line.setLength(0)
                lineEnded()
                whole.setLength(0)
                return false
            }
            c == '\r' -> { cr = true; return false }
            c == '\b' -> {
                if (line.isNotEmpty()) line.setLength(line.length - 1)
                if (whole.isNotEmpty()) whole.setLength(whole.length - 1)
                return false
            }
            c == '\t' -> {}
            c.isISOControl() -> return false
        }
        // a line redrawn with a bare carriage return (a progress bar) starts over
        if (cr) { cr = false; line.setLength(0) }
        if (line.length >= CAP) line.delete(0, CAP / 2)
        if (whole.length >= CAP) whole.delete(0, CAP / 2)
        val l = if (c == '\t') ' ' else c.lowercaseChar()
        line.append(l); whole.append(l)
        return true
    }

    /** The first sent line became the first. */
    private fun newHead() { headLines = 0; headSince = now() }

    /**
     * An output line ended ([whole]): the first sent line goes when this was its echo, or when it waited too long. The
     * echo of a later sent line means the ones before it are past too (an echo the shell redrew beyond recognition).
     */
    private fun lineEnded() {
        if (sent.isEmpty()) return
        val head = sent.first()
        headLines++
        var upTo = if (if (head.edited) whole.isNotBlank() else whole.indexOf(head.text) >= 0) 0 else -1
        if (upTo < 0) for (k in 1 until sent.size) {
            val x = sent[k]
            if (!x.edited && x.text.isNotEmpty() && whole.indexOf(x.text) >= 0) { upTo = k; break }
        }
        if (upTo < 0 && headLines >= HEAD_LINES) upTo = 0
        if (upTo >= 0) { repeat(upTo + 1) { sent.removeFirst() }; newHead() } else expire()
    }

    /** The safety valve on time: a first sent line older than [HEAD_MS] goes (one at a time). */
    private fun expire() {
        if (sent.isNotEmpty() && now() - headSince >= HEAD_MS) { sent.removeFirst(); newHead() }
    }

    private fun check(): Hit? {
        val n = needle ?: return null
        if (lower.isEmpty() || line.length < lower.length || line[line.length - 1] != lower[lower.length - 1]) return null
        if (!endsWithLower()) return null
        expire()
        // the typed line (and its echo) isn't output
        if (curOpen && (curEdited || cur.indexOf(lower) >= 0)) return null
        for (x in sent) if (x.edited || x.text.contains(lower)) return null
        needle = null; lower = ""
        return Hit(n, id)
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
        /** Longest OSC / DCS / APC string read as one (an OSC 52 clipboard copy can be tens of KB). */
        const val STR_MAX = 65_536
        /** Longest CSI (colour, cursor) read as one; real ones are a few chars. */
        const val CSI_MAX = 64
        /** Lines sent ahead of their echo that are remembered (a multi-line snippet). */
        private const val MAX_SENT = 32
        /** Safety valve: output lines, and ms, after which the first sent line goes even without its echo. */
        const val HEAD_LINES = 200
        const val HEAD_MS = 30_000L

        /** [text] as it's watched for: one line, trimmed, at most [MAX] characters; null when nothing is left. */
        fun clean(text: String): String? =
            text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                ?.filter { !it.isISOControl() || it == '\t' }?.replace('\t', ' ')?.take(MAX)?.trim()?.ifEmpty { null }

        private fun low(t: String) = buildString(t.length) { for (c in t) append(c.lowercaseChar()) }
    }
}
