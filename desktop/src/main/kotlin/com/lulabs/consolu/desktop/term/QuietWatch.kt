package com.lulabs.consolu.desktop.term

/**
 * 1.25.0: "Tell me when it goes quiet". The pane waits for its output to stop: once output has moved since the user
 * asked, and then nothing new has come for [quietMs], it says so once and stops waiting. For a build, an install or a
 * copy that prints as it goes, where the "done" line isn't known in advance (so [TextWatch] can't help) or where
 * Consolu can't see a command finish (no shell marks, inside tmux or a nested ssh).
 *
 * "Moved" means a new line or a line redrawn from its start: a line feed or a carriage return outside escape
 * sequences. A progress bar redrawn with a carriage return counts, so a long download isn't quiet. A status bar that
 * redraws itself by moving the cursor (tmux's clock in an empty pane: `ESC [ 30 d` and the text) doesn't. Once the
 * pane is full, tmux steps from the last pane row down to the status row with CR LF instead, right after hiding the
 * cursor (`ESC [ ? 25 l`, colours, CR LF, the status text; recorded with tmux 3.4): a line break that follows a
 * cursor hide with only colours or other line breaks in between is that step, not output, so it doesn't count either.
 * Letters echoed as the user types don't either; the Enter that runs a command does (its echo starts a new line).
 *
 * [feed] runs on the reader thread, [due] on the UI thread (QuietWatchTest).
 */
class QuietWatch {
    /** Waiting for the output to go quiet. */
    @Volatile var armed: Boolean = false
        private set
    /** Which wait this is (a new one each [arm]), so a late answer can't end a newer one. */
    @Volatile var id: Long = 0
        private set
    /** The output has moved since [arm] (or since the last [reset]). */
    @Volatile var moved: Boolean = false
        private set
    /** How long the output has to stay still (ms). */
    @Volatile var quietMs: Long = QUIET_MS
        private set
    private var last = 0L
    /** The clock (ms); tests move it. */
    internal var now: () -> Long = System::currentTimeMillis

    private enum class S { TEXT, ESC, ESC_ONE, CSI, STR, STR_ESC }
    private var s = S.TEXT
    private var seq = 0
    /** The CSI being read (its parameters and final byte, first few only). */
    private val csi = StringBuilder()
    /** Right after a cursor hide, with only colours (SGR) or line breaks since: tmux's step to its status row. */
    private var hideLead = false
    /** The string being read is an OSC (BEL ends it, as in [TextWatch]); DCS, APC, PM and SOS end only at ST. */
    private var osc = false

    /** Starts waiting (a new wait replaces the old one); returns its [id]. */
    @Synchronized fun arm(ms: Long = QUIET_MS): Long {
        armed = true; moved = false; quietMs = ms.coerceAtLeast(1_000L); last = now()
        // output read while nothing was armed wasn't parsed: start clean
        s = S.TEXT; seq = 0; hideLead = false
        return ++id
    }

    @Synchronized fun stop() { armed = false; moved = false }

    /** A new shell on this pane (connect, reconnect): what came before doesn't count; wait for the output to move again. */
    @Synchronized fun reset() { s = S.TEXT; seq = 0; hideLead = false; moved = false; last = now() }

    /** The tab isn't connected: a dropped connection is silent, not quiet, so the clock starts over. */
    @Synchronized fun hold() { last = now() }

    fun feed(text: String) { val a = text.toCharArray(); feed(a, 0, a.size) }

    /** Output from the server. */
    @Synchronized fun feed(chars: CharArray, off: Int, len: Int) {
        if (!armed) return
        var hit = false
        for (i in off until off + len) {
            val c = chars[i]
            if (s != S.TEXT) {
                // CAN / SUB cancel a sequence; one that runs on (garbled output) is given up on
                if (c == '\u0018' || c == '\u001a') { s = S.TEXT; seq = 0; hideLead = false; continue }
                val max = if (s == S.STR || s == S.STR_ESC) TextWatch.STR_MAX else TextWatch.CSI_MAX
                if (++seq > max) { s = S.TEXT; seq = 0; hideLead = false }
            }
            when (s) {
                S.TEXT -> when (c) {
                    '\u001b' -> { s = S.ESC; seq = 0 }
                    '\u009d' -> { s = S.STR; seq = 0; osc = true; hideLead = false }
                    '\n', '\r' -> if (!hideLead) hit = true
                    else -> if (c >= ' ') hideLead = false
                }
                S.ESC -> s = escNext(c)
                S.ESC_ONE -> s = S.TEXT
                S.CSI -> if (c in '\u0040'..'\u007e') { csi.append(c); s = S.TEXT; csiDone() }
                    else if (c == '\u001b') { s = S.ESC; seq = 0 } else if (csi.length < 24) csi.append(c)
                S.STR -> when (c) { '\u009c' -> s = S.TEXT; '\u0007' -> if (osc) s = S.TEXT; '\u001b' -> s = S.STR_ESC }
                // an ESC that doesn't end the string starts a sequence of its own (an OSC left open, then colour); ESC ESC is
                // tmux's passthrough (still the string)
                S.STR_ESC -> s = when (c) { '\\' -> S.TEXT; '\u001b' -> S.STR; else -> { seq = 0; escNext(c) } }
            }
        }
        if (hit) { moved = true; last = now() }
    }

    /** A CSI ended: a cursor hide starts [hideLead], colours keep it, anything else (a cursor move, a clear) ends it. */
    private fun csiDone() {
        val c = csi.toString()
        hideLead = c == "?25l" || (hideLead && c.endsWith('m'))
    }

    /** The state after ESC and [c]. */
    private fun escNext(c: Char): S {
        if (c != '[' && c != '\u001b') hideLead = false
        return when (c) {
            '[' -> { csi.setLength(0); S.CSI }
            ']' -> { osc = true; S.STR }
            'P', 'X', '^', '_', 'k' -> { osc = false; S.STR }
            // a character set or line size: one more byte (ESC ( B)
            '(', ')', '*', '+', '-', '.', '/', '#', '%', ' ' -> S.ESC_ONE
            '\u001b' -> S.ESC
            else -> S.TEXT
        }
    }

    /** Waiting, but the output hasn't moved yet since [arm]. */
    val waitingForOutput: Boolean get() = armed && !moved

    /** How long the output has been still (ms), while it's waited on and has moved; else null. Tests. */
    val stillFor: Long? @Synchronized get() = if (armed && moved) now() - last else null

    /**
     * Called about once a second on the UI thread: the [id] of the wait whose output has now been still for [quietMs]
     * after moving; it stops then (once). Null otherwise.
     */
    @Synchronized fun due(): Long? {
        if (!armed || !moved || now() - last < quietMs) return null
        armed = false; moved = false
        return id
    }

    companion object {
        /** How long the output has to stay still: long enough for a compile step or a slow mirror, short enough to act on. */
        const val QUIET_MS = 30_000L
        /** [QUIET_MS] in whole seconds, for the strings. */
        val QUIET_SECONDS: Int get() = (QUIET_MS / 1000).toInt()
    }
}
