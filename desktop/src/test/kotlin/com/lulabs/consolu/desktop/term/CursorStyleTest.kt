package com.lulabs.consolu.desktop.term

import com.jediterm.terminal.CursorShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CursorStyleTest {
    private fun scan(vararg chunks: String): List<Int> {
        val out = ArrayList<Int>()
        val s = DecscusrScanner { out += it }
        for (c in chunks) s.feed(c.toCharArray(), 0, c.length)
        return out
    }

    @Test fun scannerFindsDecscusrAcrossChunks() {
        assertEquals(listOf(5), scan("abc\u001b[5 qdef"))
        assertEquals(listOf(0), scan("\u001b[ q"))
        assertEquals(listOf(2, 0), scan("\u001b[2", " q x \u001b", "[0 ", "q"))
        assertEquals(listOf(6), scan("\u009b6 q"))
        // not DECSCUSR: other CSI, a different final, ESC restarting
        assertEquals(emptyList<Int>(), scan("\u001b[5q \u001b[5 p \u001b[?25h \u001b[1;5 q"))
        assertEquals(listOf(1), scan("\u001b[\u001b[1 q"))
    }

    @Test fun resetGoesToTheUserStyleExplicitStaysTheApps() {
        val r = CursorRequests()
        // vim: insert mode bar, then on leaving insert a steady block, then on exit the reset
        r.add(5); r.add(2); r.add(0)
        assertEquals(CursorShape.BLINK_VERTICAL_BAR, r.resolve(CursorShape.BLINK_VERTICAL_BAR))
        assertEquals(CursorShape.STEADY_BLOCK, r.resolve(CursorShape.STEADY_BLOCK))
        assertNull("reset → the user's cursor", r.resolve(CursorShape.BLINK_BLOCK))
        // an explicit blinking block (Ps 1) is NOT a reset, though JediTerm passes the same shape
        r.add(1)
        assertEquals(CursorShape.BLINK_BLOCK, r.resolve(CursorShape.BLINK_BLOCK))
        assertEquals(0, r.size())
    }

    @Test fun staleRequestsAreDroppedAndUnknownShapesPassThrough() {
        val r = CursorRequests()
        r.add(3); r.add(0)
        assertNull(r.resolve(CursorShape.BLINK_BLOCK))       // the 3 was never applied: dropped
        assertEquals(0, r.size())
        assertEquals(CursorShape.STEADY_UNDERLINE, r.resolve(CursorShape.STEADY_UNDERLINE))
        assertNull(r.resolve(null))
        r.add(42)                                            // not a DECSCUSR value: ignored
        assertEquals(0, r.size())
        repeat(CursorRequests.MAX + 10) { r.add(2) }
        assertEquals(CursorRequests.MAX, r.size())
    }

    @Test fun userStyles() {
        assertEquals(CursorShape.BLINK_BLOCK, CursorStyles.shapeFor(TerminalPrefs.CURSOR_BLOCK, true))
        assertEquals(CursorShape.STEADY_VERTICAL_BAR, CursorStyles.shapeFor(TerminalPrefs.CURSOR_BAR, false))
        assertEquals(CursorShape.BLINK_UNDERLINE, CursorStyles.shapeFor(TerminalPrefs.CURSOR_UNDERLINE, true))
        assertEquals(CursorShape.STEADY_BLOCK, CursorStyles.shapeFor("junk", false))
    }
}
