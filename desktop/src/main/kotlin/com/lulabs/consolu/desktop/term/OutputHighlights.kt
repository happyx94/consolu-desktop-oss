package com.lulabs.consolu.desktop.term

import com.jediterm.terminal.HyperlinkStyle
import com.jediterm.terminal.TerminalColor
import com.jediterm.terminal.TextStyle
import com.jediterm.terminal.model.TerminalLine
import com.jediterm.terminal.model.TerminalLineIntervalHighlighting
import com.jediterm.terminal.model.TerminalTextBuffer
import com.jediterm.terminal.model.TextBufferChangesListener
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

/**
 * 1.18.0: the words in a line of output that mean something went wrong (red) or might have (yellow): "error", "failed",
 * "Permission denied", "warning" … Whole words only, in any case, so `error.log`, `/srv/errors/` and `--fail-fast` stay
 * as they are, and a count of none ("0 errors", "no warnings", "Errors: 0") isn't a problem. Chinese output (錯誤, 失敗,
 * 警告) counts too. Pure (OutputWordsTest).
 */
object OutputWords {
    enum class Level { ERROR, WARNING }
    data class Hit(val start: Int, val end: Int, val level: Level)

    private val WORDS: Map<String, Level> = buildMap {
        for (w in listOf("error", "errors", "err", "failed", "failure", "failures", "fail", "fatal", "panic", "exception",
            "denied", "critical", "refused", "unreachable", "aborted")) put(w, Level.ERROR)
        for (w in listOf("warning", "warnings", "warn", "deprecated")) put(w, Level.WARNING)
    }
    private val CJK: List<Pair<String, Level>> = listOf("錯誤" to Level.ERROR, "错误" to Level.ERROR, "失敗" to Level.ERROR,
        "失败" to Level.ERROR, "拒絕存取" to Level.ERROR, "警告" to Level.WARNING)
    /**
     * The terminal keeps a wide character (Chinese, Japanese, Korean) as two cells: the character, then a filler cell
     * ([DWC]). A Chinese word in a line's text reads 錯\uE000誤\uE000, so it's matched with an optional filler after
     * each character (and the mark covers the fillers too: both cells of each character get coloured).
     */
    const val DWC = '\uE000'
    private val CJK_RE: List<Pair<Regex, Level>> = CJK.map { (w, l) -> Regex(w.map { Regex.escape(it.toString()) + DWC + "?" }.joinToString("")) to l }
    private val NONE_BEFORE = setOf("0", "no", "zero", "without")

    private fun wordChar(c: Char) = c.isLetterOrDigit() || c == '_' || c == '/' || c == '\\' || c == '-' || c == '.'

    fun find(line: String): List<Hit> {
        if (line.isBlank()) return emptyList()
        val hits = ArrayList<Hit>()
        var i = 0
        val n = line.length
        while (i < n) {
            if (!line[i].isLetter() || (i > 0 && wordChar(line[i - 1]))) { i++; continue }
            var j = i
            while (j < n && line[j].isLetter() && line[j].code < 0x80) j++
            if (j == i) { i++; continue }
            val word = line.substring(i, j).lowercase()
            val level = WORDS[word]
            // what follows: end, space or punctuation; a dot only when it ends the sentence (not error.log)
            val after = line.getOrNull(j)
            val endsWord = after == null || !(wordChar(after) && !(after == '.' && line.getOrNull(j + 1)?.isLetterOrDigit() != true))
            // "err" only as a log level in capitals or with a colon (not every "err" a program prints)
            val errOk = word != "err" || line.substring(i, j) == "ERR" || after == ':'
            if (level != null && endsWord && errOk && !noneOf(line, i, j, word)) hits.add(Hit(i, j, level))
            i = maxOf(j, i + 1)
        }
        for ((re, level) in CJK_RE) for (m in re.findAll(line)) {
            if (!cjkNoneOf(line, m.range.first, m.range.last + 1)) hits.add(Hit(m.range.first, m.range.last + 1, level))
        }
        return hits.sortedBy { it.start }
    }

    /**
     * "0 errors", "no warnings", "Errors: 0", "warnings=0": the count says there are none. 1.19.0: a 0 after the word is
     * a count only when the word is plural ("Errors: 0") or the line ends right after it ("Error: 0"), so
     * "error: 0 is out of range" and "Warning: 0 bytes free" still stand out.
     */
    private fun noneOf(line: String, start: Int, end: Int, word: String): Boolean {
        val before = line.substring(0, start).trimEnd().takeLastWhile { it.isLetterOrDigit() }.lowercase()
        if (before in NONE_BEFORE) return true
        val rest = line.substring(end).trimStart(' ', ':', '=', '\t')
        if (!(rest.startsWith("0") && rest.getOrNull(1)?.isLetterOrDigit() != true && end < line.length && line[end] in " :=\t")) return false
        val plural = word.endsWith("s")
        return plural || rest.substring(1).isBlank() || rest[1] in ",;)]"
    }

    private val CJK_NONE_BEFORE = listOf("沒有", "没有", "無", "无", "零個", "零个", "0個", "0个", "0項", "0项", "0")
    /** 1.19.0: 「沒有錯誤」「0 個錯誤」「無警告」「錯誤：0」: a Chinese count of none. */
    private fun cjkNoneOf(line: String, start: Int, end: Int): Boolean {
        val before = line.substring(0, start).replace(DWC.toString(), "").trimEnd().replace(" ", "")
        // a 0 only as the whole count: not the end of 10 or 20, nor of a value like v1.0 or 3.0 (1.20.0, review N9)
        if (CJK_NONE_BEFORE.any { w -> before.endsWith(w) && !(w.startsWith("0") && before.dropLast(w.length).let { p -> p.lastOrNull()?.isDigit() == true || (p.endsWith(".") && p.getOrNull(p.length - 2)?.isDigit() == true) }) }) return true
        val rest = line.substring(end).replace(DWC.toString(), "").trimStart(' ', ':', '：', '=', '\t')
        // …nor the start of 0.5 (「連線失敗 0.5 秒後重試」)
        return rest.startsWith("0") && rest.getOrNull(1)?.let { it.isDigit() || (it == '.' && rest.getOrNull(2)?.isDigit() == true) || (it.code < 0x80 && it.isLetter()) } != true
    }
}

/**
 * 1.18.0: colours the words [OutputWords] finds in a terminal's output, on screen and in the scrollback, with the
 * terminal theme's red and yellow. Text a program coloured itself keeps its colour, links stay links, and full-screen
 * programs (vim, less, htop: the alternate screen) are left alone. Settings → Terminal turns it off ([on]).
 *
 * Lines are checked on the UI thread, at most every [TICK_MS] while output arrives: every line on screen, then the
 * scrollback from the bottom up until lines it has already seen. A line whose text changed gets its marks again.
 */
class OutputHighlighter(
    private val buf: TerminalTextBuffer,
    private val on: () -> Boolean,
    /**
     * The terminal's own text colour: text after a reset carries it, and that counts as uncoloured. One object whose
     * colour is read when painting, so it stays the same object across theme switches (1.19.0 review: checked).
     */
    private val plainFg: com.jediterm.terminal.TerminalColor? = null,
    /** 1.19.0: lines that hold a typed command, not output ([PromptMarks.isCommand]); left alone. */
    private val command: (TerminalLine) -> Boolean = { false },
    /** 1.19.0: the lines being typed at right now (the prompt down to the cursor; at least the cursor's line). */
    private val typing: () -> Collection<TerminalLine> = { emptyList() },
    private val repaint: () -> Unit,
) {
    private class Marked(val text: String, val marks: List<TerminalLineIntervalHighlighting>, val words: List<String>)
    // every line looked at (identity); lines the terminal let go of (scrolled out of the scrollback, rewrapped, cleared)
    // are dropped by [sweep]. Not a weak map: a mark holds its line, so the line would never be let go of.
    private val seen = java.util.IdentityHashMap<TerminalLine, Marked>()
    private val dirty = AtomicBoolean(false)
    /** 1.19.0: lines were rewrapped or the scrollback cleared: the lines let go of are dropped on the next pass. */
    @Volatile private var sweepNext = false
    /**
     * 1.19.0: the scrollback line (counted up from the bottom) the next pass goes on from, 0 = none. One pass looks at
     * [MAX_BACK] lines at most; when there were more to look at (the setting turned on, a resize, a burst of output),
     * the rest is looked at [DEEP_CHUNK] lines per pass until the top of the scrollback.
     */
    private var deepAt = 0
    @Volatile private var stopped = false
    private val timer = javax.swing.Timer(TICK_MS) { scan() }.apply { isRepeats = false }
    private val listener = object : TextBufferChangesListener {
        override fun linesChanged(fromIndex: Int) = poke()
        override fun widthResized() { sweepNext = true; poke() }
        override fun historyCleared() { sweepNext = true; poke() }
    }

    fun start() { buf.addChangesListener(listener); poke() }

    fun stop() {
        stopped = true
        try { buf.removeChangesListener(listener) } catch (_: Throwable) { }
        SwingUtilities.invokeLater { timer.stop() }
    }

    /** The setting changed: every line is looked at again. */
    fun refresh() = SwingUtilities.invokeLater { reset(); scan() }

    /** Forgets every mark (the next [scan] looks at every line again). */
    fun reset() {
        buf.lock()
        try { for ((_, m) in seen) m.marks.forEach { it.dispose() }; seen.clear(); deepAt = 0 } finally { buf.unlock() }
    }

    private fun poke() {
        if (stopped || !dirty.compareAndSet(false, true)) return
        SwingUtilities.invokeLater { if (!timer.isRunning) timer.start() }
    }

    /** One pass (UI thread). Returns how many lines' marks changed. */
    fun scan(): Int {
        if (stopped) return 0
        dirty.set(false)
        var changed = 0
        var more = false
        buf.lock()
        try {
            val enabled = on() && !buf.isUsingAlternateBuffer
            val now = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<TerminalLine, Boolean>())
            if (enabled) try { now.addAll(typing()) } catch (_: Exception) { }
            for (row in 0 until buf.height) if (mark(buf.getLine(row), enabled, now) == DREW) changed++
            // the scrollback, newest first, until a few lines in a row were already done
            var same = 0
            var early = false
            val history = buf.historyLinesCount
            val back = minOf(history, MAX_BACK)
            for (i in 1..back) {
                when (mark(buf.getLine(-i), enabled, now)) {
                    SAME -> if (++same >= 8) { early = true; break }
                    DREW -> { changed++; same = 0 }
                    else -> same = 0
                }
            }
            // 1.19.0: more scrollback than one pass looks at was new: the rest follows, a chunk per pass
            if (!early && history > MAX_BACK && deepAt == 0) deepAt = MAX_BACK + 1
            if (deepAt > 0) {
                val stop = minOf(history, deepAt + DEEP_CHUNK - 1)
                for (i in deepAt..stop) if (mark(buf.getLine(-i), enabled, now) == DREW) changed++
                deepAt = if (stop >= history) 0 else stop + 1
                more = deepAt > 0
            }
            if (sweepNext || seen.size > history + buf.height + SWEEP_SLACK) { sweepNext = false; sweep() }
        } finally { buf.unlock() }
        if (changed > 0) repaint()
        if (more) poke()
        return changed
    }

    /** The lines in the terminal marked now, top to bottom: their text and the words marked (checks). */
    fun marked(): List<Pair<String, List<String>>> {
        buf.lock()
        try {
            return (-buf.historyLinesCount until buf.height).mapNotNull { r ->
                val l = buf.getLine(r)
                seen[l]?.takeIf { m -> m.marks.any { !it.isDisposed } }?.let { l.text.replace(OutputWords.DWC.toString(), "").trimEnd() to it.words }
            }
        } finally { buf.unlock() }
    }

    private fun sweep() {
        val live = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<TerminalLine, Boolean>())
        for (r in -buf.historyLinesCount until buf.height) live.add(buf.getLine(r))
        val it = seen.entries.iterator()
        while (it.hasNext()) { val e = it.next(); if (e.key !in live) { e.value.marks.forEach { m -> m.dispose() }; it.remove() } }
    }

    /** Lines remembered (checks). */
    internal fun remembered(): Int { buf.lock(); try { return seen.size } finally { buf.unlock() } }

    /** [SAME] = looked at before with this text; [LOOKED] = looked at, nothing to draw; [DREW] = its marks changed. */
    private fun mark(line: TerminalLine, enabled: Boolean, typingNow: Set<TerminalLine> = emptySet()): Int {
        val raw = line.text
        // 1.19.0: a typed command (or the line being typed at) isn't output: remembered as such, so it is looked at
        // again once it turns out to be output after all (the cursor moved on, or the screen was reused)
        val cmd = enabled && (line in typingNow || command(line))
        val text = if (!enabled) OFF else if (cmd) CMD + raw else raw
        val old = seen[line]
        if (old != null && old.text == text) return SAME
        old?.marks?.forEach { it.dispose() }
        val had = old != null && old.marks.isNotEmpty()
        if (!enabled || cmd) { seen[line] = Marked(text, emptyList(), emptyList()); return if (had) DREW else LOOKED }
        // JediTerm draws one highlight per line (the first one added), so a line gets one word: its first error word,
        // or its first warning word when it has no error word
        val marks = ArrayList<TerminalLineIntervalHighlighting>(1)
        val words = ArrayList<String>(1)
        val hits = OutputWords.find(text).filter { h -> h.end <= line.length() && plain(line, h.start, h.end) }
        val h = hits.firstOrNull { it.level == OutputWords.Level.ERROR } ?: hits.firstOrNull()
        if (h != null) {
            marks.add(line.addCustomHighlighting(h.start, h.end - h.start, if (h.level == OutputWords.Level.ERROR) RED else YELLOW))
            words.add(text.substring(h.start, h.end).replace(OutputWords.DWC.toString(), ""))
        }
        seen[line] = Marked(text, marks, words)
        return if (marks.isNotEmpty() || had) DREW else LOOKED
    }

    /** No colour of the program's own and no link on [start, end). */
    private fun plain(line: TerminalLine, start: Int, end: Int): Boolean {
        for (x in start until end) {
            val s = line.getStyleAt(x) ?: continue
            if (s is HyperlinkStyle) return false
            val fg = s.foreground
            if (fg != null && fg != plainFg) return false
        }
        return true
    }

    companion object {
        const val TICK_MS = 120
        /** How far up the scrollback one pass looks at most (a resize rewraps every line). */
        const val MAX_BACK = 5_000
        private const val SWEEP_SLACK = 500
        private const val SAME = 0
        private const val LOOKED = 1
        private const val DREW = 2
        private const val OFF = "\u0000off"
        private const val CMD = "\u0000cmd\u0000"
        /** 1.19.0: scrollback lines looked at per pass beyond [MAX_BACK]. */
        const val DEEP_CHUNK = 5_000
        private val RED = TextStyle(TerminalColor.index(1), null)
        private val YELLOW = TextStyle(TerminalColor.index(3), null)
    }
}
