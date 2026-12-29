package com.lulabs.consolu.desktop.session

import org.junit.Assert.assertEquals
import org.junit.Test

/** 0.1.11: Close others with unsaved editors never asks "Close <tab>? The shell ends" for a tab that stays open. */
class CloseSplitTest {
    private data class T(val name: String, val dirty: Boolean, val live: Boolean)

    @Test fun keptTabsAreSettledBeforeTheCard() {
        val a = T("a", dirty = true, live = true); val b = T("b", dirty = true, live = true)
        val p = CloseSplit.of(listOf(a, b), { it.dirty }, { it.live })
        assertEquals(listOf(a, b), p.held)
        assertEquals(emptyList<T>(), p.closing)
        assertEquals("nothing closes: no card", false, p.ask)
    }

    @Test fun cardOnlyForTabsThatReallyClose() {
        val a = T("a", dirty = true, live = true); val b = T("b", dirty = false, live = true); val c = T("c", dirty = false, live = false)
        val p = CloseSplit.of(listOf(a, b, c), { it.dirty }, { it.live })
        assertEquals(listOf(a), p.held)
        assertEquals(listOf(b, c), p.closing)
        assertEquals(true, p.ask)
        val q = CloseSplit.of(listOf(a, c), { it.dirty }, { it.live })
        assertEquals("only a disconnected tab closes: no card", false, q.ask)
    }
}
