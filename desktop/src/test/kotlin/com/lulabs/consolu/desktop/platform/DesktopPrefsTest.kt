package com.lulabs.consolu.desktop.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DesktopPrefsTest {
    @Test fun roundTrip() {
        val dir = Files.createTempDirectory("consolu-prefs").toFile()
        val s = DesktopPrefsStore(dir)
        assertEquals(DesktopPrefs(), s.get())
        s.update { it.copy(language = "zh_TW", accent = "windows",
            window = DesktopPrefs.WindowBounds(10, 20, 1300, 820, false), lastResults = mapOf("h1" to DesktopPrefs.LastResult(false, 1234L))) }
        val back = DesktopPrefsStore(dir).get()
        assertEquals("zh_TW", back.language)
        assertEquals("windows", back.accent)
        assertEquals(DesktopPrefs.WindowBounds(10, 20, 1300, 820, false), back.window)
        assertEquals(DesktopPrefs.LastResult(false, 1234L), back.lastResults["h1"])
        dir.deleteRecursively()
    }

    /** Files written before terminal settings moved to TerminalPrefs still load (the old keys are ignored). */
    @Test fun legacyTerminalKeysAreIgnored() {
        val dir = Files.createTempDirectory("consolu-prefs-legacy").toFile()
        java.io.File(dir, "desktop_prefs.json").writeText("{\"v\":1,\"language\":\"en\",\"accent\":\"windows\",\"terminal_font_family\":\"Consolas\",\"scrollback_lines\":50000}")
        val p = DesktopPrefsStore(dir).get()
        assertEquals("en", p.language)
        assertEquals("windows", p.accent)
        dir.deleteRecursively()
    }

    @Test fun singleInstanceSecondIsNotPrimary() {
        val dir = Files.createTempDirectory("consolu-si").toFile()
        val a = SingleInstance.acquire(dir)
        assertTrue(a.isPrimary)
        val b = SingleInstance.acquire(dir)
        assertFalse(b.isPrimary)
        b.signalPrimary()
        assertTrue(a.consumeFocusRequest())
        assertFalse(a.consumeFocusRequest())
        a.release()
        dir.deleteRecursively()
    }
}
