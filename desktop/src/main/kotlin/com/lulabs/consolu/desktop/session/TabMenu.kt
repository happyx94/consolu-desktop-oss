package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.ui.theme.DarkTokens
import com.lulabs.consolu.desktop.ui.theme.LightTokens
import com.lulabs.consolu.desktop.ui.theme.SwingFonts
import androidx.compose.ui.graphics.toArgb
import java.awt.Color
import java.awt.Component
import java.awt.Font
import javax.swing.BorderFactory
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.KeyStroke
import javax.swing.SwingUtilities

/**
 * The tab's right-click menu: Rename · Duplicate · Copy folder path · split, log, save, watch, quiet, Type into all tabs · Close others · Close. Swing, heavyweight (a Compose popup would be
 * drawn under the terminal's heavyweight panel), styled with the app tokens.
 */
object TabMenu {
    /** Every label key the menu can show (the font test reads them in 繁中). */
    internal val ALL_KEYS = listOf("uic.tab.rename", "uic.tab.duplicate", "dir.copy", "pane.split_right", "pane.split_down", "pane.zoom",
        "pane.unzoom", "pane.to_tab", "log.start", "log.stop", "out.save", "out.copy_last", "watch.menu", "watch.menu.stop", "quiet.menu", "quiet.menu.stop",
        "bcast.menu.start", "bcast.menu.exclude", "bcast.menu.include", "bcast.menu.stop", "reco.all", "uic.tab.close_others", "session.tab.close")

    /** The entries for [tab] (label key → enabled), in order (pure; tested). */
    fun entries(engine: SessionEngine, tab: Tab): List<Pair<String, Boolean>> = listOfNotNull(
        "uic.tab.rename" to true,
        "uic.tab.duplicate" to true,
        // 1.5.0: the folder the shell reported (OSC 7), for scp, Explorer or a chat; only when it's known
        if (tab.exactFolder != null) "dir.copy" to true else null,
        // 0.1.19: split panes (the tab's focused pane splits)
        "pane.split_right" to true,
        "pane.split_down" to true,
        if (engine.isSplit(tab)) (if (engine.zoomedPane(tab.group) != null) "pane.unzoom" else "pane.zoom") to true else null,
        // 1.12.0: the pane leaves the split and gets a tab of its own
        if (engine.isSplit(tab)) "pane.to_tab" to true else null,
        // 0.1.19: log the (focused) pane's output to a text file
        (if (tab.terminal?.logFile != null) "log.stop" else "log.start") to (tab.terminal != null),
        // 1.2.0: what the pane shows now (screen + scrollback) as a text file
        "out.save" to (tab.terminal != null),
        // 1.6.0: the last command's output (needs a shell that marks commands: the Settings → Terminal lines)
        if (tab.terminal?.marks?.hasOutput() == true) "out.copy_last" to true else null,
        // 1.22.0: say so when a piece of text shows in this pane's output (or stop watching for it)
        (if (tab.watching != null) "watch.menu.stop" else "watch.menu") to (tab.terminal != null),
        // 1.25.0: say so when this pane's output stops for a while (or stop waiting for that)
        (if (tab.quieting) "quiet.menu.stop" else "quiet.menu") to (tab.terminal != null),
        // 0.1.20: Type into all tabs: start (every connected session), or add / take out this tab, or stop
        when {
            !Broadcast.isOn(engine) -> "bcast.menu.start" to (Broadcast.isLive(tab) && engine.tabObjects.count { Broadcast.isLive(it) } > 1)
            engine.panesOf(tab.group).any { Broadcast.includes(engine, it) } -> "bcast.menu.exclude" to true
            else -> "bcast.menu.include" to Broadcast.isLive(tab)
        },
        if (Broadcast.isOn(engine)) "bcast.menu.stop" to true else null,
        // 1.2.0: several tabs dropped (sleep, Wi-Fi): bring them all back at once
        if (engine.droppedTabCount() >= 2) "reco.all" to true else null,
        "uic.tab.close_others" to (engine.groupIds().size > 1),
        "session.tab.close" to true,
    )

    /** The keys shown next to each entry: the user's bindings (Settings → Keyboard). */
    fun accelerators(engine: SessionEngine?, tab: Tab?): Map<String, KeyStroke?> {
        fun k(a: com.lulabs.consolu.desktop.term.AppShortcut) = com.lulabs.consolu.desktop.term.Keymap.bindings(a).firstOrNull()?.toKeyStroke()
        val split = engine != null && tab != null && engine.isSplit(tab)
        return mapOf(
            "uic.tab.duplicate" to k(com.lulabs.consolu.desktop.term.AppShortcut.DUPLICATE),
            "pane.split_right" to k(com.lulabs.consolu.desktop.term.AppShortcut.SPLIT_RIGHT),
            "pane.split_down" to k(com.lulabs.consolu.desktop.term.AppShortcut.SPLIT_DOWN),
            "pane.zoom" to k(com.lulabs.consolu.desktop.term.AppShortcut.ZOOM_PANE),
            "pane.unzoom" to k(com.lulabs.consolu.desktop.term.AppShortcut.ZOOM_PANE),
            "bcast.menu.start" to k(com.lulabs.consolu.desktop.term.AppShortcut.BROADCAST),
            "bcast.menu.stop" to k(com.lulabs.consolu.desktop.term.AppShortcut.BROADCAST),
            // the close key closes the focused pane of a split tab, while this entry closes the whole tab
            "session.tab.close" to if (split) null else k(com.lulabs.consolu.desktop.term.AppShortcut.CLOSE_TAB),
        )
    }

    /**
     * Runs a menu entry. [invoker] = the component the right-click landed on (the window's Compose surface): Rename
     * gives it the keyboard back before opening the field. When the menu closes, Swing returns the focus to whatever had
     * it before (the terminal), so without this the rename field never got the keys: they went to the shell.
     */
    fun run(engine: SessionEngine, tab: Tab, key: String, invoker: Component? = null) {
        when (key) {
            "uic.tab.rename" -> {
                // select, not activate: activate() hands the keyboard to the terminal, which then took the keys from the field
                engine.select(tab.id)
                engine.renameFocusHost = invoker
                engine.renameRequest = tab.id
            }
            "uic.tab.duplicate" -> engine.duplicate(tab.id)
            "dir.copy" -> tab.exactFolder?.let { d ->
                com.lulabs.consolu.desktop.platform.Platform.copyToClipboard(d)
                engine.shell.notify(tr("dir.copied", d))
            }
            "pane.split_right" -> { engine.activate(tab.id); engine.split(tab.id, SplitDir.RIGHT) }
            "pane.split_down" -> { engine.activate(tab.id); engine.split(tab.id, SplitDir.DOWN) }
            "pane.zoom", "pane.unzoom" -> { engine.activate(tab.id); engine.toggleZoom() }
            "pane.to_tab" -> engine.movePaneToNewTab(tab.id)
            "bcast.menu.start" -> { Broadcast.start(engine); engine.tabById(engine.activeId)?.terminal?.focus() }
            "bcast.menu.include" -> engine.panesOf(tab.group).forEach { Broadcast.setIncluded(engine, it, true) }
            "bcast.menu.exclude" -> engine.panesOf(tab.group).forEach { Broadcast.setIncluded(engine, it, false) }
            "bcast.menu.stop" -> Broadcast.stop()
            "log.start" -> engine.startLog(tab.id)
            "log.stop" -> engine.stopLog(tab.id)
            "out.save" -> engine.saveOutput(tab.id)
            "out.copy_last" -> engine.copyLastOutput(tab.id)
            "watch.menu" -> engine.askWatch(tab.id)
            "watch.menu.stop" -> engine.stopWatch(tab.id)
            "quiet.menu" -> engine.quietFor(tab.id)
            "quiet.menu.stop" -> engine.stopQuiet(tab.id)
            "reco.all" -> engine.reconnectAll()
            "uic.tab.close_others" -> engine.requestClose(engine.tabObjects.filter { it.group != tab.group }.map { it.id })
            "session.tab.close" -> engine.requestCloseTab(tab.id)
        }
    }

    fun show(engine: SessionEngine, tab: Tab, invoker: Component?, x: Int, y: Int) {
        val owner = invoker ?: return
        SwingUtilities.invokeLater { popup(engine.dark, entries(engine, tab), owner, x, y, accelerators(engine, tab)) { key -> run(engine, tab, key, owner) } }
    }

    /** Builds and shows the themed menu (EDT). Also driven by ChromeRepaintCheck on the Windows CI runner. */
    fun popup(dark: Boolean, entries: List<Pair<String, Boolean>>, owner: Component, x: Int, y: Int,
              accels: Map<String, KeyStroke?> = accelerators(null, null), onPick: (String) -> Unit): JPopupMenu {
        val menu = ThemedPopupMenu(dark)
        for ((key, enabled) in entries) {
            if (key == "session.tab.close" || key == "reco.all" || key == "pane.split_right" || key == "log.start" || key == "log.stop" || key == "bcast.menu.start" || key == "bcast.menu.include" || key == "bcast.menu.exclude") menu.addSeparator()
            val item = JMenuItem(tr(key))
            item.isEnabled = enabled
            accels[key]?.let { item.accelerator = shown(it) }
            item.addActionListener { onPick(key) }
            menu.add(item)
        }
        style(menu, dark)
        menu.show(owner, x, y)
        return menu
    }

    /**
     * The stroke as the menu shows it: punctuation keys by their character, as Settings → Keyboard writes them
     * ("Alt+Shift+=" rather than Swing's "Alt+Shift-Equals"). The menu only shows the accelerator; a pick runs onPick.
     */
    internal fun shown(k: KeyStroke): KeyStroke {
        val ch = when (k.keyCode) {
            java.awt.event.KeyEvent.VK_EQUALS -> '='; java.awt.event.KeyEvent.VK_MINUS -> '-'; java.awt.event.KeyEvent.VK_PLUS -> '+'
            java.awt.event.KeyEvent.VK_COMMA -> ','; java.awt.event.KeyEvent.VK_PERIOD -> '.'; java.awt.event.KeyEvent.VK_SLASH -> '/'
            java.awt.event.KeyEvent.VK_SEMICOLON -> ';'; java.awt.event.KeyEvent.VK_BACK_QUOTE -> '`'
            else -> return k
        }
        return KeyStroke.getKeyStroke(Character.valueOf(ch), k.modifiers)
    }

    /**
     * The menu font: Segoe UI 13 (sans-serif where it's missing), or, when that can't draw every label ([text], the
     * items' labels together), a face that can. 1.23.0: Segoe UI has no Chinese, and a Swing menu doesn't fall back the
     * way Compose text does, so in 繁中 every label drew as boxes on Windows. [base] replaces Segoe UI in tests.
     */
    internal fun menuFont(text: String, base: Font? = null): Font =
        // 1.24.0: the fallbacks are only built when the base face falls short (an English menu never pays for them)
        SwingFonts.pick(base ?: SwingFonts.base(Font.PLAIN, 13), text) { SwingFonts.fallbacks(Font.PLAIN, 13) }

    /**
     * Themes a Swing menu's items in place: app surface / text colours, hover = surface3, muted disabled items and
     * accelerators, roomy padding, theme-coloured separators. Used by the tab menu and the terminal's own right-click
     * menu (JediTerm builds a plain Swing menu that showed light in dark mode).
     */
    fun style(menu: JPopupMenu, dark: Boolean, base: Font? = null) {
        val tk = if (dark) DarkTokens else LightTokens
        val bg = Color(tk.surface.toArgb(), true); val fg = Color(tk.text.toArgb(), true)
        val line = Color(tk.line.toArgb(), true); val hi = Color(tk.surface3.toArgb(), true); val faint = Color(tk.faint.toArgb(), true)
        // one font for the whole menu, picked so it can draw every label in it
        val font = menuFont(menu.components.filterIsInstance<JMenuItem>().joinToString("") { it.text.orEmpty() }, base)
        // accelerator text: the menu's muted colour at the item font size (Swing's default is small and blue)
        javax.swing.UIManager.put("MenuItem.acceleratorForeground", faint)
        javax.swing.UIManager.put("MenuItem.acceleratorSelectionForeground", faint)
        javax.swing.UIManager.put("MenuItem.acceleratorFont", font.deriveFont(12f))
        javax.swing.UIManager.put("MenuItem.acceleratorDelimiter", "+") // "Ctrl+Shift+W" like the rest of the app (Metal's default is "-")
        javax.swing.UIManager.put("MenuItem.disabledForeground", faint)
        menu.isLightWeightPopupEnabled = false
        menu.background = bg
        // Windows 11 draws the border itself (rounded, see ThemedPopupMenu); elsewhere a 1 px line in the theme colour
        menu.border = BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(line, 1), BorderFactory.createEmptyBorder(4, 0, 4, 0))
        for (c in menu.components) when (c) {
            is javax.swing.JSeparator -> { c.foreground = line; c.background = bg }
            is JMenuItem -> {
                val item = c
                // items built before the UIManager values above (JediTerm builds its own) kept Swing small blue
                // accelerator text: reinstall the item UI so it reads the menu colours
                item.updateUI()
                item.font = font; item.background = bg; item.isOpaque = true
                item.foreground = if (item.isEnabled) fg else faint
                item.border = BorderFactory.createEmptyBorder(6, 14, 6, 18)
                item.addChangeListener { item.background = if (item.isArmed && item.isEnabled) hi else bg }
                item.addPropertyChangeListener("enabled") { item.foreground = if (item.isEnabled) fg else faint }
            }
        }
    }

    /**
     * A popup menu that always opens in its own window (never an AWT panel inside the main window next to Compose's
     * canvas: that insert / remove relayouted the window under the Compose layer), with Windows 11's small rounded
     * corners and theme border, and one redraw of the window under it when it closes. JediTerm shows its menu itself,
     * so this lives in show(), not in the caller.
     */
    class ThemedPopupMenu(private val dark: Boolean) : JPopupMenu() {
        init {
            isLightWeightPopupEnabled = false
            addPopupMenuListener(object : javax.swing.event.PopupMenuListener {
                override fun popupMenuWillBecomeVisible(e: javax.swing.event.PopupMenuEvent) {}
                override fun popupMenuCanceled(e: javax.swing.event.PopupMenuEvent) {}
                override fun popupMenuWillBecomeInvisible(e: javax.swing.event.PopupMenuEvent) {
                    // the menu window leaves: redraw the window under it once (event-driven, no timer)
                    val owner = invoker ?: return
                    SwingUtilities.invokeLater { SwingUtilities.getWindowAncestor(owner)?.repaint() }
                }
            })
        }
        override fun show(invoker: Component?, x: Int, y: Int) {
            val shared = javax.swing.PopupFactory.getSharedInstance()
            javax.swing.PopupFactory.setSharedInstance(WindowPopups)
            try {
                super.show(invoker, x, y)
                // Windows 11: the same small rounded corners + border as the system's own menus (Swing draws square ones)
                // (Swing's square line border stays unless the system border really took over). Inside the factory
                // swap: the border change resizes the menu and pack() then builds a new popup, which must again be a
                // separate window, not a panel inside the main window.
                val tk = if (dark) DarkTokens else LightTokens
                SwingUtilities.getWindowAncestor(this)?.takeIf { invoker == null || it !== SwingUtilities.getWindowAncestor(invoker) }?.let { w ->
                    if (com.lulabs.consolu.desktop.platform.WindowChrome.roundPopup(w, tk.line.toArgb() and 0xFFFFFF)) {
                        // keep the 1 px sides of the line border: same size, so pack() keeps this window
                        border = BorderFactory.createEmptyBorder(5, 1, 5, 1); pack()
                        SwingUtilities.getWindowAncestor(this)?.let { nw -> if (nw !== w) com.lulabs.consolu.desktop.platform.WindowChrome.roundPopup(nw, tk.line.toArgb() and 0xFFFFFF); nw.pack() }
                    }
                }
            } finally { javax.swing.PopupFactory.setSharedInstance(shared) }
        }
    }

    /** A popup factory that always makes a separate popup window (JDK 12+ protected overload). */
    private object WindowPopups : javax.swing.PopupFactory() {
        override fun getPopup(owner: Component?, contents: Component, x: Int, y: Int): javax.swing.Popup = getPopup(owner, contents, x, y, true)
    }
}
