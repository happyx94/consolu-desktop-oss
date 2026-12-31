package com.lulabs.consolu.desktop.fwd

import com.lulabs.consolu.core.fwd.ForwardErrors
import com.lulabs.consolu.core.fwd.ForwardState
import com.lulabs.consolu.core.fwd.ForwardStatus
import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.desktop.i18n.I18n
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.12.0: the Port forwards button's badge and hint. */
class ForwardGlanceTest {
    private fun spec(port: Int) = ForwardSpec(id = "f$port", kind = ForwardKind.LOCAL, bindPort = port, destHost = "127.0.0.1", destPort = 80)
    private fun st(port: Int, s: ForwardState) = ForwardStatus(spec(port), s, 0, 0, 0, 0, if (s == ForwardState.FAILED) ForwardErrors.PORT_IN_USE else null, null)

    @Test fun nothingOnMeansNoBadge() {
        assertNull(ForwardGlance.NONE.badge)
        val s = ForwardGlance.of(listOf(st(8080, ForwardState.STOPPED), st(9000, ForwardState.STARTING)))
        assertTrue(s.isEmpty)
        assertNull(s.badge)
        assertNull(ForwardGlance.text(s))
    }

    @Test fun listeningCountsAndFailedWins() {
        val on = ForwardGlance.of(listOf(st(5432, ForwardState.LISTENING), st(8080, ForwardState.LISTENING), st(8080, ForwardState.LISTENING)))
        assertEquals(listOf(5432, 8080), on.on)   // a port named twice (two panes) counts once, sorted
        assertEquals("2", on.badge)
        val bad = ForwardGlance.of(listOf(st(8080, ForwardState.LISTENING), st(3000, ForwardState.FAILED)))
        assertEquals("!", bad.badge)
        assertEquals(listOf(3000), bad.failed)
        // split tab: pane 2's copy of a start-on-connect forward finds the port taken by pane 1 — that's not a failure
        val split = ForwardGlance.of(listOf(st(8080, ForwardState.LISTENING), st(8080, ForwardState.FAILED)))
        assertEquals("1", split.badge)
        assertTrue(split.failed.isEmpty())
        // … but a different forward that failed on that port number is shown
        val other = ForwardStatus(ForwardSpec(id = "other", kind = ForwardKind.LOCAL, bindPort = 8080, destHost = "127.0.0.1", destPort = 81),
            ForwardState.FAILED, 0, 0, 0, 0, ForwardErrors.PORT_IN_USE, null)
        assertEquals("!", ForwardGlance.of(listOf(st(8080, ForwardState.LISTENING), other)).badge)
    }

    @Test fun hintNamesThePortsInBothLanguages() {
        val prev = I18n.lang
        try {
            I18n.lang = I18n.Lang.EN
            val s = ForwardGlance.of(listOf(st(8080, ForwardState.LISTENING), st(5432, ForwardState.LISTENING), st(3000, ForwardState.FAILED)))
            assertEquals(":5432 :8080 listening · :3000 failed", ForwardGlance.text(s))
            assertEquals(":3000 failed", ForwardGlance.text(ForwardGlance.of(listOf(st(3000, ForwardState.FAILED)))))
            I18n.lang = I18n.Lang.ZH_TW
            assertEquals(":5432 :8080 監聽中 · :3000 失敗", ForwardGlance.text(s))
        } finally { I18n.lang = prev }
    }

    @Test fun aBorrowedFailureIsListedOncePerTab() {
        // pane 1 tried the shared forward and failed; panes 2 and 3 show that failure (borrowed)
        val rows = listOf("p1" to st(8080, ForwardState.FAILED), "p2" to st(8080, ForwardState.FAILED), "p3" to st(8080, ForwardState.FAILED))
        val borrowed = { p: String, _: ForwardStatus -> p != "p1" }
        assertEquals(listOf("p1"), ForwardGlance.shown(rows, borrowed).map { it.first })
        // a tab whose panes all borrow it (the pane that tried is in another tab) lists it once, from its first pane
        assertEquals(listOf("p2"), ForwardGlance.shown(rows.drop(1), borrowed).map { it.first })
        // negative control: without borrowing, each pane's own failure stays (two different tries)
        assertEquals(3, ForwardGlance.shown(rows).size)
        // the badge still shows ! for a tab that only borrows it
        assertEquals("!", ForwardGlance.of(rows.drop(1).map { it.second }).badge)
    }
}
