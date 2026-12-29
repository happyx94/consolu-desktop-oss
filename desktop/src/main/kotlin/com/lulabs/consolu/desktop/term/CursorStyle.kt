package com.lulabs.consolu.desktop.term

import com.jediterm.terminal.CursorShape
import com.jediterm.terminal.TtyConnector

/**
 * 0.1.19: the cursor style setting (Settings → Terminal → Cursor) and what programs ask for (DECSCUSR, `CSI Ps SP q`).
 *
 * JediTerm 3.76 turns both "reset" (`CSI 0 SP q`, `CSI SP q`) and "blinking block" (`CSI 1 SP q`) into the same
 * BLINK_BLOCK call, so a program that resets the cursor on exit (vim, fish, zsh vi-mode) left a blinking block behind
 * no matter what the user chose. We tell them apart ourselves: [DecscusrScanner] reads the same stream the emulator
 * reads (on the emulator thread, just before it parses those chars) and queues each request in order; the panel's
 * setCursorShape takes the next queued request ([CursorRequests.resolve]): a reset becomes the user's style (null =
 * the panel's default shape, see [CursorStyles.shapeFor]), an explicit style 1–6 stays what the program asked.
 */
object CursorStyles {
    /** The user's cursor (Settings) as JediTerm's shape: block / bar / underline, blinking or steady. */
    fun shapeFor(style: String, blink: Boolean): CursorShape = when (style) {
        TerminalPrefs.CURSOR_BAR -> if (blink) CursorShape.BLINK_VERTICAL_BAR else CursorShape.STEADY_VERTICAL_BAR
        TerminalPrefs.CURSOR_UNDERLINE -> if (blink) CursorShape.BLINK_UNDERLINE else CursorShape.STEADY_UNDERLINE
        else -> if (blink) CursorShape.BLINK_BLOCK else CursorShape.STEADY_BLOCK
    }

    /** The shape JediTerm passes for DECSCUSR [ps] (0 = reset … 6); null = it ignores that value. */
    fun jediShape(ps: Int): CursorShape? = when (ps) {
        0, 1 -> CursorShape.BLINK_BLOCK
        2 -> CursorShape.STEADY_BLOCK
        3 -> CursorShape.BLINK_UNDERLINE
        4 -> CursorShape.STEADY_UNDERLINE
        5 -> CursorShape.BLINK_VERTICAL_BAR
        6 -> CursorShape.STEADY_VERTICAL_BAR
        else -> null
    }
}

/**
 * The DECSCUSR requests seen in the stream, oldest first (thread-safe; at most [MAX] kept). Each is the Ps value
 * (0 = reset).
 */
class CursorRequests {
    private val q = ArrayDeque<Int>()

    @Synchronized fun add(ps: Int) {
        if (CursorStyles.jediShape(ps) == null) return
        if (q.size >= MAX) q.removeFirst()
        q.addLast(ps)
    }

    @Synchronized fun size(): Int = q.size

    /**
     * The shape to really use for JediTerm's setCursorShape([shape]): takes the queued request it belongs to (the
     * first whose shape matches; stale ones before it are dropped). A reset → null (the user's default); anything
     * else → [shape] unchanged (also when nothing matches: a shape set by some other route).
     */
    @Synchronized fun resolve(shape: CursorShape?): CursorShape? {
        if (shape == null) return null
        val i = q.indexOfFirst { CursorStyles.jediShape(it) == shape }
        if (i < 0) return shape
        repeat(i) { q.removeFirst() }
        val ps = q.removeFirst()
        return if (ps == 0) null else shape
    }

    companion object { const val MAX = 64 }
}

/**
 * Finds `ESC [ Ps SP q` (also with Ps empty) in chunks of terminal output, across chunk boundaries (pure state machine;
 * CursorStyleTest). Calls [onRequest] with Ps (0 when empty) for every complete sequence.
 */
class DecscusrScanner(private val onRequest: (Int) -> Unit) {
    // 0 = text, 1 = ESC seen, 2 = in CSI params (digits), 3 = params then SP
    private var st = 0
    private var ps = 0
    private var digits = 0

    fun feed(buf: CharArray, off: Int, len: Int) {
        for (i in off until off + len) step(buf[i])
    }

    fun feed(s: String) { for (c in s) step(c) }

    private fun step(c: Char) {
        when (st) {
            0 -> if (c == '\u001b') st = 1 else if (c == '\u009b') { st = 2; ps = 0; digits = 0 }
            1 -> if (c == '[') { st = 2; ps = 0; digits = 0 } else st = if (c == '\u001b') 1 else 0
            2 -> when {
                c in '0'..'9' -> { if (digits < 4) { ps = ps * 10 + (c - '0') }; digits++ }
                c == ' ' -> st = 3
                c == '\u001b' -> st = 1
                else -> st = 0
            }
            3 -> { st = if (c == '\u001b') 1 else 0; if (c == 'q') onRequest(if (digits > 4) -1 else ps) }
        }
    }
}

/** [c] with every DECSCUSR in its output queued into [requests] before the emulator sees it. */
class CursorWatch(val c: TtyConnector, private val requests: CursorRequests) : TtyConnector by c {
    private val scanner = DecscusrScanner { requests.add(it) }
    override fun read(buf: CharArray, offset: Int, length: Int): Int {
        val n = c.read(buf, offset, length)
        if (n > 0) try { scanner.feed(buf, offset, n) } catch (_: Throwable) { }
        return n
    }
    // a Java default method: `by c` would not forward it (see ReconnectBreak.Prefixed)
    override fun resize(termSize: com.jediterm.core.util.TermSize) = c.resize(termSize)
}
