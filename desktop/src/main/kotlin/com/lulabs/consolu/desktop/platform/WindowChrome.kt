package com.lulabs.consolu.desktop.platform

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Window

/**
 * Windows title bar that matches the app: dark caption + light text on the dark theme (no white title bar over a dark
 * window), the page colour as the caption on Windows 11, rounded corners, and a border in the theme's line colour.
 *
 * Win11 (build 22000+): DWMWA_CAPTION_COLOR / TEXT_COLOR / BORDER_COLOR / WINDOW_CORNER_PREFERENCE.
 * Win10 1809+: DWMWA_USE_IMMERSIVE_DARK_MODE (attribute 20, or 19 before 20H1) only; the caption stays Windows'
 * dark/light grey. Older Windows / anything else: no-op. Every call is best effort.
 *
 * Mica is not used: Compose and the terminal paint the whole client area opaque, so a Mica backdrop would only show in
 * the caption, where it fights the caption colour that makes the title bar match the app.
 */
object WindowChrome {
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE_OLD = 19
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
    private const val DWMWA_WINDOW_CORNER_PREFERENCE = 33
    private const val DWMWA_BORDER_COLOR = 34
    private const val DWMWA_CAPTION_COLOR = 35
    private const val DWMWA_TEXT_COLOR = 36
    private const val DWMWCP_ROUND = 2
    private const val DWMWCP_ROUNDSMALL = 3

    private interface Dwm : StdCallLibrary {
        fun DwmSetWindowAttribute(hwnd: WinDef.HWND, attr: Int, value: IntByReference, size: Int): Int
    }

    private interface U32 : StdCallLibrary { fun EnableWindow(hwnd: WinDef.HWND, enable: Boolean): Boolean }
    private val u32: U32? by lazy { if (!Platform.isWindows) null else try { Native.load("user32", U32::class.java) } catch (_: Throwable) { null } }

    private val dwm: Dwm? by lazy { if (!Platform.isWindows) null else try { Native.load("dwmapi", Dwm::class.java) } catch (_: Throwable) { null } }

    /** Windows build number (22000+ = Windows 11), 0 when unknown. */
    val windowsBuild: Int by lazy {
        if (!Platform.isWindows) 0 else try {
            com.sun.jna.platform.win32.Advapi32Util.registryGetStringValue(com.sun.jna.platform.win32.WinReg.HKEY_LOCAL_MACHINE,
                "SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion", "CurrentBuildNumber").trim().toInt()
        } catch (_: Throwable) { 0 }
    }

    /** What the last [apply] on the main window managed, for the log and the CI screenshot step. */
    @Volatile var lastResult: String = "not applied"; private set

    /** The app's current title-bar look (set by the main window, follows the theme live). */
    internal data class Look(val dark: Boolean, val caption: Int, val text: Int, val border: Int)
    @Volatile internal var look: Look? = null; private set
    @Volatile private var main: Window? = null
    private val listening = java.util.concurrent.atomic.AtomicBoolean(false)
    /** Windows the last [follow] / window-open hook styled (test + log aid; weak so closed dialogs go away). */
    internal val styled: MutableSet<Window> = java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(java.util.WeakHashMap()))

    /** Every decorated frame / dialog gets the app's title bar: the main window, editor windows, the Trust-server,
     *  Replace-or-skip and Unsaved-changes dialogs … Popups, tooltips and undecorated cards have no caption. */
    internal fun wantsChrome(w: Window): Boolean = when (w) {
        is java.awt.Frame -> !w.isUndecorated
        is java.awt.Dialog -> !w.isUndecorated && w !is java.awt.FileDialog
        else -> false
    }

    /**
     * Sets the app's title-bar look and applies it to every open decorated window now, and to each one that opens later
     * (one AWT window-open hook). Called again on every theme change, so dark ↔ light follows live everywhere.
     */
    fun follow(mainWindow: Window, dark: Boolean, caption: Int, text: Int, border: Int) {
        main = mainWindow
        val l = Look(dark, caption, text, border)
        look = l
        if (listening.compareAndSet(false, true)) try {
            java.awt.Toolkit.getDefaultToolkit().addAWTEventListener({ ev ->
                val w = (ev as java.awt.event.WindowEvent).window
                if (ev.id == java.awt.event.WindowEvent.WINDOW_OPENED) {
                    // styled on the next event, not inside the window's show (a modal dialog's show runs its own loop)
                    javax.swing.SwingUtilities.invokeLater {
                        val cur = look
                        if (cur != null && w.isDisplayable && wantsChrome(w)) styleOne(w, cur)
                    }
                } else if (ev.id == java.awt.event.WindowEvent.WINDOW_CLOSED && w is java.awt.Dialog && w !== main) {
                    javax.swing.SwingUtilities.invokeLater { healAfterDialog() }
                }
            }, java.awt.AWTEvent.WINDOW_EVENT_MASK)
        } catch (_: Throwable) { }
        for (w in Window.getWindows()) if (w.isDisplayable && wantsChrome(w)) styleOne(w, l)
    }

    private fun styleOne(w: Window, l: Look) {
        styled += w
        apply(w, l.dark, l.caption, l.text, l.border, record = w === main)
    }

    /**
     * @param caption page colour as 0xRRGGBB, [text] caption text colour, [border] window border colour.
     */
    fun apply(window: Window, dark: Boolean, caption: Int, text: Int, border: Int, record: Boolean = true) {
        val d = dwm ?: return
        try {
            if (!window.isDisplayable) return
            val p: Pointer = Native.getWindowPointer(window) ?: return
            val hwnd = WinDef.HWND(p)
            fun set(attr: Int, v: Int): Boolean = d.DwmSetWindowAttribute(hwnd, attr, IntByReference(v), 4) == 0
            val darkOk = set(DWMWA_USE_IMMERSIVE_DARK_MODE, if (dark) 1 else 0) || set(DWMWA_USE_IMMERSIVE_DARK_MODE_OLD, if (dark) 1 else 0)
            var parts = "build=$windowsBuild dark=$dark:$darkOk"
            if (windowsBuild >= 22000) {
                val round = set(DWMWA_WINDOW_CORNER_PREFERENCE, DWMWCP_ROUND)
                val cap = set(DWMWA_CAPTION_COLOR, colorref(caption))
                val txt = set(DWMWA_TEXT_COLOR, colorref(text))
                val bor = set(DWMWA_BORDER_COLOR, colorref(border))
                parts += " round=$round caption=$cap text=$txt border=$bor"
            }
            // Win10 only repaints the caption after a frame change. Win11 applies the DWM attributes live, so no frame
            // change there (0.1.12: never force a frame change on windows that are already up on Win11).
            if (windowsBuild < 22000) try {
                com.sun.jna.platform.win32.User32.INSTANCE.SetWindowPos(hwnd, null, 0, 0, 0, 0,
                    0x0001 or 0x0002 or 0x0004 or 0x0010 or 0x0020) // NOSIZE | NOMOVE | NOZORDER | NOACTIVATE | FRAMECHANGED
            } catch (_: Throwable) { }
            if (record) {
                if (parts != lastResult) AppLog.info("title bar: $parts")
                lastResult = parts
            }
        } catch (t: Throwable) {
            if (record) lastResult = "failed: ${t.javaClass.simpleName}"
        }
    }

    /**
     * After any dialog window closes: the main window must be usable again. If no modal dialog is still showing but
     * Windows still has the main window disabled, enable it; then one full redraw (Compose chrome + the terminal).
     */
    internal fun healAfterDialog() {
        val m = main ?: return
        try {
            val modalUp = Window.getWindows().any { it is java.awt.Dialog && it.isShowing && it.isModal }
            if (!modalUp) {
                if (!m.isEnabled) m.isEnabled = true
                if (Platform.isWindows) {
                    val p = Native.getWindowPointer(m)
                    if (p != null) {
                        val u = com.sun.jna.platform.win32.User32.INSTANCE
                        val h = WinDef.HWND(p)
                        if (!u.IsWindowEnabled(h)) { u32?.EnableWindow(h, true); AppLog.info("main window re-enabled after a dialog closed") }
                    }
                }
            }
            m.validate(); m.repaint()
            if (m is javax.swing.RootPaneContainer) javax.swing.SwingUtilities.invokeLater { m.rootPane.repaint() }
        } catch (_: Throwable) { }
    }

    /** Maximize / restore / un-minimize: one full redraw of the window once the new size is laid out (event-driven). */
    fun redrawOnStateChange(window: Window) {
        window.addWindowStateListener { javax.swing.SwingUtilities.invokeLater { window.validate(); window.repaint() } }
    }

    /** Windows 11 small rounded corners + theme border on a heavyweight popup (the tab menu); no-op elsewhere. */
    fun roundPopup(window: Window, border: Int): Boolean {
        val d = dwm ?: return false
        if (windowsBuild < 22000) return false
        return try {
            if (!window.isDisplayable) return false
            val hwnd = WinDef.HWND(Native.getWindowPointer(window) ?: return false)
            val round = d.DwmSetWindowAttribute(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, IntByReference(DWMWCP_ROUNDSMALL), 4) == 0
            val bor = d.DwmSetWindowAttribute(hwnd, DWMWA_BORDER_COLOR, IntByReference(colorref(border)), 4) == 0
            round && bor
        } catch (_: Throwable) { false }
    }

    /** 0xRRGGBB → COLORREF 0x00BBGGRR. */
    internal fun colorref(rgb: Int): Int {
        val r = (rgb shr 16) and 0xFF; val g = (rgb shr 8) and 0xFF; val b = rgb and 0xFF
        return (b shl 16) or (g shl 8) or r
    }
}
