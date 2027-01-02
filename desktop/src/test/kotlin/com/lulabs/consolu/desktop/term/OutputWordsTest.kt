package com.lulabs.consolu.desktop.term

import com.lulabs.consolu.desktop.term.OutputWords.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    /** 1.23.0: words of the user's own (Settings → Terminal), red or yellow. */
    @Test fun ownWords() {
        val extra = OutputWords.Extra.of("OOMKilled, out of memory，逾時", "retrying、slow query")
        fun own(line: String) = OutputWords.find(line, extra).map { line.substring(it.start, it.end) to it.level }
        assertEquals(listOf("oomkilled" to Level.ERROR), own("pod web-1 oomkilled"))
        assertEquals(listOf("Out  of memory" to Level.ERROR), own("kernel: Out  of memory: killed process 42"))
        assertEquals(listOf("retrying" to Level.WARNING), own("connect: retrying in 5s"))
        assertEquals(listOf("slow query" to Level.WARNING), own("db: slow query (1.2 s)"))
        // whole words only: not inside another word or a path
        assertEquals(emptyList<Any>(), own("retryingly /var/log/oomkilled.log not-retrying"))
        // Chinese counts anywhere, with the terminal's filler cell after each wide character
        assertEquals(listOf("逾\uE000時\uE000" to Level.ERROR), own("連線逾\uE000時\uE000了"))
        // a built-in word inside a phrase of yours: one mark, the longer one
        val p = OutputWords.Extra.of("error code 137", "")
        assertEquals(listOf("error code 137" to Level.ERROR), OutputWords.find("exit: error code 137", p).map { "exit: error code 137".substring(it.start, it.end) to it.level })
        // the built-in words still work beside them, and nothing of yours = the built-in list only
        assertEquals(listOf("failed" to Level.ERROR, "retrying" to Level.WARNING), own("failed, retrying"))
        assertEquals(words("build failed"), OutputWords.find("build failed", OutputWords.Extra.of("", "")).map { "build failed".substring(it.start, it.end) to it.level })
        assertTrue(OutputWords.Extra.of(" , ,", "").isEmpty)
    }

    @Test fun ownWordListsAreCleanedUp() {
        assertEquals(listOf("OOM", "out of memory"), OutputWords.Extra.words(" OOM ,oom, out   of memory ,, "))
        assertEquals(listOf("逾時", "失聯"), OutputWords.Extra.words("逾時、失聯，逾時"))
        assertEquals(OutputWords.Extra.MAX_WORDS, OutputWords.Extra.words((1..100).joinToString(",") { "w$it" }).size)
        assertEquals(emptyList<String>(), OutputWords.Extra.words("x".repeat(OutputWords.Extra.MAX_LEN + 1)))
        // a word in both lists is red
        val e = OutputWords.Extra.of("timeout", "TIMEOUT, slow")
        assertEquals(listOf("timeout"), e.red); assertEquals(listOf("slow"), e.yellow)
        // a regex character in a word is just a character
        assertEquals(listOf("a+b" to Level.ERROR), OutputWords.find("x a+b y", OutputWords.Extra.of("a+b", "")).map { "x a+b y".substring(it.start, it.end) to it.level })
        assertEquals(emptyList<Any>(), OutputWords.find("x aab y", OutputWords.Extra.of("a+b", "")))
    }

    /** 1.23.0 (review S3): a word of yours that's also a built-in one takes your colour. */
    @Test fun yourWordBeatsTheBuiltInOne() {
        assertEquals(listOf(Level.ERROR), OutputWords.find("warning: x", OutputWords.Extra.of("warning", "")).map { it.level })
        assertEquals(listOf(Level.WARNING), OutputWords.find("connection refused", OutputWords.Extra.of("", "refused")).map { it.level })
    }

    /** 1.23.0 (review N2, N3): an emoji in a word matches; a word of only punctuation is left out. */
    @Test fun ownWordsEmojiAndPunctuation() {
        val e = OutputWords.Extra.of("deploy 🚀 failed", "")
        assertEquals(listOf("deploy 🚀\uE000 failed" to Level.ERROR), OutputWords.find("x deploy 🚀\uE000 failed", e).map { "x deploy 🚀\uE000 failed".substring(it.start, it.end) to it.level })
        assertEquals(listOf("oom"), OutputWords.Extra.words(".,-, :, oom, ..."))
    }

    /** 1.23.0 (review S2): one pattern per list and a plain search first; same hits as a word-by-word look, and its cost. */
    @Test fun aLongListOnBusyOutput() {
        val red = (1..40).map { "svc$it-down" } .joinToString(", ")
        val yellow = (1..40).map { "slow$it" }.joinToString(", ")
        val e = OutputWords.Extra.of(red, yellow)
        val rnd = java.util.Random(7)
        val kinds = listOf("GET /api/v1/items 200 12ms", "worker started job", "db pool size=10 idle=4", "cache miss key=user:%d",
            "retry scheduled in 5s", "request took 830ms", "connection from 10.0.0.%d", "flushed 42 rows to disk")
        val lines = (0 until 10_000).map { i ->
            val base = "2027-01-01T10:%02d:%02d.%03dZ INFO  ".format(i / 600 % 60, i / 10 % 60, i % 1000) + kinds[rnd.nextInt(kinds.size)].format(rnd.nextInt(255))
            when (i % 250) { 0 -> "$base svc${1 + rnd.nextInt(40)}-down"; 1 -> "$base slow${1 + rnd.nextInt(40)}"; 2 -> "$base error"; else -> base }
        }
        // the same hits as 80 separate patterns, the way 1.23.0 first did it
        val old = e.red.map { oldRegex(it) to Level.ERROR } + e.yellow.map { oldRegex(it) to Level.WARNING }
        fun oldFind(l: String): List<OutputWords.Hit> {
            val hits = ArrayList<OutputWords.Hit>()
            for ((re, lv) in old) for (m in re.findAll(l)) hits.add(OutputWords.Hit(m.range.first, m.range.last + 1, lv))
            hits.addAll(OutputWords.find(l))
            val out = ArrayList<OutputWords.Hit>()
            for (h in hits.sortedWith(compareBy<OutputWords.Hit> { it.start }.thenByDescending { it.end })) if (out.isEmpty() || h.start >= out.last().end) out.add(h)
            return out
        }
        var n = 0
        for (l in lines) { val a = OutputWords.find(l, e); assertEquals(l, oldFind(l), a); n += a.size }
        assertTrue(n >= 120)
        fun time(f: (String) -> Any): Double { var best = Double.MAX_VALUE; repeat(5) { val t = System.nanoTime(); for (l in lines) f(l); best = minOf(best, (System.nanoTime() - t) / 1e6) }; return best }
        val before = time { oldFind(it) }
        val after = time { OutputWords.find(it, e) }
        val none = time { OutputWords.find(it) }
        println("OWN_WORDS_TIMING 10k lines, 40+40 words: before %.1f ms, after %.1f ms, built-in only %.1f ms".format(before, after, none))
    }

    private fun oldRegex(word: String): Regex {
        val body = StringBuilder()
        for (c in word) {
            if (c == ' ') { body.append("[ \\t]+"); continue }
            body.append(Regex.escape(c.toString()))
            if (c.code >= 0x1100) body.append(OutputWords.DWC).append('?')
        }
        fun edge(c: Char) = c.isLetterOrDigit() && c.code < 0x2E80
        val before = if (edge(word.first())) "(?<![\\p{L}\\p{N}_/\\\\.-])" else ""
        val after = if (edge(word.last())) "(?![\\p{L}\\p{N}_/\\\\-]|\\.[\\p{L}\\p{N}])" else ""
        return Regex("(?iu)" + before + body + after)
    }
}
