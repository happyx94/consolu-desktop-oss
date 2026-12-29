package com.lulabs.consolu.desktop.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class TabRestoreSplitTest {
    @Test fun splitEntriesRoundTripThroughJson() {
        val s = TabRestore.State(true, listOf(
            TabRestore.Entry("h1"),
            TabRestore.Entry("h2", split = "R0.5(0,D0.35(1,2))"),
            TabRestore.Entry("h2", duplicate = true, joinPrev = true),
            TabRestore.Entry("h2", duplicate = true, joinPrev = true),
        ), 1)
        val back = TabRestore.decode(TabRestore.encode(s))
        assertEquals(s, back)
        assertNull(back.tabs[0].split); assertFalse(back.tabs[0].joinPrev)
        // 0.1.18 files (no split / pane keys) read as plain tabs
        val old = TabRestore.decode("""{"schema":1,"enabled":true,"active":0,"tabs":[{"host":"h1"},{"host":"h1","dup":true}]}""")
        assertEquals(listOf(null, null), old.tabs.map { it.split })
        assertEquals(listOf(false, false), old.tabs.map { it.joinPrev })
        assertEquals(2, old.tabs.size)
    }
}
