package com.lulabs.consolu.desktop.term

import com.jediterm.core.Color
import com.jediterm.terminal.TerminalColor
import com.jediterm.terminal.TextStyle
import com.jediterm.terminal.TtyConnector
import com.jediterm.terminal.emulator.ColorPalette
import com.jediterm.terminal.model.StyleState
import com.jediterm.terminal.model.TerminalTextBuffer
import com.jediterm.terminal.model.TerminalTypeAheadSettings
import com.jediterm.terminal.model.hyperlinks.HyperlinkFilter
import com.jediterm.terminal.model.hyperlinks.LinkInfo
import com.jediterm.terminal.model.hyperlinks.LinkResult
import com.jediterm.terminal.model.hyperlinks.LinkResultItem
import com.jediterm.terminal.ui.JediTermWidget
import com.jediterm.terminal.ui.TerminalActionPresentation
import com.jediterm.terminal.ui.TerminalPanel
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider
import com.lulabs.consolu.desktop.i18n.tr
import java.awt.Desktop
import java.awt.Font
import java.awt.KeyboardFocusManager
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.net.URI
import javax.swing.KeyStroke
import javax.swing.SwingUtilities

/**
 * Terminal colours: 16 ANSI colours + default fg / bg / cursor. [ansiBg] = the same 16 when used as a cell *background*
 * (defaults to [ansi]). The light scheme keeps dark, high-contrast foregrounds (≥ 4.5:1 on its page) but lightens the
 * green / yellow / cyan backgrounds, so TUIs that draw black text on them (htop's header and F-key bar, mc) stay
 * readable (≥ 7:1); blue / red / magenta backgrounds stay dark for white text. TermColorsTest checks the ratios.
 */
class TermColors(val dark: Boolean, val bg: Int, val fg: Int, val ansi: IntArray, val selBg: Int, val selFg: Int, val ansiBg: IntArray = ansi) {
    companion object {
        val DARK = TermColors(true, 0x0A0D11, 0xD8DEE6, intArrayOf(
            0x2B323C, 0xFF6B6B, 0x5FD68F, 0xF2C46D, 0x7CB3FF, 0xD59CFF, 0x5FD4D8, 0xC9D1DB,
            0x8A95A5, 0xFF8F8F, 0x86E7AA, 0xFFD88A, 0xA3C9FF, 0xE6BCFF, 0x8CE8EB, 0xFFFFFF), selBg = 0x3A4A63, selFg = 0xFFFFFF)
        private val LIGHT_FG = intArrayOf(
            0x1F2630, 0xC0262D, 0x13784A, 0x8A5A00, 0x1D5FC4, 0x8B3BB5, 0x0B7480, 0xD8DDE4,
            0x5B6676, 0xA81F25, 0x0F6640, 0x734B00, 0x174FA6, 0x74309A, 0x08606A, 0xFFFFFF)
        val LIGHT = TermColors(false, 0xFAFBFC, 0x1F2630, LIGHT_FG, selBg = 0xB9D3F5, selFg = 0x0A0D11,
            ansiBg = LIGHT_FG.copyOf().also { b ->
                b[2] = 0x6CCB96; b[3] = 0xEBB95A; b[6] = 0x6AC6CE     // green / yellow / cyan
                b[10] = 0x9FE0BB; b[11] = 0xF6D88E; b[14] = 0xA0DEE3  // bright variants
            })
    }
}

private class Palette(c: TermColors) : ColorPalette() {
    private val fgs = c.ansi.map { Color(it) }.toTypedArray()
    private val bgs = c.ansiBg.map { Color(it) }.toTypedArray()
    override fun getForegroundByColorIndex(colorIndex: Int): Color = fgs[colorIndex.coerceIn(0, 15)]
    override fun getBackgroundByColorIndex(colorIndex: Int): Color = bgs[colorIndex.coerceIn(0, 15)]
}

/**
 * Inner padding around the terminal grid: [PAD] px on every side plus half of the leftover (less than one cell) on
 * each side, so the grid sits centred in its pane instead of leaving a ragged gutter right / bottom (pure, tested).
 * Returns left, top, right, bottom insets for a pane of [w]×[h] px with [cellW]×[cellH] px cells, [scrollbarW] px
 * reserved on the right.
 */
object TermPadding {
    const val PAD = 9
    /** [rightPad] = space between the scrollbar and the pane edge (the scrollbar itself already separates text from the edge). */
    fun insets(w: Int, h: Int, cellW: Int, cellH: Int, scrollbarW: Int, pad: Int = PAD, rightPad: Int = 3): IntArray {
        if (cellW <= 0 || cellH <= 0 || w <= 0 || h <= 0) return intArrayOf(pad, pad, rightPad, pad)
        val availW = (w - pad - rightPad - scrollbarW).coerceAtLeast(cellW)
        val availH = (h - 2 * pad).coerceAtLeast(cellH)
        val remW = availW % cellW
        val remH = availH % cellH
        return intArrayOf(pad + remW / 2, pad + remH / 2, rightPad + remW - remW / 2, pad + remH - remH / 2)
    }
}

/** Shortcuts the app shell owns; the terminal never sends them to the shell. */
/**
 * While a tab's rename field is open, no terminal takes the keyboard (a tab that finishes connecting, or the newly
 * selected tab's terminal, would otherwise grab it and the typed name would go to the shell).
 */
object TermFocus { @Volatile var hold = false }

/** A terminal whose paste asks first for several lines without bracketed paste ("Paste N lines?"). */
interface CheckedPaste {
    fun pasteChecked()
    /** Text is selected (Ctrl+C copies instead of interrupting). */
    fun hasSelection(): Boolean = false
    /** Copies the selection (trailing spaces trimmed) and clears it. */
    fun copySelection() {}
    /** Font zoom: +1 / -1, 0 = default size. */
    fun zoom(step: Int) {}
}

/**
 * Counts plain Enter presses in any terminal (0.1.13). A shell command may have changed files (rm, mv, mkdir …), so
 * visible Files panels re-list quietly a moment later instead of showing a deleted folder until a manual refresh.
 */
object ShellActivity {
    private val count = androidx.compose.runtime.mutableStateOf(0)
    val enters: Int get() = count.value
    fun bump() { if (SwingUtilities.isEventDispatchThread()) count.value++ else SwingUtilities.invokeLater { count.value++ } }
}

enum class AppShortcut {
    NEW_TAB, CLOSE_TAB, NEXT_TAB, PREV_TAB, PALETTE, FILES, FORWARDS, DISCONNECT, SETTINGS,
    // 0.1.19: rebindable (Settings → Keyboard) and split panes
    FIND, DUPLICATE, SPLIT_RIGHT, SPLIT_DOWN, FOCUS_LEFT, FOCUS_RIGHT, FOCUS_UP, FOCUS_DOWN,
    RESIZE_LEFT, RESIZE_RIGHT, RESIZE_UP, RESIZE_DOWN, ZOOM_PANE,
    // 0.1.20: Type into all tabs (no key by default)
    BROADCAST,
    // 1.2.0: reopen the tab closed last (no key by default)
    REOPEN_CLOSED,
    // 1.6.0: jump between commands (the prompts the shell marks)
    PREV_COMMAND, NEXT_COMMAND,
}

/**
 * App shortcuts while the keyboard focus is in a terminal (Swing): Compose's window key handlers never see keys sent
 * to a Swing component, so the terminal claims these itself. Policy (Consolu for Windows 0.1):
 *  - plain Ctrl+T / Ctrl+W go to the remote shell (readline transpose / delete-word, nano search, …);
 *  - Ctrl+Shift+T new tab, Ctrl+Shift+W close tab, Ctrl+Shift+P palette;
 *  - Ctrl+Tab / Ctrl+PgDn next tab, Ctrl+Shift+Tab / Ctrl+PgUp previous tab;
 *  - 0.1.4: Ctrl+Shift+E files, Ctrl+Shift+O port forwards, Ctrl+Shift+D disconnect / cancel, Ctrl+, settings.
 * The shell sets [handler] (return true = handled); unhandled NEXT/PREV/CLOSE fall back to the engine's own
 * next / previous / close. [extra] lets the shell claim more keys — return true to consume.
 */
object TerminalShortcuts {
    @Volatile var handler: ((AppShortcut) -> Boolean)? = null
    /** Ctrl+1…9 → tab n (1-based; 9 = the last tab). Return true = handled. Only while [TerminalPrefs.Values.ctrlDigitTabs]. */
    @Volatile var jumpHandler: ((Int) -> Boolean)? = null

    /**
     * Ctrl+1…9 (no Shift / Alt / AltGr) → 1…9, else null (pure; TerminalShortcutsTest). [enabled] = the Settings switch:
     * off sends the keys to the remote program like any other Ctrl key.
     */
    fun tabDigit(keyCode: Int, ctrl: Boolean, shift: Boolean, otherMods: Boolean, enabled: Boolean): Int? =
        if (!enabled || !ctrl || shift || otherMods) null
        else if (keyCode in KeyEvent.VK_1..KeyEvent.VK_9) keyCode - KeyEvent.VK_0
        else if (keyCode in KeyEvent.VK_NUMPAD1..KeyEvent.VK_NUMPAD9) keyCode - KeyEvent.VK_NUMPAD0
        else null
    @Volatile var extra: ((KeyEvent) -> Boolean)? = null
    /**
     * 1.9.0: plain Enter (no modifier) in a terminal, with the focused terminal component. True = taken: the press, its
     * repeats while held and its KEY_TYPED don't reach the terminal (Enter on an ended pane reconnects).
     */
    @Volatile var enterHandler: ((java.awt.Component) -> Boolean)? = null

    /**
     * Alt+F4 (no Ctrl / Shift / Win): the window's close key. A focused terminal used to turn it into an escape sequence
     * for the shell (the remote saw `ESC [1;3S`, shown as junk), so the quit card only came up with the title bar focused.
     * 0.1.13: the terminal never gets it; the window's own close request runs instead (pure, unit-tested).
     */
    fun isWindowClose(keyCode: Int, ctrl: Boolean, shift: Boolean, alt: Boolean, meta: Boolean): Boolean =
        keyCode == KeyEvent.VK_F4 && alt && !ctrl && !shift && !meta

    /**
     * The KEY_RELEASED of a key whose press was claimed as a shortcut: consumed (kept from the terminal), except while
     * Alt is held, or was when the key went down. Windows decides from the key messages it sees whether Alt was part of a chord; with the arrow's press
     * and release both taken, it saw only Alt go down and up, took that for a lone Alt tap and put the window's menu in
     * keyboard mode, so the next key typed was lost (Alt+Right, then "echo" reached the shell as "cho"). 1.0.1: the
     * release goes on; the terminal ignores key releases, so nothing is typed. When Alt comes up first, the dispatcher
     * keeps that Alt release from Windows instead (pure, unit-tested; altPaneCheck on CI covers both orders).
     */
    fun consumeClaimedRelease(altDown: Boolean, altAtPress: Boolean = false): Boolean = !altDown && !altAtPress

    /**
     * The claimed Alt chord keys still down (Alt+Arrow …), so that an Alt let go before the arrow is kept from Windows
     * (see [consumeClaimedRelease]). Kept across a pane-to-pane focus move, which passes through no focus owner; dropped
     * when the focus goes to something that isn't a terminal, or when the window itself loses the focus: the keys'
     * releases then go elsewhere, and the next lone Alt tap must not be taken for the end of the old chord (pure,
     * TerminalShortcutsTest).
     */
    class AltChord {
        private val held = HashSet<Int>()
        val isEmpty get() = held.isEmpty()
        fun claimed(keyCode: Int, altDown: Boolean) { if (altDown) held.add(keyCode) }
        fun released(keyCode: Int) { held.remove(keyCode) }
        /** An Alt release: true = it ends a claimed chord and is kept from Windows (once). */
        fun altReleased(): Boolean { if (held.isEmpty()) return false; held.clear(); return true }
        fun focusOwnerChanged(newOwnerIsTerminal: Boolean, newOwnerIsNull: Boolean) { if (!newOwnerIsNull && !newOwnerIsTerminal) held.clear() }
        fun windowFocusLost() = held.clear()
    }

    /** Asks [w] to close the way the title bar's × / Windows' Alt+F4 does (WINDOW_CLOSING → the window's close request). */
    fun requestWindowClose(w: java.awt.Window?) {
        if (w == null) return
        java.awt.EventQueue.invokeLater { w.dispatchEvent(java.awt.event.WindowEvent(w, java.awt.event.WindowEvent.WINDOW_CLOSING)) }
    }
    @Volatile internal var fallback: ((AppShortcut) -> Unit)? = null
    private var installed = false
    /** Set when a claimed copy / paste / zoom press may still produce a KEY_TYPED (EDT only). */
    private var typedGuard = false

    /**
     * The terminal's paste keys ([TerminalKeymap.clipAction]): Ctrl+V (unless Settings gives it to the shell),
     * Ctrl+Shift+V, Shift+Insert. Every keyboard paste goes through the same multi-line check as right-click paste
     * ([CheckedPaste]). Before 0.1.15 plain Ctrl+V wasn't one of them (it reached the shell as ^V).
     */
    fun isPasteKey(keyCode: Int, ctrl: Boolean, shift: Boolean, otherMods: Boolean, ctrlVSendsLiteral: Boolean = false): Boolean =
        TerminalKeymap.clipAction(keyCode, ctrl, shift, otherMods, hasSelection = false, ctrlVSendsLiteral = ctrlVSendsLiteral) == ClipAction.PASTE

    fun classify(e: KeyEvent): AppShortcut? =
        if (e.id != KeyEvent.KEY_PRESSED) null else classify(e.keyCode, e.isControlDown, e.isShiftDown, e.isAltDown || e.isMetaDown || e.isAltGraphDown)

    /**
     * The Ctrl / Ctrl+Shift shortcut of a key with the current bindings ([Keymap]; no Alt / AltGr / Win). Kept for
     * callers that only know Ctrl and Shift; the terminal's dispatcher uses [Keymap.lookup] with every modifier.
     */
    fun classify(keyCode: Int, ctrl: Boolean, shift: Boolean, otherMods: Boolean): AppShortcut? {
        if (!ctrl || otherMods) return null
        return Keymap.lookup(KeyChord(KeyChord.normalize(keyCode), ctrl = true, shift = shift))
    }

    @Synchronized fun install() {
        if (installed) return
        installed = true
        val swallow = HashSet<Int>() // key codes whose KEY_TYPED / KEY_RELEASED must not reach the terminal either
        val altAtPress = HashSet<Int>() // of those, the ones claimed with Alt held (Alt may come up before the key does)
        // claimed Alt chord keys still down, kept across a pane-to-pane focus move (the swallow set isn't): see AltChord
        val altHeld = AltChord()
        fun claim(e: KeyEvent): Boolean { if (e.isAltDown) altAtPress.add(e.keyCode); altHeld.claimed(e.keyCode, e.isAltDown); return swallow.add(e.keyCode) }
        // a card that takes the focus before the key comes up: its KEY_RELEASED never reaches us, so forget it here
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addPropertyChangeListener("focusOwner") { ev -> altHeld.focusOwnerChanged(ev.newValue is TerminalPanel, ev.newValue == null); if (ev.newValue !is TerminalPanel) { swallow.clear(); altAtPress.clear(); typedGuard = false } }
        // the window lost the focus mid chord (Alt+Tab, a click elsewhere): its releases won't come back to us
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addPropertyChangeListener("focusedWindow") { ev -> if (ev.newValue == null) altHeld.windowFocusLost() }
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher { e ->
            val owner = e.component
            if (owner !is TerminalPanel) return@addKeyEventDispatcher false
            if (e.id != KeyEvent.KEY_PRESSED) {
                if (e.id == KeyEvent.KEY_RELEASED && e.keyCode == KeyEvent.VK_ALT && altHeld.altReleased()) { e.consume(); return@addKeyEventDispatcher true }
                if (e.id == KeyEvent.KEY_RELEASED) altHeld.released(e.keyCode)
                // the KEY_TYPED of a copy / paste / zoom key claimed below (one per press)
                if (e.id == KeyEvent.KEY_TYPED && typedGuard) { typedGuard = false; return@addKeyEventDispatcher true }
                // the KEY_TYPED of a claimed shortcut (^T, ',', '+' from Alt+Shift+= …) while its key is still down
                if (e.id == KeyEvent.KEY_TYPED && (e.isControlDown || e.isAltDown) && swallow.isNotEmpty()) return@addKeyEventDispatcher true
                // Ctrl+digit's KEY_TYPED (a digit, or NUL / ESC / FS… on some layouts) after a claimed tab jump
                if (e.id == KeyEvent.KEY_TYPED && e.isControlDown && swallow.any { it in KeyEvent.VK_1..KeyEvent.VK_9 || it in KeyEvent.VK_NUMPAD1..KeyEvent.VK_NUMPAD9 } &&
                    (e.keyChar in '1'..'9' || e.keyChar.code < 0x20 || e.keyChar.code == 0x7F)) return@addKeyEventDispatcher true
                if (e.id == KeyEvent.KEY_RELEASED && swallow.remove(e.keyCode)) { typedGuard = false; return@addKeyEventDispatcher consumeClaimedRelease(e.isAltDown, altAtPress.remove(e.keyCode)) }
                return@addKeyEventDispatcher false
            }
            if (isWindowClose(e.keyCode, e.isControlDown, e.isShiftDown, e.isAltDown, e.isMetaDown)) {
                // held key: KEY_PRESSED repeats; one close request per press
                val first = claim(e); e.consume()
                if (first) requestWindowClose(SwingUtilities.getWindowAncestor(owner))
                return@addKeyEventDispatcher true
            }
            // plain Enter in a terminal: a shell command probably ran (Files panels re-list quietly, see ShellActivity)
            if (e.keyCode == KeyEvent.VK_ENTER && !e.isControlDown && !e.isAltDown && !e.isMetaDown) {
                // a held Enter that reconnected: its repeats are dropped until it comes up
                if (KeyEvent.VK_ENTER in swallow) { e.consume(); typedGuard = true; return@addKeyEventDispatcher true }
                if (!e.isShiftDown && enterHandler?.let { h -> try { h(owner) } catch (_: Throwable) { false } } == true) {
                    claim(e); typedGuard = true; e.consume(); return@addKeyEventDispatcher true
                }
                ShellActivity.bump()
            }
            extra?.let { x -> if (try { x(e) } catch (_: Throwable) { false }) { claim(e); e.consume(); return@addKeyEventDispatcher true } }
            if (owner is CheckedPaste) {
                val mods = e.isAltDown || e.isMetaDown || e.isAltGraphDown
                val clip = TerminalKeymap.clipAction(e.keyCode, e.isControlDown, e.isShiftDown, mods, owner.hasSelection(), TerminalPrefs.get().values.ctrlVSendsLiteral)
                val zoom = if (clip == null) TerminalKeymap.zoomStep(e.keyCode, e.isControlDown, e.isShiftDown, mods) else null
                if (clip != null || zoom != null) {
                    // its KEY_TYPED (^V, ^C, '=', ^_ …) must not reach the shell either; auto-repeat while held = one action
                    val first = claim(e); typedGuard = true; e.consume()
                    if (first || zoom != null) when (clip) {
                        ClipAction.PASTE -> owner.pasteChecked()
                        ClipAction.COPY -> owner.copySelection()
                        null -> owner.zoom(zoom!!)
                    }
                    return@addKeyEventDispatcher true
                }
            }
            tabDigit(e.keyCode, e.isControlDown, e.isShiftDown, e.isAltDown || e.isMetaDown || e.isAltGraphDown, TerminalPrefs.get().values.ctrlDigitTabs)?.let { n ->
                if (try { jumpHandler?.invoke(n) == true } catch (_: Throwable) { false }) { claim(e); e.consume(); return@addKeyEventDispatcher true }
            }
            if (Keymap.capturing) return@addKeyEventDispatcher false
            val s = Keymap.lookup(e) ?: return@addKeyEventDispatcher false
            // pane keys (Alt+Arrow …) only count in a split tab; otherwise they stay the shell's (readline word moves)
            if (Keymap.META[s]?.paneOnly == true) {
                val handled = try { handler?.invoke(s) == true } catch (_: Throwable) { false }
                if (!handled) return@addKeyEventDispatcher false
                claim(e); e.consume()
                return@addKeyEventDispatcher true
            }
            claim(e)
            e.consume()
            val handled = try { handler?.invoke(s) == true } catch (_: Throwable) { false }
            if (!handled) fallback?.invoke(s)
            true
        }
    }
}

/**
 * URLs in terminal output become links (hover underline). Ctrl+click opens one in the default browser; a plain click
 * stays a click in the terminal (no accidental browser tabs while selecting). The context menu's "Open link" works too.
 */
internal class UrlFilter(private val printed: (() -> (String) -> Unit)? = null, private val open: (String) -> Unit) : HyperlinkFilter {
    override fun apply(line: String): LinkResult? {
        // 1.19.0: [printed] is asked once per line, when it is printed, so a link keeps where the shell was then
        val o = printed?.invoke() ?: open
        val items = TermLinks.find(line).filter { TermLinks.isSafe(it.second) }.map { (r, url) ->
            LinkResultItem(r.first, r.last + 1, TermLinks.linkInfo(url, o))
        }
        return if (items.isEmpty()) null else LinkResult(items)
    }
}

/**
 * OSC 8 hyperlinks (`ESC ]8;;https://… ESC \ text ESC ]8;; ESC \`, ls --hyperlink, gcc, delta, many CLIs): the whole URI
 * is the link when it's a web link ([TermLinks.isSafe]); the same Ctrl+click / menu rules as a printed URL.
 */
internal class Osc8Filter(private val paths: () -> TerminalView.PathTarget? = { null }, private val open: (String) -> Unit) : HyperlinkFilter {
    override fun apply(uri: String): LinkResult? {
        if (TermLinks.isSafe(uri)) return LinkResult(listOf(LinkResultItem(0, uri.length, TermLinks.linkInfo(uri, open))))
        // 1.15.0: `ls --hyperlink` and friends: file://<this machine>/path is a path link like a printed one
        val p = paths() ?: return null
        val path = PathLinks.fromFileUri(uri, p.hostOk) ?: return null
        return LinkResult(listOf(LinkResultItem(0, uri.length, TermLinks.pathInfo(path, p, p.away()))))
    }
}

/**
 * 1.15.0: remote paths printed in an SSH tab ([PathLinks]): Ctrl+click opens a folder in the Files panel and a file in
 * the editor; a plain click stays a terminal click. Relative paths are read from the folder the shell reported when the
 * line was printed. No [TerminalView.PathTarget] (nothing wired it) = no path links. 1.16.0: whether the shell was inside
 * another ssh ([NestedShell]) is also taken when the line is printed, and the link remembers it.
 */
internal class PathFilter(private val paths: () -> TerminalView.PathTarget?) : HyperlinkFilter {
    override fun apply(line: String): LinkResult? {
        val p = paths() ?: return null
        val found = PathLinks.find(line, p.cwd())
        if (found.isEmpty()) return null
        val away = p.away()
        return LinkResult(found.map { f -> LinkResultItem(f.range.first, f.range.last + 1, TermLinks.pathInfo(f.path, p, away)) })
    }
}

/** URL matching + the Ctrl+click rule (pure parts unit-tested). */
object TermLinks {
    // web links only: ftp:// (no browser opens it; Windows hands it to Explorer) and every other scheme stay plain text.
    // The candidate runs to the next space / quote / angle bracket; [trimEnd] then drops trailing punctuation and closing
    // brackets that don't belong to it (0.1.15: "(see https://x.y/a_(b))." keeps the "(b)", drops ")." ).
    private val re = Regex("""(?i)\bhttps?://[^\s<>"'`\u0000-\u001f\u007f]+""")

    /** Test hook: when set, every link the terminal opens goes here instead of the browser (harness / tests). */
    @Volatile var testOpener: ((String) -> Unit)? = null

    /** [url] without trailing . , ; : ! ? ' " | ^ and without closing ) ] } that have no opening partner inside it (pure). */
    fun trimEnd(url: String): String {
        var u = url
        while (u.isNotEmpty()) {
            val c = u.last()
            val drop = when (c) {
                '.', ',', ';', ':', '!', '?', '\'', '"', '*', '|', '^' -> true
                ')' -> u.count { it == ')' } > u.count { it == '(' }
                ']' -> u.count { it == ']' } > u.count { it == '[' }
                '}' -> u.count { it == '}' } > u.count { it == '{' }
                else -> false
            }
            if (!drop) break
            u = u.dropLast(1)
        }
        return u
    }

    /**
     * Only http(s) with a host ever reaches the browser: a link from terminal output, an OSC 8 link (it goes through the
     * same filter), or "Open link" on a selection. file:, UNC paths, javascript:, ms-…: handlers, custom protocols and
     * anything that doesn't parse are refused (Desktop.browse on Windows = ShellExecute: a file: URL could run a program).
     */
    fun isSafe(url: String): Boolean {
        if (url.length > 2048 || url.any { it.isISOControl() || it.isWhitespace() }) return false
        val u = try { java.net.URI(webForm(url)) } catch (_: Exception) { return false }
        val scheme = u.scheme?.lowercase() ?: return false
        return (scheme == "http" || scheme == "https") && !u.host.isNullOrEmpty() && u.isAbsolute && !u.isOpaque
    }

    /** Puts [url] on the clipboard ("Copy link"). */
    fun copy(url: String) {
        try { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(url), null) } catch (_: Throwable) { }
    }

    /** Opens [url] with [opener] on a background thread (Desktop.browse can block for seconds), only when [isSafe]. */
    fun open(url: String, opener: (String) -> Unit): Boolean {
        val w = webForm(url)
        if (!isSafe(w)) return false
        Thread({ try { opener(w) } catch (_: Throwable) { } }, "open-link").apply { isDaemon = true }.start()
        return true
    }
    /**
     * Ranges + URLs in [line], each URL as printed (1.22.0: so Copy link copies what's on screen; [isSafe] and [open]
     * take it to its [webForm] themselves).
     */
    fun find(line: String): List<Pair<IntRange, String>> = re.findAll(line).mapNotNull { m ->
        val u = trimEnd(cutPipe(m.value))
        // "https://" alone (or with only punctuation after it) is no link
        if (u.length <= u.indexOf("://") + 3) null else (m.range.first until m.range.first + u.length) to u
    }.toList()

    /**
     * 1.21.0: a `|` after the host but before any `?` or `#` is a shell pipe (`curl https://x.example/v1|jq .`), so the
     * link ends there. A `|` in the query or fragment (`?q=a|b`) stays, and one in the host is left for [isSafe] to
     * refuse (pure).
     */
    fun cutPipe(url: String): String {
        val start = url.indexOf("://").takeIf { it > 0 }?.plus(3) ?: return url
        val hostEnd = (start until url.length).firstOrNull { url[it] == '/' || url[it] == '?' || url[it] == '#' } ?: return url
        val q = (hostEnd until url.length).firstOrNull { url[it] == '?' || url[it] == '#' } ?: url.length
        val p = (hostEnd until q).firstOrNull { url[it] == '|' } ?: return url
        return url.substring(0, p)
    }

    /**
     * 1.21.0: [url] percent-encoded after the host so java.net.URI / Desktop.browse take it: `|` `{` `}` `^` `[` `]`,
     * and a `%` that doesn't start an escape. Browsers send most of these raw, and servers decode both the same, so
     * `?filter[status]=open`, `?q=a|b` or `/{id}` links open with Ctrl+click too. The scheme and the host are never
     * changed (a `|` or `\` there still makes it no link), nor is anything else (a backslash stays and is refused: a
     * browser would read it as `/`). Pure; an already encoded URL comes back the same.
     */
    fun webForm(url: String): String {
        val start = url.indexOf("://").takeIf { it > 0 }?.plus(3) ?: return url
        // the host ends at the first / ? # after it (a bracketed IPv6 host has none of those inside)
        val hostEnd = (start until url.length).firstOrNull { url[it] == '/' || url[it] == '?' || url[it] == '#' } ?: return url
        var b: StringBuilder? = null
        for (i in hostEnd until url.length) {
            val c = url[i]
            val enc = when (c) {
                '|' -> "%7C"; '{' -> "%7B"; '}' -> "%7D"; '^' -> "%5E"; '[' -> "%5B"; ']' -> "%5D"
                '%' -> if (i + 2 < url.length && url[i + 1].isHex() && url[i + 2].isHex()) null else "%25"
                else -> null
            }
            if (enc != null && b == null) b = StringBuilder(url.length + 8).append(url, 0, i)
            if (b != null) { if (enc != null) b.append(enc) else b.append(c) }
        }
        return b?.toString() ?: url
    }
    private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    /** A link click opens only with Ctrl held, or from a menu (no input event / a menu action event). */
    fun shouldFollow(ev: java.awt.AWTEvent?): Boolean = when (ev) {
        is java.awt.event.MouseEvent -> ev.isControlDown
        is java.awt.event.KeyEvent -> ev.isControlDown
        else -> true // "Open link" from the context menu (an ActionEvent) or code
    }
    internal fun followNow(): Boolean = shouldFollow(java.awt.EventQueue.getCurrentEvent())

    /**
     * The link object for [url]: Ctrl+click opens it ([shouldFollow]); right-click on it puts "Open link" and "Copy link"
     * at the top of the terminal menu.
     */
    internal fun linkInfo(url: String, open: (String) -> Unit): LinkInfo =
        linkInfo0(url, open).also { urlLinks[it] = url }

    private fun linkInfo0(url: String, open: (String) -> Unit): LinkInfo =
        com.jediterm.terminal.ui.hyperlinks.LinkInfoEx.Builder()
            .setNavigateCallback { if (followNow()) open(url) }
            .setPopupMenuGroupProvider { _ ->
                listOf(
                    com.jediterm.terminal.ui.TerminalAction(TerminalActionPresentation(tr("term.menu.openUrl"), emptyList())) { _ -> open(url); true },
                    com.jediterm.terminal.ui.TerminalAction(TerminalActionPresentation(tr("termx.menu.copyLink"), emptyList())) { _ ->
                        copy(url)
                        true
                    },
                )
            }
            .build()

    /**
     * 1.16.0: what a path link was made from, kept with the link itself: the path as read when its line was printed (a
     * relative path with the folder of that moment), and [away] = the other machine the shell was on then (a nested
     * ssh), or null. A right-click and a wrapped second row read the link, never the line again with today's folder.
     */
    class PathLink(val path: String, val away: String?)
    private val pathLinks = java.util.Collections.synchronizedMap(java.util.WeakHashMap<LinkInfo, PathLink>())
    private val urlLinks = java.util.Collections.synchronizedMap(java.util.WeakHashMap<LinkInfo, String>())

    /** The path link [info] was made for, or null (a web link, or not one of ours). */
    fun pathOf(info: LinkInfo?): PathLink? = info?.let { pathLinks[it] }
    /** The web address [info] was made for, or null. */
    fun urlOf(info: LinkInfo?): String? = info?.let { urlLinks[it] }

    /** Opens [l] through [target]: on this tab's machine, or (printed on another machine) only after asking. */
    fun go(target: TerminalView.PathTarget, l: PathLink, reveal: Boolean) {
        val a = l.away
        if (a != null) target.elsewhere(l.path, reveal, a) else target.open(l.path, reveal)
    }

    /** 1.15.0: the link object for a remote [path]: Ctrl+click opens it; its menu has Open, Show in Files and Copy path. */
    internal fun pathInfo(path: String, target: TerminalView.PathTarget, away: String? = null): LinkInfo {
        val l = PathLink(path, away)
        val info = com.jediterm.terminal.ui.hyperlinks.LinkInfoEx.Builder()
            .setNavigateCallback { if (followNow()) go(target, l, false) }
            .setPopupMenuGroupProvider { _ ->
                listOf(
                    com.jediterm.terminal.ui.TerminalAction(TerminalActionPresentation(tr("termx.path.open"), emptyList())) { _ -> go(target, l, false); true },
                    com.jediterm.terminal.ui.TerminalAction(TerminalActionPresentation(tr("termx.path.reveal"), emptyList())) { _ -> go(target, l, true); true },
                    com.jediterm.terminal.ui.TerminalAction(TerminalActionPresentation(tr("termx.path.copy"), emptyList())) { _ -> copy(path); true },
                )
            }
            .build()
        pathLinks[info] = l
        return info
    }
}

/** Multi-line paste check (pure; TerminalShortcutsTest). */
object PasteGuard {
    /** Lines in [text] (one trailing line break doesn't start another line); 0 for null / empty. */
    fun lineCount(text: String?): Int {
        if (text.isNullOrEmpty()) return 0
        val parts = text.split("\r\n", "\r", "\n")
        return if (parts.size > 1 && parts.last().isEmpty()) parts.size - 1 else parts.size
    }
    /** 0.1.18: the check is about text that runs line by line; with bracketed paste the shell gets one block. */
    fun shouldAsk(lines: Int, bracketed: Boolean, warn: Boolean): Boolean = warn && !bracketed && lines >= 2
}

/** JediTerm's clipboard handler with copied text trimmed per line ([CopyText.trimLines]). */
private class TrimmingCopyPaste(private val d: com.jediterm.terminal.DefaultTerminalCopyPasteHandler = com.jediterm.terminal.DefaultTerminalCopyPasteHandler()) :
    com.jediterm.terminal.TerminalCopyPasteHandler by d {
    override fun setContents(text: String, useSystemSelectionClipboardIfAvailable: Boolean) =
        d.setContents(CopyText.trimLines(text), useSystemSelectionClipboardIfAvailable)
}

/**
 * 1.8.0: a prompt line as a scrollbar tooltip: without the buffer's placeholder after each wide character, and never
 * read as HTML (Swing renders a tip that starts with <html>, and the prompt comes from the server).
 */
internal fun tickTipText(raw: String): String {
    val t = raw.replace(com.jediterm.terminal.util.CharUtils.DWC.toString(), "").trimEnd()
    return if (t.trimStart().startsWith("<html", ignoreCase = true)) "\u200B" + t else t
}

/**
 * One terminal (JediTerm) for a session tab: kept across reconnects (scrollback stays); each new shell channel is
 * attached with [attach]. Theme and prefs changes apply live.
 */
class TerminalView(private val openUrlRaw: (String) -> Unit) {
    /** 1.6.0: where this terminal's prompts and command output are ([PromptMarks]); before [widget], which uses it. */
    val marks = PromptMarks()

    /**
     * Set by the session: shows "Paste N lines?" with a preview and runs the paste on OK ([oneLine] = "Paste as one
     * line", [PasteText.oneLine]); null = paste without asking.
     */
    /** 1.3.0: Ctrl+V of copied files that are folders, many or big: ask before uploading ([PasteUpload.needsAsk]). */
    @Volatile var confirmFileUpload: ((files: List<java.io.File>, go: () -> Unit) -> Unit)? = null
    @Volatile var confirmPaste: ((req: PasteRequest, paste: (oneLine: Boolean) -> Unit) -> Unit)? = null

    /**
     * 0.1.20 (Type into all tabs): what the user typed here, as sent to this shell (keys, IME text); never pastes,
     * mouse / focus reports or the terminal's own answers to the remote. EDT.
     */
    @Volatile var onUserInput: ((String) -> Unit)? = null
    /** 0.1.20: a paste written here (after the paste card), the text as the user pasted it (before line-break / bracket encoding). */
    @Volatile var onPasteText: ((String) -> Unit)? = null
    /** 0.1.20: true = this paste also goes to shells without bracketed paste, so the multi-line card asks even when this one has it. */
    @Volatile var pasteAlsoElsewhere: (() -> Boolean)? = null
    /** Set while this view writes a paste or relayed input itself (so it isn't reported as typing). EDT. */
    private var selfWrite = false
    /** >0 while the terminal handles a key or IME event (EDT). */
    private var inKey = 0

    /** The last paste written to the shell, as sent (tests / harness). */
    @Volatile var lastPasteSent: String? = null
        internal set
    /**
     * 1.15.0: set by an SSH session: the shell's reported folder (relative paths), whether an OSC 8 `file://` host is
     * this tab's machine, and what opening a printed path does ([reveal] = Show in Files). Null = no path links.
     */
    class PathTarget(
        val cwd: () -> String?, val hostOk: (String) -> Boolean, val open: (path: String, reveal: Boolean) -> Unit,
        /** 1.16.0: the other machine the shell is on right now (a nested ssh, [NestedShell]), or null when it's this tab's own. */
        val away: () -> String? = { null },
        /** 1.16.0: a path printed on [host] (another machine) was clicked: say so instead of opening this machine's file. */
        val elsewhere: (path: String, reveal: Boolean, host: String) -> Unit = { p, r, _ -> open(p, r) },
    )
    @Volatile var paths: PathTarget? = null
    /** 1.16.0: whether this terminal's shell is inside another ssh right now (paths printed there are on that machine). */
    val nested = NestedShell()
    /** Every link this terminal opens: http(s) only, off the UI thread ([TermLinks.open]). */
    private val openUrl: (String) -> Unit = { u -> TermLinks.open(u, TermLinks.testOpener ?: openUrlRaw) }
    /**
     * 1.19.0: set by an SSH session: a web address printed as text in this terminal was opened; [away] = the other
     * machine the shell was on when the line was printed (a nested ssh), or null. Called off the UI thread. OSC 8 links
     * (whose target can differ from the text shown) never come here.
     */
    @Volatile var openPrinted: ((url: String, away: String?) -> Unit)? = null
    /** The opener for a line being printed now: remembers whether the shell is inside another ssh at this moment. */
    private fun printedOpener(): (String) -> Unit {
        val away = nested.away()
        return { u -> TermLinks.open(u, TermLinks.testOpener ?: openPrinted?.let { f -> { x: String -> f(x, away) } } ?: openUrlRaw) }
    }
    /**
     * 1.22.0: "Tell me when text shows": what this pane watches its output for ([TextWatch]; kept across reconnects),
     * and who hears when it shows ([onWatchHit], on the reader thread).
     */
    val textWatch = TextWatch()
    /** 1.23.0: with which watch ([TextWatch.id]) the text showed, so a hit can't end a newer watch (review N1). */
    @Volatile var onWatchHit: ((String, Long) -> Unit)? = null
    /** 1.25.0: "Tell me when it goes quiet": this pane's output is waited on until it stops ([QuietWatch]; the session asks [QuietWatch.due] once a second). */
    val quietWatch = QuietWatch()
    /** Set by the session: a bell (BEL) rang in this terminal. Called on the UI thread. */
    @Volatile var onBell: (() -> Unit)? = null
    /** Set by the session: the shell asked to notify (OSC 9 / 777) or a command finished (OSC 133). Any thread. */
    @Volatile var onShellEvent: ((OscScanner.Event) -> Unit)? = null
    /** Set by the session: files dropped on the terminal (Explorer drag). Return false when they can't be uploaded now. */
    @Volatile var onDropFiles: ((List<java.io.File>) -> Boolean)? = null
    /** Set by the session: the folder a drop uploads to, for the "Drop to upload to …" overlay. */
    @Volatile var dropFolder: (() -> String)? = null
    private val prefs = TerminalPrefs.get()
    /** DECSCUSR requests of the current shell, in stream order ([CursorWatch] → the panel's setCursorShape). */
    private val cursorRequests = CursorRequests()

    /**
     * 0.1.19: this terminal is a pane of a split tab: font zoom (Ctrl+= / Ctrl+- / Ctrl+wheel) changes only this pane.
     * Once zoomed on its own, it keeps its size until Ctrl+0.
     */
    @Volatile var paneZoom = false
    /** This pane's own font size (null = the Settings size). */
    @Volatile var localFontSize: Int? = null
        private set
    private fun fontValues(): TerminalPrefs.Values = localFontSize?.let { prefs.values.copy(fontSize = it) } ?: prefs.values
    // 0.1.19 "Log to file…": the open log (written on the reader thread) and its file for the UI (tab chip mark, menu)
    @Volatile private var logSink: SessionLog? = null
    private val logFileState = androidx.compose.runtime.mutableStateOf<java.io.File?>(null)
    val logFile: java.io.File? get() = logFileState.value

    /** Bumped by every start / stop (UI thread): a log that opens after a newer start or a stop is closed, not used. */
    private var logGen = 0
    @Volatile private var disposed = false

    /**
     * Starts logging this terminal's output to [f] (replaces it, or adds to it with [append]). 0.1.20: the file is opened
     * on the log I/O thread ([LogIo]), never the UI thread (a slow or network drive froze the window); [done] runs on the
     * UI thread with true once logging runs, false when the file can't be opened. Call on the UI thread.
     */
    fun startLog(f: java.io.File, append: Boolean = false, done: ((Boolean) -> Unit)? = null) {
        stopLog()
        val gen = ++logGen
        // 1.24.0: the time before each line, when Settings → Terminal says so (read once: a running log keeps its format)
        val clock: (() -> java.time.LocalDateTime)? = if (TerminalPrefs.get().values.logTimes) ({ java.time.LocalDateTime.now() }) else null
        LogIo.run {
            var self: SessionLog? = null
            // a write error (disk full, drive gone) ends the log: the recording mark goes away and the session says so
            val l = try {
                SessionLog(f, append, clock = clock, onFail = { _ ->
                    SwingUtilities.invokeLater {
                        if (self != null && logSink === self) {
                            logSink = null; logFileState.value = null
                            try { onLogFailed?.invoke(f) } catch (_: Throwable) { }
                        }
                    }
                })
            } catch (_: Exception) { null }
            self = l
            SwingUtilities.invokeLater {
                when {
                    l == null -> done?.invoke(false)
                    gen != logGen || disposed -> { LogIo.run { l.close() }; done?.invoke(false) }
                    else -> { logSink = l; logFileState.value = f; done?.invoke(true) }
                }
            }
        }
    }

    /** Set by the session: the log to [logFile] stopped on a write error (UI thread). */
    @Volatile var onLogFailed: ((java.io.File) -> Unit)? = null

    /**
     * Stops logging. The reader thread stops writing at once; 0.1.20: the file is flushed and closed on the log I/O
     * thread, so a write stuck on a slow drive never holds the UI thread.
     */
    fun stopLog() {
        logGen++
        val l = logSink
        logSink = null; logFileState.value = null
        if (l != null) LogIo.run { l.close() }
    }

    /** 0.1.20: written above the next shell's first output when a dropped session is back ("— reconnected 12:34 —"). */
    @Volatile var reconnectNote: String? = null

    @Volatile private var appDark = true
    @Volatile private var colors: TermColors = TermThemes.resolve(prefs.values.theme, true)
    /** Default colours resolve at paint time, so a theme switch recolours text already on screen (cells keep these). */
    private val defFg = TerminalColor { Color(colors.fg) }
    private val defBg = TerminalColor { Color(colors.bg) }
    private val linkStyle = TextStyle(TerminalColor { Color(if (colors.dark) 0x7CB3FF else 0x1D5FC4) }, null)

    private inner class Settings : DefaultSettingsProvider() {
        private fun ks(code: Int, mods: Int) = KeyStroke.getKeyStroke(code, mods)
        private val cs = InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK
        override fun getOpenUrlActionPresentation() = TerminalActionPresentation(tr("term.menu.openUrl"), emptyList())
        override fun getCopyActionPresentation() = TerminalActionPresentation(tr("term.menu.copy"), listOf(ks(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK), ks(KeyEvent.VK_C, cs), ks(KeyEvent.VK_INSERT, InputEvent.CTRL_DOWN_MASK)))
        // Ctrl+V first (shown in the menu) unless Settings gives plain Ctrl+V to the shell
        override fun getPasteActionPresentation() = TerminalActionPresentation(tr("term.menu.paste"),
            (if (prefs.values.ctrlVSendsLiteral) emptyList() else listOf(ks(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK))) + listOf(ks(KeyEvent.VK_V, cs), ks(KeyEvent.VK_INSERT, InputEvent.SHIFT_DOWN_MASK)))
        override fun getSelectAllActionPresentation() = TerminalActionPresentation(tr("term.menu.selectAll"), listOf(ks(KeyEvent.VK_A, cs)))
        // Ctrl+L stays the shell's (clear screen); 0.1.16: Ctrl+Shift+K clears the scrollback (no shell program uses it)
        override fun getClearBufferActionPresentation() = TerminalActionPresentation(tr("term.menu.clear"), listOf(ks(KeyEvent.VK_K, cs)))
        // Ctrl+Shift+F (Windows Terminal): plain Ctrl+F is the shell's (readline forward-char, less / vim page down)
        // 0.1.19: the key is the user's (Settings → Keyboard); the app's key dispatcher runs it before JediTerm sees it
        override fun getFindActionPresentation() = TerminalActionPresentation(tr("term.menu.find"), Keymap.bindings(AppShortcut.FIND).map { it.toKeyStroke() })
        override fun getPageUpActionPresentation() = TerminalActionPresentation(tr("term.menu.pageUp"), ks(KeyEvent.VK_PAGE_UP, InputEvent.SHIFT_DOWN_MASK))
        override fun getPageDownActionPresentation() = TerminalActionPresentation(tr("term.menu.pageDown"), ks(KeyEvent.VK_PAGE_DOWN, InputEvent.SHIFT_DOWN_MASK))
        override fun getLineUpActionPresentation() = TerminalActionPresentation(tr("term.menu.lineUp"), ks(KeyEvent.VK_UP, cs))
        override fun getLineDownActionPresentation() = TerminalActionPresentation(tr("term.menu.lineDown"), ks(KeyEvent.VK_DOWN, cs))
        override fun getTerminalColorPalette(): ColorPalette = Palette(colors)
        override fun getTerminalFont(): Font = TermFonts.terminalFont(fontValues())
        override fun getTerminalFontSize(): Float = fontValues().fontSize.toFloat()
        override fun getDefaultForeground(): TerminalColor = defFg
        override fun getDefaultBackground(): TerminalColor = defBg
        @Deprecated("JediTerm still reads it for the initial StyleState")
        override fun getDefaultStyle(): TextStyle = TextStyle(defFg, defBg)
        override fun getSelectionColor(): TextStyle = TextStyle(rgb(colors.selFg), rgb(colors.selBg))
        override fun getFoundPatternColor(): TextStyle = TextStyle(rgb(0x0A0D11), rgb(0xF4B544))
        override fun getHyperlinkHighlightingMode() = com.jediterm.terminal.HyperlinkStyle.HighlightMode.HOVER
        override fun getHyperlinkColor(): TextStyle = linkStyle
        override fun useInverseSelectionColor() = false
        override fun copyOnSelect() = prefs.values.copyOnSelect
        override fun pasteOnMiddleMouseClick() = true
        override fun emulateX11CopyPaste() = false
        override fun useAntialiasing() = true
        override fun enableMouseReporting() = true
        override fun audibleBell() = prefs.values.bell == TerminalPrefs.BELL_SOUND
        override fun getBufferMaxLinesCount() = prefs.values.scrollback
        override fun ambiguousCharsAreDoubleWidth() = false
        override fun altSendsEscape() = true
        override fun caretBlinkingMs() = 530
        override fun getTypeAheadSettings() = TerminalTypeAheadSettings(false, 0, TextStyle(TerminalColor(8), null))
        private fun rgb(v: Int) = TerminalColor.rgb((v shr 16) and 255, (v shr 8) and 255, v and 255)
    }

    /**
     * CJK / symbols the terminal font lacks: the logical Monospaced font first, then installed CJK / symbol fonts
     * ([TerminalPrefs.glyphFallbacks]: Malgun Gothic for Hangul, JhengHei / YaHei / Yu Gothic, Segoe UI Symbol …).
     * Windows' Monospaced alone has no Hangul unless the optional Korean fonts are installed (boxes on the Windows test PC, 0.1.0).
     */
    private inner class Panel(s: Settings, buf: TerminalTextBuffer, st: StyleState) : TerminalPanel(s, buf, st), CheckedPaste {
        private val fonts = HashMap<String, Font>()
        private fun font(family: String, size: Int, style: Int = Font.PLAIN) = fonts.getOrPut("$family/$size/$style") { Font(family, style, size) }
        override fun getFontToDisplay(text: CharArray, start: Int, end: Int, style: TextStyle): Font {
            val f = super.getFontToDisplay(text, start, end, style)
            if (f.canDisplayUpTo(text, start, end) == -1) return f
            val fam = TerminalPrefs.pickFallback(TerminalPrefs.glyphFallbacks()) { family ->
                val r = font(family, f.size).canDisplayUpTo(text, start, end)
                if (r == -1) -1 else r - start
            } ?: return f
            return font(fam, f.size, f.style)
        }
        fun reloadFont() = reinitFontAndResize()

        /**
         * Clear scrollback (menu, Ctrl+Shift+K) keeps the prompt line at the top, but JediTerm 3.76 leaves the cursor
         * row at 0 (rows are 1-based), so the next output overwrote that line ("KEEPMEu-testbed:~$"). 0.1.16: cursor
         * back on the kept line.
         */
        override fun clearBuffer(keepLastLine: Boolean) {
            super.clearBuffer(keepLastLine)
            try { (widget.terminal as? com.jediterm.core.TerminalCoordinates)?.let { c -> if (c.y < 1) c.y = 1 } } catch (_: Throwable) { }
        }

        /** Copies go through [CopyText.trimLines] (no trailing padding per line); called from the panel's constructor. */
        override fun createCopyPasteHandler(): com.jediterm.terminal.TerminalCopyPasteHandler = TrimmingCopyPaste()

        override fun hasSelection(): Boolean = selection != null

        /** Ctrl+C with a selection / Ctrl+Shift+C / Ctrl+Insert / menu Copy: copy (trimmed) and clear the selection. */
        override fun copySelection() {
            if (selection == null) return
            // JediTerm's Copy action with a plain Ctrl+C event: copies through the handler above and unselects
            val a = super.getActions().firstOrNull { it.name == tr("term.menu.copy") } ?: return
            val ev = KeyEvent(this, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), InputEvent.CTRL_DOWN_MASK, KeyEvent.VK_C, 'c')
            try { a.actionPerformed(ev) } catch (_: Throwable) { }
            repaint()
        }

        override fun zoom(step: Int) {
            // 0.1.19: a pane of a split tab zooms on its own (Ctrl+0 = back to the Settings size); a lone terminal
            // changes the Settings size, as before
            val local = paneZoom || localFontSize != null
            if (local && step == 0) { if (localFontSize != null) { localFontSize = null; reloadFont() }; return }
            val cur = fontValues().fontSize
            val n = TermZoom.visibleNext(cur, step) { size ->
                val fm = getFontMetrics(TermFonts.terminalFont(prefs.values.copy(fontSize = size)))
                fm.charWidth('W') to fm.height
            }
            if (n == cur) return
            if (local) { localFontSize = n; reloadFont(); SwingUtilities.invokeLater { updatePadding() } } else prefs.update { it.copy(fontSize = n) }
        }

        /**
         * 0.1.19: a program's cursor request (DECSCUSR): a reset (`CSI 0 SP q` / `CSI SP q`) goes back to the user's
         * cursor (Settings), an explicit style stays the program's ([CursorRequests]).
         */
        override fun setCursorShape(shape: com.jediterm.terminal.CursorShape?) {
            super.setCursorShape(cursorRequests.resolve(shape))
        }
        private val wheel = TermZoom.Wheel()

        /** Ctrl+wheel = font zoom (also while a remote app reports the mouse: the wheel with Ctrl is never sent to it). */
        override fun processMouseWheelEvent(e: java.awt.event.MouseWheelEvent) {
            if (e.isControlDown && !e.isAltDown && !e.isShiftDown) {
                val n = wheel.steps(e.preciseWheelRotation)
                if (n != 0) zoom(if (n > 0) 1 else -1)
                e.consume()
                return
            }
            super.processMouseWheelEvent(e)
        }

        /** "Ctrl+click to open" while the pointer is on a link (JediTerm shows the hand cursor there). */
        override fun processMouseMotionEvent(e: java.awt.event.MouseEvent) {
            super.processMouseMotionEvent(e)
            val onLink = cursor?.type == java.awt.Cursor.HAND_CURSOR
            val tip = if (onLink) tr("termx.link.tip") else null
            if (toolTipText != tip) toolTipText = tip
        }

        /** Panel point → buffer cell (column, line incl. the scrollback offset), as JediTerm maps its own clicks. */
        private fun cellAt(p: java.awt.Point): com.jediterm.core.compatibility.Point {
            val cols = (terminalTextBuffer.width - 1).coerceAtLeast(0)
            val rows = (terminalTextBuffer.height - 1).coerceAtLeast(0)
            val x = ((p.x - insetX) / myCharSize.width.coerceAtLeast(1)).coerceIn(0, cols)
            val y = (p.y / myCharSize.height.coerceAtLeast(1)).coerceIn(0, rows) + myClientScrollOrigin
            return com.jediterm.core.compatibility.Point(x, y)
        }

        fun cellPoint(col: Int, row: Int): java.awt.Point {
            val l = locationOnScreen
            return java.awt.Point(l.x + insetX + col * myCharSize.width + myCharSize.width / 2, l.y + row * myCharSize.height + myCharSize.height / 2)
        }

        // ---- files dropped from Explorer → upload to the Files panel's folder of this tab
        @Volatile var dropHover: String? = null; private set
        fun showDrop(folder: String?) { if (dropHover != folder) { dropHover = folder; repaint() } }

        /** The remote asked for bracketed paste (ESC[?2004h): a paste arrives as one block, nothing runs on its own. */
        @Volatile var bracketed = false
        override fun setBracketedPasteMode(enabled: Boolean) { bracketed = enabled; super.setBracketedPasteMode(enabled) }

        @Volatile private var starter: com.jediterm.terminal.TerminalStarter? = null
        override fun setTerminalStarter(terminalStarter: com.jediterm.terminal.TerminalStarter?) { starter = terminalStarter; super.setTerminalStarter(terminalStarter) }
        fun starterOrNull(): com.jediterm.terminal.TerminalStarter? = starter
        // 0.1.20: only what a key press / IME commit sends counts as typing (not the wheel's arrow keys in less, etc.)
        override fun processKeyEvent(e: java.awt.event.KeyEvent) { inKey++; try { super.processKeyEvent(e) } finally { inKey-- } }
        override fun processInputMethodEvent(e: java.awt.event.InputMethodEvent) { inKey++; try { super.processInputMethodEvent(e) } finally { inKey-- } }

        /**
         * Every paste route (Ctrl+V, Ctrl+Shift+V, Shift+Insert, right-click, middle-click, menu): several lines with no
         * bracketed paste ask first ([confirmPaste]); else pastes now. 0.1.18: Consolu writes the paste itself
         * ([PasteText.encode]: CRLF / LF → CR, bracketed when the app asked) — JediTerm's own paste skipped the CRLF fix
         * on Windows, so each line break of text copied in a Windows app was sent as two Enters.
         */
        override fun pasteChecked() {
            val raw = try { java.awt.Toolkit.getDefaultToolkit().systemClipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String } catch (_: Throwable) { null }
            if (raw.isNullOrEmpty()) { pasteFiles(); return }
            // 1.7.0: one line copied with its line break (from a web page or a chat) waits for Enter instead of running
            // 1.8.0: Settings → Terminal can bring back the old way (the line runs at once)
            val text = if (prefs.values.pasteRunsLine) raw else PasteText.dropTrailingBreak(raw)
            val ask = confirmPaste
            val n = PasteGuard.lineCount(text)
            val elsewhere = try { pasteAlsoElsewhere?.invoke() == true } catch (_: Throwable) { false }
            fun go(t: String) { noteTyped(t); sendPaste(t); try { onPasteText?.invoke(t) } catch (_: Throwable) { } }
            if (ask != null && PasteGuard.shouldAsk(n, bracketed && !elsewhere, prefs.values.warnMultiLinePaste)) ask(PasteRequest(text, n)) { one -> go(if (one) PasteText.oneLine(text) else text) }
            else go(text)
        }

        /**
         * 1.3.0: files copied in Explorer (no text on the clipboard): Ctrl+V uploads them like a drop onto the terminal
         * (this tab's Files folder, the same queue and Replace-or-skip card). Nothing is typed into the shell.
         */
        private fun pasteFiles() {
            val up = this@TerminalView.onDropFiles ?: return
            val files = try {
                val cb = java.awt.Toolkit.getDefaultToolkit().systemClipboard
                if (cb.isDataFlavorAvailable(java.awt.datatransfer.DataFlavor.javaFileListFlavor))
                    (cb.getData(java.awt.datatransfer.DataFlavor.javaFileListFlavor) as? List<*>)?.filterIsInstance<java.io.File>()
                else null
            } catch (_: Throwable) { null }
            if (files.isNullOrEmpty()) return
            val ask = this@TerminalView.confirmFileUpload
            // files that are gone skip the ask card: the session says they're gone (1.4.0)
            val there = files.filter { it.exists() }
            try { if (ask != null && there.isNotEmpty() && PasteUpload.needsAsk(there)) ask(files) { up(files) } else up(files) } catch (_: Throwable) { }
        }

        fun sendPaste(text: String) {
            if (text.isEmpty()) return
            val out = PasteText.encode(text, bracketed)
            val s = starter
            selfWrite = true
            try { if (s != null) s.sendString(out, true) else write(out) } finally { selfWrite = false }
            lastPasteSent = out
        }

        /** 1.16.0: the link object the terminal put on the cell under [p] when its line was printed, or null. */
        private fun linkInfoAt(p: java.awt.Point): LinkInfo? {
            val c = cellAt(p)
            val b = terminalTextBuffer
            return try { b.lock(); (b.getLine(c.y).getStyleAt(c.x) as? com.jediterm.terminal.HyperlinkStyle)?.linkInfo } catch (_: Throwable) { null } finally { b.unlock() }
        }

        /** The http(s) link printed under [p] (the hover link there, also on a wrapped row; else the same finder), or null. */
        fun linkAt(p: java.awt.Point): String? {
            TermLinks.urlOf(linkInfoAt(p))?.let { return it }
            val c = cellAt(p)
            val b = terminalTextBuffer
            val line = try { b.lock(); b.getLine(c.y).text } catch (_: Throwable) { null } finally { b.unlock() } ?: return null
            return TermLinks.find(line).firstOrNull { (r, u) -> c.x in r && TermLinks.isSafe(u) }?.second
        }

        /**
         * 1.15.0: the remote path printed under [p], or null. 1.16.0: read from the link made when the line was printed
         * (a relative path keeps that moment's folder, a path wrapped onto two rows is whole on both, a path printed in a
         * nested ssh knows it). A line not linked yet only gives absolute and ~/ paths (no guess with today's folder).
         */
        fun pathAt(p: java.awt.Point): TermLinks.PathLink? {
            val target = paths ?: return null
            val info = linkInfoAt(p)
            TermLinks.pathOf(info)?.let { return it }
            if (info != null) return null // a web link
            val c = cellAt(p)
            val b = terminalTextBuffer
            val line = try { b.lock(); b.getLine(c.y).text } catch (_: Throwable) { null } finally { b.unlock() } ?: return null
            return PathLinks.find(line, null).firstOrNull { c.x in it.range }?.let { TermLinks.PathLink(it.path, target.away()) }
        }

        /** 1.15.0: Paste mode, right-click on a printed path: Open / Show in Files / Copy path / Paste. */
        private fun showPathMenu(e: java.awt.event.MouseEvent, link: TermLinks.PathLink) {
            val target = paths ?: return
            val path = link.path
            val dark = colors.dark
            val menu = com.lulabs.consolu.desktop.session.TabMenu.ThemedPopupMenu(dark)
            fun item(label: String, run: () -> Unit) = javax.swing.JMenuItem(label).also { it.addActionListener { run() }; menu.add(it) }
            item(tr("termx.path.open")) { TermLinks.go(target, link, false) }
            item(tr("termx.path.reveal")) { TermLinks.go(target, link, true) }
            item(tr("termx.path.copy")) { TermLinks.copy(path) }
            menu.addSeparator()
            item(tr("term.menu.paste")) { pasteChecked() }
            com.lulabs.consolu.desktop.session.TabMenu.style(menu, dark)
            lastMenu = menu
            menu.show(this, e.x, e.y)
        }

        /** Right-click: Paste mode, over a link with nothing selected → Open link / Copy link / Paste (0.1.18). */
        private fun showLinkMenu(e: java.awt.event.MouseEvent, url: String) {
            val dark = colors.dark
            val menu = com.lulabs.consolu.desktop.session.TabMenu.ThemedPopupMenu(dark)
            fun item(label: String, run: () -> Unit) = javax.swing.JMenuItem(label).also { it.addActionListener { run() }; menu.add(it) }
            item(tr("term.menu.openUrl")) { openUrl(url) }
            item(tr("termx.menu.copyLink")) { TermLinks.copy(url) }
            menu.addSeparator()
            item(tr("term.menu.paste")) { pasteChecked() }
            com.lulabs.consolu.desktop.session.TabMenu.style(menu, dark)
            lastMenu = menu
            menu.show(this, e.x, e.y)
        }
        /** JediTerm adds 4 px on the left only; [TermPadding] pads evenly instead. */
        override fun getInsetX(): Int = 0
        fun cellSize(): java.awt.Dimension = java.awt.Dimension(myCharSize.width, myCharSize.height)

        /** Bell: Settings → Terminal → Bell. "sound" = the system beep (super); "flash" = [flash]; "off" = nothing. */
        override fun beep() {
            when (prefs.values.bell) {
                TerminalPrefs.BELL_SOUND -> super.beep()
                TerminalPrefs.BELL_FLASH -> SwingUtilities.invokeLater { flash() }
                else -> {}
            }
            // 0.1.15: tab badge + Windows notification when you aren't looking (the session decides; any bell setting)
            SwingUtilities.invokeLater { try { onBell?.invoke() } catch (_: Throwable) { } }
        }

        @Volatile private var flashUntil = 0L
        private var lastBell = 0L
        /**
         * A short (≤ 150 ms) translucent wash over the terminal; when the window is in the background the taskbar
         * button flashes instead (until the window is focused). At most one bell per 400 ms (a `yes $'\a'` can't strobe).
         */
        fun flash() {
            val now = System.currentTimeMillis()
            if (now - lastBell < 400) return
            lastBell = now
            bellCount++
            val win = SwingUtilities.getWindowAncestor(this)
            if (win != null && !win.isFocused) { com.lulabs.consolu.desktop.platform.Attention.flashTaskbar(win); return }
            flashUntil = now + 140
            repaint()
            javax.swing.Timer(150) { repaint() }.apply { isRepeats = false; start() }
        }

        override fun paintComponent(g: java.awt.Graphics) {
            super.paintComponent(g)
            if (System.currentTimeMillis() < flashUntil) {
                val c = java.awt.Color(colors.fg)
                g.color = java.awt.Color(c.red, c.green, c.blue, 38)
                g.fillRect(0, 0, width, height)
            }
            dropHover?.let { folder -> paintDropOverlay(g as java.awt.Graphics2D, folder) }
        }

        /** "Drop to upload to <folder>": dimmed terminal, accent outline, a centred label (theme colours). */
        private fun paintDropOverlay(g0: java.awt.Graphics2D, folder: String) {
            val g = g0.create() as java.awt.Graphics2D
            try {
                g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
                g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                val dark = colors.dark
                val accent = java.awt.Color(if (dark) 0x7CB3FF else 0x1D5FC4)
                val bg = java.awt.Color(colors.bg)
                g.color = java.awt.Color(bg.red, bg.green, bg.blue, 200); g.fillRect(0, 0, width, height)
                g.color = accent; g.stroke = java.awt.BasicStroke(2f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND, 1f, floatArrayOf(8f, 6f), 0f)
                g.drawRoundRect(6, 6, width - 13, height - 13, 14, 14)
                val text = tr("termx.drop", folder)
                // 1.23.0: a face that can draw the folder name and the 繁中 text (Segoe UI has no Chinese)
                val f = com.lulabs.consolu.desktop.ui.theme.SwingFonts.forText(text, Font.BOLD, 15)
                g.font = f
                val fm = g.fontMetrics
                val shown = if (fm.stringWidth(text) <= width - 60) text else {
                    var t = text; while (t.length > 8 && fm.stringWidth("$t…") > width - 60) t = t.dropLast(1); "$t…"
                }
                val tw = fm.stringWidth(shown); val th = fm.height
                val bx = (width - tw) / 2 - 18; val by = (height - th) / 2 - 10
                g.color = java.awt.Color(if (dark) 0x1E242D else 0xFFFFFF); g.fillRoundRect(bx, by, tw + 36, th + 20, 12, 12)
                g.color = accent; g.stroke = java.awt.BasicStroke(1f); g.drawRoundRect(bx, by, tw + 36, th + 20, 12, 12)
                g.color = java.awt.Color(if (dark) 0xE6EAF0 else 0x1F2630)
                g.drawString(shown, bx + 18, by + 10 + fm.ascent)
            } finally { g.dispose() }
        }

        /**
         * Right-click = paste (Settings → Terminal → Right-click: Paste), Windows console style: with a selection it copies
         * the selection instead. A remote app that asked for the mouse (mc, vim with mouse=a) still gets the click.
         */
        override fun processMouseEvent(e: java.awt.event.MouseEvent) {
            if (prefs.values.rightClick == TerminalPrefs.RIGHT_PASTE && SwingUtilities.isRightMouseButton(e) && !isRemoteMouseAction(e)) {
                if (e.id == java.awt.event.MouseEvent.MOUSE_PRESSED) {
                    val link = if (selection == null) linkAt(e.point) else null
                    val path = if (selection == null && link == null) pathAt(e.point) else null
                    when {
                        selection != null -> copySelection()
                        link != null -> showLinkMenu(e, link)
                        path != null -> showPathMenu(e, path)
                        else -> pasteChecked()
                    }
                }
                e.consume()
                return
            }
            // Shift+click extends the selection to the clicked cell (also across the scrollback); a drag afterwards keeps extending
            if (e.button == java.awt.event.MouseEvent.BUTTON1 && e.isShiftDown && !e.isControlDown && !e.isAltDown && selection != null && !isRemoteMouseAction(e)) {
                if (e.id == java.awt.event.MouseEvent.MOUSE_PRESSED && e.clickCount == 1) {
                    selection?.updateEnd(cellAt(e.point))
                    if (prefs.values.copyOnSelect) runCopyQuiet()
                    requestFocusInWindow(); repaint()
                }
                if (e.id == java.awt.event.MouseEvent.MOUSE_PRESSED || e.id == java.awt.event.MouseEvent.MOUSE_CLICKED) { e.consume(); return }
            }
            // middle-click pastes like every other paste route (multi-line check), not JediTerm's direct paste
            if (e.button == java.awt.event.MouseEvent.BUTTON2 && !isRemoteMouseAction(e)) {
                if (e.id == java.awt.event.MouseEvent.MOUSE_CLICKED) { requestFocusInWindow(); pasteChecked() }
                if (e.id == java.awt.event.MouseEvent.MOUSE_CLICKED || e.id == java.awt.event.MouseEvent.MOUSE_PRESSED) { e.consume(); return }
            }
            super.processMouseEvent(e)
        }

        /** Copy-on-select after a Shift+click extension (keeps the selection, like a drag does). */
        private fun runCopyQuiet() {
            val sel = selection ?: return
            val text = try { com.jediterm.terminal.model.SelectionUtil.getSelectionText(sel, terminalTextBuffer) } catch (_: Throwable) { null } ?: return
            if (text.isNotEmpty()) try { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(CopyText.trimLines(text)), null) } catch (_: Throwable) { }
        }


        /** "Open link" on a selection: the same http(s)-only, off-the-UI-thread path as a Ctrl+click (JediTerm's own browses any URI on the EDT). */
        override fun openSelectionAsURL(): Boolean {
            val sel = selection ?: return false
            val text = try { com.jediterm.terminal.model.SelectionUtil.getSelectionText(sel, terminalTextBuffer) } catch (_: Throwable) { null }
            text?.trim()?.let { openUrl(it) }
            return false
        }

        /**
         * JediTerm's own actions, except Paste asks first like every other paste route (its right-click menu when
         * Settings → Right-click is Menu, and its key handling).
         */
        override fun getActions(): List<com.jediterm.terminal.ui.TerminalAction> {
            val paste = tr("term.menu.paste")
            val copy = tr("term.menu.copy")
            val openUrl = tr("term.menu.openUrl")
            return super.getActions().mapNotNull { a ->
                when (a.name) {
                    paste -> com.jediterm.terminal.ui.TerminalAction(a.presentation) { _ -> pasteChecked(); true }.separatorBefore(a.isSeparated)
                    // menu Copy also clears the selection, like Ctrl+C (keys keep JediTerm's own handling: Ctrl+C with no selection = ^C)
                    copy -> object : com.jediterm.terminal.ui.TerminalAction(a.presentation, { e -> if (e == null) { copySelection(); true } else a.actionPerformed(e) }) {
                        override fun isEnabled(e: KeyEvent?): Boolean = e != null || selection != null
                    }.withMnemonicKey(KeyEvent.VK_C)
                    // "Open link" on a selection only when the selection is a link (a link under the pointer brings its own item)
                    openUrl -> a.takeIf { selectionUrl() != null }
                    else -> a
                }
            }
        }

        private fun selectionUrl(): String? {
            val sel = selection ?: return null
            val t = try { com.jediterm.terminal.model.SelectionUtil.getSelectionText(sel, terminalTextBuffer) } catch (_: Throwable) { null } ?: return null
            return t.trim().takeIf { TermLinks.isSafe(it) }
        }

        /**
         * The terminal's own right-click menu (Settings → Right-click: Menu): Find / Copy / Paste … in the app's menu
         * theme with rounded corners, like the tab menu (JediTerm's plain Swing menu was light in dark mode).
         */
        override fun createPopupMenu(actionProvider: com.jediterm.terminal.ui.TerminalActionProvider): javax.swing.JPopupMenu {
            val dark = colors.dark
            val menu = com.lulabs.consolu.desktop.session.TabMenu.ThemedPopupMenu(dark)
            com.jediterm.terminal.ui.TerminalAction.fillMenu(menu, actionProvider)
            com.lulabs.consolu.desktop.session.TabMenu.style(menu, dark)
            lastMenu = menu
            return menu
        }

        fun runAction(name: String): Boolean {
            val a = super.getActions().firstOrNull { it.name == name } ?: return false
            return try { a.actionPerformed(null) } catch (_: Throwable) { false }
        }
    }

    /** The terminal's last right-click menu (screenshot harness). */
    @Volatile var lastMenu: javax.swing.JPopupMenu? = null
        internal set

    /** Bells seen (tests). */
    @Volatile var bellCount = 0
        internal set

    /** A themed find bar (replaces JediTerm's plain Swing one): field, "3 of 12", previous / next, match case, close. */
    private inner class FindBar : javax.swing.JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 4)), com.jediterm.terminal.ui.JediTermSearchComponent {
        private val input = javax.swing.JTextField(18)
        /** The count's height is kept across its faces, like the field's size (review S4). */
        private var countMinH = 0
        private val count = object : javax.swing.JLabel(" ") {
            override fun getPreferredSize(): java.awt.Dimension = super.getPreferredSize().let { java.awt.Dimension(it.width, maxOf(it.height, countMinH)) }
        }
        private val listeners = java.util.concurrent.CopyOnWriteArrayList<com.jediterm.terminal.ui.JediTermSearchComponentListener>()
        private var ignoreCase = true
        private val caseBtn = button("Aa", tr("uic.find.case")) { ignoreCase = !ignoreCase; restyle(); fire() }
        init {
            isOpaque = true
            add(input); add(count)
            add(button("\u2191", tr("uic.find.prev") + "  (Shift+Enter)") { listeners.forEach { it.selectPrevFindResult() } })
            add(button("\u2193", tr("uic.find.next") + "  (Enter)") { listeners.forEach { it.selectNextFindResult() } })
            add(caseBtn)
            add(button("\u00D7", tr("uic.find.close") + "  (Esc)") { listeners.forEach { it.hideSearchComponent() } })
            input.document.addDocumentListener(object : javax.swing.event.DocumentListener {
                override fun insertUpdate(e: javax.swing.event.DocumentEvent?) = fire()
                override fun removeUpdate(e: javax.swing.event.DocumentEvent?) = fire()
                override fun changedUpdate(e: javax.swing.event.DocumentEvent?) = fire()
            })
            input.toolTipText = tr("term.menu.find") + Keymap.label(AppShortcut.FIND).let { if (it.isEmpty()) "" else "  ($it)" }
            input.accessibleContext.accessibleName = tr("term.menu.find")
            // a press on the Compose surface around the terminal takes the window's keyboard before the click is
            // handled: remember when the field lost it so a bare click can hand it back ([findWasTyping])
            input.addFocusListener(object : java.awt.event.FocusAdapter() {
                override fun focusLost(e: java.awt.event.FocusEvent) { lostAt = System.currentTimeMillis() }
            })
            restyle()
            findBar = this
        }
        @Volatile var lostAt = 0L
        /** Gives the keyboard back to the find field (text and selection kept). */
        fun refocus() { input.requestFocusInWindow() }
        val query: String get() = input.text
        val countText: String get() = count.text
        private fun fireNow() { val q = input.text; listeners.forEach { it.searchSettingsChanged(q, ignoreCase) } }
        // each search scans the whole scrollback on the UI thread with the buffer locked: with a long history, wait for a
        // typing pause instead of rescanning on every key (a 10k history searches at once, as before)
        private val debounce = javax.swing.Timer(FIND_DEBOUNCE_MS) { fireNow() }.apply { isRepeats = false }
        /**
         * 1.24.0: the search text and the count get their font from what they hold: the UI face for English, a face that
         * has the characters for Chinese, Korean and the rest (1.23.0 used a Chinese face for everyone, and Korean still
         * drew as boxes). Set on the next turn of the UI thread, not inside the document's own change notice.
         */
        private fun fitFonts() {
            val sf = com.lulabs.consolu.desktop.ui.theme.SwingFonts
            sf.forField(input.text, input.font, Font.PLAIN, 13).let { if (it != input.font) input.font = it }
            sf.forField(count.text.trim(), count.font, Font.PLAIN, 13).let { if (it != count.font) count.font = it }
        }
        /** The font the search field has now (checks). */
        val inputFont: Font get() = input.font
        val countFont: Font get() = count.font
        private fun fire() {
            SwingUtilities.invokeLater { fitFonts() }
            val long = try { widget.terminalTextBuffer.historyLinesCount > FIND_DEBOUNCE_LINES } catch (_: Throwable) { false }
            if (long) debounce.restart() else { debounce.stop(); fireNow() }
        }
        private fun button(text: String, tip: String, onClick: () -> Unit) = javax.swing.JButton(text).apply {
            toolTipText = tip; accessibleContext.accessibleName = tip
            isFocusPainted = false; isBorderPainted = false; isContentAreaFilled = false; isOpaque = true
            margin = java.awt.Insets(2, 8, 2, 8)
            addActionListener { onClick() }
        }
        fun restyle() {
            val c = colors
            val bg = java.awt.Color(if (c.dark) 0x1E242D else 0xFFFFFF)
            val line = java.awt.Color(if (c.dark) 0x3A4350 else 0xC9D1DB)
            val fg = java.awt.Color(if (c.dark) 0xE6EAF0 else 0x1F2630)
            val muted = java.awt.Color(if (c.dark) 0x9AA5B4 else 0x5B6676)
            val ui = com.lulabs.consolu.desktop.ui.theme.SwingFonts.base(Font.PLAIN, 13)
            background = bg
            border = javax.swing.BorderFactory.createCompoundBorder(javax.swing.BorderFactory.createLineBorder(line, 1, true), javax.swing.BorderFactory.createEmptyBorder(2, 4, 2, 4))
            input.background = java.awt.Color(if (c.dark) 0x12161C else 0xF4F6F8); input.foreground = fg; input.caretColor = fg; fitFonts()
            input.border = javax.swing.BorderFactory.createCompoundBorder(javax.swing.BorderFactory.createLineBorder(line, 1, true), javax.swing.BorderFactory.createEmptyBorder(3, 6, 3, 6))
            // 1.24.0 (review S4): the field's face changes with its text, so pin its size to the larger of the UI face's
            // and the first fallback's, or the field and the buttons after it would shift on the first Chinese character
            input.preferredSize = null
            val sizes = (listOf(ui) + com.lulabs.consolu.desktop.ui.theme.SwingFonts.fallbacks(Font.PLAIN, 13).take(1)).map { f ->
                javax.swing.JTextField(18).also { it.border = input.border; it.font = f }.preferredSize
            }
            input.preferredSize = java.awt.Dimension(sizes.maxOf { it.width }, sizes.maxOf { it.height })
            countMinH = (listOf(ui) + com.lulabs.consolu.desktop.ui.theme.SwingFonts.fallbacks(Font.PLAIN, 13).take(1)).maxOf { count.getFontMetrics(it).height }
            count.foreground = muted
            for (b in components.filterIsInstance<javax.swing.JButton>()) {
                b.background = bg; b.foreground = if (b === caseBtn && !ignoreCase) java.awt.Color(0xF4B544) else fg; b.font = ui
            }
        }
        override fun getComponent(): javax.swing.JComponent = this
        override fun addListener(l: com.jediterm.terminal.ui.JediTermSearchComponentListener) { listeners.add(l) }
        override fun addKeyListener(l: java.awt.event.KeyListener) { input.addKeyListener(l) }
        override fun onResultUpdated(r: com.jediterm.terminal.SubstringFinder.FindResult?) {
            val n = r?.items?.size ?: 0
            count.text = when {
                input.text.isEmpty() -> " "
                n == 0 -> tr("uic.find.none")
                else -> tr("uic.find.count", (r?.selectedItem()?.index ?: 1), n)
            }
            fitFonts()
            count.foreground = if (input.text.isNotEmpty() && n == 0) java.awt.Color(0xE5534B) else java.awt.Color(if (colors.dark) 0x9AA5B4 else 0x5B6676)
        }
        override fun requestFocus() { input.requestFocus(); input.selectAll() }
        override fun requestFocusInWindow(): Boolean { input.selectAll(); return input.requestFocusInWindow() }
    }
    @Volatile private var findBar: FindBar? = null
    /** 1.24.0 (checks): the find bar's search text and the fonts of its field and count, or null while it isn't open. */
    fun findFontsForTest(): Triple<String, Font, Font>? = findBar?.takeIf { it.isShowing }?.let { Triple(it.query, it.inputFont, it.countFont) }
    fun findCountForTest(): String? = findBar?.takeIf { it.isShowing }?.countText
    private companion object {
        const val FIND_DEBOUNCE_MS = 160; const val FIND_DEBOUNCE_LINES = 20_000; const val FIND_REFOCUS_MS = 800L
        /** 1.8.0: how close (px) a click or hover has to be to a tick on the scrollbar. */
        const val TICK_HIT_PX = 4
        const val TICK_TIP_CHARS = 80
        /** 1.23.0: how long typing in the own-words fields pauses before lines are recoloured. */
        const val OWN_WORDS_MS = 400
    }

    /** 1.7.0: the command ticks last painted on the scrollbar (y in the scrollbar, failed); for the checks. */
    @Volatile private var paintedTicks: List<Pair<Int, Boolean>> = emptyList()
    @Volatile private var bar: javax.swing.JScrollBar? = null
    // what the ticks were worked out for: marks revision, scrollback length, height, and the top line (a full
    // scrollback drops lines off the top without its length changing)
    private var tickRev = -1; private var tickHist = -1; private var tickH = -1
    private var tickTop: com.jediterm.terminal.model.TerminalLine? = null
    private var tickAt = 0L
    /** The ticks on screen may be out of date (the buffer was busy, or a recount was held back): the timer repaints. */
    private var tickStale = false
    private var tickList: List<Pair<Float, Boolean>> = emptyList()
    /** 1.8.0: the prompt line of each tick in [tickList] (same order), for a click or hover on a tick. */
    private var tickLines: List<com.jediterm.terminal.model.TerminalLine> = emptyList()
    /** 1.8.0: the ticks painted last, as (y in the scrollbar, prompt line); for a click or hover. */
    @Volatile private var paintedTickLines: List<Pair<Int, com.jediterm.terminal.model.TerminalLine>> = emptyList()
    /** 1.8.0: the pane was showing a full-screen program (vim, less, htop) at the timer's last look. */
    private var tickAltSeen = false
    /** 1.8.0 checks: how often the timer asked the scrollbar to repaint (an idle pane must not). */
    @Volatile var tickRepaintsForTest = 0
        private set

    /**
     * 1.7.0: where the marked commands sit in the whole buffer (0 = top of the scrollback, 1 = bottom of the screen) and
     * whether each failed. Worked out again only when the marks or the buffer's shape changed, at most every 200 ms
     * while output streams (the timer in [createScrollBar] catches up). EDT.
     */
    private fun scrollTicks(): List<Pair<Float, Boolean>> {
        val b = widget.terminalTextBuffer
        if (!b.tryLock()) { tickStale = true; return tickList }
        try {
            if (b.isUsingAlternateBuffer) { tickStale = false; return emptyList() }
            val top = b.getLine(-b.historyLinesCount)
            // 1.8.0: an up-to-date answer also clears a stale flag left by a busy paint (it kept the timer repainting)
            if (marks.rev == tickRev && b.historyLinesCount == tickHist && b.height == tickH && top === tickTop) { tickStale = false; return tickList }
            val now = System.currentTimeMillis()
            if (now - tickAt < 200 && marks.rev == tickRev && b.height == tickH) { tickStale = true; return tickList }
            tickRev = marks.rev; tickHist = b.historyLinesCount; tickH = b.height; tickTop = top; tickAt = now; tickStale = false
            val first = -b.historyLinesCount
            val total = (b.historyLinesCount + b.height).coerceAtLeast(1)
            val bad = java.util.IdentityHashMap<com.jediterm.terminal.model.TerminalLine, Boolean>().apply { marks.failedLines().forEach { put(it, true) } }
            val out = ArrayList<Pair<Float, Boolean>>()
            val ls = ArrayList<com.jediterm.terminal.model.TerminalLine>()
            for (r in PromptMarks.rowsOf(marks.promptLines(), first, b.height) { b.getLine(it) }) {
                val l = b.getLine(r)
                out.add((r - first).toFloat() / total to bad.containsKey(l)); ls.add(l)
            }
            tickList = out; tickLines = ls
            return out
        } finally { b.unlock() }
    }

    /** Timer tick (EDT): repaint the scrollbar when its command ticks are out of date. Free until the shell marks a prompt. */
    private fun refreshTicks() {
        val s = bar ?: return
        if (marks.rev == 0 && tickList.isEmpty()) return
        if (!s.isShowing) return          // a hidden tab or a minimised window: caught up when it shows again
        val b = widget.terminalTextBuffer
        if (!b.tryLock()) { if (tickStale || marks.rev != tickRev) repaintTicks(s); return }
        val redo = try {
            if (b.isUsingAlternateBuffer) {
                // 1.8.0: vim / less / htop: no ticks, so one repaint on the switch and then nothing (it was 4 a second)
                val first = !tickAltSeen || tickStale; tickAltSeen = true; first
            } else if (tickAltSeen) {
                tickAltSeen = false; tickRev = -1; true      // back at the shell: count again once
            } else tickStale || marks.rev != tickRev || b.historyLinesCount != tickHist || b.height != tickH || b.getLine(-b.historyLinesCount) !== tickTop
        } finally { b.unlock() }
        if (redo) repaintTicks(s)
    }

    private fun repaintTicks(s: javax.swing.JScrollBar) { tickRepaintsForTest++; s.repaint() }

    /** 1.8.0: the tick painted within a few pixels of [y] (scrollbar coordinates), the nearest one; null if none. */
    private fun tickNear(y: Int): com.jediterm.terminal.model.TerminalLine? =
        paintedTickLines.filter { kotlin.math.abs(it.first - y) <= TICK_HIT_PX }.minByOrNull { kotlin.math.abs(it.first - y) }?.second

    /** 1.8.0: hovering a tick names its command (the prompt line as shown) and, for a failed one, its exit code (1.11.0: and how long it ran). EDT. */
    private fun tickTip(y: Int): String? {
        val l = tickNear(y) ?: return null
        val b = widget.terminalTextBuffer
        val text = b.tryLock().let { ok -> if (!ok) return null; try { tickTipText(l.text) } finally { b.unlock() } }
        if (text.isEmpty()) return null
        val shown = text.take(TICK_TIP_CHARS).let { if (text.length > TICK_TIP_CHARS) it.dropLast(1) + "\u2026" else it }
        // 1.11.0: and how long it ran
        return CommandTime.tip(shown, marks.exitCode(l), marks.tookMs(l))
    }

    /**
     * 1.8.0: a click on a tick scrolls that command's prompt to the top (a prompt already on the bottom screen: back to
     * the bottom). Ctrl+Shift+Page Up / Down carry on from there. False when the prompt left the buffer. EDT.
     */
    fun jumpToPrompt(line: com.jediterm.terminal.model.TerminalLine): Boolean {
        val b = widget.terminalTextBuffer
        val model = (widget.terminalPanel as? com.jediterm.terminal.ui.TerminalPanel)?.verticalScrollModel ?: return false
        val row: Int
        b.lock()
        try {
            if (b.isUsingAlternateBuffer) return false
            row = PromptMarks.rowsOf(listOf(line), -b.historyLinesCount, b.height) { b.getLine(it) }.firstOrNull() ?: return false
        } finally { b.unlock() }
        if (row >= 0) { model.value = 0; jumpRef = null; jumpTop = Int.MIN_VALUE; return true }
        model.value = row.coerceIn(model.minimum, 0)
        jumpRef = line; jumpTop = model.value
        return true
    }

    /** 1.8.0 checks: the scrollback lines kept now (the Settings cap). EDT. */
    fun historyLinesForTest(): Int { val b = widget.terminalTextBuffer; b.lock(); try { return b.historyLinesCount } finally { b.unlock() } }

    /** 1.8.0 checks: the tooltip a hover at screen point [p] on the scrollbar would show. EDT. */
    fun tickTipForTest(p: java.awt.Point): String? { val s = bar ?: return null; val q = java.awt.Point(p); SwingUtilities.convertPointFromScreen(q, s); return tickTip(q.y) }

    /** 1.8.0 checks: true while the pane shows a full-screen program. EDT. */
    fun fullScreenForTest(): Boolean { val b = widget.terminalTextBuffer; b.lock(); try { return b.isUsingAlternateBuffer } finally { b.unlock() } }

    /** 1.7.0 checks: how many marked prompts are in the buffer now. EDT. */
    fun promptRowsForTest(): Int {
        val b = widget.terminalTextBuffer
        b.lock(); try { return PromptMarks.rowsOf(marks.promptLines(), -b.historyLinesCount, b.height) { b.getLine(it) }.size } finally { b.unlock() }
    }

    /** 1.7.0 checks: the command ticks painted on the scrollbar, as screen points (true = a failed command's). EDT. */
    fun scrollTicksForTest(): List<Pair<java.awt.Point, Boolean>> {
        val s = bar ?: return emptyList()
        if (!s.isShowing) return emptyList()
        val p = s.locationOnScreen
        return paintedTicks.map { (y, f) -> java.awt.Point(p.x + s.width / 2, p.y + y) to f }
    }

    /** Slim scrollbar in the terminal's colours (no arrow buttons). */
    private inner class ThinScrollBarUI : javax.swing.plaf.basic.BasicScrollBarUI() {
        private fun zero() = javax.swing.JButton().apply { preferredSize = java.awt.Dimension(0, 0); minimumSize = preferredSize; maximumSize = preferredSize }
        override fun createDecreaseButton(orientation: Int) = zero()
        override fun createIncreaseButton(orientation: Int) = zero()
        override fun getPreferredSize(c: javax.swing.JComponent?) = java.awt.Dimension(10, 10)
        /** 1.8.0: the thumb's place, so a click on it (a drag) is never taken for a click on a tick under it. */
        fun thumb(): java.awt.Rectangle = java.awt.Rectangle(thumbRect)
        override fun paintTrack(g: java.awt.Graphics, c: javax.swing.JComponent, r: java.awt.Rectangle) {
            g.color = java.awt.Color(colors.bg); g.fillRect(r.x, r.y, r.width, r.height)
            // 1.7.0: a tick per command the shell marked, red for one that failed (under the see-through thumb)
            val ticks = if (scrollbar.isEnabled && r.height > 0) scrollTicks() else emptyList()
            val drawn = ArrayList<Pair<Int, Boolean>>(ticks.size)
            val drawnLines = ArrayList<Pair<Int, com.jediterm.terminal.model.TerminalLine>>(ticks.size)
            val lines = tickLines
            if (ticks.isNotEmpty()) {
                val fg = java.awt.Color(colors.fg)
                val ok = java.awt.Color(fg.red, fg.green, fg.blue, 90)
                val bad = java.awt.Color(0xE5, 0x53, 0x4B)
                for (pass in 0..1) for ((i, t) in ticks.withIndex()) {
                    val (f, failed) = t
                    if (failed != (pass == 1)) continue
                    val y = r.y + (f * (r.height - 3)).toInt()
                    g.color = if (failed) bad else ok
                    g.fillRect(r.x + 2, y, r.width - 4, if (failed) 3 else 2)
                    drawn.add(y + 1 to failed)
                    lines.getOrNull(i)?.let { drawnLines.add(y + 1 to it) }
                }
            }
            paintedTicks = drawn
            paintedTickLines = drawnLines
        }
        override fun paintThumb(g: java.awt.Graphics, c: javax.swing.JComponent, r: java.awt.Rectangle) {
            if (r.isEmpty || !scrollbar.isEnabled) return
            val g2 = g.create() as java.awt.Graphics2D
            g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
            val fg = java.awt.Color(colors.fg)
            g2.color = java.awt.Color(fg.red, fg.green, fg.blue, if (isThumbRollover) 110 else 60)
            g2.fillRoundRect(r.x + 2, r.y + 2, r.width - 4, r.height - 4, r.width - 4, r.width - 4)
            g2.dispose()
        }
    }

    private inner class Widget(s: Settings) : JediTermWidget(80, 24, s) {
        /** 1.6.0: a width change rewraps every line; [PromptMarks] follows its spots to the rewrapped lines. */
        override fun createTerminal(display: com.jediterm.terminal.TerminalDisplay, buffer: TerminalTextBuffer, style: StyleState): com.jediterm.terminal.model.JediTerminal =
            object : com.jediterm.terminal.model.JediTerminal(display, buffer, style) {
                override fun resize(newTermSize: com.jediterm.core.util.TermSize, origin: com.jediterm.terminal.RequestOrigin) {
                    PromptMarks.resizing(marks, buffer, { cursorY - 1 }) { super.resize(newTermSize, origin) }
                }
            }
        /**
         * 0.1.20: JediTerm's own starter (same arguments as JediTermWidget's), with the user's input reported to
         * [onUserInput]: what the key handler / IME sends with userInput = true on the EDT. The emulator's answers to the
         * remote (cursor position, device attributes …) are sent from the emulator thread with userInput = false.
         */
        override fun createTerminalStarter(terminal: com.jediterm.terminal.model.JediTerminal, connector: TtyConnector): com.jediterm.terminal.TerminalStarter {
            val tam = typeAheadManager
            return object : com.jediterm.terminal.TerminalStarter(terminal, connector,
                com.jediterm.terminal.TtyBasedArrayDataStream(connector) { tam.onTerminalStateChanged() }, tam, executorServiceManager) {
                // 1.23.0 (review N2): what's typed is recorded before it's sent, so its echo can't come back first
                override fun sendBytes(bytes: ByteArray, userInput: Boolean) {
                    val text = if (userInput) String(bytes, Charsets.UTF_8) else null
                    val mine = text != null && noteKeys(text)
                    super.sendBytes(bytes, userInput)
                    if (mine) userTyped(text!!)
                }
                override fun sendString(string: String, userInput: Boolean) {
                    val mine = userInput && noteKeys(string)
                    super.sendString(string, userInput)
                    if (mine) userTyped(string)
                }
            }
        }
        // 0.1.16: the scrollbar never keeps the keyboard (a click on it used to leave typing going nowhere)
        override fun createScrollBar(): javax.swing.JScrollBar = object : javax.swing.JScrollBar() {
            // 1.7.0: new command ticks show even when the scroll range doesn't move (a fresh tab, a full scrollback)
            private val ticker = javax.swing.Timer(250) { refreshTicks() }.apply { isRepeats = true }
            override fun addNotify() { super.addNotify(); ticker.start() }
            override fun removeNotify() { ticker.stop(); super.removeNotify() }
            // 1.8.0: a click on a command tick (outside the thumb) jumps to that command instead of paging
            private var tickPress = false
            override fun processMouseEvent(e: java.awt.event.MouseEvent) {
                if (e.id == java.awt.event.MouseEvent.MOUSE_PRESSED && SwingUtilities.isLeftMouseButton(e)) {
                    val onThumb = (ui as? ThinScrollBarUI)?.thumb()?.contains(e.point) == true
                    val l = if (onThumb) null else tickNear(e.y)
                    if (l != null && jumpToPrompt(l)) {
                        tickPress = true; javax.swing.ToolTipManager.sharedInstance().mousePressed(e)   // hides the tip
                        e.consume(); focusTerminal(); return
                    }
                }
                if (tickPress && e.id != java.awt.event.MouseEvent.MOUSE_PRESSED) {
                    if (e.id == java.awt.event.MouseEvent.MOUSE_RELEASED || e.id == java.awt.event.MouseEvent.MOUSE_CLICKED) { if (e.id == java.awt.event.MouseEvent.MOUSE_CLICKED) tickPress = false; e.consume(); return }
                }
                if (e.id == java.awt.event.MouseEvent.MOUSE_PRESSED) tickPress = false
                super.processMouseEvent(e)
            }
            // … and a shaky hand dragging after that click doesn't start the track's paging either
            override fun processMouseMotionEvent(e: java.awt.event.MouseEvent) {
                if (tickPress && e.id == java.awt.event.MouseEvent.MOUSE_DRAGGED) { e.consume(); return }
                super.processMouseMotionEvent(e)
            }
            override fun getToolTipText(e: java.awt.event.MouseEvent): String? = tickTip(e.y)
        }.apply {
            javax.swing.ToolTipManager.sharedInstance().registerComponent(this)
            setUI(ThinScrollBarUI()); isOpaque = true; isFocusable = false
            bar = this
            addMouseListener(object : java.awt.event.MouseAdapter() {
                override fun mousePressed(e: java.awt.event.MouseEvent) { focusTerminal() }
            })
        }
        /**
         * Any click on the pane's own surface (padding border, scrollbar, gaps) gives the keyboard to the terminal,
         * except while this pane's find field is typing: a scrollbar click there must leave Enter with the find bar.
         */
        fun focusTerminal() {
            if (TermFocus.hold || findHasKeyboard()) return
            try { terminalPanel.requestFocusInWindow() } catch (_: Throwable) { }
        }
        /** A text field inside this pane (the find bar) has the keyboard. */
        fun findHasKeyboard(): Boolean {
            val f = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
            return f is javax.swing.text.JTextComponent && SwingUtilities.isDescendingFrom(f, this)
        }
        lateinit var styleRef: StyleState
        override fun createDefaultStyle(): StyleState = super.createDefaultStyle().also { styleRef = it }
        override fun createTerminalPanel(settingsProvider: com.jediterm.terminal.ui.settings.SettingsProvider, styleState: StyleState, terminalTextBuffer: TerminalTextBuffer): TerminalPanel =
            Panel(settingsProvider as Settings, terminalTextBuffer, styleState)
        override fun createSearchComponent(): com.jediterm.terminal.ui.JediTermSearchComponent = FindBar()
    }

    private val settings = Settings()
    val widget: JediTermWidget = Widget(settings).also { w ->
        w.addHyperlinkFilter(UrlFilter({ printedOpener() }, openUrl))
        w.addHyperlinkFilter(PathFilter { paths })
        // OSC 8 links (the URI the program sent, not the text shown) go through the same web-only rules; 1.15.0: a
        // file:// link to this tab's machine is a path link
        try { (w.terminal as? com.jediterm.terminal.model.JediTerminal)?.setUrlHyperlinkFilter(Osc8Filter({ paths }, openUrl)) } catch (_: Throwable) { }
        w.terminalPanel.isFocusable = true
        // 0.1.16: clicks on the widget's padding border / empty inner area land on the widget, not the terminal panel
        w.addMouseListener(object : java.awt.event.MouseAdapter() {
            override fun mousePressed(e: java.awt.event.MouseEvent) { (w as? Widget)?.focusTerminal() }
        })
        installDrop(w.terminalPanel as Panel)
        w.background = java.awt.Color(colors.bg)
        w.isOpaque = true
        w.addComponentListener(object : java.awt.event.ComponentAdapter() {
            override fun componentResized(e: java.awt.event.ComponentEvent) = updatePadding()
            override fun componentShown(e: java.awt.event.ComponentEvent) = updatePadding()
        })
    }

    /**
     * Files dragged from Explorer onto the terminal upload to this tab's Files folder ([onDropFiles]; the session reuses
     * the Files panel's upload queue and Replace-or-skip card). While dragging, the terminal shows "Drop to upload to …".
     */
    private fun installDrop(p: Panel) {
        p.transferHandler = object : javax.swing.TransferHandler() {
            override fun canImport(s: TransferSupport): Boolean {
                val ok = onDropFiles != null && (s.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor) ||
                    s.dataFlavors.any { it.mimeType.startsWith("text/uri-list") })
                if (s.isDrop) {
                    p.showDrop(if (ok) (try { dropFolder?.invoke() } catch (_: Throwable) { null } ?: "~") else null)
                    if (ok && (s.sourceDropActions and COPY) != 0) s.dropAction = COPY
                }
                return ok
            }
            override fun importData(s: TransferSupport): Boolean {
                p.showDrop(null)
                val files = com.lulabs.consolu.desktop.sftp.DropFiles.extract(s.transferable) ?: return false
                return try { onDropFiles?.invoke(files) == true } catch (_: Throwable) { false }
            }
        }
        try {
            p.dropTarget?.addDropTargetListener(object : java.awt.dnd.DropTargetAdapter() {
                override fun dragExit(dte: java.awt.dnd.DropTargetEvent) = p.showDrop(null)
                override fun drop(dtde: java.awt.dnd.DropTargetDropEvent) = p.showDrop(null)
            })
        } catch (_: Throwable) { }
    }

    /** Drops [files] as if dragged onto the terminal (tests / harness: the same TransferHandler path). */
    fun dropForTest(files: List<java.io.File>): Boolean {
        val p = widget.terminalPanel
        val tf = object : java.awt.datatransfer.Transferable {
            override fun getTransferDataFlavors() = arrayOf(java.awt.datatransfer.DataFlavor.javaFileListFlavor)
            override fun isDataFlavorSupported(f: java.awt.datatransfer.DataFlavor) = f == java.awt.datatransfer.DataFlavor.javaFileListFlavor
            override fun getTransferData(f: java.awt.datatransfer.DataFlavor): Any = files
        }
        val s = javax.swing.TransferHandler.TransferSupport(p, tf)
        val h = p.transferHandler ?: return false
        return h.canImport(s) && h.importData(s)
    }

    /** Shows / hides the drop overlay (harness screenshots). */
    /**
     * 1.15.0 (harness): the screen point of column [col] on the lowest visible row that reads [text], and whether that
     * cell is a link yet (links are found a moment after the line is printed). Null when no row reads [text]. EDT.
     */
    fun rowPointForTest(text: String, col: Int = 2): Pair<java.awt.Point, Boolean>? {
        val b = widget.terminalTextBuffer
        b.lock()
        val (row, link) = try {
            val r = (b.height - 1 downTo 0).firstOrNull { b.getLine(it).text.trimEnd() == text } ?: return null
            r to (b.getLine(r).getStyleAt(col) is com.jediterm.terminal.HyperlinkStyle)
        } finally { b.unlock() }
        return (widget.terminalPanel as Panel).cellPoint(col, row) to link
    }
    fun showDropOverlayForTest(folder: String?) = (widget.terminalPanel as Panel).showDrop(folder)

    /**
     * 1.16.0 (harness): the rows of the lowest visible line that, joined across its wrapped rows, reads [text]: for each
     * row the screen point of its column [col] and the link object there (null = no link yet). Empty when none. EDT.
     */
    fun wrappedRowsForTest(text: String, col: Int = 2): List<Pair<java.awt.Point, Any?>> {
        val b = widget.terminalTextBuffer
        b.lock()
        val rows = try {
            var found: IntRange? = null
            var r = 0
            while (r < b.height) {
                var e = r
                val sb = StringBuilder(b.getLine(r).text)
                while (b.getLine(e).isWrapped && e + 1 < b.height) { e++; sb.append(b.getLine(e).text) }
                if (e > r && sb.toString().trimEnd() == text) found = r..e
                r = e + 1
            }
            found?.map { row -> row to (b.getLine(row).getStyleAt(col) as? com.jediterm.terminal.HyperlinkStyle)?.linkInfo }.orEmpty()
        } finally { b.unlock() }
        return rows.map { (row, info) -> (widget.terminalPanel as Panel).cellPoint(col, row) to info }
    }

    /** 1.16.0 (harness): the path a link object stands for (see [TermLinks.pathOf]). */
    fun pathOfForTest(info: Any?): String? = TermLinks.pathOf(info as? LinkInfo)?.path

    /**
     * Even padding + centred grid ([TermPadding]). The border sits on the widget (terminal + scrollbar inside it), its
     * area painted in the terminal background, so the whole pane reads as one terminal surface. The scrollbar keeps
     * the right edge: the right inset leaves it 3 px (plus the centring share) from the pane edge.
     */
    private fun updatePadding() {
        val w = widget
        val cell = (w.terminalPanel as? Panel)?.cellSize() ?: return
        val sb = 10
        val ins = TermPadding.insets(w.width, w.height, cell.width, cell.height, sb)
        val right = ins[2]
        val cur = (w.border as? javax.swing.border.EmptyBorder)?.borderInsets
        if (cur != null && cur.left == ins[0] && cur.top == ins[1] && cur.right == right && cur.bottom == ins[3]) return
        w.border = javax.swing.BorderFactory.createEmptyBorder(ins[1], ins[0], ins[3], right)
        w.revalidate()
    }
    /** 1.18.0: error and warning words in the output stand out. */
    val highlights = OutputHighlighter(widget.terminalTextBuffer, { prefs.values.highlightWords }, defFg,
        // 1.19.0: commands as typed and the line being typed at aren't output
        command = { l -> marks.isCommand(l) },
        typing = {
            val b = widget.terminalTextBuffer
            val row = widget.terminal.cursorY - 1
            val now = marks.typingLines(row) { r -> if (r in 0 until b.height) b.getLine(r) else null }
            if (now.isNotEmpty() || row !in 0 until b.height) now else listOf(b.getLine(row))
        },
        // 1.23.0: and the user's own words
        extra = { prefs.values.let { OutputWords.Extra.of(it.redWords, it.yellowWords) } }) { widget.terminalPanel.repaint() }
    private var highlightOn = prefs.values.highlightWords
    private var ownWords = prefs.values.redWords to prefs.values.yellowWords
    /**
     * 1.23.0 (review S1): the own-words fields change with every key, so lines are recoloured for them once typing
     * pauses ([OWN_WORDS_MS]); the on/off switch recolours at once.
     */
    private val ownWordsTimer = javax.swing.Timer(OWN_WORDS_MS) { highlights.refresh() }.apply { isRepeats = false }
    private val prefsListener: (TerminalPrefs.Values) -> Unit = { v ->
        SwingUtilities.invokeLater {
            applyPrefs()
            val own = v.redWords to v.yellowWords
            if (v.highlightWords != highlightOn) {
                highlightOn = v.highlightWords; ownWords = own; ownWordsTimer.stop(); highlights.refresh()
            } else if (own != ownWords) { ownWords = own; ownWordsTimer.restart() }
        }
    }
    init {
        prefs.addListener(prefsListener); TerminalShortcuts.install()
        highlights.start()
        applyCursor()
        // 0.1.19: a click / Alt+Arrow into this terminal tells the session which pane of a split tab has the keyboard
        widget.terminalPanel.addFocusListener(object : java.awt.event.FocusAdapter() {
            override fun focusGained(e: java.awt.event.FocusEvent) { try { onFocus?.invoke() } catch (_: Throwable) { } }
        })
        widget.terminalPanel.addMouseListener(object : java.awt.event.MouseAdapter() {
            override fun mousePressed(e: java.awt.event.MouseEvent) { pressedAt = System.nanoTime(); onPress?.invoke() }
        })
    }

    @Volatile private var pressedAt = System.nanoTime() - 60_000_000_000L
    /** The mouse went down in this terminal within the last [ms] (a click gave it the keyboard, not the app). */
    fun pressedWithin(ms: Long): Boolean = System.nanoTime() - pressedAt < ms * 1_000_000L

    /** Set by the session: the mouse went down in this terminal (UI thread), even when it already had the keyboard. */
    @Volatile var onPress: (() -> Unit)? = null

    /** Set by the session: this terminal got the keyboard (UI thread). */
    @Volatile var onFocus: (() -> Unit)? = null


    /** The user's cursor (Settings → Terminal → Cursor) as the panel's default shape; a program's reset comes back to it. */
    private fun applyCursor() {
        val v = prefs.values
        try {
            widget.terminalPanel.setDefaultCursorShape(CursorStyles.shapeFor(v.cursorStyle, v.cursorBlink))
            widget.terminalPanel.repaint()
        } catch (_: Throwable) { }
    }

    /** The cursor shape the panel paints now (tests / harness): the program's, else the user's default. */
    fun cursorShapeForTest(): com.jediterm.terminal.CursorShape? = try {
        val p = widget.terminalPanel
        val f = TerminalPanel::class.java.getDeclaredField("myCursor").apply { isAccessible = true }
        val cur = f.get(p)
        // what the panel paints: the program's shape, else the default (= the user's setting)
        cur.javaClass.getDeclaredMethod("getEffectiveShape").apply { isAccessible = true }.invoke(cur) as com.jediterm.terminal.CursorShape?
    } catch (_: Throwable) { null }

    @Volatile var connector: TtyConnector? = null
        private set

    /** Attaches a new shell (first connect and after every reconnect). Old output stays in the scrollback. */
    fun attach(c: TtyConnector) {
        SwingUtilities.invokeLater {
            val old = connector
            connector = c
            if (old != null && old !== c) try { old.close() } catch (_: Exception) { }
            val start = {
                // after a reconnect the old prompt is still on the last line: start the new session's output (banner,
                // MOTD, prompt) on a fresh line instead of after "user@host:~$ "
                val col = try { widget.terminal.cursorX } catch (_: Throwable) { 1 }
                val note = reconnectNote?.takeIf { old != null }
                reconnectNote = null
                val lead = ReconnectBreak.lead(reconnect = old != null, cursorX = col) + (note?.let { it + "\r\n" } ?: "")
                // notify sequences (OSC 9 / 777) and command-finished marks (OSC 133) the emulator ignores
                // 1.16.0: a new shell starts at home; the lines it prints tell when a nested ssh it ran has ended
                nested.reset()
                val scan = OscScanner { ev -> try { onShellEvent?.invoke(ev) } catch (_: Throwable) { } }.also { sc -> sc.onLine = { l -> nested.output(l, defer = true) } }
                textWatch.reset()
                // 1.25.0: the wait starts over with the new shell (output from before the drop doesn't count)
                quietWatch.reset()
                val watched0 = CursorWatch(LogTap(OscWatch(c, scan, alsoRead = { b, o, n ->
                    textWatch.feedHit(b, o, n)?.let { hit -> try { onWatchHit?.invoke(hit.text, hit.id) } catch (_: Throwable) { } }
                    try { quietWatch.feed(b, o, n) } catch (_: Throwable) { }
                }) { nested.settle() }) { logSink }, cursorRequests)
                // 1.6.0: prompts and command output, measured as the emulator draws them (jump, copy output, quiet cd)
                val sid = marks.newSession()
                val tb = widget.terminalTextBuffer
                val watched = MarkWatch(watched0, marks, session = sid,
                    where = { try { MarkWatch.spot(tb, widget.terminal.cursorX, widget.terminal.cursorY) } catch (_: Throwable) { null } },
                    line = { r -> try { tb.getLine(r) } catch (_: Throwable) { null } },
                    atomically = { f -> tb.lock(); try { f() } finally { tb.unlock() } },
                    clearUp = { n -> PromptMarks.clearUp(widget.terminal, tb, n) })
                widget.setTtyConnector(if (lead.isEmpty()) watched else ReconnectBreak.Prefixed(watched, lead))
                widget.start()
                started = true
                if (pendingFocus) { pendingFocus = false; if (!TermFocus.hold) widget.terminalPanel.requestFocusInWindow() }
                // tell the server our real size now (JediTerm sends it on the next layout)
                try { c.resize(widget.terminalPanel.terminalSizeFromComponent ?: com.jediterm.core.util.TermSize(80, 24)) } catch (_: Throwable) { }
            }
            if (widget.isSessionRunning) {
                // the previous emulator loop ends once its connector reports EOF; start the new one then
                Thread({
                    val t0 = System.currentTimeMillis()
                    while (widget.isSessionRunning && System.currentTimeMillis() - t0 < 5_000) Thread.sleep(20)
                    SwingUtilities.invokeLater { if (connector === c) start() }
                }, "consolu-term-restart").apply { isDaemon = true }.start()
            } else start()
        }
    }

    fun setDark(dark: Boolean) { appDark = dark; recolor() }

    /** The colours for the chosen theme (Settings → Terminal → Theme) and the app's dark / light state. */
    private fun recolor() {
        val c = TermThemes.resolve(prefs.values.theme, appDark)
        if (c === colors) return
        colors = c
        SwingUtilities.invokeLater {
            widget.terminalPanel.background = java.awt.Color(c.bg)
            widget.background = java.awt.Color(c.bg)
            findBar?.restyle()
            widget.repaint(); widget.terminalPanel.repaint()
            widget.components.forEach { it.repaint() }
        }
    }

    /** Opens the find bar (chrome Find button / palette); Ctrl+Shift+F in the terminal does the same. */
    fun showFind() = SwingUtilities.invokeLater {
        val a = widget.actions.firstOrNull { it.name == tr("term.menu.find") }
        try { a?.actionPerformed(null) } catch (_: Throwable) { }
    }
    /** The find bar's text and "n of m" (tests); null when it was never opened. */
    fun findState(): Pair<String, String>? = findBar?.let { it.query to it.countText }

    private fun applyPrefs() {
        recolor()
        applyCursor()
        (widget.terminalPanel as Panel).reloadFont()
        updatePadding()
        // (a scrollback change applies to terminals opened after it: JediTerm fixes the history size at creation)
        widget.revalidate(); widget.repaint()
    }

    /**
     * Focus the terminal. Before the shell is attached there is nothing to type into (JediTerm drops keys with no
     * emulator running), so focus waits for [attach]: keys typed meanwhile stay with whatever had focus instead of
     * vanishing into a terminal that can't take them yet.
     */
    fun focus() = SwingUtilities.invokeLater {
        if (TermFocus.hold) return@invokeLater
        if (started) widget.terminalPanel.requestFocusInWindow() else pendingFocus = true
    }
    @Volatile private var started = false
    @Volatile private var pendingFocus = false

    /**
     * This terminal's find bar is open and its field has the keyboard, or lost it within the last moment (a press on
     * the surrounding Compose surface takes it first). UI thread.
     */
    fun findWasTyping(): Boolean {
        if ((widget as? Widget)?.findHasKeyboard() == true) return true
        val fb = findBar ?: return false
        return fb.isShowing && System.currentTimeMillis() - fb.lostAt < FIND_REFOCUS_MS
    }
    /** Back to the find field after a bare click on the chrome around the terminal. */
    fun refocusFind() = SwingUtilities.invokeLater { findBar?.takeIf { it.isShowing }?.refocus() }

    /**
     * A bare click on the session chrome around this terminal: like [focus], but not while its find field is typing
     * or while the terminal isn't on screen (a card is shown in its place).
     */
    fun focusFromClick() = SwingUtilities.invokeLater {
        val w = widget as? Widget ?: return@invokeLater
        if (TermFocus.hold || !w.isShowing) return@invokeLater
        if (findWasTyping()) { findBar?.refocus(); return@invokeLater }
        if (started) w.focusTerminal() else pendingFocus = true
    }

    /** Grid size the terminal reports (cols × rows; 0 × 0 before its first layout). Tests / harness. */
    fun gridSize(): java.awt.Dimension {
        val sz = try { widget.terminalPanel.terminalSizeFromComponent } catch (_: Throwable) { null }
        return if (sz == null || !widget.terminalPanel.isShowing) java.awt.Dimension(0, 0) else java.awt.Dimension(sz.columns, sz.rows)
    }

    /** Column / visible row of the first [text] on the screen (scrolled to the bottom), or null. Harness. */
    fun locate(text: String): java.awt.Point? {
        val b = widget.terminalTextBuffer
        b.lock()
        try {
            for (r in 0 until b.height) { val i = b.getLine(r).text.indexOf(text); if (i >= 0) return java.awt.Point(i, r) }
            return null
        } finally { b.unlock() }
    }

    /** Screen point (AWT user space) at the centre of cell [col], visible row [row]. Harness. */
    fun cellOnScreen(col: Int, row: Int): java.awt.Point = (widget.terminalPanel as Panel).cellPoint(col, row)

    /** The emulator's own grid (what the PTY was told), cols × rows. Harness. */
    fun bufferSize(): java.awt.Dimension = java.awt.Dimension(widget.terminalTextBuffer.width, widget.terminalTextBuffer.height)

    /** Whether text is selected in the terminal. */
    fun hasSelection(): Boolean = (widget.terminalPanel as Panel).hasSelection()

    /** Keys (and IME text) on their way to the shell: recorded before they're sent; true = they're the user's own. */
    private fun noteKeys(text: String): Boolean {
        if (selfWrite || inKey == 0 || text.isEmpty() || !SwingUtilities.isEventDispatchThread() || BroadcastInput.isReport(text)) return false
        noteTyped(text)
        return true
    }

    /** The user's own keys were sent: Type into all tabs passes them on. */
    private fun userTyped(text: String) { try { onUserInput?.invoke(text) } catch (_: Throwable) { } }

    /** Whether a full-screen program (vim, less) has the screen. */
    private fun fullScreen(): Boolean {
        val b = widget.terminalTextBuffer
        return try { b.lock(); b.isUsingAlternateBuffer } catch (_: Throwable) { false } finally { b.unlock() }
    }

    /**
     * 1.23.0 (review S1): input sent for the user (a snippet, the command palette, Type into all tabs) is recorded as
     * typed for [textWatch] only, so its echo doesn't count as output. [nested] keeps to real keys and pastes.
     */
    private fun noteSent(text: String) {
        if (text.isEmpty() || BroadcastInput.isReport(text)) return
        try { textWatch.typed(text, fullScreen()) } catch (_: Throwable) { }
    }

    /** 1.16.0: keys and pastes on their way to the shell, for [nested] (an `ssh` run inside this tab). EDT. */
    private fun noteTyped(text: String) {
        val full = fullScreen()
        try { nested.typed(text, full) { cursorRowText() } } catch (_: Throwable) { }
        try { textWatch.typed(text, full) } catch (_: Throwable) { }
    }

    /** The cursor's row, with the rows it wraps on from (a long command line). */
    private fun cursorRowText(): String? {
        val b = widget.terminalTextBuffer
        return try {
            b.lock()
            var r = widget.terminal.cursorY - 1
            val sb = StringBuilder(b.getLine(r).text)
            while (r > 0 && b.getLine(r - 1).isWrapped && sb.length < 4_096) { r--; sb.insert(0, b.getLine(r).text) }
            sb.toString()
        } catch (_: Throwable) { null } finally { b.unlock() }
    }

    /** 0.1.20: input typed in another tab, sent here as if typed (scrolls to the bottom like a key press). EDT. */
    fun sendInput(text: String) {
        val s = (widget.terminalPanel as Panel).starterOrNull()
        noteSent(text)
        selfWrite = true
        try { if (s != null) s.sendString(text, true) else write(text) } finally { selfWrite = false }
    }

    /** 0.1.20: a paste from another tab: no card (it was asked there), this shell's own line-break / bracketed encoding. */
    fun pasteText(text: String) { noteSent(text); (widget.terminalPanel as Panel).sendPaste(text) }

    /** The remote asked for bracketed paste (a multi-line paste arrives as one block). */
    fun isBracketed(): Boolean = (widget.terminalPanel as Panel).bracketed

    /**
     * Sends [text] to the shell as it is (snippets, the command palette, Start in). 1.23.0: recorded as typed for the
     * text watch, so the shell's echo of the command isn't taken for its output.
     */
    fun type(text: String) {
        val c = connector ?: return
        if (!c.isConnected) return
        noteSent(text)
        try { c.write(text) } catch (_: Exception) { }
    }

    /** Sends [text] as it is, with nothing recorded (a paste, already recorded as typed). */
    private fun write(text: String) {
        val c = connector ?: return
        if (!c.isConnected) return
        try { c.write(text) } catch (_: Exception) { }
    }

    private var jumpRef: com.jediterm.terminal.model.TerminalLine? = null
    private var jumpTop = Int.MIN_VALUE

    /**
     * 1.6.0 Jump to the previous ([dir] < 0) or next command: scrolls so that command's prompt is the top line. Past the
     * newest one, back to the bottom. False when the shell marks no prompts (the key then does nothing special). EDT.
     */
    fun jumpCommand(dir: Int): Boolean {
        val b = widget.terminalTextBuffer
        val model = (widget.terminalPanel as? com.jediterm.terminal.ui.TerminalPanel)?.verticalScrollModel ?: return false
        val rows: List<Int>
        b.lock()
        try {
            if (b.isUsingAlternateBuffer) return false
            // prompts that left the scrollback are forgotten here
            val present = java.util.IdentityHashMap<com.jediterm.terminal.model.TerminalLine, Boolean>()
            for (r in -b.historyLinesCount until b.height) present[b.getLine(r)] = true
            marks.prunePrompts { present.containsKey(it) }
            rows = PromptMarks.rowsOf(marks.promptLines(), -b.historyLinesCount, b.height) { b.getLine(it) }
        } finally { b.unlock() }
        if (rows.isEmpty()) return false
        val top = model.value
        // from the bottom, the newest prompt (the one being typed at) is where we are; after a jump, the prompt we went to
        val refRow = jumpRef?.takeIf { top == jumpTop }?.let { l -> PromptMarks.rowsOf(listOf(l), -b.historyLinesCount, b.height) { b.getLine(it) }.firstOrNull() }
            ?: if (top >= 0) rows.last() else top
        // a prompt already on the bottom screen can't be scrolled to the top: from the bottom, Up skips those, and Down
        // to one of them simply means the bottom
        val target = PromptMarks.jumpTarget(if (dir < 0 && top >= 0) rows.filter { it < 0 } else rows, refRow, dir)
        if (target == null || target >= 0) {
            if (dir > 0) { model.value = 0; jumpRef = null; jumpTop = Int.MIN_VALUE }
            return true
        }
        val v = target.coerceIn(model.minimum, 0)
        model.value = v
        b.lock()
        try { jumpRef = b.getLine(target) } finally { b.unlock() }
        jumpTop = model.value
        return true
    }

    /** 1.6.0: the last command's output as text (lines the terminal wrapped joined again); null when it's gone or unknown. EDT. */
    fun lastOutputText(): String? {
        val (from, to) = marks.lastOutput() ?: return null
        val b = widget.terminalTextBuffer
        b.lock()
        try { return PromptMarks.textBetween(from, to, -b.historyLinesCount, b.height) { b.getLine(it) } } finally { b.unlock() }
    }

    /**
     * 1.2.0 Save output: screen + scrollback as the user reads it: lines the terminal wrapped are joined again and the
     * second cell of wide (CJK) characters is left out.
     */
    fun outputText(): String {
        val b = widget.terminalTextBuffer
        b.lock()
        try {
            val sb = StringBuilder()
            for (i in -b.historyLinesCount until b.height) {
                val l = b.getLine(i)
                val t = l.text.replace("\uE000", "")
                if (l.isWrapped) sb.append(t) else sb.append(t.trimEnd()).append('\n')
            }
            return sb.toString()
        } finally { b.unlock() }
    }

    /** Current screen + scrollback as text (tests, "copy all"). */
    fun screenText(): String {
        val b = widget.terminalTextBuffer
        b.lock()
        try {
            val sb = StringBuilder()
            for (i in -b.historyLinesCount until b.height) sb.append(b.getLine(i).text.trimEnd()).append('\n')
            return sb.toString()
        } finally { b.unlock() }
    }

    fun dispose() {
        disposed = true
        stopLog()
        prefs.removeListener(prefsListener)
        ownWordsTimer.stop()
        highlights.stop()
        try { connector?.close() } catch (_: Exception) { }
        SwingUtilities.invokeLater { try { widget.close() } catch (_: Throwable) { } }
    }

    @Suppress("unused") private fun browse(url: String) = try { Desktop.getDesktop().browse(URI(url)) } catch (_: Exception) { }
}

/** The line break before a reconnected session's first output (pure parts tested). */
object ReconnectBreak {
    /** "\r\n" when this is a reconnect and the cursor isn't at the start of a line (JediTerm's cursorX is 1-based). */
    fun lead(reconnect: Boolean, cursorX: Int): String = if (reconnect && cursorX > 1) "\r\n" else ""

    /** [c] whose stream starts with [lead] (read on the emulator thread, so it lands before the server's first byte). */
    class Prefixed(val c: TtyConnector, lead: String) : TtyConnector by c {
        private var pending = lead.toCharArray()
        private var at = 0
        override fun read(buf: CharArray, offset: Int, length: Int): Int {
            if (at < pending.size && length > 0) {
                val n = minOf(length, pending.size - at)
                System.arraycopy(pending, at, buf, offset, n)
                at += n
                if (at >= pending.size) pending = CharArray(0).also { at = 0 }
                return n
            }
            return c.read(buf, offset, length)
        }
        override fun ready(): Boolean = at < pending.size || c.ready()
        // Kotlin's `by` doesn't forward Java default methods: without this the window size never reached the server
        // after a reconnect (JediTerm's default resize throws, and the error was swallowed)
        override fun resize(termSize: com.jediterm.core.util.TermSize) = c.resize(termSize)
    }
}
