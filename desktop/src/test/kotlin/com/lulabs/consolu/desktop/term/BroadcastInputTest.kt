package com.lulabs.consolu.desktop.term

import com.lulabs.consolu.desktop.session.Broadcast
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class BroadcastInputTest {
    @Test fun mouseAndFocusReportsAreNotTyping() {
        assertTrue(BroadcastInput.isReport("\u001b[M !!"))
        assertTrue(BroadcastInput.isReport("\u001b[<0;12;5M"))
        assertTrue(BroadcastInput.isReport("\u001b[I"))
        assertTrue(BroadcastInput.isReport("\u001b[O"))
        // negative controls: keys
        assertFalse(BroadcastInput.isReport("a"))
        assertFalse(BroadcastInput.isReport("\u001b"))
        assertFalse(BroadcastInput.isReport("\u001b[A"))
        assertFalse(BroadcastInput.isReport("\u001bOA"))
        assertFalse(BroadcastInput.isReport("\r"))
    }

    @Test fun escThreeTimesWithinTheWindowStops() {
        val e = EscStop(3, 900)
        assertFalse(e.input("\u001b", 1000))
        assertFalse("two Esc (the vim habit) keep going", e.input("\u001b", 1200))
        assertTrue(e.input("\u001b", 1400))
        // after a stop it starts over
        assertFalse(e.input("\u001b", 1500))
        assertFalse(e.input("\u001b", 1600))
        assertTrue(e.input("\u001b", 1700))
    }

    @Test fun escStopNeedsThreeInARowAndInTime() {
        val e = EscStop(3, 900)
        // the window is first-to-last: 0, 500, 901 is too slow, but 500, 901, 1000 fits
        assertFalse(e.input("\u001b", 0))
        assertFalse(e.input("\u001b", 500))
        assertFalse(e.input("\u001b", 901))
        assertTrue(e.input("\u001b", 1000))
        // exactly at the edge counts
        assertFalse(e.input("\u001b", 5000)); assertFalse(e.input("\u001b", 5400)); assertTrue(e.input("\u001b", 5900))
        // typing (or an arrow key's sequence) between resets
        assertFalse(e.input("\u001b", 7000)); assertFalse(e.input("\u001b", 7100))
        assertFalse(e.input("x", 7150))
        assertFalse(e.input("\u001b", 7200)); assertFalse(e.input("\u001b", 7300))
        assertFalse(e.input("\u001b[A", 7350))
        assertFalse(e.input("\u001b", 7400)); assertFalse(e.input("\u001b", 7500)); assertTrue(e.input("\u001b", 7600))
        // vim rhythm: Esc Esc, type, Esc Esc never stops
        val v = EscStop()
        for (k in 0 until 10) {
            assertFalse(v.input("\u001b", 10_000L + k * 300)); assertFalse(v.input("\u001b", 10_100L + k * 300)); assertFalse(v.input(":w\r", 10_200L + k * 300))
        }
        // reset() forgets the run
        assertFalse(v.input("\u001b", 20_000)); assertFalse(v.input("\u001b", 20_100)); v.reset(); assertFalse(v.input("\u001b", 20_200))
    }

    @Test fun defaultsAreThreeWithin900ms() {
        assertEquals(3, BroadcastInput.ESC_STOP_PRESSES)
        assertEquals(900L, BroadcastInput.ESC_STOP_MS)
    }

    @Test fun targetsAreTheOtherLiveChosenSessions() {
        val tabs = listOf("a" to true, "b" to true, "c" to false, "d" to true)
        // all connected: everyone live but the source; never the disconnected / reconnecting one
        assertEquals(listOf("b", "d"), Broadcast.select(tabs, null, "a"))
        assertEquals(listOf("a", "b"), Broadcast.select(tabs, null, "d"))
        // picked: only those
        assertEquals(listOf("b"), Broadcast.select(tabs, setOf("a", "b"), "a"))
        // a picked tab that isn't live gets nothing
        assertEquals(listOf("b"), Broadcast.select(tabs, setOf("a", "b", "c"), "a"))
        // typing in a tab that isn't part of it goes nowhere
        assertEquals(emptyList<String>(), Broadcast.select(tabs, setOf("a", "b"), "d"))
        assertEquals(emptyList<String>(), Broadcast.select(tabs, null, "c"))
    }

    // c20b review B1 (+ merge check): a session that reconnected on its own, or one that is reconnecting / failed, gets nothing
    @Test fun reconnectedAndReconnectingSessionsAreSkipped() {
        val tabs = listOf("a" to true, "b" to true, "c" to true)
        assertEquals(listOf("c"), Broadcast.select(tabs, null, "a", leftOut = setOf("b")))
        assertEquals(listOf("c"), Broadcast.select(tabs, setOf("a", "b", "c"), "a", leftOut = setOf("b")))
        assertEquals("typing in the left-out one goes nowhere", emptyList<String>(), Broadcast.select(tabs, null, "b", leftOut = setOf("b")))
        // reconnecting (shown as connecting) and failed panes are not live
        val states = listOf("a" to com.lulabs.consolu.desktop.api.TabState.CONNECTED, "r" to com.lulabs.consolu.desktop.api.TabState.CONNECTING,
            "f" to com.lulabs.consolu.desktop.api.TabState.FAILED, "d" to com.lulabs.consolu.desktop.api.TabState.CONNECTED)
        assertEquals(listOf("d"), Broadcast.select(states.map { (id, s) -> id to Broadcast.liveState(s, true, true) }, null, "a"))
        assertFalse(Broadcast.liveState(com.lulabs.consolu.desktop.api.TabState.CONNECTED, false, true))
        assertFalse(Broadcast.liveState(com.lulabs.consolu.desktop.api.TabState.CONNECTED, true, false))
    }

    @Test fun broadcastActionHasNoDefaultKey() {
        assertTrue(Keymap.META.getValue(AppShortcut.BROADCAST).defaults.isEmpty())
        assertTrue(Keymap.META.containsKey(AppShortcut.BROADCAST))
    }
}
