package com.lulabs.consolu.desktop.term

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.io.File
import java.util.Properties

/**
 * Desktop-only terminal preferences (the Android Settings model has only the font size): font family, size (pt),
 * scrollback lines, copy-on-select. Persisted in `<data dir>/terminal_prefs.properties`. Compose-observable; the shell's
 * Settings screen reads and sets them ([TerminalPrefs.update]); open terminals apply a change at once. The single
 * source of truth for terminal settings on the desktop: the shared Settings.terminalFontSizeSp (Android, backups) is
 * not read here, so importing an Android backup never changes the desktop terminal.
 */
class TerminalPrefs private constructor(internal val file: File?) {
    data class Values(
        val fontFamily: String = DEFAULT_FAMILY,
        val fontSize: Int = 13,
        val scrollback: Int = 10_000,
        val copyOnSelect: Boolean = false,
        /** [TermThemes] id; "auto" = Consolu dark / light, following the app theme. */
        val theme: String = TermThemes.AUTO,
        /** Programming ligatures (fonts that have them: Cascadia Code, JetBrains Mono, Fira Code …). */
        val ligatures: Boolean = false,
        /** "flash" (screen flash, taskbar flash when the window is in the background) | "sound" | "off". */
        val bell: String = BELL_FLASH,
        /** Right mouse button: "menu" (context menu) | "paste" (Windows console style). */
        val rightClick: String = RIGHT_MENU,
        /** Ctrl+1…9 in the terminal switch tabs (off = the keys go to the remote program). */
        val ctrlDigitTabs: Boolean = true,
        /** Right-click paste of several lines without bracketed paste asks first ("Paste N lines?"). */
        val warnMultiLinePaste: Boolean = true,
        /** 0.1.15: plain Ctrl+V goes to the remote program as ^V instead of pasting (Ctrl+Shift+V still pastes). */
        val ctrlVSendsLiteral: Boolean = false,
        /** 0.1.15: a bell (or a notify sequence) in a tab you aren't looking at shows a Windows notification. */
        val notifyBell: Boolean = true,
        /** 0.1.19: cursor shape when the remote program doesn't ask for one: "block" | "bar" | "underline". */
        val cursorStyle: String = CURSOR_BLOCK,
        /** 0.1.19: the cursor blinks (programs can still ask for a steady / blinking cursor; a reset comes back here). */
        val cursorBlink: Boolean = true,
        /** 1.3.0: remote programs may put text on this PC's clipboard with OSC 52 (never read it). */
        val remoteClipboard: Boolean = true,
        /** 1.4.0: Duplicate / Split / reopened tabs open in the folder the shell reported ([com.lulabs.consolu.desktop.session.StartIn]). */
        val sameFolder: Boolean = true,
        /** 1.8.0: one pasted line with its line break runs at once, as before 1.7.0 (off = it waits for Enter). */
        val pasteRunsLine: Boolean = false,
        /** 1.18.0: error and warning words in the output are coloured ([OutputHighlighter]). */
        val highlightWords: Boolean = true,
        /** 1.20.0: the connected tab shows its server's load, memory and disk above the terminal ([com.lulabs.consolu.desktop.session.ServerGlance]). */
        val serverGlance: Boolean = true,
        /** 1.23.0: words of the user's own coloured red / yellow too, comma-separated ([OutputWords.Extra]). */
        val redWords: String = "",
        val yellowWords: String = "",
        /** 1.24.0: Log to file puts the time each line began in front of it ([SessionLogs.stamp]). */
        val logTimes: Boolean = false,
    )

    var values by mutableStateOf(load())
        private set

    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(Values) -> Unit>()
    fun addListener(l: (Values) -> Unit) { listeners.add(l) }
    fun removeListener(l: (Values) -> Unit) { listeners.remove(l) }

    fun update(change: (Values) -> Values) {
        val v = change(values).let {
            it.copy(fontSize = it.fontSize.coerceIn(MIN_SIZE, MAX_SIZE), scrollback = it.scrollback.coerceIn(MIN_SCROLLBACK, MAX_SCROLLBACK),
                fontFamily = it.fontFamily.ifBlank { DEFAULT_FAMILY },
                theme = if (it.theme == TermThemes.AUTO || TermThemes.byId(it.theme) != null) it.theme else TermThemes.AUTO,
                bell = if (it.bell in BELLS) it.bell else BELL_FLASH, rightClick = if (it.rightClick in RIGHTS) it.rightClick else RIGHT_MENU,
                cursorStyle = if (it.cursorStyle in CURSORS) it.cursorStyle else CURSOR_BLOCK,
                redWords = it.redWords.replace('\n', ' ').take(MAX_WORDS_TEXT), yellowWords = it.yellowWords.replace('\n', ' ').take(MAX_WORDS_TEXT))
        }
        if (v == values) return
        values = v
        save(v)
        listeners.forEach { try { it(v) } catch (_: Throwable) { } }
    }

    private fun load(): Values {
        val f = file ?: return Values()
        if (!f.isFile) return Values()
        return try {
            val p = Properties().apply { f.reader(Charsets.UTF_8).use { load(it) } }
            val d = Values()
            Values(
                fontFamily = p.getProperty("fontFamily", d.fontFamily),
                fontSize = p.getProperty("fontSize")?.toIntOrNull()?.coerceIn(MIN_SIZE, MAX_SIZE) ?: d.fontSize,
                scrollback = p.getProperty("scrollback")?.toIntOrNull()?.coerceIn(MIN_SCROLLBACK, MAX_SCROLLBACK) ?: d.scrollback,
                copyOnSelect = p.getProperty("copyOnSelect")?.toBoolean() ?: d.copyOnSelect,
                theme = p.getProperty("theme")?.takeIf { TermThemes.byId(it) != null || it == TermThemes.AUTO } ?: d.theme,
                ligatures = p.getProperty("ligatures")?.toBoolean() ?: d.ligatures,
                bell = p.getProperty("bell")?.takeIf { it in BELLS } ?: d.bell,
                rightClick = p.getProperty("rightClick")?.takeIf { it in RIGHTS } ?: d.rightClick,
                ctrlDigitTabs = p.getProperty("ctrlDigitTabs")?.toBoolean() ?: d.ctrlDigitTabs,
                warnMultiLinePaste = p.getProperty("warnMultiLinePaste")?.toBoolean() ?: d.warnMultiLinePaste,
                ctrlVSendsLiteral = p.getProperty("ctrlVSendsLiteral")?.toBoolean() ?: d.ctrlVSendsLiteral,
                notifyBell = p.getProperty("notifyBell")?.toBoolean() ?: d.notifyBell,
                cursorStyle = p.getProperty("cursorStyle")?.takeIf { it in CURSORS } ?: d.cursorStyle,
                cursorBlink = p.getProperty("cursorBlink")?.toBoolean() ?: d.cursorBlink,
                remoteClipboard = p.getProperty("remoteClipboard")?.toBoolean() ?: d.remoteClipboard,
                sameFolder = p.getProperty("sameFolder")?.toBoolean() ?: d.sameFolder,
                pasteRunsLine = p.getProperty("pasteRunsLine")?.toBoolean() ?: d.pasteRunsLine,
                highlightWords = p.getProperty("highlightWords")?.toBoolean() ?: d.highlightWords,
                serverGlance = p.getProperty("serverGlance")?.toBoolean() ?: d.serverGlance,
                redWords = p.getProperty("redWords")?.take(MAX_WORDS_TEXT) ?: d.redWords,
                yellowWords = p.getProperty("yellowWords")?.take(MAX_WORDS_TEXT) ?: d.yellowWords,
                logTimes = p.getProperty("logTimes")?.toBoolean() ?: d.logTimes,
            )
        } catch (_: Exception) { Values() }
    }

    private fun save(v: Values) {
        val f = file ?: return
        try {
            val p = Properties()
            p["fontFamily"] = v.fontFamily; p["fontSize"] = v.fontSize.toString(); p["scrollback"] = v.scrollback.toString()
            p["copyOnSelect"] = v.copyOnSelect.toString()
            p["theme"] = v.theme; p["ligatures"] = v.ligatures.toString(); p["bell"] = v.bell; p["rightClick"] = v.rightClick
            p["ctrlDigitTabs"] = v.ctrlDigitTabs.toString(); p["warnMultiLinePaste"] = v.warnMultiLinePaste.toString()
            p["ctrlVSendsLiteral"] = v.ctrlVSendsLiteral.toString(); p["notifyBell"] = v.notifyBell.toString()
            p["cursorStyle"] = v.cursorStyle; p["cursorBlink"] = v.cursorBlink.toString()
            p["remoteClipboard"] = v.remoteClipboard.toString()
            p["sameFolder"] = v.sameFolder.toString()
            p["pasteRunsLine"] = v.pasteRunsLine.toString()
            p["highlightWords"] = v.highlightWords.toString()
            p["serverGlance"] = v.serverGlance.toString()
            p["redWords"] = v.redWords; p["yellowWords"] = v.yellowWords
            p["logTimes"] = v.logTimes.toString()
            f.parentFile?.mkdirs()
            // File.renameTo never replaces an existing file on Windows: write through AtomicFiles like the other stores
            val text = java.io.StringWriter().also { p.store(it, "Consolu terminal") }.toString()
            com.lulabs.consolu.data.AtomicFiles.writeText(f, text)
        } catch (_: Exception) { }
    }

    companion object {
        const val DEFAULT_FAMILY = "Cascadia Mono"
        /** 1.23.0: the longest list of own words kept (as typed). */
        const val MAX_WORDS_TEXT = 2_600
        const val MIN_SIZE = 8
        const val MAX_SIZE = 36
        const val MIN_SCROLLBACK = 500
        const val MAX_SCROLLBACK = 200_000
        const val BELL_FLASH = "flash"; const val BELL_SOUND = "sound"; const val BELL_OFF = "off"
        val BELLS = listOf(BELL_FLASH, BELL_SOUND, BELL_OFF)
        const val RIGHT_MENU = "menu"; const val RIGHT_PASTE = "paste"
        val RIGHTS = listOf(RIGHT_MENU, RIGHT_PASTE)
        const val CURSOR_BLOCK = "block"; const val CURSOR_BAR = "bar"; const val CURSOR_UNDERLINE = "underline"
        val CURSORS = listOf(CURSOR_BLOCK, CURSOR_BAR, CURSOR_UNDERLINE)
        /** Tried in order when the chosen family isn't installed. */
        val FALLBACKS = listOf("Cascadia Mono", "Cascadia Code", "Consolas", "DejaVu Sans Mono", "Noto Sans Mono", "Liberation Mono", Font.MONOSPACED)

        @Volatile private var instance: TerminalPrefs? = null
        /** The one instance for [dir] (the shell calls it at startup, the engine again: same dir → same instance). */
        @Synchronized fun init(dir: File?): TerminalPrefs {
            val f = dir?.let { File(it, "terminal_prefs.properties") }
            instance?.let { cur -> if (f != null && cur.file?.absoluteFile == f.absoluteFile) return cur }
            return TerminalPrefs(f).also { instance = it }
        }
        fun get(): TerminalPrefs = instance ?: init(null)

        private val installed: Set<String> by lazy {
            try { GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toSet() } catch (_: Throwable) { emptySet() }
        }

        /**
         * Monospace families installed on this PC (the Settings picker), the defaults first. Each family is measured
         * (same advance for "i", "W", "m" and "0", Latin letters drawable), so proportional fonts and symbol / dingbat
         * fonts never show up, and names of fonts that aren't installed are never offered. Slow-ish on a PC with
         * hundreds of fonts (one Font + metrics each): call it off the UI thread; the result is cached.
         */
        fun monospaceFamilies(): List<String> = monoCache ?: synchronized(this) {
            monoCache ?: run {
                val img = java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                val g = img.createGraphics()
                val mono = try {
                    installed.filter { n -> !n.startsWith(".") && n != Font.MONOSPACED && n != Font.DIALOG_INPUT && isMonospace(g.getFontMetrics(Font(n, Font.PLAIN, 14)), Font(n, Font.PLAIN, 14)) }
                } finally { g.dispose() }
                val known = FALLBACKS.filter { it in mono }
                (known + mono.sortedBy { it.lowercase() }).distinct().also { monoCache = it }
            }
        }
        @Volatile private var monoCache: List<String>? = null

        /** Same advance for narrow / wide letters and digits, and draws basic Latin (pure enough to unit-test with a real font). */
        fun isMonospace(fm: java.awt.FontMetrics, f: Font): Boolean {
            if (f.canDisplayUpTo("AaWwMm0123{}") != -1) return false
            val w = fm.charWidth('i')
            return w > 0 && "WMm0_l.".all { fm.charWidth(it) == w }
        }

        /** Glyph fallbacks for characters the terminal font lacks, in order (logical Monospaced first). */
        val GLYPH_FALLBACKS = listOf(Font.MONOSPACED,
            "Malgun Gothic", "Microsoft JhengHei UI", "Microsoft JhengHei", "Microsoft YaHei UI", "Microsoft YaHei",
            "Yu Gothic UI", "Meiryo", "MS Gothic", "Gulim", "SimSun", "Segoe UI Symbol", "Segoe UI Emoji", "Segoe UI Historic",
            "Noto Sans Mono CJK KR", "Noto Sans CJK KR", "Noto Sans CJK TC", "Noto Sans CJK JP", "Noto Sans CJK SC",
            "WenQuanYi Zen Hei", "Noto Sans Symbols 2", "DejaVu Sans")

        /** [GLYPH_FALLBACKS] that exist here (a missing family would silently become Dialog and fake success). */
        fun glyphFallbacks(): List<String> = glyphInstalled
        private val glyphInstalled: List<String> by lazy {
            // Java lists family names in the UI language (微軟正黑體 on zh-TW, 맑은 고딕 on ko); the chain uses English names
            val english = try { GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames(java.util.Locale.ENGLISH).toSet() } catch (_: Throwable) { emptySet() }
            GLYPH_FALLBACKS.filter { it == Font.MONOSPACED || it in installed || it in english }
        }

        /**
         * The first family that draws the whole run ([drawsUpTo] = -1), else the one drawing the longest prefix
         * ([drawsUpTo] = chars drawn from the run start); null when none draws even the first char.
         */
        fun pickFallback(families: List<String>, drawsUpTo: (String) -> Int): String? {
            var best: String? = null; var bestN = 0
            for (fam in families) {
                val n = drawsUpTo(fam)
                if (n == -1) return fam
                if (n > bestN) { best = fam; bestN = n }
            }
            return best
        }

        /** [family] when installed, else the first installed fallback (Cascadia Mono → Consolas → …). */
        fun resolveFamily(family: String): String =
            if (family in installed) family else FALLBACKS.firstOrNull { it in installed } ?: Font.MONOSPACED
    }
}

/** The terminal's font for [TerminalPrefs.Values]: the chosen (or fallback) family, size, and ligatures when on. */
object TermFonts {
    fun terminalFont(v: TerminalPrefs.Values): Font {
        val base = Font(TerminalPrefs.resolveFamily(v.fontFamily), Font.PLAIN, v.fontSize)
        return if (!v.ligatures) base
        else base.deriveFont(mapOf(java.awt.font.TextAttribute.LIGATURES to java.awt.font.TextAttribute.LIGATURES_ON))
    }
}
