package com.lulabs.consolu.desktop.term

import com.jediterm.core.util.TermSize
import com.jediterm.terminal.CursorShape
import com.jediterm.terminal.TerminalDisplay
import com.jediterm.terminal.TtyBasedArrayDataStream
import com.jediterm.terminal.TtyConnector
import com.jediterm.terminal.emulator.JediEmulator
import com.jediterm.terminal.model.JediTerminal
import com.jediterm.terminal.model.StyleState
import com.jediterm.terminal.model.TerminalSelection
import com.jediterm.terminal.model.TerminalTextBuffer
import com.lulabs.consolu.desktop.i18n.tr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * 1.6.0: PromptMarks against JediTerm's real emulator (no window): the quiet cd for every prompt shape, prompt jumps
 * and the last output. Scripted shells run everywhere; real bash and zsh (under `script`, for a real terminal) run
 * where they are installed (the Linux CI job requires them).
 */
class PromptMarksTest {
    private class NullDisplay : TerminalDisplay {
        override fun setCursor(x: Int, y: Int) {}
        override fun setCursorShape(s: CursorShape?) {}
        override fun beep() {}
        override fun scrollArea(a: Int, b: Int, c: Int) {}
        override fun setCursorVisible(v: Boolean) {}
        override fun useAlternateScreenBuffer(v: Boolean) {}
        override fun getWindowTitle(): String = ""
        override fun setWindowTitle(t: String) {}
        override fun getSelection(): TerminalSelection? = null
        override fun ambiguousCharsAreDoubleWidth(): Boolean = false
        override fun terminalMouseModeSet(m: com.jediterm.terminal.emulator.mouse.MouseMode) {}
        override fun setMouseFormat(f: com.jediterm.terminal.emulator.mouse.MouseFormat) {}
    }

    /** Output source: chunks handed to the emulator as they come; [typed] collects what the "shell" was sent. */
    private open class Feed : TtyConnector {
        val q = LinkedBlockingQueue<String>()
        val typed = StringBuffer()
        @Volatile var open = true
        private var cur = ""
        override fun read(buf: CharArray, offset: Int, length: Int): Int {
            while (cur.isEmpty()) {
                if (!open) return -1
                cur = q.poll(50, TimeUnit.MILLISECONDS) ?: ""
            }
            val n = minOf(length, cur.length)
            cur.toCharArray(buf, offset, 0, n); cur = cur.substring(n)
            return n
        }
        override fun write(bytes: ByteArray) { write(String(bytes, Charsets.UTF_8)) }
        override fun write(s: String) { typed.append(s) }
        override fun isConnected() = open
        override fun waitFor() = 0
        override fun ready() = cur.isNotEmpty() || q.isNotEmpty()
        override fun getName() = "feed"
        override fun close() { open = false }
    }

    /** JediTerm's emulator wired the way TerminalView wires it (clearing done on the terminal under the buffer lock). */
    private class Term(cols: Int, rows: Int, val src: TtyConnector, history: Int = 500) {
        val style = StyleState()
        val buf = TerminalTextBuffer(cols, rows, style, history)
        val term = JediTerminal(NullDisplay(), buf, style)
        val marks = PromptMarks()
        @Volatile var drained = 0L
        init {
            val watch = MarkWatch(src, marks, { MarkWatch.spot(buf, term.cursorX, term.cursorY) }, { r -> buf.getLine(r) },
                atomically = { f -> buf.lock(); try { f() } finally { buf.unlock() } },
                clearUp = { n -> PromptMarks.clearUp(term, buf, n) })
            val emu = JediEmulator(TtyBasedArrayDataStream(watch), term)
            Thread({ try { while (emu.hasNext()) { emu.next(); drained = System.nanoTime() } } catch (_: Throwable) { } }, "emu").apply { isDaemon = true }.start()
        }
        fun screen(): List<String> { buf.lock(); try { return (0 until buf.height).map { buf.getLine(it).text.trimEnd() } } finally { buf.unlock() } }
        fun all(): List<String> { buf.lock(); try { return (-buf.historyLinesCount until buf.height).map { buf.getLine(it).text.trimEnd() } } finally { buf.unlock() } }
        fun lastOutput(): String? { val (a, z) = marks.lastOutput() ?: return null; buf.lock(); try { return PromptMarks.textBetween(a, z, -buf.historyLinesCount, buf.height) { buf.getLine(it) } } finally { buf.unlock() } }
        fun promptRows(): List<Int> { buf.lock(); try { return PromptMarks.rowsOf(marks.promptLines(), -buf.historyLinesCount, buf.height) { buf.getLine(it) } } finally { buf.unlock() } }
        fun resize(w: Int, h: Int) = PromptMarks.resizing(marks, buf, { term.cursorY - 1 }) { term.resize(TermSize(w, h), com.jediterm.terminal.RequestOrigin.User) }
        /** Until everything sent so far has been drawn: nothing left to read and the emulator quiet for 150 ms (5 s at most). */
        fun settle() {
            val end = System.currentTimeMillis() + 15_000 // 1.19.0: 5 s was short on a loaded build machine
            Thread.sleep(60)
            while (System.currentTimeMillis() < end) {
                if (!src.ready() && System.nanoTime() - drained > 150_000_000L) return
                Thread.sleep(25)
            }
        }
    }

    private fun waitFor(ms: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(30) }
        return cond()
    }

    private val esc = "\u001b"
    private fun osc7(p: String) = "$esc]7;file://web-1$p\u0007"

    /**
     * A shell drawing [prompt] for folder p after reporting it; a cd + Enter echoes, then (as a shell does) runs and
     * draws the next prompt. [transient] = redraw the finished prompt as "> line" first (powerlevel10k's transient
     * prompt: up to the prompt's start, clear, a short prompt).
     */
    private fun scripted(prompt: (String) -> String, promptRows: Int, transient: Boolean, cols: Int = 80) {
        val f = Feed()
        val t = Term(cols, 12, f)
        f.q.put("Last login: today\r\nkeep-me\r\n")
        f.q.put(osc7("/home/ci") + prompt("/home/ci"))
        t.settle()
        assertTrue(t.marks.armTidy("/srv/app 1"))
        val line = " cd '/srv/app 1'"
        f.q.put(line)                                   // the shell's echo of the typed line
        f.q.put("\r\n")
        if (transient) f.q.put((if (promptRows > 1) "$esc[${promptRows}A" else "$esc[1A") + "\r$esc[J> $line\r\n")
        f.q.put(osc7("/srv/app 1") + prompt("/srv/app 1"))
        t.settle()
        val s = t.screen()
        assertTrue(s.toString(), s.contains("keep-me") && (cols < 20 || s.contains("Last login: today")))
        assertTrue("cd line gone: $s", s.none { "cd '" in it })
        assertTrue("old prompt gone: $s", s.none { "/home/ci" in it })
        assertEquals(s.toString(), 1, s.count { "/srv/app 1" in it })
        // the new prompt sits right under the lines above, no gap
        val k = s.indexOf("keep-me")
        assertEquals(s.toString(), prompt("/srv/app 1").replace("\r\n", "\n").split('\n').first().trimEnd(), s[k + 1])
        // nothing more to tidy: a later report of the same folder leaves the screen alone
        f.q.put("\r\n" + osc7("/srv/app 1") + prompt("/srv/app 1"))
        t.settle()
        assertEquals(2, t.screen().count { "/srv/app 1" in it })
        f.close()
    }

    @Test fun oneLinePrompt() = scripted({ p -> "ci@web-1:$p\$ " }, 1, transient = false)
    @Test fun twoLinePrompt() = scripted({ p -> "[$p]\r\n\$ " }, 2, transient = false)
    @Test fun blankLineThenTwoLines() = scripted({ p -> "\r\n[$p] on main\r\n❯ " }, 3, transient = false)
    @Test fun transientPromptRedrawsShorter() = scripted({ p -> "\r\n[$p]\r\n❯ " }, 3, transient = true)
    @Test fun wrappedCdLineOnANarrowPane() = scripted({ p -> "[$p]\r\n\$ " }, 2, transient = false, cols = 12)

    /**
     * 1.18.0: a prompt that starts with a blank line keeps it after the quiet cd when the pane's width changes later
     * (a new pane settling its size did this; the new prompt then sat right under the lines above).
     */
    @Test fun theBlankLineBeforeTheNewPromptSurvivesAWidthChange() {
        for (w in listOf(60, 100)) {
            val f = Feed(); val t = Term(80, 24, f)
            fun prompt(p: String) = osc7(p) + "\r\n[$p]\r\n\$ "
            f.q.put("ready\r\n" + prompt("/home/ci")); t.settle()
            assertTrue(t.marks.armTidy("/srv/app-1"))
            f.q.put(" cd '/srv/app-1'\r\n" + prompt("/srv/app-1")); t.settle()
            assertEquals(t.screen().toString(), listOf("ready", "", "[/srv/app-1]", "\$"), t.screen().take(4))
            t.resize(w, 24); t.settle()
            assertEquals("width $w: ${t.screen()}", listOf("ready", "", "[/srv/app-1]", "\$"), t.screen().take(4))
            f.close()
        }
    }

    /** 1.18.0: error and warning words get coloured on screen and in the scrollback, through a resize, and not twice. */
    @Test fun outputWordsAreMarkedOnAndOffScreen() {
        val f = Feed(); val t = Term(60, 6, f)
        var on = true
        val hl = OutputHighlighter(t.buf, { on }, null) { }
        f.q.put("ok line\r\nERROR disk full\r\n$esc[31mfailed$esc[0m by the program\r\nsee error.log\r\n"); t.settle()
        hl.scan()
        assertEquals(listOf("ERROR disk full" to listOf("ERROR")), hl.marked())
        // scrolled into the scrollback (and lines that went by between two passes): still marked, newly there too
        f.q.put("Warning: low memory\r\n" + (1..10).joinToString("") { "row $it\r\n" }); t.settle()
        hl.scan()
        assertEquals(setOf("ERROR disk full" to listOf("ERROR"), "Warning: low memory" to listOf("Warning")), hl.marked().toSet())
        // a narrower pane rewraps every line: marked again on the new lines, each once
        t.resize(40, 6); t.settle()
        hl.scan()
        assertEquals(setOf("ERROR disk full" to listOf("ERROR"), "Warning: low memory" to listOf("Warning")), hl.marked().toSet())
        assertEquals(0, hl.scan())
        // a burst between two passes: the word far up it, already in the scrollback, is found too
        f.q.put("fatal: bad object\r\n" + (1..50).joinToString("") { "burst $it\r\n" }); t.settle()
        hl.scan()
        assertTrue(hl.marked().toString(), hl.marked().contains("fatal: bad object" to listOf("fatal")))
        // off: nothing marked
        // lines the terminal let go of are forgotten (a long session with many resizes doesn't pile them up)
        repeat(8) { i -> t.resize(if (i % 2 == 0) 50 else 40, 6); t.settle(); hl.scan() }
        f.q.put((1..300).joinToString("") { "more $it\r\n" }); t.settle(); hl.scan()
        assertTrue("remembered ${hl.remembered()}", hl.remembered() <= 500 + 6 + 500)
        assertEquals(setOf("ERROR disk full" to listOf("ERROR"), "Warning: low memory" to listOf("Warning"), "fatal: bad object" to listOf("fatal")), hl.marked().toSet())
        on = false; hl.reset(); hl.scan()
        assertEquals(emptyList<Any>(), hl.marked())
        on = true; hl.reset(); hl.scan()
        assertEquals(setOf("ERROR disk full" to listOf("ERROR"), "Warning: low memory" to listOf("Warning"), "fatal: bad object" to listOf("fatal")), hl.marked().toSet())
        f.close()
    }

    /** 1.18.0: Chinese words are kept as two cells per character (a filler after each): they're still found. */
    @Test fun chineseWordsAreMarkedInARealTerminal() {
        val f = Feed(); val t = Term(60, 6, f)
        val hl = OutputHighlighter(t.buf, { true }, null) { }
        f.q.put("警告：連線失敗\r\n警告：磁碟快滿了\r\n一切正常\r\n"); t.settle()
        hl.scan()
        assertEquals(listOf("警告：連線失敗" to listOf("失敗"), "警告：磁碟快滿了" to listOf("警告")), hl.marked())
        f.close()
    }

    /** 1.19.0 (review S4): only output is coloured, not the command as typed, nor what is being typed at the prompt. */
    @Test fun typedCommandsAreNotColoured() {
        val f = Feed(); val t = Term(60, 10, f)
        val hl = OutputHighlighter(t.buf, { true }, null, command = { t.marks.isCommand(it) },
            typing = { t.marks.typingLines(t.term.cursorY - 1) { r -> t.buf.getLine(r) } }) { }
        val c = "$esc]133;C\u0007"; val d = "$esc]133;D;1\u0007"
        f.q.put(osc7("/home/ci") + "$esc]133;A\u0007\$ "); t.settle()
        f.q.put("echo build failed\r\n" + c + "build failed\r\n" + d + osc7("/home/ci") + "$esc]133;A\u0007\$ git commit -m 'fix error'"); t.settle()
        hl.scan()
        assertEquals(listOf("build failed" to listOf("failed")), hl.marked())
        // the typed line becomes a command too once it runs; its output is coloured
        f.q.put("\r\n" + c + "error: nothing to commit\r\n" + d + osc7("/home/ci") + "$esc]133;A\u0007\$ "); t.settle()
        hl.scan()
        assertEquals(listOf("build failed" to listOf("failed"), "error: nothing to commit" to listOf("error")), hl.marked())
        // a cleared screen reuses those lines for output: that output is coloured
        f.q.put("clear\r\n" + c + "$esc[H$esc[2Jwarning: disk almost full\r\n" + d + osc7("/home/ci") + "$esc]133;A\u0007\$ "); t.settle()
        hl.scan()
        assertTrue(hl.marked().toString(), hl.marked().any { it == ("warning: disk almost full" to listOf("warning")) })
        f.close()
    }

    /**
     * 1.20.0 (1.19 review S6): a shell that reports its folder but never marks where output starts (bash before 4.4 has
     * no PS0): a running command's output is coloured as it arrives, not only once the command ends.
     */
    @Test fun runningOutputIsColouredWithoutOutputMarks() {
        val f = Feed(); val t = Term(60, 10, f)
        val hl = OutputHighlighter(t.buf, { true }, null, command = { t.marks.isCommand(it) },
            typing = { t.marks.typingLines(t.term.cursorY - 1) { r -> t.buf.getLine(r) } }) { }
        f.q.put(osc7("/home/ci") + "\$ make\r\nerror: missing header\r\nstill building"); t.settle()
        hl.scan()
        assertEquals(listOf("error: missing header" to listOf("error")), hl.marked())
        // the line being typed at (the cursor's row) still isn't
        f.q.put("\r\n" + osc7("/home/ci") + "\$ git commit -m 'fix error'"); t.settle()
        hl.scan()
        assertEquals(listOf("error: missing header" to listOf("error")), hl.marked())
        f.close()
    }

    /** 1.20.0 review M3: without output marks, a long line being typed that wraps isn't coloured on any of its rows. */
    @Test fun aWrappedLineBeingTypedIsNotColouredWithoutOutputMarks() {
        val f = Feed(); val t = Term(30, 10, f)
        val hl = OutputHighlighter(t.buf, { true }, null, command = { t.marks.isCommand(it) },
            typing = { t.marks.typingLines(t.term.cursorY - 1) { r -> t.buf.getLine(r) } }) { }
        f.q.put(osc7("/home/ci") + "\$ git commit -m 'fix the error in the parser and more words'"); t.settle()
        hl.scan()
        assertEquals(emptyList<Pair<String, List<String>>>(), hl.marked())
        f.close()
    }

    /** 1.20.0 (review N8): a typed command that wraps onto more rows when the pane gets narrower stays a command. */
    @Test fun aCommandWrappedByAResizeStaysACommand() {
        val f = Feed(); val t = Term(60, 10, f)
        val hl = OutputHighlighter(t.buf, { true }, null, command = { t.marks.isCommand(it) },
            typing = { t.marks.typingLines(t.term.cursorY - 1) { r -> t.buf.getLine(r) } }) { }
        val c = "$esc]133;C\u0007"; val d = "$esc]133;D;0\u0007"
        f.q.put(osc7("/home/ci") + "$esc]133;A\u0007\$ "); t.settle()
        f.q.put("git commit -m 'a long message that ends with error'\r\n" + c + "done\r\n" + d + osc7("/home/ci") + "$esc]133;A\u0007\$ "); t.settle()
        hl.scan()
        assertEquals(emptyList<Pair<String, List<String>>>(), hl.marked())
        PromptMarks.resizing(t.marks, t.buf, { t.term.cursorY - 1 }) { t.term.resize(TermSize(20, 10), com.jediterm.terminal.RequestOrigin.User) }
        hl.reset(); hl.scan()
        assertEquals(emptyList<Pair<String, List<String>>>(), hl.marked())
        f.close()
    }

    @Test fun aFailedCdLeavesEverything() {
        val f = Feed(); val t = Term(80, 12, f)
        f.q.put("keep-me\r\n" + osc7("/home/ci") + "\$ "); t.settle()
        t.marks.armTidy("/gone")
        f.q.put(" cd '/gone'\r\nbash: cd: /gone: No such file or directory\r\n" + osc7("/home/ci") + "\$ "); t.settle()
        val s = t.screen()
        assertTrue(s.toString(), s.any { "No such file" in it } && s.any { "cd '/gone'" in it })
        f.close()
    }

    /** direnv, nvm or a chpwd hook printing on cd: that message must stay (no command marks: the text check). */
    @Test fun whatTheCdPrintsStays() {
        val f = Feed(); val t = Term(80, 12, f)
        f.q.put("keep-me\r\n" + osc7("/home/ci") + "[/home/ci]\r\n\$ "); t.settle()
        t.marks.armTidy("/srv")
        f.q.put(" cd '/srv'\r\ndirenv: error /srv/.envrc is blocked\r\n" + osc7("/srv") + "[/srv]\r\n\$ "); t.settle()
        val s = t.screen()
        assertTrue(s.toString(), s.any { "direnv: error" in it } && s.any { "cd '/srv'" in it })
        f.close()
    }

    /** The same with a shell that marks commands: output between C and D keeps everything, none clears. */
    @Test fun markedOutputOfTheCdStays() {
        val f = Feed(); val t = Term(80, 12, f)
        f.q.put("keep-me\r\n" + osc7("/home/ci") + "[/home/ci]\r\n\$ "); t.settle()
        t.marks.armTidy("/srv")
        f.q.put(" cd '/srv'\r\n$esc]133;C\u0007a b c\r\n$esc]133;D;0\u0007" + osc7("/srv") + "[/srv]\r\n\$ "); t.settle()
        assertTrue(t.screen().toString(), t.screen().any { it == "a b c" } && t.screen().any { "[/home/ci]" in it })
        t.marks.armTidy("/opt")
        f.q.put(" cd '/opt'\r\n$esc]133;C\u0007$esc]133;D;0\u0007" + osc7("/opt") + "[/opt]\r\n\$ "); t.settle()
        val s = t.screen()
        assertTrue(s.toString(), s.any { it == "a b c" } && s.none { "cd '/opt'" in it } && s.count { it == "[/opt]" } == 1)
        // the cd's empty output didn't replace the last real one
        assertEquals("a b c", t.lastOutput())
        f.close()
    }

    /** A prompt start (133 A) sent before the report is in the cleared rows: it isn't kept as a prompt. */
    @Test fun clearedPromptMarksAreDropped() {
        val f = Feed(); val t = Term(80, 12, f)
        val a = "$esc]133;A\u0007"
        f.q.put("keep-me\r\n" + a + osc7("/home/ci") + "\$ "); t.settle()
        val before = t.promptRows().size
        t.marks.armTidy("/srv")
        f.q.put(" cd '/srv'\r\n" + a + osc7("/srv") + "\$ "); t.settle()
        assertTrue(t.screen().none { "cd '" in it })
        val rows = t.promptRows()
        assertEquals(before, rows.size)
        assertEquals("\$", t.all()[rows.last() + t.buf.historyLinesCount])
        f.close()
    }

    /** 1.7.0: marks in the cleared rows go by identity, even when a jump pruned the list after the cd was armed. */
    @Test fun clearedMarksGoAfterAPrune() {
        val f = Feed(); val t = Term(80, 12, f)
        val a = "$esc]133;A\u0007"
        f.q.put("keep-me\r\n" + a + osc7("/home/ci") + "[/home/ci]\r\n\$ "); t.settle()
        t.marks.armTidy("/srv")
        t.marks.prunePrompts { false }                  // what a jump does to prompts it can't find
        f.q.put(" cd '/srv'\r\n" + a + osc7("/srv") + "[/srv]\r\n\$ "); t.settle()
        assertTrue(t.screen().toString(), t.screen().none { "cd '" in it })
        val all = t.all(); val rows = t.promptRows()
        assertEquals("$rows $all", 1, rows.size)
        assertEquals("[/srv]", all[rows.single() + t.buf.historyLinesCount])
        f.close()
    }

    /** 1.7.0: PowerShell-style marks (output start sent before the line break) still count an empty cd as empty. */
    @Test fun outputStartBeforeTheLineBreakStillTidies() {
        val f = Feed(); val t = Term(80, 12, f)
        val c = "$esc]133;C\u0007"; val d = "$esc]133;D;0\u0007"
        f.q.put("keep-me\r\n" + osc7("/home/ci") + "PS /home/ci> "); t.settle()
        t.marks.armTidy("/srv")
        f.q.put(" cd '/srv'" + c + "\r\n" + d + osc7("/srv") + "PS /srv> "); t.settle()
        val s = t.screen()
        assertTrue(s.toString(), s.none { "cd '" in it } && s.none { "/home/ci" in it } && s[s.indexOf("keep-me") + 1] == "PS /srv>")
        // and a cd that does print keeps its line
        t.marks.armTidy("/opt")
        f.q.put(" cd '/opt'" + c + "\r\nhello from direnv\r\n" + d + osc7("/opt") + "PS /opt> "); t.settle()
        assertTrue(t.screen().toString(), t.screen().any { "cd '/opt'" in it } && t.screen().any { it == "hello from direnv" })
        f.close()
    }

    /**
     * 1.8.0: the cursor row isn't found before a resize but is after (a height change keeps every line): 1.6.0 counted
     * from row -1 and moved each prompt mark past the end of the buffer, so they were all lost. Now they stay put.
     */
    @Test fun heightResizeWithoutTheCursorRowBeforeKeepsTheMarks() {
        val f = Feed(); val t = Term(40, 8, f)
        fun cmd(c: String, out: String) = f.q.put("$c\r\n$esc]133;C\u0007$out$esc]133;D;0\u0007" + osc7("/srv") + "\$ ")
        f.q.put(osc7("/srv") + "\$ ")
        for (i in 1..6) cmd("n$i", "o$i\r\n")
        t.settle()
        val before = t.promptRows().size
        assertTrue("prompts marked: $before", before >= 6)
        var calls = 0
        PromptMarks.resizing(t.marks, t.buf, { if (calls++ == 0) -100_000 else t.term.cursorY - 1 }) { t.term.resize(TermSize(40, 14), com.jediterm.terminal.RequestOrigin.User) }
        val all = t.all()
        val rows = t.promptRows()
        assertEquals("$rows $all", before, rows.size)
        for (r in rows) assertTrue("$r $all", all[r + t.buf.historyLinesCount].startsWith("\$"))
    }

    /** 1.8.0: a scrollbar tip shows a prompt with Chinese in it as typed, and a prompt that looks like HTML as text. */
    @Test fun tickTipTextIsPlain() {
        val f = Feed(); val t = Term(30, 4, f)
        f.q.put("[/srv/\u4e2d\u6587] \$ "); t.settle()
        t.buf.lock()
        val raw = try { t.buf.getLine(0).text } finally { t.buf.unlock() }
        assertEquals("[/srv/\u4e2d\u6587] \$", tickTipText(raw))
        assertEquals("\u200B<HTML><img src=x>", tickTipText("<HTML><img src=x>  "))
        assertEquals("ls", tickTipText("ls   "))
    }

    /**
     * 1.8.0: a selection across a line the terminal wrapped copies as the one line it was: no line break where it
     * wrapped and a space at the very edge kept. A wide character that didn't fit in the last column leaves a blank
     * cell there, which the buffer can't tell from a typed space, so that one copies with a space before it (as in
     * several other terminals); still one line.
     */
    @Test fun copyAcrossAWrappedLineKeepsItWhole() {
        val f = Feed(); val t = Term(20, 6, f)
        val cases = listOf(
            "echo " + "a".repeat(14) + "bbbb",      // wraps in the middle of a word
            "x".repeat(19) + " yyyy",               // a space in the last column
        )
        val wide = "x".repeat(19) + "\u4e2d\u6587 ok"     // a wide character that doesn't fit in the last column
        for (c in cases) {
            f.q.put("$esc[H$esc[2J" + c); t.settle()
            t.buf.lock()
            val text = try {
                assertTrue("row 0 is wrapped for '$c'", t.buf.getLine(0).isWrapped)
                com.jediterm.terminal.model.SelectionUtil.getSelectionText(
                    TerminalSelection(com.jediterm.core.compatibility.Point(0, 0), com.jediterm.core.compatibility.Point(19, 1)), t.buf)
            } finally { t.buf.unlock() }
            // the selection runs to the end of the second row, which ends the line: one line break there, none inside
            assertEquals(c + "\n", CopyText.trimLines(text))
        }
        f.q.put("$esc[H$esc[2J" + wide); t.settle()
        t.buf.lock()
        val text = try {
            com.jediterm.terminal.model.SelectionUtil.getSelectionText(
                TerminalSelection(com.jediterm.core.compatibility.Point(0, 0), com.jediterm.core.compatibility.Point(19, 1)), t.buf)
        } finally { t.buf.unlock() }
        assertEquals("x".repeat(19) + " \u4e2d\u6587 ok\n", CopyText.trimLines(text))
    }

    /** 1.7.0: when the cursor row can't be found, a resize moves no spot to a wrong line. */
    @Test fun resizeWithoutTheCursorRowMovesNothingWrong() {
        val f = Feed(); val t = Term(40, 8, f)
        fun cmd(c: String, out: String) = f.q.put("$c\r\n$esc]133;C\u0007$out$esc]133;D;0\u0007" + osc7("/srv") + "\$ ")
        f.q.put(osc7("/srv") + "\$ ")
        for (i in 1..12) cmd("n$i", "o$i " + "w".repeat(30) + "\r\n")
        t.settle()
        PromptMarks.resizing(t.marks, t.buf, { -100_000 }) { t.term.resize(TermSize(20, 8), com.jediterm.terminal.RequestOrigin.User) }
        val all = t.all()
        // whatever is left must sit on prompts: no mark moved onto output rows
        for (r in t.promptRows()) assertTrue("$r $all", all[r + t.buf.historyLinesCount].startsWith("\$"))
        // 1.9.0 (in place of 1.7.0's "at most 13"): with the cursor row lost, no mark can be followed through the
        // reflow, so all 13 are dropped rather than kept on a guess
        assertEquals(13, all.count { it.startsWith("\$") })
        assertEquals(emptyList<Int>(), t.promptRows())
        // and the marks keep working: the prompt after the next command is found, and that command's output
        // (the prompt that was open during the resize may lose its mark: its row couldn't be followed)
        cmd("after", "x\r\n"); t.settle()
        val after = t.all()
        val rows = t.promptRows()
        assertTrue("$rows $after", rows.isNotEmpty() && rows.last() + t.buf.historyLinesCount == after.lastIndexOf("\$"))
        for (r in rows) assertTrue("$r $after", after[r + t.buf.historyLinesCount].startsWith("\$"))
        assertEquals("$rows $after", 1, rows.size)   // exactly the one prompt written after the resize
        assertEquals("x", t.lastOutput())
        f.close()
    }

    /** 1.7.0: a command's exit code from OSC 133 D: non-zero marks its prompt as failed; the mark follows a resize. */
    @Test fun failedCommandsAreMarked() {
        val f = Feed(); val t = Term(40, 8, f)
        fun cmd(c: String, out: String, code: String) = f.q.put("$c\r\n$esc]133;C\u0007$out$esc]133;D;$code\u0007" + osc7("/srv") + "\$ ")
        f.q.put(osc7("/srv") + "\$ ")
        cmd("true", "", "0"); cmd("false", "", "1"); cmd("ls nope", "no such file\r\n", "2"); cmd("echo ok", "ok\r\n", "0")
        f.q.put("plain\r\n$esc]133;C\u0007x\r\n$esc]133;D\u0007" + osc7("/srv") + "\$ ")   // no code: not a failure
        for (i in 1..8) cmd("n$i", "o$i\r\n", "0")
        t.settle()
        fun failedTexts(): List<String> { t.buf.lock(); try { val all = t.all(); return PromptMarks.rowsOf(t.marks.failedLines(), -t.buf.historyLinesCount, t.buf.height) { t.buf.getLine(it) }.map { all[it + t.buf.historyLinesCount] } } finally { t.buf.unlock() } }
        assertEquals(listOf("\$ false", "\$ ls nope"), failedTexts())
        val r0 = t.marks.rev
        t.resize(25, 8)
        assertEquals(listOf("\$ false", "\$ ls nope"), failedTexts())
        assertTrue(t.marks.rev != r0)
        // marks that left the buffer go when prompts are pruned
        t.marks.prunePrompts { false }
        assertTrue(t.marks.failedLines().isEmpty())
        f.close()
    }

    /** 1.11.0: a command that ran a second or more keeps how long it took on its prompt; quick ones keep nothing. */
    @Test fun howLongACommandTookIsKept() {
        val f = Feed(); val t = Term(40, 8, f)
        f.q.put(osc7("/srv") + "\$ ")
        f.q.put("quick\r\n$esc]133;C\u0007x\r\n$esc]133;D;0\u0007" + osc7("/srv") + "\$ "); t.settle()
        f.q.put("slow\r\n$esc]133;C\u0007"); t.settle()
        Thread.sleep(1_200)
        f.q.put("y\r\n$esc]133;D;3\u0007" + osc7("/srv") + "\$ "); t.settle()
        fun took(): Map<String, Long?> { t.buf.lock(); try {
            val all = t.all(); val ls = t.marks.promptLines()
            return PromptMarks.rowsOf(ls, -t.buf.historyLinesCount, t.buf.height) { t.buf.getLine(it) }
                .associate { r -> all[r + t.buf.historyLinesCount] to t.marks.tookMs(t.buf.getLine(r)) }
        } finally { t.buf.unlock() } }
        val m = took()
        assertEquals(m.toString(), null, m["\$ quick"])
        val ms = m["\$ slow"]
        assertTrue(m.toString(), ms != null && ms >= 1_000 && ms < 60_000)
        assertEquals(3, t.marks.exitCode(t.marks.promptLines().first { l -> t.marks.tookMs(l) != null }))
        t.resize(25, 8)
        assertTrue(took().toString(), took()["\$ slow"] == ms)
        t.marks.prunePrompts { false }
        assertTrue(t.marks.promptLines().isEmpty())
        f.close()
    }

    /** 1.11.0: the words for it. */
    @Test fun commandTimeWords() {
        assertEquals(tr("took.s", 0L), CommandTime.short(400))
        assertEquals(tr("took.s", 59L), CommandTime.short(59_999))
        assertEquals(tr("took.ms", 1L, 0L), CommandTime.short(60_000))
        assertEquals(tr("took.ms", 2L, 14L), CommandTime.short(134_000))
        assertEquals(tr("took.hm", 1L, 3L), CommandTime.short(3_780_000))
        assertEquals("\$ ls", CommandTime.tip("\$ ls", null, null))
        assertEquals(tr("mark.tip.failed", "\$ false", 1), CommandTime.tip("\$ false", 1, null))
        assertEquals(tr("mark.tip.took", "\$ make", tr("took.s", 4L)), CommandTime.tip("\$ make", null, 4_200))
        assertEquals(tr("mark.tip.failed_took", "\$ make", 2, tr("took.s", 4L)), CommandTime.tip("\$ make", 2, 4_200))
        assertEquals(tr("termx.notify.doneIn", tr("took.ms", 2L, 14L)), CommandTime.notice(134_000, 0))
        assertEquals(tr("termx.notify.doneIn", tr("took.s", 12L)), CommandTime.notice(12_000, null))
        assertEquals(tr("termx.notify.doneFailIn", tr("took.s", 40L), 2), CommandTime.notice(40_000, 2))
    }

    /** 1.7.0: an old connection still draining after a reconnect writes no marks into the new session. */
    @Test fun aDrainingOldConnectionWritesNoMarks() {
        val m = PromptMarks()
        val old = m.newSession()
        val now = m.newSession()
        val spot = PromptMarks.Spot(com.jediterm.terminal.model.TerminalLine(), 0, 0, 80)
        m.passed(PromptMarks.Hit.PromptStart, spot, session = old)
        assertTrue(m.promptLines().isEmpty())
        m.passed(PromptMarks.Hit.PromptStart, spot, session = now)
        assertEquals(1, m.promptLines().size)
    }

    /** A new connection in the same terminal: an output start from the old one doesn't pair with the new one's end. */
    @Test fun aNewSessionForgetsHalfMarks() {
        val f = Feed(); val t = Term(80, 12, f)
        f.q.put(osc7("/srv") + "\$ ls\r\n$esc]133;C\u0007half"); t.settle()
        t.marks.newSession()
        f.q.put("\r\n--- reconnected ---\r\n$esc]133;D;0\u0007" + osc7("/srv") + "\$ "); t.settle()
        assertNull(t.lastOutput())
        f.close()
    }

    @Test fun aPromptNotAtTheLeftEdgeIsNotTidied() {
        val f = Feed(); val t = Term(80, 12, f)
        f.q.put("keep-me" + osc7("/home/ci") + "\$ "); t.settle()      // no line break before the report
        t.marks.armTidy("/srv")
        f.q.put(" cd '/srv'\r\n" + osc7("/srv") + "\$ "); t.settle()
        assertTrue(t.screen().toString(), t.screen().any { it.startsWith("keep-me") })
        assertTrue(t.screen().any { "cd '/srv'" in it })
        f.close()
    }

    @Test fun scrolledScreenStillTidiesTheRightRows() {
        val f = Feed(); val t = Term(40, 6, f)
        f.q.put((1..10).joinToString("") { "line$it\r\n" } + osc7("/home/ci") + "[/home/ci]\r\n\$ "); t.settle()
        t.marks.armTidy("/srv")
        f.q.put(" cd '/srv'\r\n" + osc7("/srv") + "[/srv]\r\n\$ "); t.settle()
        val all = t.all()
        assertTrue(all.toString(), all.contains("line10") && all.none { "/home/ci" in it } && all.none { "cd '" in it })
        assertEquals(all.toString(), "[/srv]", all[all.indexOf("line10") + 1])
        f.close()
    }

    @Test fun promptsAndTheLastOutput() {
        val f = Feed(); val t = Term(30, 8, f)
        fun cmd(c: String, out: String) {
            f.q.put("$c\r\n$esc]133;C\u0007$out$esc]133;D;0\u0007" + osc7("/srv") + "\$ ")
        }
        f.q.put(osc7("/srv") + "\$ ")
        cmd("ls", "a\r\nb\r\n")
        cmd("echo long", "x".repeat(45) + "\r\n")          // wraps on 30 columns: joined again
        for (i in 1..6) cmd("n$i", "o$i\r\n")             // scrolls the first prompts into the scrollback
        cmd("true", "")
        t.settle()
        // the last command printed nothing
        assertEquals("", t.lastOutput())
        cmd("printf", "first\r\n  second  \r\n")
        t.settle()
        assertEquals("first\n  second", t.lastOutput())
        val rows = t.promptRows()
        assertEquals(rows.toString(), 11, rows.size)       // one per prompt, scrolled ones included
        assertTrue(rows.first() < 0)                        // in the scrollback
        assertEquals(rows[rows.size - 2], PromptMarks.jumpTarget(rows, rows.last(), -1))
        assertNull(PromptMarks.jumpTarget(rows, rows.last(), 1))
        assertNull(PromptMarks.jumpTarget(rows, rows.first(), -1))
        f.close()
    }

    /** A width change rewraps every line into new ones: the prompts and the last output follow (a split does this). */
    @Test fun afterAResize() {
        val f = Feed(); val t = Term(40, 8, f)
        fun cmd(c: String, out: String) = f.q.put("$c\r\n$esc]133;C\u0007$out$esc]133;D;0\u0007" + osc7("/srv") + "\$ ")
        f.q.put(osc7("/srv") + "\$ ")
        for (i in 1..12) cmd("n$i", "o$i\r\n")
        cmd("long", "z".repeat(50) + "\r\nend\r\n")
        t.settle()
        for ((w, h) in listOf(30 to 8, 25 to 6, 60 to 10)) {
            t.resize(w, h)
            val all = t.all()
            val rows = t.promptRows()
            assertEquals("$w columns: $all", 14, rows.size)
            for (r in rows) assertTrue(all.toString(), all[r + t.buf.historyLinesCount].startsWith("\$"))
            assertEquals("z".repeat(50) + "\nend", t.lastOutput())
        }
        cmd("again", "fresh\r\n"); t.settle()
        assertEquals("fresh", t.lastOutput())
        assertEquals(15, t.promptRows().size)
        f.close()
    }

    /** A full scrollback drops its oldest lines while rewrapping: what's still found is the right text. */
    @Test fun resizeWithAFullScrollback() {
        val f = Feed(); val t = Term(40, 6, f, history = 20)
        fun cmd(c: String, out: String) = f.q.put("$c\r\n$esc]133;C\u0007$out$esc]133;D;0\u0007" + osc7("/srv") + "\$ ")
        f.q.put(osc7("/srv") + "\$ ")
        for (i in 1..12) cmd("n$i", "o$i " + "w".repeat(35) + "\r\n")   // 39 chars: one row at 40, two at 20
        cmd("last", "x".repeat(30) + "\r\n")
        t.settle()
        t.resize(20, 6)
        val all = t.all()
        val rows = t.promptRows()
        assertTrue(rows.toString(), rows.isNotEmpty())
        for (r in rows) assertTrue("$r $all", all[r + t.buf.historyLinesCount].startsWith("\$"))
        assertEquals("x".repeat(30), t.lastOutput())
        f.close()
    }

    @Test fun wrappedOutputJoins() {
        val f = Feed(); val t = Term(30, 8, f)
        f.q.put(osc7("/srv") + "\$ echo\r\n$esc]133;C\u0007" + "y".repeat(45) + "\r\n$esc]133;D;0\u0007" + osc7("/srv") + "\$ ")
        t.settle()
        assertEquals("y".repeat(45), t.lastOutput())
        f.close()
    }

    @Test fun tidyTextNeedsTheSpotOnScreen() {
        val a = com.jediterm.terminal.model.TerminalLine(); val b = com.jediterm.terminal.model.TerminalLine()
        val from = PromptMarks.Spot(a, 3, 0, 80)
        assertEquals("$esc[2A\r$esc[J", PromptMarks.tidyText(from, PromptMarks.Spot(b, 5, 0, 80)) { r -> if (r == 3) a else null })
        assertEquals("", PromptMarks.tidyText(from, PromptMarks.Spot(b, 5, 0, 80)) { null })                  // gone
        assertEquals("", PromptMarks.tidyText(from, PromptMarks.Spot(b, 5, 0, 60)) { a })                     // width changed
        assertEquals("", PromptMarks.tidyText(PromptMarks.Spot(a, 3, 4, 80), PromptMarks.Spot(b, 5, 0, 80)) { a })
        assertEquals("", PromptMarks.tidyText(from, PromptMarks.Spot(b, 40, 0, 80)) { r -> if (r == 3) a else null }) // too far up
    }

    // ------------------------------------------------------------------------------------------- real shells

    /** A real shell in a real terminal (`script` gives it a pty), its output into the emulator. */
    private class ShellFeed(cmd: List<String>, env: Map<String, String>) : Feed() {
        val p: Process = ProcessBuilder(cmd).redirectErrorStream(true).apply { environment().putAll(env) }.start()
        init {
            Thread({
                val r = p.inputStream.reader(Charsets.UTF_8)
                val b = CharArray(4096)
                try { while (true) { val n = r.read(b); if (n < 0) break; q.put(String(b, 0, n)) } } catch (_: Exception) { }
                open = false
            }, "sh-out").apply { isDaemon = true }.start()
        }
        override fun write(s: String) { super.write(s); p.outputStream.write(s.toByteArray(Charsets.UTF_8)); p.outputStream.flush() }
        override fun close() { super.close(); p.destroyForcibly() }
    }

    private fun exe(name: String): File? {
        if (System.getProperty("os.name").lowercase().contains("win")) return null
        val dirs = listOf("/bin", "/usr/bin") + System.getenv("PATH").orEmpty().split(File.pathSeparator)
        val f = dirs.filter { it.isNotEmpty() }.map { File(it, name) }.firstOrNull { it.canExecute() }
        if (f == null) check(System.getenv("CONSOLU_REQUIRE_SHELLS") != "1") { "$name is missing" }
        return f
    }

    /**
     * [shell] reads [rc] (the Settings → Terminal lines plus a prompt), then Consolu's quiet cd runs exactly as in the
     * app: wait for the report + a quiet prompt, arm, type the cd and Run on connect.
     */
    private fun realShell(shell: String, rcBody: String, args: (File) -> List<String>, env: Map<String, String> = emptyMap(),
                          promptShown: (List<String>, File) -> Boolean = { s, home -> s.any { it.contains(home.name) || it.contains("~") } }) {
        val sh = exe(shell) ?: return
        val script = exe("script") ?: return
        val dir = File(System.getProperty("java.io.tmpdir"), "consolu-marks-" + System.nanoTime()).apply { mkdirs() }
        val target = File(dir, "app one").apply { mkdirs() }
        val home = File(dir, "home").apply { mkdirs() }
        // 1.11.0 deflake: a distribution's system bashrc can print a sudo hint into a fresh HOME. .hushlogin keeps it out;
        // and the cd is only armed once the screen has stopped changing, so nothing late lands after keep-me.
        File(home, ".hushlogin").writeText("")
        File(home, ".sudo_as_admin_successful").writeText("")
        try {
            val rc = File(home, if (shell == "zsh") ".zshrc" else ".bashrc")
            rc.writeText("stty cols 80 rows 24 2>/dev/null\n" + ShellSetup.snippet(shell) + rcBody + "\necho keep-me\n")
            val f = ShellFeed(listOf(script.path, "-qfec", args(rc).joinToString(" ") { "'$it'" }.let { "${sh.path} $it" }, "/dev/null"),
                mapOf("HOME" to home.path, "TERM" to "xterm-256color", "ZDOTDIR" to home.path, "HISTFILE" to File(home, "hist").path) + env)
            val t = Term(80, 24, f)
            assertTrue("prompt: ${t.screen()}", waitFor(shellWait()) { t.screen().any { it.contains("keep-me") } && promptShown(t.screen(), home) })
            assertTrue("screen settles: ${t.screen()}", settled(t))
            assertTrue(t.marks.armTidy(target.path))
            f.write(" cd '${target.path}'\recho started-here\r")
            assertTrue("after cd: ${t.screen()}", waitFor(shellWait()) { t.screen().count { it.trimEnd() == "started-here" } == 1 && t.screen().last { it.isNotBlank() }.let { l -> !l.contains("started-here") } })
            // (1.17.0: the rest of that prompt drawn and quiet, instead of a fixed pause)
            assertTrue("after cd, settles: ${t.screen()}", settled(t))
            val s = t.screen()
            assertTrue("$shell: lines above kept: $s", s.contains("keep-me"))
            assertTrue("$shell: no cd line: $s", s.none { "cd '" in it })
            assertTrue("$shell: old prompt gone: $s", s.none { it.contains("[~]") || it.contains("[${home.path}]") })
            // new prompt right under keep-me (blank first line of the prompt allowed)
            val k = s.indexOf("keep-me")
            val next = s.drop(k + 1).first { it.isNotBlank() }
            // (with a transient prompt, the new prompt has already been redrawn short for the command typed into it)
            assertTrue("$shell: prompt under keep-me: $s", next.contains("app one") || next.startsWith(">"))
            // the last output and the prompts, from the same real shell
            f.write("printf 'one\\ntwo\\n'\r")
            assertTrue("printf: ${t.screen()}", waitFor(shellWait()) { t.lastOutput() == "one\ntwo" })
            // 1.17.0: the output's end mark comes just before the folder report that marks the next prompt, and the
            // emulator thread can be a moment behind on a busy machine: wait for that prompt instead of reading at once
            assertTrue("prompts: ${t.promptRows()} ${t.screen()}", waitFor(shellWait()) { t.promptRows().size >= 3 })
            f.write("exit\r")
            f.close()
        } finally { dir.deleteRecursively() }
    }

    /**
     * The screen stayed the same for a while (600 ms, longer on a loaded machine; [slow]) within 30 s: the shell's startup
     * output is all in. 1.19.0: the quiet spell and the limit grow with the machine's load, so a busy build box doesn't
     * read a shell that is merely slow to draw as settled (or give up on it).
     */
    private fun settled(t: Term): Boolean {
        val quiet = (600 * slow()).toLong()
        var last = t.screen(); var since = System.currentTimeMillis(); val end = since + 30_000
        while (System.currentTimeMillis() < end) {
            Thread.sleep(100)
            val now = t.screen()
            if (now != last) { last = now; since = System.currentTimeMillis() } else if (System.currentTimeMillis() - since >= quiet) return true
        }
        return false
    }

    /** 1.19.0: 1.0 on an idle machine, up to 4.0 when the load is well above the cores (real-shell waits scale by it). */
    private fun slow(): Double {
        val load = java.lang.management.ManagementFactory.getOperatingSystemMXBean().systemLoadAverage
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        return if (load <= 0) 1.0 else (load / cores).coerceIn(1.0, 4.0)
    }

    /** A real-shell wait: [ms] on an idle machine, longer under load, never less than 20 s. */
    private fun shellWait(ms: Long = 20_000) = maxOf(20_000L, (ms * slow()).toLong())

    private val twoLineBash = "PS1='\\n[\\w]\\n\$ '\n"
    private val twoLineZsh = "PROMPT=\$'\\n[%~]\\n\$ '\n"

    @Test fun realBashTwoLinePrompt() = realShell("bash", twoLineBash, { rc -> listOf("--noprofile", "--rcfile", rc.path, "-i") })

    /** bash has no transient prompt; PS0 (printed after Enter) redrawing the finished prompt shorter does the same. */
    @Test fun realBashShorterRedraw() = realShell("bash", twoLineBash + "PS0='\\e[3A\\r\\e[J> ran\\n'\"\${PS0-}\"\n",
        { rc -> listOf("--noprofile", "--rcfile", rc.path, "-i") })

    /**
     * 1.10.0: a real starship prompt (blank line, folder line, then ❯), with Consolu's bash lines before starship's own
     * init, the order its docs give. Runs where a starship binary is on PATH or in CONSOLU_STARSHIP (a folder); skipped
     * otherwise, so CI doesn't download anything.
     */
    @Test fun realBashStarship() {
        val dirs = listOfNotNull(System.getenv("CONSOLU_STARSHIP")) + System.getenv("PATH").orEmpty().split(File.pathSeparator)
        val star = dirs.filter { it.isNotEmpty() }.map { File(it, "starship") }.firstOrNull { it.canExecute() } ?: return
        realShell("bash", "eval \"\$('${star.path}' init bash)\"\n", { rc -> listOf("--noprofile", "--rcfile", rc.path, "-i") },
            env = mapOf("STARSHIP_CONFIG" to "/nonexistent/starship.toml", "STARSHIP_LOG" to "error"),
            promptShown = { s, _ -> s.any { it.trimStart().startsWith("❯") } })
    }

    // (NO_GLOBAL_RCS: the system-wide zshrc of the distribution stays out of it; only the lines above count)
    @Test fun realZshTwoLinePrompt() = realShell("zsh", twoLineZsh, { _ -> listOf("-o", "NO_GLOBAL_RCS", "-i") })

    /** The transient prompt powerlevel10k and others use: the finished prompt is redrawn short with zle reset-prompt. */
    @Test fun realZshTransientPrompt() = realShell("zsh", twoLineZsh +
        "zle-line-finish() { PROMPT='> '; zle reset-prompt }\nzle -N zle-line-finish\n" +
        "__p2() { PROMPT=\$'\\n[%~]\\n\$ ' }\nautoload -Uz add-zsh-hook && add-zsh-hook precmd __p2\n", { _ -> listOf("-o", "NO_GLOBAL_RCS", "-i") })
}
