package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.1.18: what a paste writes to the shell, "Paste as one line", the card preview and the multi-line check. */
class PasteTextTest {
    private val ESC = "\u001b"

    @Test fun lineBreaksBecomeCrWhateverTheSource() {
        assertEquals("a\rb\rc\r", PasteText.encode("a\r\nb\r\nc\r\n", bracketed = false))   // Windows apps: one Enter per line, not two
        assertEquals("a\rb", PasteText.encode("a\nb", false))
        assertEquals("a\rb", PasteText.encode("a\rb", false))
        assertEquals("a\r\rb", PasteText.encode("a\r\n\r\nb", false))                         // a real blank line stays
        assertEquals("one line", PasteText.encode("one line", false))
    }

    @Test fun bracketedWrapsAndStripsMarkers() {
        assertEquals("$ESC[200~ls\rpwd$ESC[201~", PasteText.encode("ls\r\npwd", bracketed = true))
        // text that tries to end the block early and run the rest stays inside it
        val evil = "echo hi$ESC[201~\rrm -rf ~\r"
        val out = PasteText.encode(evil, true)
        assertTrue(out.startsWith("$ESC[200~") && out.endsWith("$ESC[201~"))
        assertEquals(1, Regex(Regex.escape("$ESC[201~")).findAll(out).count())
        assertFalse(out.removePrefix("$ESC[200~").contains("$ESC[200~"))
    }

    @Test fun oneLineJoinsWithSpaces() {
        assertEquals("docker run --rm -it -v /data:/data image:latest",
            PasteText.oneLine("docker run --rm -it \\\r\n  -v /data:/data \\\r\n  image:latest\r\n"))
        assertEquals("a b c", PasteText.oneLine("a\n\n  b  \n\tc"))
        assertEquals("  keep leading", PasteText.oneLine("  keep leading\n"))
        assertEquals("ends with \\\\ x", PasteText.oneLine("ends with \\\\\nx"))
        assertFalse(PasteText.oneLine("x\ny\r\n").contains('\r') || PasteText.oneLine("x\ny").contains('\n'))
    }

    @Test fun previewShowsFirstLinesCut() {
        val text = (1..8).joinToString("\n") { "line $it" } + "\n"
        val r = PasteRequest(text, PasteGuard.lineCount(text))
        assertEquals(8, r.lines)
        assertEquals(listOf("line 1", "line 2", "line 3", "line 4", "line 5"), r.preview)
        val long = PasteText.preview("x".repeat(500) + "\n\tTAB\u0007bell")
        assertEquals(PasteText.PREVIEW_CHARS, long[0].length); assertTrue(long[0].endsWith("\u2026"))
        assertEquals("    TABbell", long[1])
    }

    @Test fun askOnlyForSeveralLinesWithoutBracketedPaste() {
        assertTrue(PasteGuard.shouldAsk(2, bracketed = false, warn = true))
        assertFalse("bracketed paste: no card", PasteGuard.shouldAsk(5, bracketed = true, warn = true))
        assertFalse("setting off", PasteGuard.shouldAsk(5, bracketed = false, warn = false))
        assertFalse(PasteGuard.shouldAsk(1, false, true))
        assertEquals(1, PasteGuard.lineCount("ls\r\n"))
        assertEquals(2, PasteGuard.lineCount("ls\r\npwd"))
    }

    @Test fun copyTrimsTrailingSpacesPerLine() {
        assertEquals("a\nb\n  c", CopyText.trimLines("a   \nb\u0000\u0000\n  c  "))
        assertEquals("a\r\nb", CopyText.trimLines("a  \r\nb   "))
    }

    @Test fun splitOrC1EndMarkerCannotEndTheBlock() {
        val esc = "\u001b"
        val split = "x ${esc}[2${esc}[201~01~; touch /tmp/pwned"
        val c1 = "x \u009b201~; touch /tmp/pwned"
        for (text in listOf(split, c1)) {
            val out = PasteText.encode(text, bracketed = true)
            assertTrue(out.startsWith(PasteText.START)); assertTrue(out.endsWith(PasteText.END))
            val inner = out.removePrefix(PasteText.START).removeSuffix(PasteText.END)
            assertFalse("no ESC inside: $inner", inner.contains(esc))
            assertFalse("no C1 inside: $inner", inner.any { it in '\u0080'..'\u009f' })
            assertFalse(inner.contains("201~") && (inner.contains(esc) || inner.contains('\u009b')))
            assertEquals(1, Regex(Regex.escape(PasteText.END)).findAll(out).count())
        }
        // printable text, tabs and line breaks still go through
        assertEquals(PasteText.START + "a\tb\rc" + PasteText.END, PasteText.encode("a\tb\nc", bracketed = true))
    }

    /** 1.7.0: one line with its line break waits for Enter; everything else is left alone. */
    @Test fun oneLineLosesItsTrailingBreak() {
        assertEquals("ls -la", PasteText.dropTrailingBreak("ls -la\n"))
        assertEquals("ls -la", PasteText.dropTrailingBreak("ls -la\r\n"))
        assertEquals("ls -la", PasteText.dropTrailingBreak("ls -la  \r\n\r\n"))
        assertEquals("  ls", PasteText.dropTrailingBreak("  ls\n"))
        // no line break: kept exactly, trailing space too
        assertEquals("ls ", PasteText.dropTrailingBreak("ls "))
        // two lines: the paste card / bracketed paste decide, nothing changes here
        assertEquals("a\nb\n", PasteText.dropTrailingBreak("a\nb\n"))
        assertEquals("a\r\nb", PasteText.dropTrailingBreak("a\r\nb"))
        // blank lines before it (copied from a web page) count as nothing
        assertEquals("ls", PasteText.dropTrailingBreak("\nls\n"))
        assertEquals("ls", PasteText.dropTrailingBreak("\r\n\r\nls"))
        // only breaks: left alone
        assertEquals("\n", PasteText.dropTrailingBreak("\n"))
    }
}
