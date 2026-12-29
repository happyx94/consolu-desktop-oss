package com.lulabs.consolu.desktop.term

import com.jediterm.core.util.TermSize
import com.jediterm.terminal.TtyConnector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectBreakTest {
    @Test fun breakOnlyAfterAReconnectMidLine() {
        assertEquals("\r\n", ReconnectBreak.lead(reconnect = true, cursorX = 20))  // after "user@host:~$ "
        assertEquals("", ReconnectBreak.lead(reconnect = true, cursorX = 1))      // already at a line start
        assertEquals("", ReconnectBreak.lead(reconnect = false, cursorX = 20))    // first connect
    }

    private class Fake(text: String) : TtyConnector {
        private val r = java.io.StringReader(text)
        var closed = false
        override fun read(buf: CharArray, offset: Int, length: Int): Int = r.read(buf, offset, length)
        override fun write(bytes: ByteArray) {}
        override fun write(string: String) {}
        override fun isConnected(): Boolean = !closed
        override fun waitFor(): Int = 0
        override fun ready(): Boolean = true
        override fun getName(): String = "fake"
        override fun close() { closed = true }
        val sizes = ArrayList<TermSize>()
        override fun resize(termSize: TermSize) { sizes.add(termSize) }
    }

    /** 0.1.15: the wrappers must pass window sizes on (Kotlin `by` skips Java default methods such as resize). */
    @Test fun wrappersForwardResize() {
        val f = Fake("")
        ReconnectBreak.Prefixed(f, "\r\n").resize(TermSize(124, 38))
        OscWatch(f, OscScanner { }).resize(TermSize(100, 30))
        OscWatch(ReconnectBreak.Prefixed(f, ""), OscScanner { }).resize(TermSize(80, 24))
        assertEquals(listOf(TermSize(124, 38), TermSize(100, 30), TermSize(80, 24)), f.sizes)
    }

    @Test fun prefixComesFirstThenTheServerStream() {
        val f = Fake("Welcome\r\n$ ")
        val p = ReconnectBreak.Prefixed(f, "\r\n")
        val sb = StringBuilder()
        val buf = CharArray(1)  // one char at a time: the prefix splits across reads
        while (true) { val n = p.read(buf, 0, 1); if (n <= 0) break; sb.append(buf, 0, n) }
        assertEquals("\r\nWelcome\r\n$ ", sb.toString())
        assertTrue(p.isConnected); p.close(); assertTrue(f.closed); assertFalse(p.isConnected)
    }

    @Test fun bigBufferGetsThePrefixAlone() {
        val p = ReconnectBreak.Prefixed(Fake("abc"), "\r\n")
        val buf = CharArray(64)
        assertEquals(2, p.read(buf, 0, 64)); assertEquals("\r\n", String(buf, 0, 2))
        assertEquals(3, p.read(buf, 0, 64)); assertEquals("abc", String(buf, 0, 3))
    }
}
