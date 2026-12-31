package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.session.DeadEnter.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.9.0: Enter on a pane whose session ended. */
class DeadEnterTest {
    private val long = 60_000L

    @Test fun reconnectsWhenTheCardOffersIt() {
        assertEquals(Outcome.RECONNECT, DeadEnter.decide(FixAction.RECONNECT, false, long))          // Disconnected / shell ended
        assertEquals(Outcome.RECONNECT, DeadEnter.decide(FixAction.EDIT_ADDRESS, true, long))        // a failure with Reconnect beside the fix
        assertEquals(Outcome.RECONNECT, DeadEnter.decide(FixAction.RECONNECT, false, Long.MAX_VALUE / 2)) // never typed in it
    }

    @Test fun otherCardsLeaveTheKeyAlone() {
        assertEquals(Outcome.PASS, DeadEnter.decide(FixAction.CLOSE_TAB, false, long))
        assertEquals(Outcome.PASS, DeadEnter.decide(FixAction.TRY_PASSWORD, false, long))
        assertEquals(Outcome.PASS, DeadEnter.decide(FixAction.EDIT_SIGN_IN, false, 10))
        assertEquals(Outcome.PASS, DeadEnter.decide(null, false, long))
    }

    @Test fun theEnterThatEndedTheShellDoesNotDialBack() {
        assertEquals(Outcome.SWALLOW, DeadEnter.decide(FixAction.RECONNECT, false, 0))
        assertEquals(Outcome.SWALLOW, DeadEnter.decide(FixAction.RECONNECT, false, DeadEnter.GRACE_MS - 1))
        assertEquals(Outcome.RECONNECT, DeadEnter.decide(FixAction.RECONNECT, false, DeadEnter.GRACE_MS))
        // a clock that went backwards isn't a recent Enter
        assertEquals(Outcome.RECONNECT, DeadEnter.decide(FixAction.RECONNECT, false, -5))
    }

    @Test fun theKeyShowsOnTheButtonThatReconnects() {
        assertTrue(DeadEnter.shows(FixAction.RECONNECT, false))
        assertTrue(DeadEnter.shows(FixAction.EDIT_USER, true))
        assertFalse(DeadEnter.shows(FixAction.CLOSE_TAB, false))
    }
}

/** 1.10.0: the Enter grace also follows a line end sent without the Enter key (a pasted / snippet `exit`, Shift+Enter). */
class LineEndStampTest {
    private class Fake : com.lulabs.consolu.term.TerminalTransport {
        val sent = java.io.ByteArrayOutputStream()
        override fun getInput(): java.io.InputStream = java.io.ByteArrayInputStream(ByteArray(0))
        override fun getOutput(): java.io.OutputStream = sent
        override fun resize(columns: Int, rows: Int, widthPixels: Int, heightPixels: Int) {}
        override fun close() {}
        override fun setClosedListener(listener: com.lulabs.consolu.term.TerminalTransport.ClosedListener) {}
    }

    @Test fun onlyALineEndMovesTheStamp() {
        val c = com.lulabs.consolu.desktop.term.SshTtyConnector(Fake(), "t")
        val never = c.lastLineEndAt
        c.write("exi"); c.write("t")
        assertEquals("typing without a line end leaves it", never, c.lastLineEndAt)
        val before = System.nanoTime() / 1_000_000
        c.write("exit\n")                                 // a paste that runs / a snippet
        val stamped = c.lastLineEndAt
        org.junit.Assert.assertTrue("a pasted line end stamps it ($stamped vs $before)", stamped >= before)
        // what DeadEnter then sees for an Enter straight after: inside the grace
        assertEquals(Outcome.SWALLOW, DeadEnter.decide(FixAction.RECONNECT, false, System.nanoTime() / 1_000_000 - stamped))
        Thread.sleep(5)
        c.write("\r")                                     // the Enter key / Shift+Enter
        org.junit.Assert.assertTrue(c.lastLineEndAt > stamped)
        org.junit.Assert.assertFalse(com.lulabs.consolu.desktop.term.hasLineEnd("ls -la".toByteArray()))
        org.junit.Assert.assertTrue(com.lulabs.consolu.desktop.term.hasLineEnd(byteArrayOf(27, 91, 50, 48, 49, 126, 13)))
    }
}
