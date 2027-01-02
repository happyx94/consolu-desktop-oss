package com.lulabs.consolu.desktop.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Rectangle
import java.nio.file.Files

class WindowMemoryTest {
    private val laptop = listOf(Rectangle(0, 0, 1536, 864))
    private val docked = listOf(Rectangle(0, 0, 2560, 1440), Rectangle(2560, 0, 1536, 864))
    private val one = listOf(1.0, 1.0)

    @Test fun firstRunIsCentredDefault() {
        val p = WindowMemory.restore(DesktopPrefs(), laptop, one)
        assertNull(p.x); assertEquals(1280, p.width); assertEquals(800, p.height); assertFalse(p.maximized)
    }

    @Test fun perLayoutBoundsComeBack() {
        var prefs = DesktopPrefs()
        prefs = WindowMemory.remember(prefs, DesktopPrefs.WindowBounds(2700, 40, 1200, 760, false), docked)
        prefs = WindowMemory.remember(prefs, DesktopPrefs.WindowBounds(30, 20, 1100, 700, false), laptop)
        val d = WindowMemory.restore(prefs, docked, one)
        assertEquals(2700, d.x); assertEquals(1200, d.width)
        val l = WindowMemory.restore(prefs, laptop, one)
        assertEquals(30, l.x); assertEquals(1100, l.width)
    }

    @Test fun windowOnAMissingMonitorIsCentred() {
        val prefs = WindowMemory.remember(DesktopPrefs(), DesktopPrefs.WindowBounds(2700, 40, 1200, 760, false), docked)
        // undocked: no entry for this layout, falls back to the last bounds, which are off screen
        val p = WindowMemory.restore(prefs, laptop, one)
        assertNull(p.x); assertNull(p.y); assertEquals(1200, p.width)
    }

    @Test fun tooBigIsShrunkAndMaximizedKeepsFloatingBounds() {
        var prefs = WindowMemory.remember(DesktopPrefs(), DesktopPrefs.WindowBounds(10, 10, 2400, 1400, false), docked)
        prefs = WindowMemory.remember(prefs, DesktopPrefs.WindowBounds(0, 0, 2560, 1400, true), docked)
        assertEquals(DesktopPrefs.WindowBounds(10, 10, 2400, 1400, true), prefs.window)
        val p = WindowMemory.restore(prefs.copy(windowByLayout = emptyMap()), laptop, one)
        assertTrue(p.maximized)
        assertEquals(1536 - 40, p.width); assertEquals(864 - 40, p.height)
    }

    @Test fun firstSaveWhileMaximizedStoresANormalFloatingSize() {
        // nothing saved yet, the window is maximised on the laptop (1536 x 864): un-maximising gives the default size
        val prefs = WindowMemory.remember(DesktopPrefs(), DesktopPrefs.WindowBounds(0, 0, 1536, 824, true), laptop)
        assertTrue(prefs.window!!.maximized); assertEquals(1280, prefs.window!!.width); assertEquals(800, prefs.window!!.height)
        // an older save that kept the maximised size is repaired on restore
        val old = DesktopPrefs().copy(window = DesktopPrefs.WindowBounds(0, 0, 1536, 824, true))
        val p = WindowMemory.restore(old, laptop, one)
        assertTrue(p.maximized); assertEquals(1280, p.width)
    }

    @Test fun titleBarBarelyOnScreenCounts() {
        assertTrue(WindowMemory.titleVisible(1400, 300, 1200, laptop, one))  // 136 px of title visible
        assertFalse(WindowMemory.titleVisible(1500, 300, 1200, laptop, one)) // 36 px: can't grab it
        assertFalse(WindowMemory.titleVisible(100, 850, 1200, laptop, one))  // title below the screen
        // mixed DPI: screen reported in user units at 150 %, window saved in device pixels
        assertTrue(WindowMemory.titleVisible(3000, 100, 1000, listOf(Rectangle(0, 0, 1707, 960), Rectangle(2560, 0, 1280, 720)), listOf(1.5, 1.5)))
    }

    @Test fun layoutsAreCappedAndPersisted() {
        var prefs = DesktopPrefs()
        repeat(WindowMemory.MAX_LAYOUTS + 3) { i -> prefs = WindowMemory.remember(prefs, DesktopPrefs.WindowBounds(i, i, 1000, 700, false), listOf(Rectangle(0, 0, 1000 + i * 100, 900))) }
        assertEquals(WindowMemory.MAX_LAYOUTS, prefs.windowByLayout.size)
        val dir = Files.createTempDirectory("consolu-wm").toFile()
        DesktopPrefsStore(dir).update { prefs }
        assertEquals(prefs.windowByLayout, DesktopPrefsStore(dir).get().windowByLayout)
        assertEquals(prefs.window, DesktopPrefsStore(dir).get().window)
        dir.deleteRecursively()
    }

    @Test fun colorrefIsBgr() {
        assertEquals(0x00332211, WindowChrome.colorref(0x112233))
    }

    /** 1.24.0: a window Windows let go under its minimum is put back, but never past a screen narrower than the minimum. */
    @Test fun aWindowUnderItsMinimumIsPutBack() {
        val min = java.awt.Dimension(960, 600)
        val big = Rectangle(0, 0, 1920, 1080)
        assertNull(MinSizeGuard.fixed(960, 600, min, big))
        assertNull(MinSizeGuard.fixed(1400, 900, min, big))
        assertEquals(java.awt.Dimension(960, 700), MinSizeGuard.fixed(736, 700, min, big))
        assertEquals(java.awt.Dimension(1000, 600), MinSizeGuard.fixed(1000, 400, min, big))
        // 1920x1080 at 250 % is 768 x 432 logical: a window that fits that screen stays
        val small = Rectangle(0, 0, 768, 432)
        assertNull(MinSizeGuard.fixed(728, 392, min, small))
        assertEquals(java.awt.Dimension(728, 392), MinSizeGuard.fixed(500, 300, min, small))
        // one pixel of rounding is fine
        assertNull(MinSizeGuard.fixed(959, 599, min, big))
        assertEquals(java.awt.Dimension(960, 600), MinSizeGuard.fixed(600, 600, min, null))
    }

    /** Review S2: a platform that keeps pushing back gets three fixes in two seconds, then the guard stands aside. */
    @Test fun theGuardStopsFightingAfterThreeFixes() {
        val g = MinSizeGuard
        g.resetForTest()
        try {
            assertTrue(g.allow(0)); assertTrue(g.allow(100)); assertTrue(g.allow(200))
            assertFalse(g.allow(300))
            assertFalse(g.allow(2_000))
            assertTrue(g.allow(2_101))
        } finally { g.resetForTest() }
    }
}
