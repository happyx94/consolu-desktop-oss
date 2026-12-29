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

    init {
        transport.setClosedListener { e ->
            exit = e
            closed.set(true)
            ended.countDown()
            try { onExit(e) } catch (_: Throwable) { }
        }
    }

    override fun read(buf: CharArray, offset: Int, length: Int): Int {
        val n = try { reader.read(buf, offset, length) } catch (e: java.io.IOException) { if (closed.get()) -1 else throw e }
        if (n < 0) { closed.set(true); ended.countDown() }
        return n
    }

    override fun write(bytes: ByteArray) {
        if (closed.get()) return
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

    override fun ready(): Boolean = try { reader.ready() } catch (_: Exception) { false }

    override fun getName(): String = name

    override fun close() {
        if (closed.getAndSet(true)) return
        try { transport.close() } catch (_: Exception) { }
        ended.countDown()
    }
}
