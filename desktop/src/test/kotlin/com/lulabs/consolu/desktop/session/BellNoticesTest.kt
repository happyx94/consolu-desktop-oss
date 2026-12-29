package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.session.BellNotices.Channel
import com.lulabs.consolu.desktop.term.NotifyThrottle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.1.16: who hears about a bell — window focus × Sessions screen × active tab, the setting, and the 10 s throttle. */
class BellNoticesTest {
    private var now = 1_000L
    private fun notices() = BellNotices(NotifyThrottle(10_000) { now })

    @Test fun fullMatrix() {
        for (focused in listOf(true, false)) for (onSessions in listOf(true, false)) for (active in listOf(true, false)) {
            val d = notices().decide("t", focused, onSessions, active, notifyOn = true)
            val label = "focused=$focused sessions=$onSessions active=$active"
            if (focused && onSessions && active) {
                assertFalse("$label: in front of you, no dot", d.badge)
                assertEquals(label, Channel.NONE, d.channel)
            } else {
                assertTrue("$label: dot until viewed", d.badge)
                assertEquals(label, if (focused) Channel.BANNER else Channel.TOAST, d.channel)
            }
        }
    }

    @Test fun onHostsWithTheActiveTabStillNotifies() {
        // the 0.1.15 test-PC case: the ringing tab is the active one, but you're on Hosts with the window focused
        val d = notices().decide("t", windowFocused = true, sessionsOnScreen = false, activeTab = true, notifyOn = true)
        assertTrue(d.badge); assertEquals(Channel.BANNER, d.channel)
    }

    @Test fun settingOffKeepsTheDotOnly() {
        val d = notices().decide("t", windowFocused = false, sessionsOnScreen = true, activeTab = false, notifyOn = false)
        assertTrue(d.badge); assertEquals(Channel.NONE, d.channel)
    }

    @Test fun throttleOnePerTabPer10s() {
        val n = notices()
        assertEquals(Channel.BANNER, n.decide("a", true, false, true, true).channel)
        assertEquals("same tab within 10 s: dot only", Channel.NONE, n.decide("a", true, false, true, true).channel)
        assertTrue(n.decide("a", true, false, true, true).badge)
        assertEquals("other tab", Channel.TOAST, n.decide("b", false, true, false, true).channel)
        now += 9_999; assertEquals(Channel.NONE, n.decide("a", false, true, false, true).channel)
        now += 1; assertEquals(Channel.TOAST, n.decide("a", false, true, false, true).channel)
    }

    @Test fun viewingResetsTheThrottle() {
        val n = notices()
        assertEquals(Channel.BANNER, n.decide("a", true, false, false, true).channel)
        n.forget("a")
        assertEquals("seen, then a new bell notifies at once", Channel.BANNER, n.decide("a", true, false, false, true).channel)
    }

    @Test fun throttleNotSpentWhileYouAreLooking() {
        val n = notices()
        n.decide("a", true, true, true, true)   // in front: no notice, no throttle use
        assertEquals(Channel.BANNER, n.decide("a", true, false, true, true).channel)
    }

    @Test fun viewedRule() {
        assertTrue(BellNotices.viewed(true, true, true))
        assertFalse(BellNotices.viewed(false, true, true))
        assertFalse(BellNotices.viewed(true, false, true))
        assertFalse(BellNotices.viewed(true, true, false))
    }
}
