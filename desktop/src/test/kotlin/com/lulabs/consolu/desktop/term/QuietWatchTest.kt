package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.25.0: Tell me when it goes quiet: output has to move, then stay still for the wait's length; once. */
class QuietWatchTest {
    private var clock = 1_000_000L
    private fun watch() = QuietWatch().also { it.now = { clock } }

    @Test fun movesThenStaysStillThenSaysSoOnce() {
        val q = watch()
        val id = q.arm()
        assertTrue(q.waitingForOutput)
        q.feed("compiling a.c\r\n"); clock += 10_000
        q.feed("compiling b.c\r\n"); clock += QuietWatch.QUIET_MS - 1
        assertNull("not quiet long enough yet", q.due())
        clock += 1
        assertEquals(id, q.due())
        assertFalse(q.armed)
        clock += 60_000
        assertNull("once only", q.due())
    }

    @Test fun nothingMovedNeverCounts() {
        // armed at an idle prompt and left alone: not "quiet", the job never ran
        val q = watch(); q.arm()
        clock += 10 * QuietWatch.QUIET_MS
        assertNull(q.due())
        assertTrue(q.armed && q.waitingForOutput)
    }

    @Test fun aProgressBarRedrawnWithACarriageReturnKeepsItBusy() {
        val q = watch(); q.arm()
        q.feed("Downloading\r\n")
        repeat(10) { n -> clock += 20_000; q.feed("\r  ${n * 10}% [=====>      ]"); assertNull("step $n", q.due()) }
        clock += QuietWatch.QUIET_MS
        assertTrue(q.due() != null)
    }

    /** The bytes tmux 3 sends to redraw its status-bar clock once a second (recorded on a Linux box): no line break. */
    @Test fun tmuxsClockDoesntCountAsOutput() {
        val q = watch(); q.arm()
        q.feed("line3\r\n")
        for (s in 0 until 40) {
            clock += 1_000
            q.feed("\u001b[?25l\u001b[30m\u001b[42m\u001b[30d[0] 0:sh*" + " ".repeat(83) + "08:39:%02d".format(s % 60) +
                "\u001b(B\u001b[m\u001b[?12l\u001b[?25h\u001b[4;1H")
            if (s + 1 < 30) assertNull("second ${s + 1}", q.due())
        }
        assertTrue("quiet after 30 s even with the clock ticking", q.due() != null)
    }

    /**
     * Once the pane is full, tmux 3.4 steps to its status row with CR LF right after hiding the cursor (recorded on a
     * Linux box, 100×31, status-interval 1, after `seq 1 200`). Job lines and a progress bar in the same pane still count.
     */
    @Test fun tmuxsClockInAFullPaneDoesntCountEither() {
        val bar = " ".repeat(81)
        fun tick(s: Int) = "\u001b[?25l\u001b[30m\u001b[42m\r\n[q] 0:bash*$bar" + "09:18:%02d".format(s) +
            "\u001b(B\u001b[m\u001b[?12l\u001b[?25h\u001b[30;1H"
        val q = watch(); q.arm()
        q.feed("199\u001b[K\r\n200\u001b[K\r\n\u001b[K\u001b[1;31r\u001b[30;1H")
        assertFalse(q.waitingForOutput)
        for (s in 0 until 40) {
            clock += 1_000
            q.feed(tick(s))
            if (s + 1 < 30) assertNull("second ${s + 1}", q.due())
        }
        assertTrue("quiet after 30 s with the full-pane clock ticking", q.due() != null)
        // negative controls from the same recording: a job line and a progress bar redraw are output
        val q2 = watch(); q2.arm()
        q2.feed(tick(1)); assertTrue(q2.waitingForOutput)
        q2.feed("\u001b[1;30r\u001b[30;1H\n\u001b[Ajob1\r\n\u001b[K\u001b[1;31r\u001b[30;1H")
        assertFalse("a job line counts", q2.waitingForOutput)
        val q3 = watch(); q3.arm()
        q3.feed(tick(2)); q3.feed("\u001b[30;4H\r60%")
        assertFalse("a progress bar's carriage return counts", q3.waitingForOutput)
        // the status line's own text ends the step: a program that hides the cursor once and then prints lines counts
        val q4 = watch(); q4.arm()
        q4.feed("\u001b[?25l\u001b[1mBuilding\r\n")
        assertFalse(q4.waitingForOutput)
    }

    /** A BEL ends an OSC but not a DCS (tmux passthrough carries BEL-ended OSCs inside a DCS). */
    @Test fun aBelInsideADcsDoesntEndIt() {
        val q = watch(); q.arm()
        q.feed("\u001bPtmux;\u001b\u001b]52;c;aGk=\u0007\r\n\u001b\\")
        assertTrue("the line break was inside the DCS", q.waitingForOutput)
        q.feed("\u001b(Bok\r\n")
        assertFalse(q.waitingForOutput)
    }

    @Test fun lineBreaksInsideEscapeSequencesDontCount() {
        val q = watch(); q.arm()
        q.feed("x\n"); val t0 = clock
        clock += 5_000
        // a window title (OSC) and a DCS with line breaks in them, a colour: none is a new line
        q.feed("\u001b]0;build\nstill\u0007\u001bP1;2\r\nq\u001b\\\u001b[31mred\u001b[0m")
        assertEquals(clock - t0, q.stillFor)
        // negative control: a real line break does
        q.feed("done\r\n")
        assertEquals(0L, q.stillFor)
    }

    @Test fun anOscLeftOpenEndsAtTheNextSequence() {
        val q = watch(); q.arm()
        q.feed("a\n"); clock += 5_000
        // ESC that isn't ESC \ ends the string and starts a CSI: the line break after it is text again
        q.feed("\u001b]0;title\u001b[0m\r\n")
        assertEquals(0L, q.stillFor)
    }

    @Test fun typedLettersDontCountButEnterDoes() {
        val q = watch(); q.arm()
        q.feed("m"); q.feed("a"); q.feed("k"); q.feed("e")
        assertTrue(q.waitingForOutput)
        q.feed("\r\n")
        assertFalse(q.waitingForOutput)
    }

    @Test fun aNewWaitReplacesTheOldAndStopEndsIt() {
        val q = watch()
        val a = q.arm(); q.feed("x\r\n")
        val b = q.arm()
        assertTrue(b > a)
        assertTrue("a new wait needs output again", q.waitingForOutput)
        q.feed("y\n"); q.stop()
        clock += 2 * QuietWatch.QUIET_MS
        assertNull(q.due())
        // output while nothing waits isn't parsed or kept
        q.feed("z\n"); assertNull(q.stillFor)
    }

    @Test fun aReconnectStartsTheWaitOver() {
        val q = watch(); q.arm()
        q.feed("old\r\n"); clock += 20_000
        q.reset()
        assertTrue(q.waitingForOutput)
        clock += QuietWatch.QUIET_MS
        assertNull(q.due())
        q.feed("Welcome\r\n$ "); clock += QuietWatch.QUIET_MS
        assertTrue(q.due() != null)
    }

    @Test fun holdKeepsItWaitingWhileDisconnected() {
        val q = watch(); q.arm()
        q.feed("x\n")
        repeat(5) { clock += 20_000; q.hold() }
        assertNull(q.due())
        clock += QuietWatch.QUIET_MS
        assertTrue(q.due() != null)
    }

    @Test fun aRunawaySequenceGivesUp() {
        val q = watch(); q.arm()
        q.feed("a\n"); clock += 1_000
        // a CSI that never ends (garbled output) is given up on after CSI_MAX chars, so a later line break counts
        q.feed("\u001b[" + "1".repeat(TextWatch.CSI_MAX + 5) + "\n")
        assertEquals(0L, q.stillFor)
    }
}
