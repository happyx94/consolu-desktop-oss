package com.lulabs.consolu.desktop.ui

import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.desktop.i18n.I18n.Lang
import com.lulabs.consolu.desktop.ui.common.relativeTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.1.17: a host card's last use right after its session ends, and the relative time it shows. */
class HostUseAndRailTest {
    @Test fun liveOnlyCountsConnectedSavedHosts() {
        val tabs = listOf("a" to TabState.CONNECTED, "b" to TabState.DISCONNECTED, null to TabState.CONNECTED, "c" to TabState.CONNECTING, "a" to TabState.FAILED)
        assertEquals(setOf("a"), HostUse.live(tabs))
    }

    @Test fun endedIsLiveBeforeAndNotNow() {
        assertEquals(setOf("a"), HostUse.ended(setOf("a", "b"), setOf("b")))          // a's tab closed / disconnected
        assertEquals(emptySet<String>(), HostUse.ended(setOf("a"), setOf("a", "b")))   // b just connected: nothing ended
        assertEquals(emptySet<String>(), HostUse.ended(emptySet(), emptySet()))
    }

    @Test fun relativeTimeFollowsTheTick() {
        val saved = I18n.lang
        try {
            I18n.lang = Lang.EN
            val end = 1_000_000_000L
            assertEquals("just now", relativeTime(end, now = end))
            assertEquals("just now", relativeTime(end, now = end - 2_000))   // a tick taken a moment before the write
            assertEquals("just now", relativeTime(end, now = end + 59_000))
            assertEquals("1 min ago", relativeTime(end, now = end + 61_000))
            assertEquals("12 min ago", relativeTime(end, now = end + 12 * 60_000))
        } finally { I18n.lang = saved }
    }

    @Test fun emptySessionsHintIsTranslated() {
        assertTrue(I18n.has("ux.rail.sessions.empty", Lang.EN))
        assertTrue(I18n.has("ux.rail.sessions.empty", Lang.ZH_TW))
    }
}
