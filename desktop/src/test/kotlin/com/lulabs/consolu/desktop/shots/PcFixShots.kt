package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
import androidx.compose.ui.graphics.toArgb
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.core.sftp.ConflictPolicy
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.ConsoluWindow
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.installTerminalShortcuts
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.SidePanel
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.sftp.SftpSession
import com.lulabs.consolu.desktop.ui.common.UiProbe
import com.lulabs.consolu.service.Prompt
import java.awt.Rectangle
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * Screens for the 0.1.5 real-PC findings: terminal drawn after connect (no Files), the disconnect card, Files column
 * tooltips, host card hover / pressed / selected. `:desktop:pcFixShots` (Xvfb + test bed, -Dconsolu.uiprobe=1).
 * Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL.
 */
@Volatile private var pfWin: java.awt.Window? = null
private val pfRes = ArrayList<String>()

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/pcfix" }).apply { mkdirs() }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-pf").toFile()
    installSessionEngine()
    val app = AppState.create(dir)
    val raw = File(secrets, "id_ed25519").readBytes()
    val keyId = try { app.stores.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, "Lab key", "import", false).id } finally { raw.fill(0) }
    val now = System.currentTimeMillis()
    fun mk(n: String) = app.stores.hosts.save(Host(id = newId(), name = n, hostname = "127.0.0.1", port = 2222, username = "consolu", group = "Lab",
        auth = HostAuth.Key(keyId), createdAt = now, updatedAt = now))
    val bed = mk("lab-box"); val bed2 = mk("lab-box-2"); mk("build-runner")
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            pfWin = w
            Thread {
                var code = 0
                try { drive(app, engine, bed, bed2, out) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    File(out, "checks.txt").writeText(pfRes.joinToString("\n") + "\n")
                    try { engine.shutdown() } catch (_: Throwable) { }
                    dir.deleteRecursively()
                    exitProcess(if (pfRes.any { it.contains("FAIL") }) 2 else code)
                }
            }.apply { isDaemon = true }.start()
        }
    }
}

private fun sw(block: () -> Unit) = SwingUtilities.invokeAndWait(block)
private fun waitUntil(ms: Long, cond: () -> Boolean): Boolean {
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(100) }
    return cond()
}
private fun ck(name: String, ok: Boolean) { pfRes.add("CHECK ${if (ok) "PASS" else "FAIL"} $name"); println(pfRes.last()) }
private fun content(w: java.awt.Window): Rectangle {
    var r: Rectangle? = null
    sw { val cp = (w as? javax.swing.RootPaneContainer)?.contentPane; r = if (cp != null && cp.isShowing) Rectangle(cp.locationOnScreen, cp.size) else w.bounds }
    return r!!
}
private fun scale(w: java.awt.Window): Double = w.graphicsConfiguration.defaultTransform.scaleX
private fun shot(w: java.awt.Window, f: File, settle: Long = 1200) {
    Thread.sleep(settle)
    val img = Robot().createMultiResolutionScreenCapture(content(w)).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
    ImageIO.write(img, "png", f)
    println("shot ${f.name} ${img.width}x${img.height}")
}
private val robot by lazy { Robot().apply { autoDelay = 30 } }
private fun at(w: java.awt.Window, name: String, fx: Double = 0.5, fy: Double = 0.5): java.awt.Point? {
    val r = UiProbe.rects[name] ?: return null
    val c = content(w); val s = scale(w)
    return java.awt.Point(c.x + ((r.x + r.width * fx) / s).toInt(), c.y + ((r.y + r.height * fy) / s).toInt())
}
private fun move(p: java.awt.Point) { robot.mouseMove(p.x, p.y); Thread.sleep(250) }
private fun click(p: java.awt.Point) { move(p); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(500) }
private fun park(w: java.awt.Window) { val c = content(w); move(java.awt.Point(c.x + 46, c.y + c.height - 30)) }

private fun key(k: Int) { robot.keyPress(k); robot.keyRelease(k); Thread.sleep(150) }
/** Types [text] with real key events (US layout; enough for echo lines). */
private fun typeKeys(text: String) {
    for (ch in text) {
        fun tap(k: Int, shift: Boolean) { if (shift) robot.keyPress(java.awt.event.KeyEvent.VK_SHIFT); robot.keyPress(k); robot.keyRelease(k); if (shift) robot.keyRelease(java.awt.event.KeyEvent.VK_SHIFT) }
        when (ch) {
            '\n' -> tap(java.awt.event.KeyEvent.VK_ENTER, false); ' ' -> tap(java.awt.event.KeyEvent.VK_SPACE, false)
            '_' -> tap(java.awt.event.KeyEvent.VK_MINUS, true); '$' -> tap(java.awt.event.KeyEvent.VK_4, true)
            '(' -> tap(java.awt.event.KeyEvent.VK_9, true); ')' -> tap(java.awt.event.KeyEvent.VK_0, true); '+' -> tap(java.awt.event.KeyEvent.VK_EQUALS, true)
            '-' -> tap(java.awt.event.KeyEvent.VK_MINUS, false); '"' -> tap(java.awt.event.KeyEvent.VK_QUOTE, true)
            else -> tap(java.awt.event.KeyEvent.getExtendedKeyCodeForChar(ch.uppercaseChar().code), ch.isUpperCase())
        }
    }
}
private fun screenOf(tab: com.lulabs.consolu.desktop.session.Tab): String { var s = ""; tab.terminal?.let { v -> sw { s = v.screenText() } }; return s }

private fun drive(app: AppState, engine: SessionEngine, bed: Host, bed2: Host, out: File) {
    waitUntil(20_000) { pfWin?.isShowing == true }
    Thread.sleep(2500)
    val w = pfWin!!
    for (th in listOf(Theme.DARK, Theme.LIGHT)) {
        val tag = if (th == Theme.DARK) "dark" else "light"
        // ---- host cards: selected, hover on another card, hover on the selected card, pressed
        sw { for (t in engine.tabObjects.toList()) engine.close(t.id); app.modals.clear(); app.setTheme(th); app.setLanguage("en"); app.nav = Nav.HOSTS }
        Thread.sleep(1500)
        val p1 = at(w, "host:" + bed.name, 0.3); val p2 = at(w, "host:" + bed2.name, 0.3)
        ck("[$tag] host cards on screen", p1 != null && p2 != null)
        if (p1 == null || p2 == null) return
        click(p1); move(p2)
        Thread.sleep(400)
        ck("[$tag] hover Connect shows on the hovered card", at(w, "host-connect:" + bed2.name) != null)
        shot(w, File(out, "30-host-hover-$tag.png"), 600)
        move(p1)
        shot(w, File(out, "31-host-hover-selected-$tag.png"), 600)
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
        shot(w, File(out, "32-host-pressed-$tag.png"), 400)
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        park(w)
        // keyboard: the selected card has the focus; Tab, Tab reaches its Edit button (hover actions stay while the
        // focus is inside the card) and Enter opens the editor
        sw { app.modals.clear() }
        Thread.sleep(500)
        key(java.awt.event.KeyEvent.VK_TAB); Thread.sleep(400); key(java.awt.event.KeyEvent.VK_TAB); Thread.sleep(400)
        shot(w, File(out, "38-host-keyboard-focus-$tag.png"), 300)
        key(java.awt.event.KeyEvent.VK_ENTER)
        ck("[$tag] keyboard: Tab, Tab, Enter from the selected card opens its editor", waitUntil(3_000) { app.modals.size == 1 } && engine.tabObjects.isEmpty())
        sw { app.modals.clear() }
        Thread.sleep(500)
        // ---- connect (no Files) → terminal drawn
        sw { app.connect(bed) }
        val tab = engine.tabObjects.first { it.host.id == bed.id }
        waitUntil(40_000) { tab.state == TabState.CONNECTED }
        val drawn = waitUntil(15_000) { val v = tab.terminal; var g = java.awt.Dimension(0, 0); if (v != null) sw { g = v.gridSize() }; g.width > 0 && g.height > 0 }
        ck("[$tag] terminal drawn after connect without Files (grid ${tab.terminal?.gridSize()})", drawn && tab.panel == SidePanel.NONE)
        waitUntil(10_000) { var s = ""; tab.terminal?.let { v -> sw { s = v.screenText() } }; s.isNotBlank() }
        shot(w, File(out, "33-terminal-first-draw-$tag.png"), 1200)
        // ---- disconnect card
        sw { engine.requestDisconnect(tab.id) }
        Thread.sleep(800)
        ck("[$tag] disconnect card is in the app dialog stack", app.modals.size == 1 && engine.disconnectAsk == tab.id)
        shot(w, File(out, "34-disconnect-card-$tag.png"), 900)
        sw { app.escape() }
        Thread.sleep(600)
        ck("[$tag] Esc closes it and clears the pending ask", app.modals.isEmpty() && engine.disconnectAsk == null && tab.state == TabState.CONNECTED)
        // real keys on the card (it sits in its own window over the terminal): Esc cancels, Enter disconnects
        sw { engine.requestDisconnect(tab.id) }
        Thread.sleep(1200)
        key(java.awt.event.KeyEvent.VK_ESCAPE)
        ck("[$tag] Esc key closes the card, still connected", waitUntil(3_000) { app.modals.isEmpty() } && engine.disconnectAsk == null && tab.state == TabState.CONNECTED)
        sw { engine.requestDisconnect(tab.id) }
        Thread.sleep(1200)
        key(java.awt.event.KeyEvent.VK_ENTER)
        ck("[$tag] Enter key disconnects (Disconnect has the focus)", waitUntil(3_000) { app.modals.isEmpty() && tab.state != TabState.CONNECTED })
        // (keep the rest of the run independent of the Enter result)
        sw { app.modals.clear(); if (tab.state == TabState.CONNECTED) engine.disconnect(tab.id) }
        Thread.sleep(800)
        ck("[$tag] Disconnect still asks next time (Don't ask again untouched)", com.lulabs.consolu.desktop.session.DisconnectConfirm.shouldAsk(TabState.CONNECTED))
        // the old prompt (last line) before the reconnect: the new session's first output must not be glued to it
        val beforePrompt = screenOf(tab).lines().map { it.trimEnd() }.lastOrNull { it.isNotBlank() } ?: ""
        // reconnect: the same terminal comes back and typed keys reach the new shell
        val oldView = tab.terminal
        sw { engine.reconnect(tab.id) }
        ck("[$tag] reconnects", waitUntil(40_000) { tab.state == TabState.CONNECTED && tab.connector?.isConnected == true })
        Thread.sleep(1500)
        ck("[$tag] same terminal kept across reconnect, focused", tab.terminal === oldView && waitUntil(5_000) { var f = false; sw { f = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner === tab.terminal?.widget?.terminalPanel }; f })
        run {
            val after = screenOf(tab).lines().map { it.trimEnd() }
            val glued = after.filter { beforePrompt.isNotEmpty() && it.startsWith(beforePrompt) && it.length > beforePrompt.length }
            ck("[$tag] 0.1.10 reconnect output starts on a new line (old line '$beforePrompt', glued: $glued)", beforePrompt.isNotEmpty() && glued.isEmpty())
        }
        shot(w, File(out, "65-reconnect-newline-$tag.png"), 300)
        typeKeys("echo RC_\$((40+2))_OK\n")
        ck("[$tag] typed command after reconnect ran (RC_42_OK)", waitUntil(10_000) { screenOf(tab).contains("RC_42_OK") })
        // ---- 0.1.10: the terminal's own right-click menu (Right-click = Menu, the default): app colours, own window
        run {
            var tp: java.awt.Point? = null
            sw { tab.terminal?.widget?.terminalPanel?.let { tpn -> val l = tpn.locationOnScreen; tp = java.awt.Point(l.x + tpn.width / 2, l.y + tpn.height / 2) } }
            tp?.let { move(it); robot.mousePress(InputEvent.BUTTON3_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON3_DOWN_MASK) }
            Thread.sleep(900)
            var own = false; var bg: java.awt.Color? = null; var itemFg: java.awt.Color? = null
            sw { tab.terminal?.lastMenu?.takeIf { it.isShowing }?.let { m ->
                own = SwingUtilities.getWindowAncestor(m) !== w; bg = m.background
                itemFg = m.components.filterIsInstance<javax.swing.JMenuItem>().firstOrNull { it.isEnabled }?.foreground
            } }
            val tk = if (th == Theme.DARK) com.lulabs.consolu.desktop.ui.theme.DarkTokens else com.lulabs.consolu.desktop.ui.theme.LightTokens
            val wantBg = java.awt.Color(tk.surface.toArgb(), true)
            val wantFg = java.awt.Color(tk.text.toArgb(), true)
            ck("[$tag] 0.1.10 terminal right-click menu: own window, app colours (bg $bg fg $itemFg)", own && bg == wantBg && itemFg == wantFg)
            shot(w, File(out, "64-term-menu-$tag.png"), 300)
            sw { tab.terminal?.lastMenu?.isVisible = false }
            Thread.sleep(500)
        }
        // ---- 0.1.9: tab menu Rename with real input: the field gets the keys, nothing reaches the shell
        val chip = at(w, "tab:" + tab.id, 0.35)
        ck("[$tag] tab chip found", chip != null)
        if (chip != null) {
            move(chip); robot.mousePress(InputEvent.BUTTON3_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON3_DOWN_MASK); Thread.sleep(900)
            var item: java.awt.Point? = null
            var popupIsWindow = false
            sw {
                for (pw in java.awt.Window.getWindows()) if (pw.isShowing && pw !== w) {
                    fun find(c: java.awt.Component): javax.swing.JMenuItem? = if (c is javax.swing.JMenuItem) c else (c as? java.awt.Container)?.components?.firstNotNullOfOrNull { find(it) }
                    find(pw)?.let { mi -> val l = mi.locationOnScreen; item = java.awt.Point(l.x + mi.width / 3, l.y + mi.height / 2); popupIsWindow = true }
                }
            }
            ck("[$tag] tab menu opens in its own popup window", popupIsWindow)
            shot(w, File(out, "60-tab-menu-$tag.png"), 300)
            item?.let { click(it) }
            Thread.sleep(700)
            typeKeys("renamed1\n")
            ck("[$tag] Rename: typed name lands in the field (title ${tab.title})", waitUntil(3_000) { tab.title == "renamed1" })
            Thread.sleep(500)
            ck("[$tag] Rename: nothing reached the shell", !screenOf(tab).contains("renamed1"))
            shot(w, File(out, "61-tab-renamed-$tag.png"), 600)
            sw { engine.renameTab(tab.id, "") }
        }
        // ---- 0.1.9: Ctrl+Shift+W on a connected tab asks first (same card family as Disconnect)
        sw { tab.terminal?.focus() }
        Thread.sleep(600)
        robot.keyPress(java.awt.event.KeyEvent.VK_CONTROL); robot.keyPress(java.awt.event.KeyEvent.VK_SHIFT)
        key(java.awt.event.KeyEvent.VK_W)
        robot.keyRelease(java.awt.event.KeyEvent.VK_SHIFT); robot.keyRelease(java.awt.event.KeyEvent.VK_CONTROL)
        ck("[$tag] Ctrl+Shift+W on a connected tab shows the Close card", waitUntil(3_000) { app.modals.size == 1 && engine.closeAsk == listOf(tab.id) })
        shot(w, File(out, "62-close-card-$tag.png"), 900)
        key(java.awt.event.KeyEvent.VK_ESCAPE)
        ck("[$tag] Esc keeps the tab connected", waitUntil(3_000) { app.modals.isEmpty() } && engine.closeAsk == null && tab.state == TabState.CONNECTED && engine.tabObjects.contains(tab))
        // ---- 0.1.9: Ctrl+Shift+V with two lines and no bracketed paste shows the Paste card
        sw { tab.terminal?.focus() }
        Thread.sleep(400)
        typeKeys("bind \"set enable-bracketed-paste off\"\n")
        Thread.sleep(800)
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection("echo PASTE_A\necho PASTE_B\n"), null)
        robot.keyPress(java.awt.event.KeyEvent.VK_CONTROL); robot.keyPress(java.awt.event.KeyEvent.VK_SHIFT)
        key(java.awt.event.KeyEvent.VK_V)
        robot.keyRelease(java.awt.event.KeyEvent.VK_SHIFT); robot.keyRelease(java.awt.event.KeyEvent.VK_CONTROL)
        ck("[$tag] Ctrl+Shift+V of 2 lines shows the Paste card", waitUntil(3_000) { app.modals.size == 1 })
        shot(w, File(out, "63-paste-card-$tag.png"), 900)
        key(java.awt.event.KeyEvent.VK_ESCAPE)
        ck("[$tag] Esc: nothing pasted", waitUntil(3_000) { app.modals.isEmpty() } && !screenOf(tab).contains("PASTE_A"))
        typeKeys("bind \"set enable-bracketed-paste on\"\n")
        Thread.sleep(500)
        // ---- 0.1.13: Alt+F4 with the terminal focused reaches the window (quit card), not the shell
        sw { tab.terminal?.focus() }
        Thread.sleep(500)
        typeKeys("clear\n"); Thread.sleep(600)
        robot.keyPress(java.awt.event.KeyEvent.VK_ALT)
        key(java.awt.event.KeyEvent.VK_F4)
        robot.keyRelease(java.awt.event.KeyEvent.VK_ALT)
        ck("[$tag] Alt+F4 in the terminal shows the quit card", waitUntil(3_000) { app.modals.size == 1 })
        shot(w, File(out, "64-altf4-quit-card-$tag.png"), 900)
        key(java.awt.event.KeyEvent.VK_ESCAPE)
        ck("[$tag] Alt+F4: card dismissed, nothing typed into the shell", waitUntil(3_000) { app.modals.isEmpty() } && !screenOf(tab).contains("1;3S") && !screenOf(tab).contains("command not found"))
        // a second tab: keys go to the active tab only, in both directions
        sw { app.connect(bed2) }
        val tab2 = engine.tabObjects.first { it.host.id == bed2.id }
        ck("[$tag] second tab drawn", waitUntil(40_000) { tab2.state == TabState.CONNECTED && screenOf(tab2).isNotBlank() })
        Thread.sleep(1200)
        typeKeys("echo TWO_\$((40+2))_OK\n")
        ck("[$tag] keys reach the second tab only", waitUntil(10_000) { screenOf(tab2).contains("TWO_42_OK") } && !screenOf(tab).contains("TWO_42_OK"))
        sw { engine.activate(tab.id) }
        Thread.sleep(1500)
        typeKeys("echo ONE_\$((40+2))_OK\n")
        ck("[$tag] after switching back, keys reach the first tab only", waitUntil(10_000) { screenOf(tab).contains("ONE_42_OK") } && !screenOf(tab2).contains("ONE_42_OK"))
        sw { engine.close(tab2.id); engine.activate(tab.id) }
        Thread.sleep(800)
        // ---- Files tooltips per column
        val s = run { var x: SftpSession? = null; sw { x = engine.files(tab); tab.panel = SidePanel.FILES }; x!! }
        waitUntil(20_000) { s.phase == SftpSession.Phase.READY }
        val home = s.home.trimEnd('/')
        try { s.fs!!.mkdir("$home/tips-demo") } catch (_: Exception) { }
        s.fs!!.upload("hello\n".byteInputStream(), 6, "$home/tips-demo/notes.txt", ConflictPolicy.REPLACE)
        s.fs!!.upload(ByteArray(1200).inputStream(), 1200, "$home/tips-demo/a-very-long-file-name-that-will-not-fit-in-the-column.log", ConflictPolicy.REPLACE)
        sw { s.cd("$home/tips-demo") }
        Thread.sleep(1500)
        val name = at(w, "file-name:notes.txt", 0.2); val date = at(w, "file-date:notes.txt")
        ck("[$tag] file cells on screen", name != null && date != null)
        if (name != null) { move(name); shot(w, File(out, "35-files-hover-name-$tag.png"), 1100) }
        if (date != null) { move(date); shot(w, File(out, "36-files-hover-date-$tag.png"), 1100) }
        val longName = at(w, "file-name:a-very-long-file-name-that-will-not-fit-in-the-column.log", 0.3)
        if (longName != null) { move(longName); shot(w, File(out, "37-files-hover-longname-$tag.png"), 1100) }
        // 0.1.10: pointer at the far right of the name cell: the tip wraps / moves left and stays inside the window
        val longEdge = at(w, "file-name:a-very-long-file-name-that-will-not-fit-in-the-column.log", 0.97)
        if (longEdge != null) { park(w); move(longEdge); shot(w, File(out, "39-files-longname-right-edge-$tag.png"), 1100) }
        park(w)
        // 0.1.13: a file removed from the shell leaves the Files list on its own (quiet refresh after Enter)
        sw { tab.terminal?.focus() }
        Thread.sleep(400)
        typeKeys("cd; rm tips-demo/notes.txt\n")
        ck("[$tag] Files list drops a file removed from the shell without Refresh", waitUntil(6_000) { s.entries.none { it.name == "notes.txt" } })
        // 0.1.14: an open editor stays put while the main window is used. Hosts and back to Sessions with real rail
        // clicks must not recreate or raise it, and keys typed after clicking the main window reach the terminal.
        s.fs!!.upload("edit me\n".byteInputStream(), 8, "$home/tips-demo/e14.txt", ConflictPolicy.REPLACE)
        sw { engine.openEditor(tab, "$home/tips-demo/e14.txt") }
        waitUntil(15_000) { engine.editors.open.firstOrNull()?.doc?.phase == com.lulabs.consolu.desktop.edit.EditorDoc.Phase.READY }
        Thread.sleep(1500)
        fun edWin(): java.awt.Window? { var r: java.awt.Window? = null; sw { r = java.awt.Window.getWindows().firstOrNull { it.isShowing && it is java.awt.Frame && it.title.contains("e14.txt") } }; return r }
        val ew0 = edWin()
        ck("[$tag] editor window open", ew0 != null)
        if (ew0 != null) {
            val c = content(w)
            sw { ew0.setBounds(c.x + c.width / 2, c.y + 60, c.width / 2 - 20, c.height / 2) }
            Thread.sleep(600)
            val railHosts = at(w, "rail:HOSTS"); val railSessions = at(w, "rail:SESSIONS")
            ck("[$tag] rail items on screen", railHosts != null && railSessions != null)
            if (railHosts != null && railSessions != null) {
                click(railHosts); Thread.sleep(900)
                ck("[$tag] editor survives leaving Sessions", edWin() === ew0 && app.nav == Nav.HOSTS)
                click(railSessions); Thread.sleep(1200)
                var fw: java.awt.Window? = null
                sw { fw = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusedWindow }
                ck("[$tag] back to Sessions: same editor window, main keeps the keyboard", edWin() === ew0 && fw === w)
                // click into the terminal (left part, away from the editor) and type: the shell gets it, the editor doesn't
                val textBefore = engine.editors.open.first().doc.text
                click(java.awt.Point(c.x + c.width / 4, c.y + c.height - 80)); Thread.sleep(600)
                typeKeys("echo ED14_\$((40+2))\n")
                ck("[$tag] keys after a main-window click reach the terminal, not the editor",
                    waitUntil(8_000) { screenOf(tab).contains("ED14_42") } && engine.editors.open.first().doc.text == textBefore)
                shot(w, File(out, "70-editor-behind-main-$tag.png"), 600)
            }
        }
        sw { engine.editors.closeAll() }
        Thread.sleep(500)
        // 0.1.16 (test PC 0.1.15): the Files ⋮ button had the keyboard, then a click on the terminal's left padding strip
        // left it there: typing went nowhere and Enter opened the ⋮ menu. Every bare click in the terminal area
        // (padding strip, empty tab-strip space, the scrollbar) must give the keyboard to the shell.
        run {
            fun termFocused(): Boolean { var f = false; sw { f = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner === tab.terminal?.widget?.terminalPanel }; return f }
            fun focusMore() {
                // open + Esc the row's ⋮ menu: Compose's focus stays on that button
                UiProbe.rects.remove("menu")
                at(w, "file-menu:e14.txt")?.let { click(it) }
                waitUntil(3_000) { UiProbe.rects["menu"] != null }
                key(java.awt.event.KeyEvent.VK_ESCAPE); Thread.sleep(500)
                UiProbe.rects.remove("menu")
            }
            fun typedRuns(tagName: String, word: String) {
                typeKeys("echo ${word}_\$((40+2))\n")
                val ran = waitUntil(8_000) { screenOf(tab).contains("${word}_42") }
                Thread.sleep(400)
                ck("[$tag] 0.1.16 $tagName: typed command ran in the shell (${word}_42), Enter didn't open the ⋮ menu, terminal focused",
                    ran && UiProbe.rects["menu"] == null && termFocused())
                if (UiProbe.rects["menu"] != null) { key(java.awt.event.KeyEvent.VK_ESCAPE); Thread.sleep(400) }
            }
            ck("[$tag] 0.1.16 Files ⋮ on screen", waitUntil(5_000) { UiProbe.rects["file-menu:e14.txt"] != null })
            // 1. the left padding strip (between the rail and the terminal text)
            focusMore()
            val pad = UiProbe.rects["term-pad"]
            if (pad != null) {
                val c = content(w); val sc = scale(w)
                val p = java.awt.Point(c.x + ((pad.x + 4 * sc) / sc).toInt(), c.y + ((pad.y + pad.height * 0.6) / sc).toInt())
                click(p)
                shot(w, File(out, "71-pad-click-$tag.png"), 300)
                typedRuns("click on the terminal's left padding strip", "LS")
            } else ck("[$tag] 0.1.16 terminal padding probe", false)
            // 2. empty tab-strip space (right of the + button)
            focusMore()
            val plus = UiProbe.rects["tab-new"]
            if (plus != null) {
                val c = content(w); val sc = scale(w)
                click(java.awt.Point(c.x + ((plus.x + plus.width + 60 * sc) / sc).toInt(), c.y + ((plus.y + plus.height / 2.0) / sc).toInt()))
                typedRuns("click on empty tab-strip space", "TS")
            } else ck("[$tag] 0.1.16 tab strip probe", false)
            // 3. the terminal's scrollbar gutter, Files panel closed
            sw { tab.panel = SidePanel.NONE }
            Thread.sleep(900)
            UiProbe.rects.remove("menu")
            var sb: java.awt.Point? = null
            sw {
                fun find(cmp: java.awt.Component): javax.swing.JScrollBar? = cmp as? javax.swing.JScrollBar ?: (cmp as? java.awt.Container)?.components?.firstNotNullOfOrNull { find(it) }
                tab.terminal?.widget?.let { wd -> find(wd)?.takeIf { it.isShowing }?.let { b -> val l = b.locationOnScreen; sb = java.awt.Point(l.x + b.width / 2, l.y + b.height / 2) } }
            }
            // keyboard away from the terminal first (a click on the Sessions rail item: a Compose control)
            at(w, "rail:SESSIONS")?.let { click(it) }
            if (sb != null) { click(sb!!); typedRuns("click on the scrollbar gutter (Files closed)", "SB") } else ck("[$tag] 0.1.16 scrollbar found", false)
            // 4. padding strip with Files closed, keyboard parked on the rail first
            at(w, "rail:SESSIONS")?.let { click(it) }
            val pad2 = UiProbe.rects["term-pad"]
            if (pad2 != null) {
                val c = content(w); val sc = scale(w)
                click(java.awt.Point(c.x + ((pad2.x + 4 * sc) / sc).toInt(), c.y + ((pad2.y + pad2.height * 0.3) / sc).toInt()))
                typedRuns("click on the padding strip (Files closed)", "LP")
            }
            // 5. find bar open (Ctrl+Shift+F): a scrollbar click must leave the keyboard in the find field, so the
            // next Enter goes to the find bar and the shell's prompt line doesn't run
            run {
                fun findFocused(): Boolean { var f = false; sw { val o = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner; val wd = tab.terminal?.widget; f = o is javax.swing.text.JTextComponent && wd != null && SwingUtilities.isDescendingFrom(o, wd) }; return f }
                sw { tab.terminal?.focus() }
                Thread.sleep(500)
                typeKeys("echo FB_\$((40+2))")
                Thread.sleep(400)
                robot.keyPress(java.awt.event.KeyEvent.VK_CONTROL); robot.keyPress(java.awt.event.KeyEvent.VK_SHIFT)
                robot.keyPress(java.awt.event.KeyEvent.VK_F); robot.keyRelease(java.awt.event.KeyEvent.VK_F)
                robot.keyRelease(java.awt.event.KeyEvent.VK_SHIFT); robot.keyRelease(java.awt.event.KeyEvent.VK_CONTROL)
                ck("[$tag] 0.1.16 Ctrl+Shift+F: find field has the keyboard", waitUntil(3_000) { findFocused() })
                typeKeys("zq")
                if (sb != null) click(sb!!) else ck("[$tag] 0.1.16 scrollbar found (find)", false)
                Thread.sleep(500)
                ck("[$tag] 0.1.16 find bar open + scrollbar click: the find field keeps the keyboard", findFocused())
                shot(w, File(out, "73-find-scrollbar-click-$tag.png"), 300)
                UiProbe.rects["term-pad"]?.let { pd ->
                    val c = content(w); val sc = scale(w)
                    click(java.awt.Point(c.x + ((pd.x + 4 * sc) / sc).toInt(), c.y + ((pd.y + pd.height * 0.7) / sc).toInt()))
                    ck("[$tag] 0.1.16 find bar open + padding-strip click: the find field keeps the keyboard", findFocused())
                }
                key(java.awt.event.KeyEvent.VK_ENTER)
                Thread.sleep(1500)
                ck("[$tag] 0.1.16 …then Enter runs nothing in the shell (no FB_42), find still focused", !screenOf(tab).contains("FB_42") && findFocused())
                key(java.awt.event.KeyEvent.VK_ESCAPE); Thread.sleep(600)
                sw { tab.terminal?.focus() }
                Thread.sleep(500)
                key(java.awt.event.KeyEvent.VK_ENTER)
                ck("[$tag] 0.1.16 control: with find closed, Enter runs the kept prompt line (FB_42)", waitUntil(8_000) { screenOf(tab).contains("FB_42") })
            }
            sw { tab.panel = SidePanel.FILES }
            Thread.sleep(600)
        }
        try { s.fs?.removeTree("$home/tips-demo") } catch (_: Exception) { }
        sw { tab.panel = SidePanel.NONE }
        // 0.1.15: copy / paste / links / zoom / bell / drop / editor focus (TermFixChecks.kt)
        if (th == Theme.DARK) termFixChecks(app, engine, w, tab, bed2, out, ::ck)
        // 0.1.16 review: with the host-key-changed card shown in place of a kept terminal, a click on the card's empty
        // area must not hand the keyboard to the hidden terminal. Then Replace reconnects and typing works again.
        if (th == Theme.DARK) run {
            val kh = engine.stores.knownHosts
            var id = ""; var old: com.lulabs.consolu.core.model.KnownHost? = null
            sw { val h = engine.stores.hosts.get(bed.id) ?: bed; id = com.lulabs.consolu.core.model.KnownHost.idFor(h); old = kh.get(id) }
            val o = old
            if (o == null) { ck("[$tag] 0.1.16 test-bed known-host entry '$id'", false); return@run }
            val fake = ByteArray(51).also { java.util.Random(16).nextBytes(it) }
            fun changed(): Boolean { var c = false; sw { c = engine.prompts.changedKey(tab) != null }; return c }
            try {
            sw { engine.disconnect(tab.id) }
            waitUntil(15_000) { tab.state != TabState.CONNECTED }
            sw { kh.trust(id, o.keyType, fake, o.label) }
            sw { engine.reconnect(tab.id) }
            val shown = waitUntil(40_000) { changed() }
            ck("[$tag] 0.1.16 reconnect with a changed host key shows the changed-key card", shown)
            if (!shown) return@run
            Thread.sleep(1200)
            at(w, "rail:SESSIONS")?.let { click(it) }
            val c = content(w)
            click(java.awt.Point(c.x + c.width - 60, c.y + c.height - 30))
            shot(w, File(out, "74-changed-key-card-click-$tag.png"), 300)
            var onTerm = true
            sw { onTerm = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner === tab.terminal?.widget?.terminalPanel }
            ck("[$tag] 0.1.16 click on the changed-key card's empty area: the hidden terminal doesn't get the keyboard", !onTerm && changed())
            sw { engine.prompts.replaceKey(tab) }
            val back = waitUntil(40_000) { tab.state == TabState.CONNECTED && !changed() }
            Thread.sleep(1500)
            sw { tab.terminal?.focus() }
            Thread.sleep(600)
            typeKeys("echo HK_\$((40+2))\n")
            ck("[$tag] 0.1.16 Replace reconnects and typed keys reach the shell (HK_42)", back && waitUntil(10_000) { screenOf(tab).contains("HK_42") })
            } finally {
                // never leave the fake key behind for the next theme's connects
                var cur: com.lulabs.consolu.core.model.KnownHost? = null
                sw { cur = kh.get(id) }
                if (cur?.publicKeyBase64 != o.publicKeyBase64 && tab.state != TabState.CONNECTED) {
                    sw { kh.trust(id, o.keyType, java.util.Base64.getDecoder().decode(o.publicKeyBase64), o.label) }
                    sw { engine.reconnect(tab.id) }
                    waitUntil(40_000) { tab.state == TabState.CONNECTED }
                }
            }
        }
    }
    sw { for (t in engine.tabObjects.toList()) engine.close(t.id) }
}
