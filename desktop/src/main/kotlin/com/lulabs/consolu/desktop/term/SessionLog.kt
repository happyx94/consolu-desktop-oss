package com.lulabs.consolu.desktop.term

import com.jediterm.terminal.TtyConnector
import java.io.File
import java.io.OutputStreamWriter
import java.io.Writer

/**
 * 0.1.19: "Log to file…" (tab menu). Everything the session prints from then on goes to a plain text file: escape
 * sequences (colours, cursor moves, titles, OSC / DCS strings) are stripped and carriage-return / backspace / erase-line
 * redraws are applied per line, so a progress bar or a prompt edited with arrow keys ends up as the text you saw, not as
 * control noise. Full-screen programs (vim, htop) come out as whatever text they drew; that's expected of a plain log.
 */
class AnsiStripper(
    private val stamp: (() -> String)? = null,
    /** 1.24.0: a millisecond clock for the idle rule below (tests pass their own). */
    private val ticks: () -> Long = { System.nanoTime() / 1_000_000 },
    private val out: (String) -> Unit,
) {
    private val line = StringBuilder()
    /**
     * 1.24.0: the time the line being built started ([stamp], when the log adds times): taken at its first character, so
     * a line that arrives in pieces, or a progress bar redrawn over a minute, carries when it began.
     */
    private var lineStamp: String? = null
    /**
     * 1.24.0 (review S1): when the last character came, so a line that sat still for [IDLE_MS] and then grows at its end
     * takes a new time: a shell prompt that waited an hour stamps the command with when it was typed, not when the
     * prompt appeared. A progress bar redraws from the start of its line, so it keeps the time it began.
     */
    private var lastAt = 0L
    private var col = 0
    // 0 text, 1 ESC, 2 CSI, 3 string (OSC / DCS / APC / PM / SOS) until BEL or ST, 4 ESC inside a string, 5 one more char (ESC ( B …)
    private var st = 0
    private val params = StringBuilder()
    /** 1.23.0: characters inside the current sequence; garbled output that never ends one is given up on. */
    private var seq = 0

    fun feed(buf: CharArray, off: Int, len: Int) { for (i in off until off + len) step(buf[i]) }
    fun feed(s: String) { for (c in s) step(c) }

    companion object { const val IDLE_MS = 2_000L }

    /** Writes the unfinished last line too (on stop). */
    fun flushLine() { if (line.isNotEmpty()) { out(stamped(line.toString().trimEnd())); line.setLength(0); col = 0; lineStamp = null } }

    private fun stamped(text: String): String {
        val st = stamp ?: return text
        return ((lineStamp ?: st()) + text).trimEnd()
    }

    private fun put(c: Char) {
        if (stamp != null) {
            val now = ticks()
            if (lineStamp == null || (col >= line.length && line.isNotEmpty() && now - lastAt >= IDLE_MS)) lineStamp = stamp.invoke()
            lastAt = now
        }
        if (col < line.length) line.setCharAt(col, c) else { while (line.length < col) line.append(' '); line.append(c) }
        col++
    }

    private fun step(c: Char) {
        if (st != 0) {
            // 1.23.0: CAN / SUB cancel a sequence, and one that runs on (a stray byte in text) stops being one, so the
            // log doesn't go quiet for the rest of the session
            if (c == '\u0018' || c == '\u001a') { st = 0; seq = 0; return }
            // the char past the cap is read as text again (review N6)
            if (++seq > (if (st == 3 || st == 4) TextWatch.STR_MAX else TextWatch.CSI_MAX)) { st = 0; seq = 0 }
        } else seq = 0
        when (st) {
            0 -> when {
                c == '\u001b' -> st = 1
                // 1.23.0: of the 8-bit C1 controls (mostly mis-decoded cp1252 text) the terminal acts only on U+009D (OSC)
                c == '\u009d' -> st = 3
                c == '\n' -> { out(stamped(line.toString().trimEnd()) + "\n"); line.setLength(0); col = 0; lineStamp = null }
                c == '\r' -> col = 0
                c == '\b' -> if (col > 0) col--
                c == '\t' -> { val next = (col / 8 + 1) * 8; while (col < next) put(' ') }
                c < ' ' || c == '\u007f' || c in '\u0080'..'\u009f' -> { }
                else -> put(c)
            }
            1 -> st = when (c) {
                '[' -> { params.setLength(0); 2 }
                ']', 'P', '_', '^', 'X' -> 3
                '(', ')', '*', '+', '-', '.', '/', '#', '%', ' ' -> 5
                else -> 0
            }
            2 -> when {
                c in '\u0040'..'\u007e' -> { csi(c); st = 0 }
                c == '\u001b' -> st = 1
                params.length < 32 -> params.append(c)
            }
            3 -> when (c) { '\u0007', '\u009c' -> st = 0; '\u001b' -> st = 4 }
            4 -> st = if (c == '\\') 0 else 3
            5 -> st = 0
        }
    }

    /** The CSI finals that change the line's text: erase in line (K), cursor left / right / column (D C G). */
    private fun csi(f: Char) {
        val p = params.toString()
        if (p.startsWith("?") || p.startsWith(">")) return
        val n = p.split(';').firstOrNull()?.toIntOrNull()
        when (f) {
            'K' -> when (n ?: 0) { 0 -> if (col < line.length) line.setLength(col); 1 -> for (i in 0 until minOf(col + 1, line.length)) line.setCharAt(i, ' '); 2 -> line.setLength(0) }
            'D' -> col = maxOf(0, col - maxOf(1, n ?: 1))
            'C' -> col += maxOf(1, n ?: 1)
            'G' -> col = maxOf(0, (n ?: 1) - 1)
            'P' -> { val k = maxOf(1, n ?: 1); if (col < line.length) line.delete(col, minOf(line.length, col + k)) }
            'J' -> if ((n ?: 0) >= 2) { line.setLength(0); col = 0 }
        }
    }
}

object SessionLogs {
    /** 1.2.0 Save output: the terminal's text with the empty rows below the prompt left out, Windows line ends by default. */
    fun outputText(screen: String, nl: String = System.lineSeparator()): String {
        val rows = screen.lines().map { it.trimEnd() }.dropLastWhile { it.isEmpty() }
        return if (rows.isEmpty()) "" else rows.joinToString(nl) + nl
    }

    /** "web-1 2026-12-28 0315.log": the tab's title (made safe for Windows) and when logging started. */
    fun fileName(title: String, at: java.time.LocalDateTime): String {
        val safe = title.map { if (it in "\\/:*?\"<>|" || it < ' ') '_' else it }.joinToString("").trim().trimEnd('.').ifEmpty { "session" }.take(60)
        return safe + " " + at.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm")) + ".log"
    }

    /** 1.24.0: the time put before each line when the log adds times: "[2027-01-02 09:41:07] " (the PC's local time). */
    fun stamp(at: java.time.LocalDateTime): String = "[" + at.format(STAMP) + "] "
    private val STAMP = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
}

/**
 * An open log file: UTF-8 text, written on the emulator's reader thread and flushed after every chunk it reads, so the
 * end of a quiet session is on disk at once (a crash or a look at the file mid-session misses nothing but the unfinished
 * last line).
 */
class SessionLog internal constructor(
    val file: File, out: java.io.OutputStream,
    /** 1.24.0: when set, each line starts with the time it began ([SessionLogs.stamp]; Settings → Terminal). */
    private val clock: (() -> java.time.LocalDateTime)? = null,
    private val onFail: ((Exception) -> Unit)? = null,
) {
    /** [onFail] runs once, on the thread that hit the error, when a write fails (disk full, drive gone): logging stops. */
    /** [append] = add to an existing file; off = replace it (the Save dialog already asked "Replace?"). */
    constructor(file: File, append: Boolean = false, clock: (() -> java.time.LocalDateTime)? = null, onFail: ((Exception) -> Unit)? = null) :
        this(file, java.io.FileOutputStream(file, append), clock, onFail)

    private val w: Writer = OutputStreamWriter(out, Charsets.UTF_8).buffered(16 * 1024)
    private val strip = AnsiStripper(clock?.let { c -> { SessionLogs.stamp(c()) } }) { s -> w.write(s.replace("\n", System.lineSeparator())) }
    /** Whether this log puts the time before each line. */
    val timed: Boolean get() = clock != null
    @Volatile var failed = false
        private set
    @Volatile var closed = false
        private set

    @Synchronized fun write(buf: CharArray, off: Int, len: Int) {
        if (closed || failed) return
        try {
            strip.feed(buf, off, len)
            w.flush()
        } catch (e: Exception) { fail(e) }
    }

    @Synchronized fun close() {
        if (closed) return
        closed = true
        try { strip.flushLine(); w.flush(); w.close() } catch (e: Exception) { fail(e) }
    }

    private fun fail(e: Exception) {
        if (failed) return
        failed = true
        try { w.close() } catch (_: Exception) { }
        try { onFail?.invoke(e) } catch (_: Throwable) { }
    }
}

/** [c] with everything it reads also given to the current log, if any ([log] is read for each chunk). */
class LogTap(val c: TtyConnector, private val log: () -> SessionLog?) : TtyConnector by c {
    override fun read(buf: CharArray, offset: Int, length: Int): Int {
        val n = c.read(buf, offset, length)
        if (n > 0) log()?.let { try { it.write(buf, offset, n) } catch (_: Throwable) { } }
        return n
    }
    // a Java default method: `by c` would not forward it (see ReconnectBreak.Prefixed)
    override fun resize(termSize: com.jediterm.core.util.TermSize) = c.resize(termSize)
}

/**
 * 0.1.20: the thread that opens and closes log files (one, in order). Opening a file on a slow / network drive or
 * closing one while the reader thread's write is stuck used to block the UI thread.
 */
object LogIo {
    private val ex = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "consolu-log-io").apply { isDaemon = true } }
    fun run(r: () -> Unit) { try { ex.execute { try { r() } catch (_: Throwable) { } } } catch (_: java.util.concurrent.RejectedExecutionException) { } }
    /** Waits until everything queued so far has run (tests). */
    fun drain(timeoutMs: Long = 5_000): Boolean {
        val l = java.util.concurrent.CountDownLatch(1)
        run { l.countDown() }
        return l.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
    }
}
