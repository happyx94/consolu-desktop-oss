package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

/** 1.22.0: Tell me when text shows ([TextWatch]). */
class TextWatchTest {
    private fun w(t: String) = TextWatch().also { it.watch(t) }

    @Test fun findsTheTextOnceCaseIgnored() {
        val x = w("Server started")
        assertNull(x.feed("booting...\r\n"))
        assertEquals("Server started", x.feed("INFO server STARTED on :8080\r\n"))
        assertNull("once: watching stops", x.needle)
        assertNull(x.feed("Server started again\r\n"))
    }

    @Test fun colourAndOtherSequencesDontGetInTheWay() {
        assertEquals("BUILD SUCCESSFUL", w("BUILD SUCCESSFUL").feed("\u001b[1;32mBUILD\u001b[0m SUCC\u001b[32mESSFUL\u001b[0m in 4s\r\n"))
        assertEquals("ready", w("ready").feed("\u001b]0;title ready\u0007\u001b]8;;https://x.example/\u001b\\link\u001b]8;;\u001b\\ ready"))
        assertNull("a title isn't output", w("secret").feed("\u001b]2;secret\u0007\r\n"))
        assertEquals("a", w("a").feed("\u001b(Ba"))
    }

    @Test fun textSplitAcrossReadsStillCounts() {
        val x = w("Listening on port 3000")
        assertNull(x.feed("Listen"))
        assertNull(x.feed("ing on po\u001b["))
        assertEquals("Listening on port 3000", x.feed("0mrt 3000\n"))
    }

    @Test fun aPromptWithoutALineBreakCounts() {
        assertEquals("password:", w("password:").feed("\r\n[sudo] Password: "))
    }

    @Test fun aLineBreakOrARedrawStartsOver() {
        assertNull(w("done ok").feed("done\r\nok\r\n"))
        // a progress bar redrawn with \r: only what's on the line now counts
        assertNull(w("50% done").feed("50%\r done"))
        assertEquals("100%", w("100%").feed(" 40%\r100%"))
    }

    @Test fun theEchoOfWhatWasTypedIsNotOutput() {
        val x = w("started")
        x.typed("grep started log\r")
        assertNull(x.feed("grep started log\r\n"))
        assertEquals("started", x.feed("12:00 started\r\n"))
        // Backspace in the typed line
        val y = w("abc")
        y.typed("echo abx\babc\r")
        assertNull(y.feed("echo abx\b \babc\r\n"))
        assertEquals("abc", y.feed("abc\r\n"))
        // Ctrl+C drops the typed line
        val z = w("abc")
        z.typed("abc\u0003")
        assertEquals("abc", z.feed("xabc"))
    }

    @Test fun chineseAndTabs() {
        assertEquals("部署完成", w("部署完成").feed("\u001b[32m部署完成\u001b[0m\r\n"))
        assertEquals("a b", w("a\tb").feed("x a\tb"))
    }

    @Test fun cleaning() {
        assertEquals("Server started", TextWatch.clean("  Server started  \n second line"))
        assertNull(TextWatch.clean("   \n  "))
        assertEquals(TextWatch.MAX, TextWatch.clean("x".repeat(500))!!.length)
        assertNull(TextWatch().watch(" "))
        val x = w("a"); x.stop(); assertNull(x.feed("a"))
    }

    @Test fun aLongLineStillMatchesAtItsEnd() {
        assertEquals("needle", w("needle").feed("x".repeat(10_000) + " needle"))
    }

    @Test fun strayBytesDontStopTheWatch() {
        // mis-decoded text with C1 characters (cp1252 ž Ÿ ˜ read as Latin-1) isn't a sequence start
        assertEquals("done", w("done").feed("caf\u009e \u009b\u0090\u0098\u009f still done"))
        // the review's case: ž in the middle of a word, then the text on the next line
        assertEquals("ok", w("ok").feed("na\u009eve\r\nok"))
        // a string that never ends is given up on after STR_MAX chars (an OSC 52 copy can be long, so not sooner)
        val x = w("done")
        assertNull(x.feed("\u001b]0;" + "t".repeat(TextWatch.STR_MAX + 10)))
        assertEquals("done", x.feed("\r\nall done"))
        val long = w("done")
        assertNull("a long OSC 52 copy is still one string", long.feed("\u001b]52;c;" + "QUJD".repeat(5_000) + " done"))
        assertEquals("done", long.feed("\u0007 done"))
        // a CSI that never ends is given up on much sooner
        val y = w("ok")
        assertNull(y.feed("\u001b[" + "1;".repeat(40)))
        assertEquals("ok", y.feed("\r\nok"))
        // CAN / SUB end one at once
        assertEquals("ok", w("ok").feed("\u001b[12\u0018ok"))
        assertEquals("ok", w("ok").feed("\u001b]0;title\u001aok"))
        assertEquals("ok", w("ok").feed("\u001bPdata\u0018ok"))
    }

    /** 1.23.0: the terminal acts on U+009D (it reads a title from there), so the watch skips that title as well. */
    @Test fun anEightBitOscIsATitleLikeTheTerminalReadsIt() {
        assertNull(w("secret").feed("\u009d0;secret\u0007\r\n"))
        assertEquals("done", w("done").feed("\u009d2;x\u0007 done"))
        assertEquals("done", w("done").feed("\u009d2;x\u009c done"))
    }

    /** 1.23.0 (review S1): ↑ history, Tab completion and other line edits: the redrawn line isn't output. */
    @Test fun historyAndCompletionDontCount() {
        // the review's case: ↑ brings back a command that holds the text
        val x = w("started")
        x.typed("\u001b[A")
        assertNull(x.feed("grep started log"))
        x.typed("\r")
        assertNull("the echo of Enter still belongs to the line", x.feed("\r\n"))
        assertEquals("then output counts", "started", x.feed("12:00 started\r\n"))
        // the application-cursor form of ↑ (ESC O A), as less / vim-era shells ask for
        val a = w("started"); a.typed("\u001bOA"); assertNull(a.feed("grep started log"))
        // Tab completion: "sta" + Tab, the shell fills in the rest
        val y = w("started")
        y.typed("grep sta\t")
        assertNull(y.feed("grep sta"))
        assertNull(y.feed("rted log"))
        y.typed("\r")
        assertNull(y.feed("\r\n"))
        assertEquals("started", y.feed("started\r\n"))
        // Ctrl+R history search
        val r = w("deploy done")
        r.typed("\u0012dep")
        assertNull(r.feed("(reverse-i-search)`dep': echo deploy done"))
        // Ctrl+U empties the line: output counts again
        val u = w("started")
        u.typed("\u001b[A\u0015")
        assertEquals("started", u.feed("job started"))
        // Ctrl+C too
        val c = w("started")
        c.typed("sta\t\u0003")
        assertEquals("started", c.feed("\r\njob started"))
    }

    /** 1.23.0: while the typed line holds nothing like the text and wasn't edited, output still counts. */
    @Test fun aPlainTypedLineDoesntHoldOtherTextBack() {
        val x = w("started")
        x.typed("ls -l")
        assertTrue(x.inputOpen)
        assertEquals("a background job printing it right then still counts", "started", x.feed("\r\n[1] job started\r\n"))
        // keys in a full-screen program (vim, less) don't edit a shell line
        val f = w("started")
        f.typed("\u001b[A\t", fullScreen = true)
        assertEquals("started", f.feed("started"))
    }

    /** 1.23.0 (review S1): a snippet or a multi-line paste: each line's echo is skipped, not only the first. */
    @Test fun snippetEchoDoesntCount() {
        // the review's case: watching for "started", a snippet runs `docker logs -f app | grep started`
        val x = w("started")
        x.typed("docker logs -f app | grep started\r")
        assertNull(x.feed("docker logs -f app | grep started\r\n"))
        assertEquals("started", x.feed("app: started\r\n"))
        // two lines sent at once: the second echo comes after the first line break
        val y = w("ready")
        y.typed("cd /srv\recho ready\r")
        assertNull(y.feed("cd /srv\r\n"))
        assertNull(y.feed("$ echo ready\r\n"))
        assertFalse(y.inputOpen)
        assertEquals("ready", y.feed("ready\r\n"))
    }

    /** 1.23.0 (review M2): an earlier line of a snippet prints output before the watched line's echo. */
    @Test fun snippetEchoWaitsForItsOwnLine() {
        // the review's test: `ls` prints two lines before the echo of `echo ready`
        val x = w("ready")
        x.typed("ls\recho ready\r")
        assertNull(x.feed("ls\r\nfile1\r\nfile2\r\n$ echo ready\r\n"))
        assertEquals("ready", x.feed("ready\r\n"))
        // cd, then git pull with output, then the watched command: its echo still doesn't count
        val y = w("started")
        y.typed("cd app\rgit pull\rdocker compose logs -f | grep started\r")
        assertNull(y.feed("$ cd app\r\n$ git pull\r\nUpdating 1a2b..3c4d\r\nFast-forward\r\n 2 files changed\r\n"))
        assertTrue(y.inputOpen)
        assertNull(y.feed("$ docker compose logs -f | grep started\r\n"))
        assertFalse(y.inputOpen)
        assertEquals("started", y.feed("web-1  | server started\r\n"))
        // a long command line the shell redrew with a bare carriage return is still its echo
        val z = w("done")
        z.typed("echo done\r")
        assertNull(z.feed("$ echo do\rne\r\n"))
        assertEquals("done", z.feed("done\r\n"))
    }

    /** 1.23.0 (review M2): an echo that never shows doesn't hold matches back for good. */
    @Test fun aMissedEchoIsLetGo() {
        val x = w("ready")
        x.typed("echo ready\r")
        // the shell doesn't echo: after enough output lines the sent line goes
        repeat(TextWatch.HEAD_LINES) { assertNull(x.feed("line $it ready\r\n")) }
        assertFalse(x.inputOpen)
        assertEquals("ready", x.feed("ready"))
        // … or after a while
        var t = 1_000L
        val y = w("ready").apply { now = { t } }
        y.typed("echo ready\r")
        assertNull(y.feed("ready\r\n"))
        t += TextWatch.HEAD_MS
        assertEquals("ready", y.feed("ready"))
    }

    /** 1.23.0 (review N3): ESC inside an OSC that was never ended starts the next sequence, its chars aren't text. */
    @Test fun escInsideAnOpenOscStartsTheNextSequence() {
        val x = w("32m")
        assertNull(x.feed("\u001b]0;title\u001b[32mgreen\r\n"))
        assertEquals("green", w("green").feed("\u001b]0;title\u001b[32mgreen"))
        // the same inside a DCS; a doubled ESC there is tmux's passthrough and stays inside
        assertEquals("ok", w("ok").feed("\u001bPq\u001b[1mok"))
        assertNull(w("hidden").feed("\u001bPtmux;\u001b\u001b]0;hidden\u0007\u001b\\"))
    }

    /** 1.23.0 (review N4): GNU screen's window title (ESC k … ESC \) isn't output. */
    @Test fun screensTitleIsNotOutput() {
        assertNull(w("secret").feed("\u001bksecret\u001b\\\r\n"))
        assertEquals("ok", w("ok").feed("\u001bkbash\u001b\\ok"))
    }

    /** 1.23.0 (review N1): each watch has its own id, and the hit says which one it answers. */
    @Test fun aHitSaysWhichWatch() {
        val x = TextWatch()
        x.watch("a"); val first = x.id
        x.watch("b"); assertTrue(x.id > first)
        val hit = x.feedHit("b".toCharArray(), 0, 1)
        assertEquals("b", hit?.text); assertEquals(x.id, hit?.id)
    }
}
