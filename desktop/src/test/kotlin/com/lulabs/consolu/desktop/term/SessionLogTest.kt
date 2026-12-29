package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SessionLogTest {
    private fun strip(vararg chunks: String): String {
        val sb = StringBuilder()
        val s = AnsiStripper { sb.append(it) }
        for (c in chunks) s.feed(c.toCharArray(), 0, c.length)
        s.flushLine()
        return sb.toString()
    }

    @Test fun colorsTitlesAndModesAreStripped() {
        assertEquals("user@web-1:~$ ls\nREADME.md  build\n", strip("\u001b]0;user@web-1: ~\u0007\u001b[01;32muser@web-1\u001b[00m:~$ ls\r\n", "README.md  \u001b[01;34mbuild\u001b[0m\r\n"))
        assertEquals("ok\n", strip("\u001b[?2004h\u001b[2 qok\u001b[?2004l\r\n"))
        // across chunk boundaries, ST-terminated strings, charset selects
        assertEquals("ab\n", strip("a\u001b", "[3", "1mb\u001b]7;file://h/x\u001b", "\\\u001b(B\r\n"))
    }

    @Test fun redrawsAreApplied() {
        // progress bar redrawn with CR
        assertEquals("100%\n", strip(" 10%\r 50%\r100%\r\n"))
        // backspace + erase to end of line (readline editing)
        assertEquals("echo hi\n", strip("echo hx\b\u001b[Ki\r\n"))
        // cursor left + overwrite
        assertEquals("abX\n", strip("abc\u001b[1DX\r\n"))
        assertEquals("a       b\n", strip("a\tb\n"))
    }

    @Test fun writesAFileAndNamesItSafely() {
        val f = Files.createTempFile("consolu-log", ".log").toFile()
        try {
            val l = SessionLog(f)
            val s = "\u001b[1mhello\u001b[0m\r\nworld"
            l.write(s.toCharArray(), 0, s.length)
            l.close()
            assertEquals("hello" + System.lineSeparator() + "world", f.readText())
            assertTrue(l.closed)
        } finally { f.delete() }
        val n = SessionLogs.fileName("a/b:c*?", java.time.LocalDateTime.of(2026, 12, 28, 3, 15))
        assertEquals("a_b_c__ 2026-12-28 0315.log", n)
    }

    @Test fun eachChunkIsOnDiskBeforeClose() {
        val f = Files.createTempFile("consolu-log", ".log").toFile()
        try {
            val l = SessionLog(f)
            val s = "done\r\n"
            l.write(s.toCharArray(), 0, s.length)
            // a quiet session: nothing more arrives, the pane stays open
            assertEquals("done" + System.lineSeparator(), f.readText())
            l.close()
        } finally { f.delete() }
    }

    @Test fun aWriteErrorStopsTheLogAndSaysSoOnce() {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val full = object : java.io.OutputStream() {
            override fun write(b: Int) { throw java.io.IOException("No space left on device") }
            override fun write(b: ByteArray, off: Int, len: Int) { throw java.io.IOException("No space left on device") }
        }
        val l = SessionLog(java.io.File("unused.log"), full) { calls.incrementAndGet() }
        val s = "line\r\n"
        l.write(s.toCharArray(), 0, s.length)
        l.write(s.toCharArray(), 0, s.length)
        l.close()
        assertTrue(l.failed)
        assertEquals(1, calls.get())
    }

    @Test fun aPickedFileIsReplacedUnlessAppending() {
        val f = Files.createTempFile("consolu-log", ".log").toFile()
        try {
            f.writeText("old run" + System.lineSeparator())
            val s = "new\r\n"
            SessionLog(f).apply { write(s.toCharArray(), 0, s.length); close() }
            assertEquals("new" + System.lineSeparator(), f.readText())
            SessionLog(f, append = true).apply { write(s.toCharArray(), 0, s.length); close() }
            assertEquals("new" + System.lineSeparator() + "new" + System.lineSeparator(), f.readText())
        } finally { f.delete() }
    }
}
