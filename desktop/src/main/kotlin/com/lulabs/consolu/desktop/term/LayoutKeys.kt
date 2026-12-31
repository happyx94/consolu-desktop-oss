package com.lulabs.consolu.desktop.term

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.awt.event.KeyEvent

/**
 * 1.2.0: the split keys on keyboards that aren't US English.
 *
 * Split right is Alt+Shift+= (or +) and Split down Alt+Shift+-. Java names a punctuation key after the character it types
 * without Shift, so these work wherever such a key exists (German has its own + and - keys, Japanese its own -). Some
 * layouts have no such key: French and Belgian AZERTY type - with the 6 key, Japanese types = and + only with Shift. On
 * those, the key in the US key's place (to the right of 0 for -, the next one for =) also works: on AZERTY that is the )
 * key, so Alt+Shift+) splits down. The shortcut sheet and Settings → Keyboard list it next to the default.
 *
 * [current] follows the Windows input language (read on start, when the window comes to the front and before an Alt+Shift
 * key is looked up); elsewhere it stays [US]. [of] is the pure part (tests).
 */
object LayoutKeys {
    /** Scan codes of the keys in the US - and = places (set 1, the same on every PC keyboard). */
    const val SC_MINUS = 0x0C
    const val SC_EQUALS = 0x0D

    /**
     * What one keyboard layout offers: whether a key types =, + or - without Shift, and the Java key codes of the keys in
     * the US - and = places (0 = none, or a dead key).
     */
    data class Layout(val id: String, val hasEquals: Boolean, val hasPlus: Boolean, val hasMinus: Boolean, val keyAtMinus: Int, val keyAtEquals: Int)

    val US = Layout("00000409", hasEquals = true, hasPlus = false, hasMinus = true, keyAtMinus = KeyEvent.VK_MINUS, keyAtEquals = KeyEvent.VK_EQUALS)

    var current by mutableStateOf(US)
        private set

    /** Tests: pretend the keyboard is [l] (null = back to reading Windows). */
    @Volatile internal var forced: Layout? = null
    internal fun forceForTest(l: Layout?) { forced = l; current = l ?: US; lastRead = 0 }

    /**
     * A layout from the characters its punctuation keys type without Shift ([unshifted]: scan code → character; letters,
     * digits and dead keys left out, as Java names those keys by their letter / digit or not at all).
     */
    fun of(id: String, unshifted: Map<Int, Char>): Layout {
        val chars = unshifted.values.toSet()
        return Layout(id, hasEquals = '=' in chars, hasPlus = '+' in chars, hasMinus = '-' in chars,
            keyAtMinus = unshifted[SC_MINUS]?.let { javaKey(it) } ?: 0, keyAtEquals = unshifted[SC_EQUALS]?.let { javaKey(it) } ?: 0)
    }

    /** The extra keys [a] gets on the current layout (empty on US English and wherever the default key exists). */
    fun extras(a: AppShortcut, l: Layout = current): List<KeyChord> = when (a) {
        AppShortcut.SPLIT_RIGHT -> if (!l.hasEquals && !l.hasPlus) extra(l.keyAtEquals) else emptyList()
        AppShortcut.SPLIT_DOWN -> if (!l.hasMinus) extra(l.keyAtMinus) else emptyList()
        else -> emptyList()
    }

    private fun extra(code: Int): List<KeyChord> {
        if (code == 0 || code == KeyEvent.VK_EQUALS || code == KeyEvent.VK_PLUS || code == KeyEvent.VK_MINUS) return emptyList()
        val k = KeyChord(code, alt = true, shift = true)
        // never a key the terminal keeps for itself (copy, paste, zoom …)
        return if (Keymap.check(k).verdict == Keymap.Verdict.RESERVED) emptyList() else listOf(k)
    }

    /**
     * The Java key code a key typing [c] (without Shift) gets on Windows: the named codes for ASCII punctuation, else the
     * extended code (0x01000000 + the character, e.g. ß), as [KeyEvent.getExtendedKeyCode] reports it.
     */
    fun javaKey(c: Char): Int = PUNCT[c] ?: if (c.isLetterOrDigit() && c.code < 128) c.uppercaseChar().code else 0x01000000 + c.code

    private val PUNCT: Map<Char, Int> = mapOf(
        '-' to KeyEvent.VK_MINUS, '=' to KeyEvent.VK_EQUALS, '+' to KeyEvent.VK_PLUS, ',' to KeyEvent.VK_COMMA, '.' to KeyEvent.VK_PERIOD,
        '/' to KeyEvent.VK_SLASH, '\\' to KeyEvent.VK_BACK_SLASH, ';' to KeyEvent.VK_SEMICOLON, '\'' to KeyEvent.VK_QUOTE, '`' to KeyEvent.VK_BACK_QUOTE,
        '[' to KeyEvent.VK_OPEN_BRACKET, ']' to KeyEvent.VK_CLOSE_BRACKET, ')' to KeyEvent.VK_RIGHT_PARENTHESIS, '(' to KeyEvent.VK_LEFT_PARENTHESIS,
        '^' to KeyEvent.VK_CIRCUMFLEX, '$' to KeyEvent.VK_DOLLAR, '!' to KeyEvent.VK_EXCLAMATION_MARK, ':' to KeyEvent.VK_COLON, '#' to KeyEvent.VK_NUMBER_SIGN,
        '<' to KeyEvent.VK_LESS, '>' to KeyEvent.VK_GREATER, '*' to KeyEvent.VK_ASTERISK, '&' to KeyEvent.VK_AMPERSAND, '"' to KeyEvent.VK_QUOTEDBL,
        '_' to KeyEvent.VK_UNDERSCORE, '@' to KeyEvent.VK_AT, '{' to KeyEvent.VK_BRACELEFT, '}' to KeyEvent.VK_BRACERIGHT,
        '\u00a1' to KeyEvent.VK_INVERTED_EXCLAMATION_MARK, '\u20ac' to KeyEvent.VK_EURO_SIGN,
    )

    // ------------------------------------------------------------------------------------------------ Windows
    @Volatile private var lastRead = 0L
    private val windows = System.getProperty("os.name").lowercase().contains("win")

    /** Reads the Windows input language again (at most every [minGapMs]); no-op elsewhere and while a test forces one. */
    fun refresh(minGapMs: Long = 400) {
        if (forced != null || !windows) return
        val now = System.currentTimeMillis()
        if (now - lastRead < minGapMs) return
        lastRead = now
        val l = try { readWindows() } catch (_: Throwable) { null } ?: return
        if (l != current) current = l
    }

    /** Main-row and extra punctuation keys of a PC keyboard (set 1 scan codes). */
    private val PUNCT_SCANS = intArrayOf(0x29, 0x0C, 0x0D, 0x1A, 0x1B, 0x27, 0x28, 0x2B, 0x33, 0x34, 0x35, 0x56, 0x73, 0x7D)

    /** The layout of the window in front (the input language can differ per app). */
    internal fun readWindows(): Layout? {
        val u = com.sun.jna.platform.win32.User32.INSTANCE
        val fg = u.GetForegroundWindow()
        val tid = if (fg != null) u.GetWindowThreadProcessId(fg, null) else 0
        val hkl = u.GetKeyboardLayout(tid) ?: return null
        return read(hkl)
    }

    internal fun read(hkl: com.sun.jna.platform.win32.WinDef.HKL): Layout {
        val u = com.sun.jna.platform.win32.User32.INSTANCE
        val map = LinkedHashMap<Int, Char>()
        for (sc in PUNCT_SCANS) {
            val vk = u.MapVirtualKeyEx(sc, 1 /* MAPVK_VSC_TO_VK */, hkl)
            if (vk == 0 || vk in 0x30..0x39 || vk in 0x41..0x5A) continue
            val ch = u.MapVirtualKeyEx(vk, 2 /* MAPVK_VK_TO_CHAR */, hkl)
            if (ch == 0 || ch and 0x80000000.toInt() != 0) continue // none, or a dead key (´ ^ ¨ …)
            val c = (ch and 0xFFFF).toChar()
            if (c.isLetterOrDigit() && c.code < 128) continue
            map[sc] = c.lowercaseChar()
        }
        val id = java.lang.Long.toHexString(com.sun.jna.Pointer.nativeValue(hkl.pointer) and 0xFFFFFFFFL).padStart(8, '0')
        return of(id, map)
    }
}
