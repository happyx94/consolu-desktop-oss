package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** TerminalPrefs is the one source of terminal settings: one instance per data dir, persisted, clamped, listeners told. */
class TerminalPrefsTest {
    @Test fun oneInstancePerDirAndPersisted() {
        val dir = Files.createTempDirectory("consolu-tp").toFile()
        try {
            val a = TerminalPrefs.init(dir)
            assertSame(a, TerminalPrefs.init(dir))
            assertSame(a, TerminalPrefs.get())
            var heard: TerminalPrefs.Values? = null
            a.addListener { heard = it }
            a.update { it.copy(fontFamily = "Consolas", fontSize = 99, scrollback = 50_000, copyOnSelect = true) }
            assertEquals(TerminalPrefs.MAX_SIZE, a.values.fontSize)
            assertEquals(a.values, heard)
            assertTrue(File(dir, "terminal_prefs.properties").isFile)
            val other = Files.createTempDirectory("consolu-tp2").toFile()
            try {
                TerminalPrefs.init(other)          // a different dir is a different instance …
                val back = TerminalPrefs.init(dir) // … and re-reading the first dir gets its saved values
                assertEquals(TerminalPrefs.Values("Consolas", TerminalPrefs.MAX_SIZE, 50_000, true), back.values)
            } finally { other.deleteRecursively() }
        } finally { dir.deleteRecursively() }
    }

    /** 0.1.15: the Ctrl+V and bell-notification switches persist; defaults are Ctrl+V = paste, notify = on. */
    @Test fun ctrlVAndNotifyPersist() {
        assertEquals(false, TerminalPrefs.Values().ctrlVSendsLiteral)
        assertEquals(true, TerminalPrefs.Values().notifyBell)
        val dir = Files.createTempDirectory("consolu-tp3").toFile()
        val other = Files.createTempDirectory("consolu-tp4").toFile()
        try {
            assertEquals(false, TerminalPrefs.Values().pasteRunsLine)   // 1.8.0: a pasted line waits for Enter by default
            TerminalPrefs.init(dir).update { it.copy(ctrlVSendsLiteral = true, notifyBell = false, fontSize = 3, pasteRunsLine = true) }
            assertEquals(TerminalPrefs.MIN_SIZE, TerminalPrefs.get().values.fontSize)
            TerminalPrefs.init(other)
            val back = TerminalPrefs.init(dir).values
            assertEquals(true, back.ctrlVSendsLiteral)
            assertEquals(false, back.notifyBell)
            assertEquals(true, back.pasteRunsLine)
        } finally { dir.deleteRecursively(); other.deleteRecursively() }
    }

    /** 0.1.1: the glyph fallback walks a chain instead of stopping at Monospaced (Hangul boxes on the Windows test PC, 0.1.0). */
    @Test fun pickFallbackWalksTheChain() {
        val draws = mapOf("Monospaced" to 0, "Malgun Gothic" to -1, "Microsoft JhengHei" to -1)
        assertEquals("Malgun Gothic", TerminalPrefs.pickFallback(listOf("Monospaced", "Malgun Gothic", "Microsoft JhengHei")) { draws.getValue(it) })
        // none draws the whole run: the longest prefix wins; none draws anything: null (keep the terminal font)
        assertEquals("B", TerminalPrefs.pickFallback(listOf("A", "B", "C")) { mapOf("A" to 1, "B" to 3, "C" to 0).getValue(it) })
        assertEquals(null, TerminalPrefs.pickFallback(listOf("A", "B")) { 0 })
        assertEquals("Monospaced", TerminalPrefs.glyphFallbacks().first())
        assertTrue(TerminalPrefs.GLYPH_FALLBACKS.contains("Malgun Gothic"))
    }

    /** 1.25.0 (fix review NIT9): the terminal and the Swing menus try Windows' Chinese faces from one list, in the same order. */
    @Test fun oneListOfChineseFaces() {
        val w = com.lulabs.consolu.desktop.ui.theme.CjkFaces.WINDOWS
        assertEquals("Microsoft JhengHei UI", w.first())
        assertEquals(w, TerminalPrefs.GLYPH_FALLBACKS.filter { it in w })
        assertEquals(w, com.lulabs.consolu.desktop.ui.theme.SwingFonts.CJK_CHAIN.take(w.size))
        // Korean still goes first in the terminal (its Hangul fix), Traditional Chinese first in the menus
        assertEquals(listOf("Monospaced", "Malgun Gothic"), TerminalPrefs.GLYPH_FALLBACKS.take(2))
    }

    /** On a real Windows box every sample script of utf8-test.txt has a fallback that draws it whole. */
    @Test fun windowsDrawsHangulAndCjk() {
        org.junit.Assume.assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        for (sample in listOf("안녕하세요 한국어", "繁體中文：你好，世界！", "こんにちは", "┌─┬─┐ ░▒▓█")) {
            val run = sample.toCharArray()
            val fam = TerminalPrefs.pickFallback(TerminalPrefs.glyphFallbacks()) { f -> java.awt.Font(f, java.awt.Font.PLAIN, 13).canDisplayUpTo(run, 0, run.size) }
            assertTrue("no fallback for $sample in ${TerminalPrefs.glyphFallbacks()}", fam != null && java.awt.Font(fam, java.awt.Font.PLAIN, 13).canDisplayUpTo(run, 0, run.size) == -1)
            println("glyph fallback for $sample -> $fam")
        }
    }

    /** 1.23.0: the user's own words to colour persist, one line each, not too long. */
    @Test fun ownWordsPersist() {
        assertEquals("", TerminalPrefs.Values().redWords)
        val dir = Files.createTempDirectory("consolu-tp-words").toFile()
        val other = Files.createTempDirectory("consolu-tp-words2").toFile()
        try {
            val a = TerminalPrefs.init(dir)
            a.update { it.copy(redWords = "OOMKilled, 逾時", yellowWords = "retrying\nslow") }
            assertEquals("retrying slow", a.values.yellowWords)
            a.update { it.copy(redWords = "x".repeat(5_000)) }
            assertEquals(TerminalPrefs.MAX_WORDS_TEXT, a.values.redWords.length)
            // 1.23.0 (review M1): a full list, 40 words of 60 characters, fits
            val full = (1..40).joinToString(", ") { "w%02d".format(it) + "x".repeat(57) }
            a.update { it.copy(redWords = full) }
            assertEquals(full, a.values.redWords)
            assertEquals(OutputWords.Extra.MAX_WORDS, OutputWords.Extra.words(a.values.redWords).size)
            a.update { it.copy(redWords = "OOMKilled, 逾時") }
            TerminalPrefs.init(other)
            val back = TerminalPrefs.init(dir)
            assertEquals("OOMKilled, 逾時", back.values.redWords)
            assertEquals("retrying slow", back.values.yellowWords)
        } finally { dir.deleteRecursively(); other.deleteRecursively() }
    }

    /** 1.24.0: times in Log to file: off until turned on, and kept. */
    @Test fun logTimesPersist() {
        assertEquals(false, TerminalPrefs.Values().logTimes)
        val dir = Files.createTempDirectory("consolu-tp-times").toFile()
        val other = Files.createTempDirectory("consolu-tp-times2").toFile()
        try {
            TerminalPrefs.init(dir).update { it.copy(logTimes = true) }
            TerminalPrefs.init(other)
            assertEquals(false, TerminalPrefs.get().values.logTimes)
            assertEquals(true, TerminalPrefs.init(dir).values.logTimes)
        } finally { dir.deleteRecursively(); other.deleteRecursively() }
    }
}
