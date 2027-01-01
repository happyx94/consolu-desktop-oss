package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 1.22.0: Tell me when text shows ([TextWatch]). */
class TextWatchTest {
    private fun w(t: String) = TextWatch().also { it.watch(t) }

    @Test fun findsTheTextOnceCaseIgnored() {
        val x = w("Server started")
        assertNull(x.feed("booting...\r\n"))
        assertEquals("Server started", x.feed("INFO server STARTED on :8080\r\n"))
        assertNull("once: watching stops", x.needle)
        assertNull(x.feed("Server started again\r\n"))
    }

    @Test fun colourAndOtherSequencesDontGetInTheWay() {
        assertEquals("BUILD SUCCESSFUL", w("BUILD SUCCESSFUL").feed("\u001b[1;32mBUILD\u001b[0m SUCC\u001b[32mESSFUL\u001b[0m in 4s\r\n"))
        assertEquals("ready", w("ready").feed("\u001b]0;title ready\u0007\u001b]8;;https://x.example/\u001b\\link\u001b]8;;\u001b\\ ready"))
        assertNull("a title isn't output", w("secret").feed("\u001b]2;secret\u0007\r\n"))
        assertEquals("a", w("a").feed("\u001b(Ba"))
    }

    @Test fun textSplitAcrossReadsStillCounts() {
        val x = w("Listening on port 3000")
        assertNull(x.feed("Listen"))
        assertNull(x.feed("ing on po\u001b["))
        assertEquals("Listening on port 3000", x.feed("0mrt 3000\n"))
    }

    @Test fun aPromptWithoutALineBreakCounts() {
        assertEquals("password:", w("password:").feed("\r\n[sudo] Password: "))
    }

    @Test fun aLineBreakOrARedrawStartsOver() {
        assertNull(w("done ok").feed("done\r\nok\r\n"))
        // a progress bar redrawn with \r: only what's on the line now counts
        assertNull(w("50% done").feed("50%\r done"))
        assertEquals("100%", w("100%").feed(" 40%\r100%"))
    }

    @Test fun theEchoOfWhatWasTypedIsNotOutput() {
        val x = w("started")
        x.typed("grep started log\r")
        assertNull(x.feed("grep started log\r\n"))
        assertEquals("started", x.feed("12:00 started\r\n"))
        // Backspace in the typed line
        val y = w("abc")
        y.typed("echo abx\babc\r")
        assertNull(y.feed("echo abx\b \babc\r\n"))
        assertEquals("abc", y.feed("abc\r\n"))
        // Ctrl+C drops the typed line
        val z = w("abc")
        z.typed("abc\u0003")
        assertEquals("abc", z.feed("xabc"))
    }

    @Test fun chineseAndTabs() {
        assertEquals("部署完成", w("部署完成").feed("\u001b[32m部署完成\u001b[0m\r\n"))
        assertEquals("a b", w("a\tb").feed("x a\tb"))
    }

    @Test fun cleaning() {
        assertEquals("Server started", TextWatch.clean("  Server started  \n second line"))
        assertNull(TextWatch.clean("   \n  "))
        assertEquals(TextWatch.MAX, TextWatch.clean("x".repeat(500))!!.length)
        assertNull(TextWatch().watch(" "))
        val x = w("a"); x.stop(); assertNull(x.feed("a"))
    }

    @Test fun aLongLineStillMatchesAtItsEnd() {
        assertEquals("needle", w("needle").feed("x".repeat(10_000) + " needle"))
    }

    @Test fun strayBytesDontStopTheWatch() {
        // mis-decoded text with C1 characters (cp1252 ž Ÿ ˜ read as Latin-1) isn't a sequence start
        assertEquals("done", w("done").feed("caf\u009e \u009d\u009b\u0090 still done"))
        // a sequence that never ends is given up on
        val x = w("done")
        assertNull(x.feed("\u001b]0;" + "t".repeat(5_000)))
        assertEquals("done", x.feed("\r\nall done"))
        // CAN ends one at once
        assertEquals("ok", w("ok").feed("\u001b[12\u0018ok"))
    }
}
