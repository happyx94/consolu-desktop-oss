package com.lulabs.consolu.desktop.term

import com.lulabs.consolu.desktop.term.OutputWords.Level
import org.junit.Assert.assertEquals
import org.junit.Test

/** 1.18.0: which words in a line of output get coloured. */
class OutputWordsTest {
    private fun words(line: String) = OutputWords.find(line).map { line.substring(it.start, it.end) to it.level }

    @Test fun errorsAndWarnings() {
        assertEquals(listOf("ERROR" to Level.ERROR), words("2026-01-01 10:00:01 ERROR db: timeout"))
        assertEquals(listOf("failed" to Level.ERROR), words("Job for nginx.service failed because the control process exited"))
        assertEquals(listOf("denied" to Level.ERROR), words("ls: cannot open directory '/root': Permission denied"))
        assertEquals(listOf("refused" to Level.ERROR), words("ssh: connect to host 192.0.2.7 port 22: Connection refused"))
        assertEquals(listOf("Warning" to Level.WARNING), words("Warning: Permanently added '192.0.2.7' to the list of known hosts."))
        assertEquals(listOf("[ERR" to Level.ERROR).map { it.first.drop(1) to it.second }, words("[ERR] disk full"))
        assertEquals(listOf("err" to Level.ERROR), words("err: no space left"))
        assertEquals(listOf("failed" to Level.ERROR, "deprecated" to Level.WARNING), words("build failed; option -x is deprecated."))
    }

    @Test fun onlyWholeWords() {
        assertEquals(emptyList<Any>(), words("tail -f /var/log/nginx/error.log"))
        assertEquals(emptyList<Any>(), words("cd /srv/errors/ && ls"))
        assertEquals(emptyList<Any>(), words("pytest --fail-fast -x"))
        assertEquals(emptyList<Any>(), words("fail2ban-client status sshd"))
        assertEquals(emptyList<Any>(), words("terrors and interrupts"))
        assertEquals(emptyList<Any>(), words("the err variable is nil"))
        assertEquals(emptyList<Any>(), words(""))
    }

    @Test fun aCountOfNoneIsNotAProblem() {
        assertEquals(emptyList<Any>(), words("0 errors, 0 warnings"))
        assertEquals(emptyList<Any>(), words("No errors found"))
        assertEquals(emptyList<Any>(), words("Errors: 0"))
        assertEquals(emptyList<Any>(), words("warnings=0"))
        assertEquals(listOf("errors" to Level.ERROR), words("3 errors, 0 warnings"))
        assertEquals(listOf("Errors" to Level.ERROR), words("Errors: 12"))
        assertEquals(listOf("error" to Level.ERROR), words("error 0x80070005"))
    }

    /** 1.19.0 (review N4): a 0 right after a singular word is a value, not a count of none. */
    @Test fun aZeroAfterOneWordIsAValue() {
        assertEquals(listOf("error" to Level.ERROR), words("error: 0 is out of range"))
        assertEquals(listOf("Warning" to Level.WARNING), words("Warning: 0 bytes free on /var"))
        assertEquals(emptyList<Any>(), words("Error: 0"))
        assertEquals(emptyList<Any>(), words("Warnings: 0 (ignored)"))
    }

    /** 1.19.0 (review S8): Chinese counts of none. */
    @Test fun aChineseCountOfNoneIsNotAProblem() {
        assertEquals(emptyList<Any>(), words("沒有錯誤"))
        assertEquals(emptyList<Any>(), words("编译完成，没有错误"))
        assertEquals(emptyList<Any>(), words("0 個錯誤，0 個警告"))
        assertEquals(emptyList<Any>(), words("無警告"))
        assertEquals(emptyList<Any>(), words("錯誤：0"))
        assertEquals(listOf("錯誤" to Level.ERROR), words("共 10 個錯誤"))
        assertEquals(listOf("錯誤" to Level.ERROR), words("錯誤：0x80070005"))
        assertEquals(listOf("錯誤" to Level.ERROR), words("錯誤：20 個檔案無法讀取"))
        // 1.20.0 (review N9): a value with a decimal point isn't a count of none
        assertEquals(listOf("錯誤" to Level.ERROR), words("v1.0 錯誤"))
        assertEquals(listOf("錯誤" to Level.ERROR), words("Python 3.0 錯誤"))
        assertEquals(listOf("失敗" to Level.ERROR), words("連線失敗 0.5 秒後重試"))
        // review S5: a full stop before or after the 0 is still a count of none
        assertEquals(emptyList<Any>(), words("Build succeeded. 0 個錯誤"))
        assertEquals(emptyList<Any>(), words("錯誤：0."))
    }

    @Test fun chineseOutput() {
        assertEquals(listOf("錯誤" to Level.ERROR), words("套件安裝發生錯誤"))
        assertEquals(listOf("警告" to Level.WARNING, "失敗" to Level.ERROR), words("警告：連線失敗"))
    }

    /** Text printed after a colour reset carries the terminal's own text colour: that is plain text, not the program's. */
    @Test fun theTerminalsOwnTextColourCountsAsPlain() {
        val own = com.jediterm.terminal.TerminalColor { com.jediterm.core.Color(0xDDDDDD) }
        val style = com.jediterm.terminal.model.StyleState().apply { setDefaultStyle(com.jediterm.terminal.TextStyle(own, null)); reset() }
        val buf = com.jediterm.terminal.model.TerminalTextBuffer(60, 4, style, 100)
        buf.lock()
        try {
            buf.writeString(0, 1, com.jediterm.terminal.model.CharBuffer("build failed with 2 errors"))
            style.setCurrent(com.jediterm.terminal.TextStyle(com.jediterm.terminal.TerminalColor.index(2), null))
            buf.writeString(0, 2, com.jediterm.terminal.model.CharBuffer("0 failed, all passed"))
        } finally { buf.unlock() }
        val withOwn = OutputHighlighter(buf, { true }, own) { }
        withOwn.scan()
        assertEquals(listOf("build failed with 2 errors" to listOf("failed")), withOwn.marked())
        // negative control: without knowing the terminal's colour nothing counts as plain (what 1.18.0's first build did)
        val without = OutputHighlighter(buf, { true }, null) { }
        without.scan()
        assertEquals(emptyList<Any>(), without.marked())
    }

    /** What is drawn, not just what was asked for: JediTerm draws only one highlight per line. */
    @Test fun theMarkedWordIsTheOneDrawnRed() {
        val style = com.jediterm.terminal.model.StyleState()
        val buf = com.jediterm.terminal.model.TerminalTextBuffer(80, 4, style, 100)
        val lines = listOf("build failed with 3 errors and 0 warnings", "warning: option -x is deprecated", "deprecated flag; the job failed")
        buf.lock()
        try { lines.forEachIndexed { i, l -> buf.writeString(0, i + 1, com.jediterm.terminal.model.CharBuffer(l)) } } finally { buf.unlock() }
        val hl = OutputHighlighter(buf, { true }, null) { }
        hl.scan()
        assertEquals(listOf(lines[0] to listOf("failed"), lines[1] to listOf("warning"), lines[2] to listOf("failed")), hl.marked())
        for ((row, word) in listOf(0 to "failed", 1 to "warning", 2 to "failed")) {
            val fg = HashMap<Int, com.jediterm.terminal.TerminalColor?>()
            buf.lock()
            try {
                buf.getLine(row).process(row, object : com.jediterm.terminal.StyledTextConsumer {
                    override fun consume(x: Int, y: Int, st: com.jediterm.terminal.TextStyle, chars: com.jediterm.terminal.model.CharBuffer, startRow: Int) {
                        for (k in 0 until chars.length) fg[x + k] = st.foreground
                    }
                    override fun consumeNul(x: Int, y: Int, nulIndex: Int, st: com.jediterm.terminal.TextStyle, chars: com.jediterm.terminal.model.CharBuffer, startRow: Int) { }
                    override fun consumeQueue(x: Int, y: Int, nulIndex: Int, startRow: Int) { }
                }, 0)
            } finally { buf.unlock() }
            val at = lines[row].indexOf(word)
            val want = if (word == "warning") com.jediterm.terminal.TerminalColor.index(3) else com.jediterm.terminal.TerminalColor.index(1)
            for (x in lines[row].indices) assertEquals("row $row col $x", if (x in at until at + word.length) want else null, fg[x])
        }
    }
}
