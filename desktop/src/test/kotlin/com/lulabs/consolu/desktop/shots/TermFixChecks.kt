package com.lulabs.consolu.desktop.shots

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.sftp.ConflictPolicy
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.platform.DesktopNotify
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.SidePanel
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.sftp.SftpSession
import com.lulabs.consolu.desktop.term.TermLinks
import com.lulabs.consolu.desktop.term.TermZoom
import com.lulabs.consolu.desktop.term.TerminalPrefs
import java.awt.Robot
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

/**
 * 0.1.15 terminal checks inside `:desktop:pcFixShots` (real Robot keys and mouse on the test bed): Ctrl+V paste,
 * Ctrl+C copy vs interrupt, Shift+click, links (plain click, Ctrl+click, menu), zoom + PTY size, bell badge and
 * notification, drop upload, editor focus after a raise. [ck] records `CHECK PASS|FAIL`.
 */
internal fun termFixChecks(app: AppState, engine: SessionEngine, w: java.awt.Window, tab: Tab, bed2: Host, out: File, ck: (String, Boolean) -> Unit) {
    val r = Robot().apply { autoDelay = 30 }
    fun sw(block: () -> Unit) = SwingUtilities.invokeAndWait(block)
    fun waitUntil(ms: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(100) }
        return cond()
    }
    fun screen(t: Tab): String { var s = ""; t.terminal?.let { v -> sw { s = v.screenText() } }; return s }
    fun chord(vararg keys: Int) { for (k in keys) r.keyPress(k); for (k in keys.reversed()) r.keyRelease(k); Thread.sleep(200) }
    fun clip(): String? = try { java.awt.Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String } catch (_: Throwable) { null }
    fun setClip(s: String) { sw { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(s), null) }; Thread.sleep(200) }
    fun shot(f: File, settle: Long = 900) {
        Thread.sleep(settle)
        var rect: java.awt.Rectangle? = null
        sw { val cp = (w as? javax.swing.RootPaneContainer)?.contentPane; rect = if (cp != null && cp.isShowing) java.awt.Rectangle(cp.locationOnScreen, cp.size) else w.bounds }
        val img = Robot().createMultiResolutionScreenCapture(rect!!).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
        ImageIO.write(img, "png", f); println("shot ${f.name} ${img.width}x${img.height}")
    }
    /** Pastes [cmd] with Ctrl+V and runs it (Enter). */
    fun runCmd(cmd: String) { setClip(cmd); chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V); Thread.sleep(300); chord(KeyEvent.VK_ENTER) }
    fun cell(t: Tab, text: String, offset: Int = 0): java.awt.Point? {
        var p: java.awt.Point? = null
        sw { val v = t.terminal!!; v.locate(text)?.let { c -> p = v.cellOnScreen(c.x + offset, c.y) } }
        return p
    }
    fun mouse(p: java.awt.Point) { r.mouseMove(p.x, p.y); Thread.sleep(250) }
    fun press(btn: Int, count: Int = 1) { repeat(count) { r.mousePress(btn); r.mouseRelease(btn); Thread.sleep(40) }; Thread.sleep(400) }
    val view = tab.terminal!!
    DesktopNotify.recordOnly = true
    sw { engine.activate(tab.id); view.focus() }
    Thread.sleep(600)
    runCmd("clear")
    Thread.sleep(500)

    // ---- 1. Ctrl+V: a single line lands at once, and no ^V reaches the program (cat -v shows control characters)
    setClip("cat -v"); chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
    val t0 = System.currentTimeMillis()
    val landed = waitUntil(1_500) { screen(tab).contains("cat -v") }
    ck("[c15] Ctrl+V pastes a single line at once (${System.currentTimeMillis() - t0} ms), no card", landed && app.modals.isEmpty())
    chord(KeyEvent.VK_ENTER); Thread.sleep(500)
    setClip("CVX_PASTE"); chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V); Thread.sleep(300); chord(KeyEvent.VK_ENTER)
    val catOk = waitUntil(4_000) { screen(tab).lines().count { it.trimEnd() == "CVX_PASTE" } >= 2 }   // typed echo + cat's copy
    ck("[c15] Ctrl+V into a running program: text only, no ^V (cat -v)", catOk && !screen(tab).contains("^V"))
    // Ctrl+C with no selection still interrupts (cat ends; the shell runs the next command)
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_C); Thread.sleep(500)
    runCmd("echo INT_\$((20+1))_OK")
    ck("[c15] Ctrl+C without a selection interrupts (cat ended)", waitUntil(5_000) { screen(tab).contains("INT_21_OK") })

    // ---- 2. double-click a word + Ctrl+C: copied (clipboard read back), selection cleared, no interrupt
    runCmd("clear; echo SEL_WORD_\$((6*7)) tail")
    waitUntil(5_000) { cell(tab, "SEL_WORD_42") != null }
    val wp = cell(tab, "SEL_WORD_42", 3)
    ck("[c15] output word on screen", wp != null)
    if (wp != null) {
        setClip("before")
        mouse(wp); press(InputEvent.BUTTON1_DOWN_MASK, 2)
        var sel = false; sw { sel = view.hasSelection() }
        ck("[c15] double-click selects the word", sel)
        val ints = screen(tab).split("^C").size
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_C)
        Thread.sleep(600)
        sw { sel = view.hasSelection() }
        ck("[c15] Ctrl+C with a selection copies it (clipboard '${clip()}') and clears it", clip() == "SEL_WORD_42" && !sel)
        ck("[c15] …and sends no interrupt (no new ^C)", screen(tab).split("^C").size == ints)
        // Shift+click extends: click on SEL, Shift+click on 'tail' → "SEL_WORD_42 tail"
        val endP = cell(tab, "SEL_WORD_42 tail", 15)
        mouse(wp); press(InputEvent.BUTTON1_DOWN_MASK, 2)
        if (endP != null) { r.keyPress(KeyEvent.VK_SHIFT); mouse(endP); press(InputEvent.BUTTON1_DOWN_MASK); r.keyRelease(KeyEvent.VK_SHIFT) }
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_C)
        val ext = clip()
        ck("[c15] Shift+click extends the selection, Ctrl+Shift+C copies ('$ext')", ext == "SEL_WORD_42 tail" || ext == "SEL_WORD_42 tai")
        // Ctrl+Insert copies too
        mouse(wp); press(InputEvent.BUTTON1_DOWN_MASK, 2); setClip("before")
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_INSERT)
        ck("[c15] Ctrl+Insert copies ('${clip()}')", waitUntil(1_500) { clip() == "SEL_WORD_42" })
        sw { view.focus() }
    }

    // ---- 3. links: hover tip, plain click doesn't open, Ctrl+click opens, right-click → Copy link
    val opened = java.util.concurrent.CopyOnWriteArrayList<String>()
    TermLinks.testOpener = { opened.add(it) }
    try {
        runCmd("clear; echo LI''NK https://example.com/c15-term/a_\\(b\\). end")
        waitUntil(5_000) { cell(tab, "LINK https") != null }
        val lp = cell(tab, "LINK https", 12)
        ck("[c15] link line on screen", lp != null)
        if (lp != null) {
            mouse(java.awt.Point(lp.x + 3, lp.y)); mouse(lp)
            shot(File(out, "80-c15-link-hover-tip-dark.png"), 1800)
            var tip: String? = null; var hand = false
            sw { val p = view.widget.terminalPanel; tip = p.toolTipText; hand = p.cursor.type == java.awt.Cursor.HAND_CURSOR }
            ck("[c15] hover on a link: hand cursor + 'Ctrl+click to open' tip (tip '$tip')", hand && tip == "Ctrl+click to open")
            press(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(500)
            ck("[c15] plain click on a link opens nothing", opened.isEmpty())
            r.keyPress(KeyEvent.VK_CONTROL); press(InputEvent.BUTTON1_DOWN_MASK); r.keyRelease(KeyEvent.VK_CONTROL)
            ck("[c15] Ctrl+click opens the link without trailing '.' (${opened.toList()})", waitUntil(2_000) { opened.toList() == listOf("https://example.com/c15-term/a_(b)") })
            // right-click → themed menu with Open link / Copy link
            press(InputEvent.BUTTON3_DOWN_MASK); Thread.sleep(700)
            var items = emptyList<String>(); var copyItem: javax.swing.JMenuItem? = null
            sw {
                view.lastMenu?.takeIf { it.isShowing }?.let { m ->
                    val all = m.components.filterIsInstance<javax.swing.JMenuItem>()
                    items = all.map { it.text }
                    copyItem = all.firstOrNull { it.text == "Copy link" }
                }
            }
            ck("[c15] right-click on a link: Open link + Copy link + Copy/Paste/Select all ($items)",
                items.containsAll(listOf("Open link", "Copy link")) && items.count { it == "Open link" } == 1 && items.any { it.startsWith("Paste") })
            shot(File(out, "81-c15-link-menu-dark.png"), 400)
            setClip("before")
            copyItem?.let { mi -> sw { mi.doClick() } }
            sw { view.lastMenu?.isVisible = false }
            ck("[c15] Copy link copies the URL ('${clip()}')", waitUntil(1_500) { clip() == "https://example.com/c15-term/a_(b)" })
        }
    } finally { TermLinks.testOpener = null }
    sw { view.focus() }
    Thread.sleep(300)

    // ---- 4. zoom: Ctrl+= / Ctrl+wheel / Ctrl+- / Ctrl+0; the PTY follows (stty size)
    val prefs = TerminalPrefs.get()
    val size0 = prefs.values.fontSize
    fun cellBox(): java.awt.Dimension { var d = java.awt.Dimension(); sw { val a = view.cellOnScreen(0, 0); val b = view.cellOnScreen(1, 1); d = java.awt.Dimension(b.x - a.x, b.y - a.y) }; return d }
    fun sizes(): String { var t = ""; sw { t = "grid ${view.gridSize().let { "${it.width}x${it.height}" }} buffer ${view.bufferSize().let { "${it.width}x${it.height}" }}" }; return t }
    val c0 = cellBox(); val s0 = sizes()
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_EQUALS)
    val bigger = waitUntil(2_000) { prefs.values.fontSize > size0 }
    var c1 = c0
    waitUntil(3_000) { c1 = cellBox(); c1 != c0 }
    val s1 = sizes()
    ck("[c15] Ctrl+= zooms in, visibly ($size0 → ${prefs.values.fontSize} pt, cell ${c0.width}x${c0.height} → ${c1.width}x${c1.height}; $s0 → $s1)",
        bigger && c1.height >= c0.height && c1.width >= c0.width && c1 != c0)
    fun sttyLines() = screen(tab).lines().map { it.trim() }.filter { Regex("\\d+ \\d+").matches(it) }
    runCmd("clear; stty size")
    Thread.sleep(1500)
    runCmd("stty size")
    var b1 = java.awt.Dimension()
    val ptyOk = waitUntil(5_000) { sw { b1 = view.bufferSize() }; sttyLines().lastOrNull() == "${b1.height} ${b1.width}" }
    ck("[c15] PTY follows the zoom (stty ${sttyLines().takeLast(2)}, ${sizes()})", ptyOk)
    shot(File(out, "82-c15-zoomed-dark.png"), 300)
    val z1 = prefs.values.fontSize
    val pc = cell(tab, "stty") ?: view.cellOnScreen(2, 2)
    mouse(pc); r.keyPress(KeyEvent.VK_CONTROL); r.mouseWheel(-1); Thread.sleep(300); r.keyRelease(KeyEvent.VK_CONTROL)
    ck("[c15] Ctrl+wheel up zooms in again (${prefs.values.fontSize} pt)", waitUntil(2_000) { prefs.values.fontSize > z1 })
    val z2 = prefs.values.fontSize
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_MINUS)
    ck("[c15] Ctrl+- zooms out ($z2 → ${prefs.values.fontSize} pt)", waitUntil(2_000) { prefs.values.fontSize < z2 })
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_0)
    ck("[c15] Ctrl+0 resets to ${TermZoom.DEFAULT} pt", waitUntil(2_000) { prefs.values.fontSize == TermZoom.DEFAULT })
    if (size0 != TermZoom.DEFAULT) prefs.update { it.copy(fontSize = size0) }
    Thread.sleep(800)

    // ---- 5. (0.1.16) bell in a background tab, window focused → dot on the tab + in-app banner (no toast: Windows can
    // hide those); OSC 9 text after the 10 s throttle; a real click on the banner → that tab, dot gone
    fun at(name: String): java.awt.Point? {
        val rr = com.lulabs.consolu.desktop.ui.common.UiProbe.rects[name] ?: return null
        var p: java.awt.Point? = null
        sw { val cp = (w as javax.swing.RootPaneContainer).contentPane; val l = cp.locationOnScreen; val sc = w.graphicsConfiguration.defaultTransform.scaleX
            p = java.awt.Point(l.x + ((rr.x + rr.width / 2.0) / sc).toInt(), l.y + ((rr.y + rr.height / 2.0) / sc).toInt()) }
        return p
    }
    fun forgetProbe(vararg names: String) { for (n in names) com.lulabs.consolu.desktop.ui.common.UiProbe.rects.remove(n) }
    fun click(p: java.awt.Point) { mouse(p); press(InputEvent.BUTTON1_DOWN_MASK) }
    sw { app.connect(bed2) }
    val tab2 = engine.tabObjects.first { it.host.id == bed2.id }
    ck("[c15] second tab up", waitUntil(40_000) { tab2.state == TabState.CONNECTED && screen(tab2).isNotBlank() })
    Thread.sleep(1200)
    val n0 = DesktopNotify.count.get()
    runCmd("sleep 2; printf '\\a'; sleep 11; printf '\\033]9;c15 build done\\a'")
    Thread.sleep(300)
    sw { engine.activate(tab.id); app.snack = null }
    ck("[c16] bell in a background tab (window focused): dot + in-app banner, no toast (snack '${app.snack}')",
        waitUntil(6_000) { tab2.bellBadge && app.snack?.startsWith(tab2.title + ": ") == true && app.snackAction != null } && DesktopNotify.count.get() == n0 && !tab.bellBadge)
    shot(File(out, "83-c16-tab-bell-banner-dark.png"), 600)
    ck("[c16] OSC 9 text arrives as the banner (after the 10 s throttle)", waitUntil(16_000) { app.snack?.contains("c15 build done") == true })
    Thread.sleep(800)
    val ban = at("snack-action")   // first notice with an action in this run: the probe is fresh
    ck("[c16] banner on screen", ban != null)
    ban?.let { click(it) }
    ck("[c16] clicking the banner shows that tab and clears its dot", waitUntil(3_000) { engine.activeId == tab2.id && !tab2.bellBadge && app.snack == null })
    sw { engine.close(tab2.id); engine.activate(tab.id) }
    Thread.sleep(800)

    // ---- 5b. (0.1.16, test PC 0.1.15) bell in the ACTIVE tab while you're on Hosts: Sessions rail dot + tab dot + banner;
    // going back to Sessions (real rail click) clears them
    sw { view.focus(); app.snack = null }
    Thread.sleep(400)
    runCmd("sleep 2; printf '\\a'")
    at("rail:HOSTS")?.let { click(it) }
    ck("[c16] on Hosts", waitUntil(2_000) { app.nav == Nav.HOSTS })
    forgetProbe("rail-bell", "snack-action")
    ck("[c16] bell while on Hosts: tab dot + Sessions rail dot + banner (snack '${app.snack}')",
        waitUntil(6_000) { tab.bellBadge && com.lulabs.consolu.desktop.ui.common.UiProbe.rects["rail-bell"] != null && app.snack?.startsWith(tab.title + ": ") == true && app.snackAction != null })
    ck("[c16] banner on Hosts is on screen", waitUntil(2_000) { at("snack-action") != null })
    shot(File(out, "87-c16-bell-on-hosts-dark.png"), 500)
    at("rail:SESSIONS")?.let { click(it) }
    ck("[c16] back on Sessions (rail click): the tab's dot clears", waitUntil(3_000) { app.nav == Nav.SESSIONS && !tab.bellBadge && !engine.anyBellBadge })
    shot(File(out, "88-c16-bell-cleared-dark.png"), 500)

    // ---- 5c. window not focused (test hook) while on Hosts: Windows notification (+ taskbar flash); a click on it
    // switches to Sessions and that tab
    sw { app.nav = Nav.HOSTS; app.snack = null; engine.windowFocusedForTest = false }
    Thread.sleep(600)
    val n1 = DesktopNotify.count.get()
    sw { engine.sendToActive("printf '\\a'", true) }
    ck("[c16] bell while the window isn't focused: Windows notification, no banner (${DesktopNotify.last})",
        waitUntil(6_000) { DesktopNotify.count.get() > n1 && tab.bellBadge } && app.snack == null && engine.noticeLog.lastOrNull()?.first == com.lulabs.consolu.desktop.session.BellNotices.Channel.TOAST)
    sw { engine.windowFocusedForTest = null }
    DesktopNotify.click()
    ck("[c16] clicking the notification opens Sessions on that tab, dot cleared", waitUntil(3_000) { app.nav == Nav.SESSIONS && engine.activeId == tab.id && !tab.bellBadge })
    sw { view.focus() }
    Thread.sleep(600)

    // ---- 6. files dropped on the terminal upload to the Files panel's folder
    val s = run { var x: SftpSession? = null; sw { x = engine.files(tab); tab.panel = SidePanel.FILES }; x!! }
    waitUntil(20_000) { s.phase == SftpSession.Phase.READY }
    val home = s.home.trimEnd('/')
    try { s.fs!!.mkdir("$home/drop-c15") } catch (_: Exception) { }
    sw { s.cd("$home/drop-c15") }
    waitUntil(5_000) { s.cwd.trimEnd('/') == "$home/drop-c15" && !s.busy }
    val local = File.createTempFile("c15-", ".txt").apply { writeText("dropped on the terminal\n"); deleteOnExit() }
    var accepted = false
    sw { accepted = view.dropForTest(listOf(local)) }
    val up = waitUntil(15_000) { s.entries.any { it.name == local.name } }
    val size = try { s.fs!!.stat("$home/drop-c15/${local.name}").size } catch (_: Exception) { -1L }
    ck("[c15] drop on the terminal uploads into the Files folder (accepted $accepted, size $size)", accepted && up && size == local.length())
    sw { view.showDropOverlayForTest("$home/drop-c15") }
    shot(File(out, "84-c15-drop-overlay-dark.png"), 600)
    sw { view.showDropOverlayForTest(null) }

    // ---- 7. editor raised again → keyboard in its text: Ctrl+W closes it at once; after the Unsaved card's Cancel too
    s.fs!!.upload("edit me\n".byteInputStream(), 8, "$home/drop-c15/e15.txt", ConflictPolicy.REPLACE)
    sw { engine.openEditor(tab, "$home/drop-c15/e15.txt") }
    waitUntil(15_000) { engine.editors.open.firstOrNull()?.doc?.phase == com.lulabs.consolu.desktop.edit.EditorDoc.Phase.READY }
    Thread.sleep(1500)
    fun edWin(): java.awt.Window? { var x: java.awt.Window? = null; sw { x = java.awt.Window.getWindows().firstOrNull { it.isShowing && it is java.awt.Frame && it.title.contains("e15.txt") } }; return x }
    val ew = edWin()
    ck("[c15] editor open", ew != null)
    if (ew != null) {
        var rect = java.awt.Rectangle(); sw { rect = java.awt.Rectangle(w.locationOnScreen, w.size) }
        sw { ew.setBounds(rect.x + rect.width / 2, rect.y + 60, rect.width / 2 - 20, rect.height / 2) }
        Thread.sleep(600)
        // main window takes the keyboard (click in the terminal), then the editor is raised by opening the same file again
        mouse(java.awt.Point(rect.x + rect.width / 4, rect.y + rect.height - 80)); press(InputEvent.BUTTON1_DOWN_MASK)
        sw { engine.openEditor(tab, "$home/drop-c15/e15.txt") }
        var fw: java.awt.Window? = null
        waitUntil(3_000) { sw { fw = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusedWindow }; fw === ew }
        Thread.sleep(500)
        ck("[c15] raised editor has the keyboard (one window, focused)", fw === ew && engine.editors.open.size == 1)
        // typed text goes into the editor's text, Ctrl+W then asks (unsaved); Esc cancels and the text keeps the keyboard
        chord(KeyEvent.VK_X)
        val typed = waitUntil(2_000) { engine.editors.open.firstOrNull()?.doc?.dirty == true }
        ck("[c15] keys after the raise go into the editor text", typed)
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_W); Thread.sleep(800)
        shot(File(out, "85-c15-editor-unsaved-card-dark.png"), 300)
        chord(KeyEvent.VK_ESCAPE); Thread.sleep(800)
        val before = engine.editors.open.firstOrNull()?.doc?.text ?: ""
        chord(KeyEvent.VK_Y)
        ck("[c15] after the Unsaved card's Cancel, keys go to the text again", waitUntil(2_000) { (engine.editors.open.firstOrNull()?.doc?.text ?: "").length == before.length + 1 })
        // undo the edits so Ctrl+W closes without a card
        sw { engine.editors.open.firstOrNull()?.doc?.let { d -> d.text = "edit me\n" } }
        Thread.sleep(400)
        val clean = engine.editors.open.firstOrNull()?.doc?.dirty == false
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_W)
        ck("[c15] Ctrl+W closes the raised editor without a click (clean $clean)", waitUntil(3_000) { engine.editors.open.isEmpty() && edWin() == null })
    }
    sw { engine.editors.closeAll() }
    try { s.fs?.removeTree("$home/drop-c15") } catch (_: Exception) { }
    sw { tab.panel = SidePanel.NONE }

    // ---- Settings → Terminal: the two new switches (screenshot)
    sw { app.nav = Nav.SETTINGS }
    Thread.sleep(1200)
    run {
        var p: java.awt.Point? = null
        sw { val l = w.locationOnScreen; p = java.awt.Point(l.x + w.width / 2, l.y + w.height / 2) }
        mouse(p!!)
        repeat(3) { r.mouseWheel(5); Thread.sleep(200) }
    }
    shot(File(out, "86-c15-settings-terminal-dark.png"), 900)
    sw { app.nav = Nav.SESSIONS }
    Thread.sleep(800)
}
