package com.lulabs.consolu.desktop.term

import com.jediterm.terminal.TtyConnector
import java.awt.event.KeyEvent

/**
 * Copy / paste keys in the terminal (0.1.15, Windows Terminal conventions; pure, TerminalKeymapTest):
 *  - Ctrl+V, Ctrl+Shift+V, Shift+Insert paste. Settings → "Ctrl+V sends ^V to the shell" gives plain Ctrl+V back to
 *    the remote program (vim's visual block, `quoted-insert`); Ctrl+Shift+V still pastes then.
 *  - Ctrl+C copies when text is selected (and clears the selection), else it stays the shell's interrupt.
 *  - Ctrl+Shift+C and Ctrl+Insert always copy (nothing selected = nothing happens; the shell never sees them).
 * Before 0.1.15 only Ctrl+Shift+V / Shift+Insert pasted: plain Ctrl+V fell through to the emulator, which sent ^V
 * (0x16) to the shell, so the paste looked dead.
 */
enum class ClipAction { PASTE, COPY }

object TerminalKeymap {
    fun clipAction(keyCode: Int, ctrl: Boolean, shift: Boolean, otherMods: Boolean, hasSelection: Boolean, ctrlVSendsLiteral: Boolean): ClipAction? {
        if (otherMods) return null
        return when (keyCode) {
            KeyEvent.VK_V -> when {
                !ctrl -> null
                shift -> ClipAction.PASTE
                ctrlVSendsLiteral -> null
                else -> ClipAction.PASTE
            }
            KeyEvent.VK_INSERT -> when {
                shift && !ctrl -> ClipAction.PASTE
                ctrl && !shift -> ClipAction.COPY
                else -> null
            }
            KeyEvent.VK_C -> when {
                !ctrl -> null
                shift -> ClipAction.COPY
                hasSelection -> ClipAction.COPY
                else -> null
            }
            else -> null
        }
    }

    /**
     * Font zoom keys (Windows Terminal): Ctrl+= / Ctrl++ (also Ctrl+Shift+= on US keyboards, numpad +) bigger,
     * Ctrl+- (numpad -) smaller, Ctrl+0 (numpad 0) back to the default. +1 / -1 / 0 = reset, null = not a zoom key.
     */
    fun zoomStep(keyCode: Int, ctrl: Boolean, shift: Boolean, otherMods: Boolean): Int? {
        if (!ctrl || otherMods) return null
        return when (keyCode) {
            KeyEvent.VK_EQUALS, KeyEvent.VK_PLUS, KeyEvent.VK_ADD -> 1
            KeyEvent.VK_MINUS, KeyEvent.VK_SUBTRACT -> if (shift) null else -1
            KeyEvent.VK_0, KeyEvent.VK_NUMPAD0 -> if (shift) null else 0
            else -> null
        }
    }
}

/** Terminal font zoom (pure; TermZoomTest). Sizes in pt, clamped to [TerminalPrefs.MIN_SIZE]..[TerminalPrefs.MAX_SIZE]. */
object TermZoom {
    val DEFAULT: Int = TerminalPrefs.Values().fontSize
    /** [step] +1 / -1, 0 = back to [DEFAULT]. */
    fun next(size: Int, step: Int): Int =
        (if (step == 0) DEFAULT else size + step).coerceIn(TerminalPrefs.MIN_SIZE, TerminalPrefs.MAX_SIZE)

    /**
     * Like [next], but keeps stepping while the cell size ([cell] of a font size, e.g. char width × line height) stays
     * the same, so every zoom step is visible (cells are whole pixels: at some sizes and scales 1 pt changes nothing).
     */
    fun visibleNext(size: Int, step: Int, cell: (Int) -> Any?): Int {
        if (step == 0) return next(size, 0)
        val now = cell(size)
        var n = size
        repeat(6) {
            val c = next(n, step)
            if (c == n) return n          // at the limit
            n = c
            if (cell(n) != now) return n
        }
        return n
    }

    /**
     * Ctrl+wheel: whole notches from a precise wheel / touchpad (fractions add up across events). Wheel up (negative
     * rotation) = bigger. Returns the steps to apply now and keeps the remainder.
     */
    class Wheel {
        private var acc = 0.0
        fun steps(preciseRotation: Double): Int {
            acc += -preciseRotation
            val n = acc.toInt()
            acc -= n
            return n
        }
    }
}

/** At most one notice per key per [windowMs] (pure clock; NotifyThrottleTest). */
class NotifyThrottle(private val windowMs: Long = 10_000, private val clock: () -> Long = System::currentTimeMillis) {
    private val last = HashMap<String, Long>()
    @Synchronized fun allow(key: String): Boolean {
        val now = clock()
        val prev = last[key]
        if (prev != null && now - prev < windowMs) return false
        last[key] = now
        return true
    }
    @Synchronized fun forget(key: String) { last.remove(key) }
}

/**
 * Watches the shell's output for "tell the user" sequences JediTerm itself ignores (pure state machine; OscScannerTest):
 *  - OSC 9 ; text (iTerm2 / Windows Terminal notification; ConEmu's numeric sub-commands such as 9;4 progress are skipped),
 *  - OSC 777 ; notify ; title ; body (rxvt / foot / many CLIs),
 *  - OSC 133 ; C … OSC 133 ; D (shell integration: a command started / finished; the time between them is reported),
 *  - the shell's folder (0.1.18, for the Files panel's "Follow terminal folder"): OSC 7 ; file://host/path, ConEmu's
 *    OSC 9 ; 9 ; path, iTerm2's OSC 1337 ; CurrentDir=path, and the window title most distro prompts set
 *    ("user@host: ~/src", OSC 0 / 2) as the fallback. A title path may start with ~ (the panel expands it).
 * Terminated by BEL or ST (ESC \). Payloads are capped; nothing in the stream is changed.
 */
class OscScanner(private val clock: () -> Long = System::currentTimeMillis, private val onEvent: (Event) -> Unit) {
    sealed class Event {
        data class Notify(val title: String?, val body: String) : Event()
        data class CommandDone(val durationMs: Long, val exitCode: Int?) : Event()
        /**
         * The shell is now in [path] (absolute, or ~ / ~/… from a title); [fromTitle] = guessed from the window title;
         * [host] = the machine an OSC 7 report names (null when it names none, and for the other forms).
         */
        data class Cwd(val path: String, val fromTitle: Boolean = false, val host: String? = null) : Event()
    }
    /** 1.6.0: OSC 133 A / B / C / D (prompt start, command start, output start, output end), for [PromptMarks]. */
    var onMark: ((Char) -> Unit)? = null
    /** 1.7.0: the same, with what follows the letter (for D: the exit code), e.g. ('D', "1") for OSC 133 ; D ; 1. */
    var onMarkArgs: ((Char, String) -> Unit)? = null
    private enum class S { TEXT, ESC, OSC, OSC_ESC }
    private var s = S.TEXT
    private val buf = StringBuilder()
    private var overflow = false
    private var cmdStart = -1L

    fun feed(chars: CharArray, off: Int, len: Int) { for (i in off until off + len) feed(chars[i]) }
    fun feed(text: String) { for (c in text) feed(c) }

    /**
     * 1.16.0: each printed line (up to [LINE_CAP] characters, escape sequences' letters may remain), given when its line
     * break arrives; a line redrawn with a bare carriage return starts over. Null = not collected (the default).
     */
    var onLine: ((String) -> Unit)? = null
    private val text = StringBuilder()
    private var textOver = false
    private var cr = false

    private fun textChar(c: Char) {
        val sink = onLine ?: return
        if (c == '\n') {
            cr = false
            if (text.isNotEmpty() && !textOver) try { sink(text.toString()) } catch (_: Throwable) { }
            text.setLength(0); textOver = false
            return
        }
        if (cr) { cr = false; text.setLength(0); textOver = false }
        when {
            c == '\r' -> cr = true
            c.isISOControl() -> {}
            text.length < LINE_CAP -> text.append(c)
            else -> textOver = true
        }
    }

    fun feed(c: Char) {
        when (s) {
            S.TEXT -> if (c == '\u001b') s = S.ESC else if (c == '\u009d') start() else textChar(c)
            S.ESC -> if (c == ']') start() else s = if (c == '\u001b') S.ESC else S.TEXT
            S.OSC -> when (c) {
                '\u0007', '\u009c' -> finish()
                '\u001b' -> s = S.OSC_ESC
                else -> if (buf.length < MAX) buf.append(c) else overflow = true
            }
            S.OSC_ESC -> if (c == '\\') finish() else { s = if (c == ']') S.OSC.also { buf.setLength(0); overflow = false } else S.TEXT }
        }
    }

    private fun start() { s = S.OSC; buf.setLength(0); overflow = false }

    private fun finish() {
        s = S.TEXT
        if (overflow) return
        val p = buf.toString()
        buf.setLength(0)
        val semi = p.indexOf(';')
        val code = if (semi < 0) p else p.substring(0, semi)
        val rest = if (semi < 0) "" else p.substring(semi + 1)
        when (code) {
            "9" -> if (rest.startsWith("9;")) cwd(conEmuPath(rest.substring(2)))
                else if (rest.isNotBlank() && !CONEMU.matches(rest)) onEvent(Event.Notify(null, clean(rest)))
            "7" -> cwd(fileUrlPath(rest), fileUrlHost(rest))
            "1337" -> if (rest.startsWith("CurrentDir=")) cwd(rest.substring("CurrentDir=".length))
            "0", "2" -> titlePath(rest)?.let { onEvent(Event.Cwd(it, fromTitle = true)) }
            "777" -> {
                val parts = rest.split(';', limit = 3)
                if (parts.firstOrNull() == "notify") {
                    val title = parts.getOrNull(1)?.let(::clean)?.ifBlank { null }
                    val body = clean(parts.getOrNull(2) ?: "")
                    if (title != null || body.isNotBlank()) onEvent(Event.Notify(title, body))
                }
            }
            "133" -> when (rest.substringBefore(';').also { k -> if (k.length == 1) { onMark?.invoke(k[0]); onMarkArgs?.invoke(k[0], rest.substringAfter(';', "")) } }) {
                "C" -> cmdStart = clock()
                "D" -> if (cmdStart >= 0) {
                    val exit = rest.substringAfter(';', "").substringBefore(';').toIntOrNull()
                    onEvent(Event.CommandDone(clock() - cmdStart, exit)); cmdStart = -1
                }
                "A", "B" -> {}
            }
        }
    }

    private fun clean(t: String) = t.filter { !it.isISOControl() }.trim().take(200)

    private fun cwd(p: String?, host: String? = null) {
        val path = p?.takeIf { it.startsWith("/") && it.none(Char::isISOControl) } ?: return
        onEvent(Event.Cwd(if (path.length > 1) path.trimEnd('/').ifEmpty { "/" } else path, host = host))
    }

    companion object {
        /** 1.16.0: longest line [onLine] passes on (longer ones are skipped). */
        const val LINE_CAP = 300
        /** `file://host/some%20dir` → `/some dir` (percent-decoded as UTF-8); null when it isn't a file URL. */
        fun fileUrlPath(url: String): String? {
            if (!url.startsWith("file://")) return null
            val afterHost = url.substring(7).let { r -> val i = r.indexOf('/'); if (i < 0) return null else r.substring(i) }
            return try { percentDecode(afterHost) } catch (_: Exception) { null }
        }

        /** The host part of `file://host/path` (lower case), or null when empty / not a file URL. */
        fun fileUrlHost(url: String): String? {
            if (!url.startsWith("file://")) return null
            val r = url.substring(7)
            val i = r.indexOf('/')
            return (if (i < 0) r else r.substring(0, i)).trim().lowercase().takeIf { it.isNotEmpty() && it.none(Char::isISOControl) }
        }

        /**
         * Whether an OSC 7 report naming [reported] comes from this session's own shell and not a nested `ssh` to another
         * machine (pure; FollowFolderTest). [home] = the host the tab's first report named (the login shell's own name),
         * [saved] = the saved host's address. No host, `localhost`, the home host or the saved name (short names compared:
         * `web-1` = `web-1.example.com`) count; before any report, the first one is the login shell's, unless [nested]
         * (the tab knows its shell went into another machine: 1.16.0 review, a home shell without reports then `ssh x`,
         * and x's report must not be taken for home).
         */
        fun cwdHostOk(reported: String?, home: String?, saved: String, nested: Boolean = false): Boolean {
            if (reported.isNullOrBlank()) return true
            fun short(h: String) = h.trim().lowercase().trimEnd('.').let { if (it.firstOrNull()?.isDigit() == true || ':' in it) it else it.substringBefore('.') }
            val r = short(reported)
            if (r == "localhost" || r == short(saved)) return true
            return if (home == null) !nested else r == short(home)
        }

        /**
         * `%XX` → that byte, then UTF-8 (1.5.0: a `%` not followed by two hex digits stays as it is instead of dropping
         * the whole report, and characters outside the BMP, like emoji, survive). Internal for Osc7DecodeTest.
         */
        internal fun percentDecode(s: String): String {
            if ('%' !in s) return s
            val out = java.io.ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                val hi = if (c == '%' && i + 2 < s.length) hex(s[i + 1]) else -1
                val lo = if (hi >= 0) hex(s[i + 2]) else -1
                if (hi >= 0 && lo >= 0) { out.write(hi * 16 + lo); i += 3; continue }
                val cp = s.codePointAt(i)
                out.write(String(Character.toChars(cp)).toByteArray(Charsets.UTF_8))
                i += Character.charCount(cp)
            }
            return out.toString(Charsets.UTF_8)
        }

        private fun hex(c: Char): Int = when (c) { in '0'..'9' -> c - '0'; in 'a'..'f' -> c - 'a' + 10; in 'A'..'F' -> c - 'A' + 10; else -> -1 }

        private fun conEmuPath(p: String): String = p.trim().removeSurrounding("\"")

        /**
         * The folder in a prompt-set window title: "user@host: /etc" / "user@host: ~/src" (Debian / Ubuntu / Fedora
         * bash), "user@host:~" (zsh-style); null for other titles ("vim", "htop", "Windows PowerShell").
         */
        fun titlePath(title: String): String? {
            val m = TITLE.matchEntire(title.trim()) ?: return null
            val p = m.groupValues[1].trimEnd()
            if (p.any(Char::isISOControl)) return null
            return if (p.length > 1) p.trimEnd('/') else p
        }

        private val TITLE = Regex("""^[^\s@]+@[\w.\-]+:\s?((?:/|~(?=/|$))[^\u0000-\u001f]*)$""")
        private const val MAX = 1024
        /** ConEmu's OSC 9 sub-commands: "4;1;50" (progress), "9;path" (cwd) … — a number, then ';' or the end. */
        private val CONEMU = Regex("""^\d+(;.*)?$""", RegexOption.DOT_MATCHES_ALL)
    }
}

/**
 * [c] whose output also feeds [scanner] (read on the emulator thread; the stream itself is unchanged). [beforeRead]
 * runs at the start of each read, i.e. once the emulator has drawn everything read before (1.16.0 review: a nested
 * session's end takes effect after the lines printed before it in the same chunk are linked).
 */
class OscWatch(
    val c: TtyConnector, private val scanner: OscScanner,
    /** 1.22.0: the same output, for [TextWatch]. */
    private val alsoRead: ((CharArray, Int, Int) -> Unit)? = null,
    private val beforeRead: (() -> Unit)? = null,
) : TtyConnector by c {
    override fun read(buf: CharArray, offset: Int, length: Int): Int {
        beforeRead?.let { try { it() } catch (_: Throwable) { } }
        val n = c.read(buf, offset, length)
        if (n > 0) try { scanner.feed(buf, offset, n) } catch (_: Throwable) { }
        if (n > 0) alsoRead?.let { try { it(buf, offset, n) } catch (_: Throwable) { } }
        return n
    }
    // a Java default method: `by c` would not forward it (see ReconnectBreak.Prefixed)
    override fun resize(termSize: com.jediterm.core.util.TermSize) = c.resize(termSize)
}

/**
 * Copied terminal text: trailing spaces of every line trimmed (a selection to the right edge otherwise carries the
 * padding of the whole row), line breaks kept (pure; TerminalKeymapTest).
 */
object CopyText {
    fun trimLines(text: String): String {
        if (text.isEmpty()) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i <= text.length) {
            val nl = text.indexOf('\n', i).let { if (it < 0) text.length else it }
            var end = nl
            while (end > i && (text[end - 1] == ' ' || text[end - 1] == '\u0000')) end--
            val cr = end > i && text[end - 1] == '\r'
            if (cr) { end--; while (end > i && text[end - 1] == ' ') end-- }
            sb.append(text, i, end)
            if (cr) sb.append('\r')
            if (nl < text.length) sb.append('\n')
            i = nl + 1
        }
        return sb.toString()
    }
}

/** One paste waiting for "Paste N lines?" ([text] as on the clipboard, [lines] = [PasteGuard.lineCount]). */
class PasteRequest(val text: String, val lines: Int) {
    /** The first lines for the card's preview ([PasteText.preview]). */
    val preview: List<String> get() = PasteText.preview(text)
}

/**
 * What a paste writes to the shell (pure; PasteTextTest). 0.1.18: line breaks → CR (Enter) whatever the source used
 * (CRLF from Windows apps, LF, lone CR), bracketed paste (ESC[200~ … ESC[201~) when the remote app asked for it.
 * Inside the block every ESC and C1 control
 * (U+0080–U+009F, e.g. the one-char CSI U+009B) is dropped, so no end marker can be rebuilt from the text (a split
 * marker such as ESC[2 ESC[201~ 01~ survived a plain string replace) and nothing can end the block early and run.
 */
object PasteText {
    const val START = "\u001b[200~"
    const val END = "\u001b[201~"
    const val PREVIEW_LINES = 5
    const val PREVIEW_CHARS = 120

    fun normalize(text: String): String = text.replace("\r\n", "\r").replace('\n', '\r')

    /**
     * 1.7.0: a single line with line breaks around it loses them, so a pasted command waits for Enter instead of running
     * at once: blank lines before it go (`"\nls"` → `"ls"`), and so do a line break and spaces after it (`"ls\n "` → `"ls"`).
     * Text of two or more lines, and one line with no line break at all, stays as it is. Settings → Terminal → Run a
     * pasted line right away (1.8.0) skips this.
     */
    fun dropTrailingBreak(text: String): String {
        val t = text.trimEnd('\r', '\n', ' ', '\t').trimStart('\r', '\n')
        if (t.isEmpty() || '\n' in t || '\r' in t) return text
        return if ('\n' in text || '\r' in text) t else text
    }

    fun encode(text: String, bracketed: Boolean): String {
        val n = normalize(text)
        if (!bracketed) return n
        return START + n.filter { it != '\u001b' && it !in '\u0080'..'\u009f' } + END
    }

    /**
     * "Paste as one line": the lines joined by single spaces — trailing spaces and a trailing `\` continuation dropped,
     * the following lines' indentation dropped, blank lines skipped. No line break is sent, so nothing runs by itself.
     */
    fun oneLine(text: String): String {
        val parts = text.split("\r\n", "\r", "\n")
        val out = ArrayList<String>(parts.size)
        for ((i, raw) in parts.withIndex()) {
            var l = raw.trimEnd()
            if (l.endsWith("\\") && !l.endsWith("\\\\")) l = l.dropLast(1).trimEnd()
            if (i > 0) l = l.trimStart()
            if (l.isNotEmpty()) out.add(l)
        }
        return out.joinToString(" ")
    }

    /** Up to [PREVIEW_LINES] lines, each cut at [PREVIEW_CHARS] chars ("…"), tabs shown as spaces, control chars dropped. */
    fun preview(text: String): List<String> {
        val lines = text.split("\r\n", "\r", "\n").let { if (it.size > 1 && it.last().isEmpty()) it.dropLast(1) else it }
        return lines.take(PREVIEW_LINES).map { l ->
            val clean = l.replace("\t", "    ").filter { !it.isISOControl() }
            if (clean.length > PREVIEW_CHARS) clean.take(PREVIEW_CHARS - 1) + "\u2026" else clean
        }
    }
}
