package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun closingALogStuckOnASlowDriveNeverHoldsTheCaller() {
        // a drive that hangs mid-write: the reader thread's write sits inside the stream until released
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val slow = object : java.io.OutputStream() {
            override fun write(b: Int) { write(byteArrayOf(b.toByte()), 0, 1) }
            override fun write(b: ByteArray, off: Int, len: Int) { entered.countDown(); release.await(10, java.util.concurrent.TimeUnit.SECONDS) }
        }
        val l = SessionLog(java.io.File("unused.log"), slow, onFail = null)
        val s = "stuck\r\n"
        val reader = Thread { l.write(s.toCharArray(), 0, s.length) }.apply { isDaemon = true; start() }
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            // what stopLog does: the close is handed to the log thread, so the caller (the UI thread) goes on at once
            val t0 = System.nanoTime()
            LogIo.run { l.close() }
            assertTrue("close held the caller", (System.nanoTime() - t0) / 1_000_000 < 500)
            assertFalse(l.closed)
        } finally {
            // never leave the shared log thread parked on the fake drive
            release.countDown()
        }
        reader.join(5_000)
        assertTrue(LogIo.drain())
        assertTrue(l.closed)
    }

    @Test fun logThreadRunsOpensAndClosesInOrder() {
        val seen = java.util.Collections.synchronizedList(ArrayList<Int>())
        for (i in 1..20) LogIo.run { seen += i }
        LogIo.run { throw IllegalStateException("a failed close doesn't stop the thread") }
        LogIo.run { seen += 21 }
        assertTrue(LogIo.drain())
        assertEquals((1..21).toList(), seen.toList())
    }

    /** 1.23.0: a stray C1 character (mis-decoded text) doesn't silence the log; a string that never ends is given up on. */
    @Test fun strayBytesDontStopTheLog() {
        assertEquals("nave\nok\n", strip("na\u009eve\r\nok\r\n"))
        assertEquals("a b\n", strip("a \u009b\u0090\u0098\u009fb\r\n"))
        // U+009D is a title to the terminal too, ended by BEL
        assertEquals("ok\n", strip("\u009d0;title\u0007ok\r\n"))
        // CAN ends a sequence; a CSI that never ends is dropped after a while
        assertEquals("ok\n", strip("\u001b]0;t\u0018ok\r\n"))
        assertTrue(strip("\u001b[" + "1;".repeat(40) + "\r\nok\r\n").endsWith("ok\n"))
        assertTrue(strip("\u001b]0;" + "t".repeat(TextWatch.STR_MAX + 5) + "\r\nok\r\n").endsWith("ok\n"))
    }

    /** 1.24.0: with times on, each line starts with the time its first character arrived. */
    @Test fun eachLineGetsTheTimeItBegan() {
        var now = java.time.LocalDateTime.of(2027, 1, 2, 9, 41, 7)
        val sb = StringBuilder()
        val st = AnsiStripper({ SessionLogs.stamp(now) }) { sb.append(it) }
        fun feed(s: String) = st.feed(s.toCharArray(), 0, s.length)
        feed("\u001b[32mbuild\u001b[0m sta")
        now = now.plusSeconds(3)
        feed("rted\r\n")                                 // a line in two pieces: the time it began
        feed(" 10%\r")
        now = now.plusSeconds(60)
        feed("100%\r\n")                                 // a progress bar redrawn for a minute: when it began
        feed("\r\n")                                     // an empty line gets the time too
        now = now.plusSeconds(1)
        feed("tail")
        st.flushLine()                                     // the unfinished last line, on stop
        assertEquals("[2027-01-02 09:41:07] build started\n[2027-01-02 09:41:10] 100%\n[2027-01-02 09:42:10]\n[2027-01-02 09:42:11] tail", sb.toString())
        // without times nothing changes
        assertEquals("build started\n", strip("build sta", "rted\r\n"))
        assertEquals("[2027-01-02 09:41:07] ", SessionLogs.stamp(java.time.LocalDateTime.of(2027, 1, 2, 9, 41, 7)))
    }

    @Test fun aTimedLogFileHasTheTimes() {
        val f = Files.createTempFile("consolu-log", ".log").toFile()
        try {
            val at = java.time.LocalDateTime.of(2027, 1, 2, 23, 5, 0)
            val l = SessionLog(f, clock = { at })
            assertTrue(l.timed)
            val s = "deploy done\r\n"
            l.write(s.toCharArray(), 0, s.length)
            l.close()
            assertEquals("[2027-01-02 23:05:00] deploy done" + System.lineSeparator(), f.readText())
            assertFalse(SessionLog(Files.createTempFile("consolu-log", ".log").toFile().also { it.deleteOnExit() }).also { it.close() }.timed)
        } finally { f.delete() }
    }

    /** 1.24.0 (review S1): a prompt that waited, then a typed command: the command gets the time it was typed. */
    @Test fun aLineThatWaitedTakesTheTimeItGrewAgain() {
        var now = java.time.LocalDateTime.of(2027, 1, 2, 9, 0, 0)
        var ms = 0L
        val sb = StringBuilder()
        val st = AnsiStripper({ SessionLogs.stamp(now) }, { ms }) { sb.append(it) }
        st.feed("user@box:~$ ")
        now = now.plusHours(1); ms += 3_600_000
        st.feed("s"); ms += 150; st.feed("ystemctl restart web\r\n")
        // a progress bar redrawn from the start of its line after a pause keeps the time it began
        now = now.plusMinutes(1); ms += 60_000
        st.feed(" 10%")
        now = now.plusMinutes(1); ms += 60_000
        st.feed("\r 90%\r\n")
        assertEquals("[2027-01-02 10:00:00] user@box:~$ systemctl restart web\n[2027-01-02 10:01:00]  90%\n", sb.toString())
    }
}
