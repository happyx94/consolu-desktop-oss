package com.lulabs.consolu.desktop.term

import com.jediterm.core.util.TermSize
import com.jediterm.terminal.TtyConnector
import com.lulabs.consolu.term.TerminalExit
import com.lulabs.consolu.term.TerminalTransport
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * JediTerm's TtyConnector over one SSH shell channel ([TerminalTransport] from SessionRegistry.onShellReady).
 * UTF-8 decoding keeps split multi-byte sequences across reads (InputStreamReader holds the partial bytes);
 * a resize becomes the SSH "window-change" request via [TerminalTransport.resize].
 */
class SshTtyConnector(
    private val transport: TerminalTransport,
    private val name: String,
    /** 1.3.0: text a remote program copied with OSC 52 ([Osc52Filter]); null = such sequences are still taken out, nothing copied. */
    onRemoteCopy: ((String) -> Unit)? = null,
    /** Called once when the channel ends (exit status, drop, or our close). */
    private val onExit: (TerminalExit) -> Unit = {},
) : TtyConnector {
    private val reader = InputStreamReader(transport.input, StandardCharsets.UTF_8)
    private val out = transport.output
    private val closed = AtomicBoolean(false)
    private val ended = CountDownLatch(1)
    @Volatile var exit: TerminalExit? = null
        private set
    @Volatile private var lastSize: Pair<Int, Int>? = null
    private val osc52 = Osc52Filter { text -> onRemoteCopy?.invoke(text) }
    /** Filtered output not yet handed to the emulator (a read can return less than one filtered chunk). */
    @Volatile private var pending = ""
    /** OSC 52 copies seen on this connection (whether or not the setting let them through). */
    val remoteCopies: Int get() = osc52.copies
    private val raw = CharArray(8192)
    /** 1.4.0: when the shell last printed (ms; 0 = not yet), so Run on connect can wait for a quiet prompt. */
    @Volatile var lastOutputAt = 0L
        private set
    /**
     * 1.10.0: when a line end last went to the shell (monotonic ms, `System.nanoTime() / 1_000_000`), whatever sent it:
     * the Enter key, Shift+Enter, a paste that runs, a snippet. [com.lulabs.consolu.desktop.session.DeadEnter] counts
     * its grace from here too, so the Enter straight after a pasted `exit` doesn't dial back.
     */
    @Volatile var lastLineEndAt = Long.MIN_VALUE / 2
        private set

    init {
        transport.setClosedListener { e ->
            exit = e
            closed.set(true)
            ended.countDown()
            try { onExit(e) } catch (_: Throwable) { }
        }
    }

    override fun read(buf: CharArray, offset: Int, length: Int): Int {
        if (length <= 0) return 0
        while (pending.isEmpty()) {
            val n = try { reader.read(raw, 0, minOf(raw.size, maxOf(length, 1024))) } catch (e: java.io.IOException) { if (closed.get()) -1 else throw e }
            if (n > 0) lastOutputAt = System.currentTimeMillis()
            if (n < 0) {
                val held = osc52.flush()
                if (held.isNotEmpty()) { pending = held; break }
                closed.set(true); ended.countDown(); return n
            }
            if (n <= length && osc52.passesThrough(raw, 0, n)) { System.arraycopy(raw, 0, buf, offset, n); return n }
            // OSC 52 copies come out here; a sequence still arriving is held back (it draws nothing until it's complete).
            // So ready() can be true while the next read still waits for the rest of a sequence: JediTerm only uses it as a hint.
            pending = osc52.filter(raw, 0, n)
        }
        val k = minOf(length, pending.length)
        pending.toCharArray(buf, offset, 0, k)
        pending = pending.substring(k)
        return k
    }

    override fun write(bytes: ByteArray) {
        if (closed.get()) return
        if (hasLineEnd(bytes)) lastLineEndAt = System.nanoTime() / 1_000_000
        synchronized(out) { out.write(bytes); out.flush() }
    }

    override fun write(string: String) = write(string.toByteArray(StandardCharsets.UTF_8))

    override fun isConnected(): Boolean = !closed.get()

    override fun resize(termSize: TermSize) {
        val s = termSize.columns to termSize.rows
        if (s == lastSize || termSize.columns <= 0 || termSize.rows <= 0) return
        lastSize = s
        try { transport.resize(termSize.columns, termSize.rows, 0, 0) } catch (_: Exception) { }
    }

    override fun waitFor(): Int { ended.await(); return exit?.exitStatus ?: -1 }

    override fun ready(): Boolean = pending.isNotEmpty() || try { reader.ready() } catch (_: Exception) { false }

    override fun getName(): String = name

    override fun close() {
        if (closed.getAndSet(true)) return
        try { transport.close() } catch (_: Exception) { }
        ended.countDown()
    }
}

/** 1.10.0: does this input end a line for the shell (CR or LF anywhere)? */
internal fun hasLineEnd(bytes: ByteArray): Boolean = bytes.any { it == 13.toByte() || it == 10.toByte() }
