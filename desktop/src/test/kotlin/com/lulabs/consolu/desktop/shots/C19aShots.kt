package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
import com.jediterm.terminal.CursorShape
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.ConsoluWindow
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.installTerminalShortcuts
import com.lulabs.consolu.desktop.session.PaneNode
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.TabRestore
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.term.AppShortcut
import com.lulabs.consolu.desktop.term.KeyChord
import com.lulabs.consolu.desktop.term.Keymap
import com.lulabs.consolu.desktop.term.TerminalPrefs
import com.lulabs.consolu.desktop.ui.common.UiProbe
import com.lulabs.consolu.desktop.ui.settings.SettingsSection
import com.lulabs.consolu.service.Prompt
import java.awt.Rectangle
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * 0.1.19 lane A ("Terminal power"), real keyboard and mouse input against the test bed:
 *  - split panes: Alt+Shift+= opens a second shell beside the first (its own SSH session, runs its own command), focus
 *    moves with Alt+Arrow (typing lands in the other pane only), Alt+Shift+- splits down, Alt+Shift+Arrow and a divider
 *    drag resize, Ctrl+Shift+Z zooms and restores, Ctrl+Shift+W closes the focused pane, `exit` closes its pane,
 *    a split survives "reopen last tabs"; negative control: Alt+Left in a tab that isn't split reaches the shell;
 *  - Settings → Keyboard: "press new keys" capture refuses a typing key, warns for a shell key, binds Ctrl+Shift+D to
 *    Duplicate tab (moved off Disconnect); then Ctrl+Shift+D duplicates and no longer disconnects;
 *  - cursor style: the user's bar survives a program's reset (`CSI 0 SP q`), a program's explicit style still wins,
 *    vim's insert / normal cursor switches and its exit reset.
 * `:desktop:c19aShots` (Xvfb + test bed, -Dconsolu.uiprobe=1). Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL.
 */
@Volatile private var cWin: java.awt.Window? = null
private val cRes = ArrayList<String>()

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/c19ashots" }).apply { mkdirs() }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-c19a").toFile()
    installSessionEngine()
    val app = AppState.create(dir)
    val raw = File(secrets, "id_ed25519").readBytes()
    val labKey = try { app.stores.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, "Lab key", "import", false).id } finally { raw.fill(0) }
    val now = System.currentTimeMillis()
    val bed = app.stores.hosts.save(Host(id = newId(), name = "lab-box", hostname = "127.0.0.1", port = 2222, username = "consolu", group = "Lab",
        auth = HostAuth.Key(labKey), createdAt = now, updatedAt = now))
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            cWin = w
            Thread {
                var code = 0
                try { drive(app, engine, bed, out) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    File(out, "checks.txt").writeText(cRes.joinToString("\n") + "\n")
                    try { Keymap.resetAll() } catch (_: Throwable) { }
                    try { engine.shutdown() } catch (_: Throwable) { }
                    dir.deleteRecursively()
                    exitProcess(if (cRes.any { it.startsWith("CHECK FAIL") }) 2 else code)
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
private fun ck(name: String, ok: Boolean) { cRes.add("CHECK ${if (ok) "PASS" else "FAIL"} $name"); println(cRes.last()) }
private fun content(w: java.awt.Window): Rectangle {
    var r: Rectangle? = null
    sw { val cp = (w as? javax.swing.RootPaneContainer)?.contentPane; r = if (cp != null && cp.isShowing) Rectangle(cp.locationOnScreen, cp.size) else w.bounds }
    return r!!
}
private fun scale(w: java.awt.Window): Double = w.graphicsConfiguration.defaultTransform.scaleX
private fun shot(w: java.awt.Window, f: File, settle: Long = 1000) {
    Thread.sleep(settle)
    val img = Robot().createMultiResolutionScreenCapture(content(w)).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
    ImageIO.write(img, "png", f)
    println("shot ${f.name} ${img.width}x${img.height}")
}
private val robot by lazy { Robot().apply { autoDelay = 15 } }
private fun at(w: java.awt.Window, name: String, fx: Double = 0.5, fy: Double = 0.5): java.awt.Point? {
    val r = UiProbe.rects[name] ?: return null
    val c = content(w); val s = scale(w)
    return java.awt.Point(c.x + ((r.x + r.width * fx) / s).toInt(), c.y + ((r.y + r.height * fy) / s).toInt())
}
private fun move(p: java.awt.Point) { robot.mouseMove(p.x, p.y); Thread.sleep(200) }
private fun click(p: java.awt.Point) { move(p); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(500) }
private fun chord(vararg ks: Int) { for (k in ks) robot.keyPress(k); for (k in ks.reversed()) robot.keyRelease(k); Thread.sleep(400) }

/** US-layout typing, shifted symbols included. */
private val SHIFTED = mapOf('~' to '`', '!' to '1', '@' to '2', '#' to '3', '$' to '4', '%' to '5', '^' to '6', '&' to '7', '*' to '8', '(' to '9',
    ')' to '0', '_' to '-', '+' to '=', '{' to '[', '}' to ']', '|' to '\\', ':' to ';', '"' to '\'', '<' to ',', '>' to '.', '?' to '/')
private fun type(s: String) {
    for (ch in s) {
        val base = SHIFTED[ch] ?: if (ch.isUpperCase()) ch.lowercaseChar() else ch
        val shift = ch in SHIFTED || ch.isUpperCase()
        val code = if (base == '\n') KeyEvent.VK_ENTER else KeyEvent.getExtendedKeyCodeForChar(base.code)
        if (shift) robot.keyPress(KeyEvent.VK_SHIFT)
        robot.keyPress(code); robot.keyRelease(code)
        if (shift) robot.keyRelease(KeyEvent.VK_SHIFT)
    }
    Thread.sleep(150)
}
private fun screenOf(tab: Tab?): String { var s = ""; tab?.terminal?.let { v -> sw { s = v.screenText() } }; return s }
private fun focusOwnerIsTerminalOf(tab: Tab?): Boolean {
    var ok = false
    sw { ok = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner === tab?.terminal?.widget?.terminalPanel }
    return ok
}
private fun owner(): String { var o = ""; sw { o = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner?.javaClass?.simpleName ?: "none" }; return o }
private fun cursorOf(tab: Tab?): CursorShape? { var c: CursorShape? = null; tab?.terminal?.let { v -> sw { c = v.cursorShapeForTest() } }; return c }
private fun rect(name: String): Rectangle? = UiProbe.rects[name]
private fun active(engine: SessionEngine): Tab? = engine.tabById(engine.activeId)
private fun live(t: Tab?) = t != null && t.state == TabState.CONNECTED && t.terminal != null

/** Runs [cmd] in the focused terminal and waits for [marker] in [tab]'s screen. */
private fun run(tab: Tab?, cmd: String, marker: String): Boolean { type(cmd + "\n"); return waitUntil(10_000) { screenOf(tab).contains(marker) } }

/** Confirms a "Close?" card if one comes up (Enter = the focused Close button). */
private fun confirmClose(engine: SessionEngine) { if (waitUntil(1_500) { engine.closeAsk != null }) { Thread.sleep(400); chord(KeyEvent.VK_ENTER); waitUntil(3_000) { engine.closeAsk == null } } }

private fun drive(app: AppState, engine: SessionEngine, bed: Host, out: File) {
    waitUntil(20_000) { cWin?.isShowing == true }
    Thread.sleep(2500)
    val w = cWin!!
    val sc = scale(w)
    val tag = "s" + (if (sc % 1.0 == 0.0) sc.toInt().toString() else sc.toString())
    sw { app.modals.clear(); app.setTheme(Theme.DARK); app.setLanguage("en"); Keymap.resetAll(); TerminalPrefs.get().update { it.copy(cursorStyle = TerminalPrefs.CURSOR_BLOCK, cursorBlink = true) } }

    // ================================================================ split panes
    lateinit var a: Tab
    sw { a = engine.openTab(bed); app.nav = Nav.SESSIONS }
    ck("[$tag] lab-box connects", waitUntil(40_000) { live(a) } && waitUntil(10_000) { screenOf(a).isNotBlank() })
    Thread.sleep(800)
    at(w, "term-pad", 0.5, 0.6)?.let { click(it) }
    ck("[$tag] the terminal has the keyboard", waitUntil(3_000) { focusOwnerIsTerminalOf(a) })
    ck("[$tag] pane A runs a command", run(a, "echo PA_$((40+2))", "PA_42"))

    // negative control: Alt+Left with one pane is the shell's (readline: back a word), the app does nothing
    type("cat -v\n"); Thread.sleep(500)
    chord(KeyEvent.VK_ALT, KeyEvent.VK_LEFT)
    type("\n")
    ck("[$tag] negative control: Alt+Left in an unsplit tab reaches the shell (cat -v shows ^[[1;3D)",
        waitUntil(5_000) { screenOf(a).contains("^[[1;3D") } && !engine.isSplit(a) && engine.activeId == a.id)
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_C)

    // Alt+Shift+= : split right
    chord(KeyEvent.VK_ALT, KeyEvent.VK_SHIFT, KeyEvent.VK_EQUALS)
    ck("[$tag] Alt+Shift+= splits the tab into 2 panes", waitUntil(3_000) { engine.panesOf(a.group).size == 2 })
    val b = engine.panesOf(a.group).firstOrNull { it.id != a.id }
    ck("[$tag] the new pane is focused and connects on its own session", b != null && engine.activeId == b.id && waitUntil(40_000) { live(b) } &&
        b.sessionId != null && b.sessionId != a.sessionId)
    ck("[$tag] one tab chip for the split tab", engine.groupIds().size == 1)
    waitUntil(10_000) { screenOf(b).isNotBlank() }
    Thread.sleep(800)
    ck("[$tag] the new pane's terminal has the keyboard", waitUntil(5_000) { focusOwnerIsTerminalOf(b) })
    ck("[$tag] pane B runs its own command", run(b, "echo PB_$((50+5))", "PB_55"))
    ck("[$tag] … and it did not land in pane A", !screenOf(a).contains("PB_55"))
    val ra = rect("pane:${a.id}"); val rb = rect("pane:${b?.id}")
    ck("[$tag] B sits right of A, same height (A=$ra B=$rb)", ra != null && rb != null && rb.x > ra.x + ra.width - 2 && kotlin.math.abs(ra.height - rb.height) <= 2)
    shot(w, File(out, "c19a-01-split-right-$tag.png"))

    // Alt+Left: focus back to A; typing goes there
    chord(KeyEvent.VK_ALT, KeyEvent.VK_LEFT)
    ck("[$tag] Alt+Left moves focus to pane A", waitUntil(3_000) { engine.activeId == a.id } && waitUntil(3_000) { focusOwnerIsTerminalOf(a) })
    ck("[$tag] typing now lands in A only", run(a, "echo BACK_$((1+1))", "BACK_2") && !screenOf(b).contains("BACK_2"))
    // Ctrl+Alt+Right also moves focus (the alternative keys)
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_ALT, KeyEvent.VK_RIGHT)
    ck("[$tag] Ctrl+Alt+Right moves focus to pane B", waitUntil(3_000) { engine.activeId == b?.id })
    chord(KeyEvent.VK_ALT, KeyEvent.VK_LEFT)
    waitUntil(3_000) { engine.activeId == a.id }

    // Alt+Shift+- : split A down
    chord(KeyEvent.VK_ALT, KeyEvent.VK_SHIFT, KeyEvent.VK_MINUS)
    ck("[$tag] Alt+Shift+- splits pane A down (3 panes)", waitUntil(3_000) { engine.panesOf(a.group).size == 3 })
    val c = engine.panesOf(a.group).firstOrNull { it.id != a.id && it.id != b?.id }
    ck("[$tag] pane C connects", waitUntil(40_000) { live(c) })
    Thread.sleep(1200)
    val ra2 = rect("pane:${a.id}"); val rc = rect("pane:${c?.id}")
    ck("[$tag] C sits below A (A=$ra2 C=$rc)", ra2 != null && rc != null && rc.y > ra2.y + ra2.height - 2 && kotlin.math.abs(rc.x - ra2.x) <= 2)
    ck("[$tag] focus is in C", engine.activeId == c?.id && waitUntil(5_000) { focusOwnerIsTerminalOf(c) })
    ck("[$tag] pane C runs a command", run(c, "echo PC_$((6*7))", "PC_42"))
    shot(w, File(out, "c19a-02-three-panes-$tag.png"))

    // Alt+Shift+Right: the root divider (A|B) moves right
    fun rootRatio() = (engine.layoutOf(a.group) as? PaneNode.Split)?.ratio ?: -1f
    val r0 = rootRatio()
    chord(KeyEvent.VK_ALT, KeyEvent.VK_SHIFT, KeyEvent.VK_RIGHT)
    ck("[$tag] Alt+Shift+Right widens the left column ($r0 → ${rootRatio()})", waitUntil(2_000) { rootRatio() > r0 + 0.04f })
    // drag the root divider left by ~20 % of the window
    Thread.sleep(800)
    val div = at(w, "pane-div:${a.group}:")
    ck("[$tag] the root divider is on screen", div != null)
    if (div != null) {
        val r1 = rootRatio()
        move(div); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
        val dx = (content(w).width * 0.2).toInt()
        for (i in 1..10) { robot.mouseMove(div.x - dx * i / 10, div.y); Thread.sleep(40) }
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(800)
        ck("[$tag] dragging the divider resizes ($r1 → ${rootRatio()})", rootRatio() < r1 - 0.1f)
        ck("[$tag] the keyboard stays in the focused pane after the drag", waitUntil(3_000) { focusOwnerIsTerminalOf(active(engine)) })
        shot(w, File(out, "c19a-03-divider-dragged-$tag.png"))
    }

    // Ctrl+Shift+Z: zoom C, then restore
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_Z)
    ck("[$tag] Ctrl+Shift+Z zooms the focused pane", waitUntil(2_000) { engine.zoomedPane(a.group) == c?.id })
    Thread.sleep(1000)
    val area = rect("pane-area"); val rz = rect("pane:${c?.id}")
    ck("[$tag] the zoomed pane fills the area (area=$area pane=$rz)", area != null && rz != null && kotlin.math.abs(area.width - rz.width) <= 2 && kotlin.math.abs(area.height - rz.height) <= 2)
    ck("[$tag] typing still goes to the zoomed pane", run(c, "echo ZM_$((3+4))", "ZM_7"))
    shot(w, File(out, "c19a-04-zoomed-$tag.png"))
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_Z)
    ck("[$tag] Ctrl+Shift+Z again restores the panes", waitUntil(2_000) { engine.zoomedPane(a.group) == null })
    Thread.sleep(800)

    // pane keys stay a text field's while it has the keyboard: rename the tab, press Ctrl+Shift+Z and Alt+Left
    run {
        val before = engine.activeId
        sw { engine.renameRequest = engine.shownPane(a.group)?.id }
        val inField = waitUntil(3_000) { com.lulabs.consolu.desktop.ui.common.TextFocus.typing() }
        ck("[$tag] the rename field has the keyboard (text session open)", inField)
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_Z)
        chord(KeyEvent.VK_ALT, KeyEvent.VK_LEFT)
        Thread.sleep(400)
        ck("[$tag] in the rename field Ctrl+Shift+Z doesn't zoom and Alt+Left doesn't move panes", engine.zoomedPane(a.group) == null && engine.activeId == before)
        chord(KeyEvent.VK_ESCAPE)
        ck("[$tag] Esc closes the field and the keyboard is back in the pane", waitUntil(3_000) { !com.lulabs.consolu.desktop.ui.common.TextFocus.typing() && focusOwnerIsTerminalOf(active(engine)) })
    }

    // splits survive "reopen last tabs"
    val saved = TabRestore.capture(engine, true)
    ck("[$tag] reopen-last-tabs records the split (${saved.tabs.map { it.split ?: if (it.joinPrev) "+" else "-" }})",
        saved.tabs.size == 3 && saved.tabs[0].split != null && saved.tabs.drop(1).all { it.joinPrev })

    // light theme look
    sw { app.setTheme(Theme.LIGHT) }
    shot(w, File(out, "c19a-05-three-panes-light-$tag.png"), 1500)
    sw { app.setTheme(Theme.DARK) }
    Thread.sleep(800)

    // Ctrl+Shift+W closes the focused pane (C) and focus goes to its neighbour (A)
    at(w, "term-pad", 0.5, 0.5)?.let { click(it) }
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_W)
    confirmClose(engine)
    ck("[$tag] Ctrl+Shift+W closes only the focused pane", waitUntil(5_000) { engine.panesOf(a.group).size == 2 && engine.tabById(c?.id) == null } && live(a) && live(b))
    val focA = waitUntil(3_000) { engine.activeId == a.id } && waitUntil(3_000) { focusOwnerIsTerminalOf(a) }
    ck("[$tag] focus goes to A after closing C (active=${if (engine.activeId == a.id) "A" else engine.activeId}, owner=${owner()}, card=${engine.closeAsk})", focA)
    shot(w, File(out, "c19a-05b-after-close-$tag.png"), 200)

    // `exit` in B closes B; the tab is plain again
    chord(KeyEvent.VK_ALT, KeyEvent.VK_RIGHT)
    waitUntil(3_000) { engine.activeId == b?.id && focusOwnerIsTerminalOf(b) }
    type("exit\n")
    ck("[$tag] exit in a pane closes the pane", waitUntil(10_000) { engine.tabById(b?.id) == null && engine.panesOf(a.group).size == 1 })
    ck("[$tag] one pane left = a plain tab again, A focused", waitUntil(3_000) { !engine.isSplit(a) && engine.activeId == a.id } && waitUntil(3_000) { focusOwnerIsTerminalOf(a) })

    // restore of the saved split: closes all, reopens 3 panes in one tab
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }
    var n = 0
    sw { n = engine.restore(saved); app.nav = Nav.SESSIONS }
    ck("[$tag] restore reopens the split as one tab of 3 panes (n=$n)",
        waitUntil(5_000) { engine.groupIds().size == 1 && engine.tabObjects.size == 3 && engine.layoutOf(engine.groupIds()[0]) != null })
    ck("[$tag] all restored panes connect", waitUntil(60_000) { engine.tabObjects.all { live(it) } })
    shot(w, File(out, "c19a-06-restored-$tag.png"), 1500)
    sw { engine.closeTabs(engine.tabObjects.map { it.id }) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }

    // ================================================================ Settings → Keyboard
    sw { app.nav = Nav.SETTINGS; app.settingsJump = SettingsSection.KEYBOARD }
    Thread.sleep(1800)
    shot(w, File(out, "c19a-07-settings-keyboard-$tag.png"), 300)
    val add = at(w, "keys-add:DUPLICATE")
    ck("[$tag] Settings → Keyboard lists Duplicate tab with an add button", add != null)
    add?.let { click(it) }
    ck("[$tag] the capture dialog opens", waitUntil(3_000) { app.modals.any { it.tag == "keycapture" } })
    Thread.sleep(600)
    type("q")
    ck("[$tag] a plain letter is refused (types text)", waitUntil(2_000) { rect("keys-cap-note:typing") != null })
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_D)
    ck("[$tag] Ctrl+D warns: it's the shell's key", waitUntil(2_000) { rect("keys-cap-note:shell") != null })
    shot(w, File(out, "c19a-08-capture-shell-warning-$tag.png"), 300)
    at(w, "keys-cap-save")?.let { click(it) }
    ck("[$tag] negative control: Save without confirming the warning does nothing", app.modals.any { it.tag == "keycapture" } && Keymap.bindings(AppShortcut.DUPLICATE).isEmpty())
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_D)
    ck("[$tag] Ctrl+Shift+D shows the conflict with Disconnect", waitUntil(2_000) { rect("keys-cap-note:conflict") != null })
    shot(w, File(out, "c19a-09-capture-conflict-$tag.png"), 300)
    at(w, "keys-cap-save")?.let { click(it) }
    val csd = KeyChord(KeyEvent.VK_D, ctrl = true, shift = true)
    ck("[$tag] saved: Duplicate tab = Ctrl+Shift+D, moved off Disconnect",
        waitUntil(2_000) { app.modals.none { it.tag == "keycapture" } } && Keymap.bindings(AppShortcut.DUPLICATE) == listOf(csd) && csd !in Keymap.bindings(AppShortcut.DISCONNECT))
    Thread.sleep(800)
    shot(w, File(out, "c19a-10-settings-rebound-$tag.png"), 300)
    sw { app.modals.clear(); if (Keymap.bindings(AppShortcut.DUPLICATE) != listOf(csd)) Keymap.set(AppShortcut.DUPLICATE, listOf(csd)) }

    // the new binding fires in a terminal, the old action doesn't
    lateinit var d: Tab
    sw { d = engine.openTab(bed); app.nav = Nav.SESSIONS }
    waitUntil(40_000) { live(d) }; waitUntil(10_000) { screenOf(d).isNotBlank() }
    Thread.sleep(800)
    at(w, "term-pad", 0.5, 0.6)?.let { click(it) }
    waitUntil(3_000) { focusOwnerIsTerminalOf(d) }
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_D)
    ck("[$tag] Ctrl+Shift+D now duplicates the tab", waitUntil(3_000) { engine.groupIds().size == 2 })
    Thread.sleep(1500)
    ck("[$tag] … and did not disconnect (no card, first tab still connected)", engine.disconnectAsk == null && d.state == TabState.CONNECTED)
    // reset to defaults: Ctrl+Shift+D is Disconnect again (a card asks first)
    sw { Keymap.resetAll() }
    waitUntil(40_000) { engine.tabObjects.all { live(it) } }
    sw { engine.activate(d.id) }
    Thread.sleep(800)
    at(w, "term-pad", 0.5, 0.6)?.let { click(it) }
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_D)
    ck("[$tag] after Reset, Ctrl+Shift+D is Disconnect again (asks)", waitUntil(3_000) { engine.disconnectAsk != null || d.state != TabState.CONNECTED })
    chord(KeyEvent.VK_ESCAPE)
    waitUntil(2_000) { engine.disconnectAsk == null }
    val dupCount = engine.groupIds().size
    ck("[$tag] … and no longer duplicates", dupCount == 2)
    sw { app.modals.clear() }

    // ================================================================ Log to file (tab menu; the dialog itself is native)
    val lt = active(engine)!!
    val logF = File(out, "c19a-session-$tag.log").apply { delete() }
    ck("[$tag] the tab menu offers Log to file…", com.lulabs.consolu.desktop.session.TabMenu.entries(engine, lt).any { it.first == "log.start" })
    UiProbe.rects.remove("tab-rec:${lt.group}")
    var started = false
    sw { started = engine.startLogTo(lt.id, logF) }
    ck("[$tag] logging starts and the tab shows the recording mark", started && waitUntil(3_000) { rect("tab-rec:${lt.group}") != null })
    ck("[$tag] the menu now offers Stop logging", com.lulabs.consolu.desktop.session.TabMenu.entries(engine, lt).any { it.first == "log.stop" })
    at(w, "term-pad", 0.5, 0.6)?.let { click(it) }
    run(lt, "printf '\\033[31mLOG_RED\\033[0m %s\\n' $((20+3))", "LOG_RED 23")
    shot(w, File(out, "c19a-11a-logging-$tag.png"), 400)
    sw { engine.stopLog(lt.id) }
    UiProbe.rects.remove("tab-rec:${lt.group}")
    val logText = logF.takeIf { it.exists() }?.readText() ?: ""
    ck("[$tag] the log has the output as plain text, colours stripped", logText.contains("LOG_RED 23") && !logText.contains("\u001b"))
    ck("[$tag] the output is its own clean line (no leftover codes around it)", logText.lines().any { it.trim() == "LOG_RED 23" })
    Thread.sleep(1200)
    ck("[$tag] after Stop the mark goes away (not drawn again)", lt.terminal?.logFile == null && rect("tab-rec:${lt.group}") == null)
    type("echo AFTER_$((9+9))\n"); waitUntil(5_000) { screenOf(lt).contains("AFTER_18") }; Thread.sleep(1200)
    ck("[$tag] nothing more is written after Stop", !(logF.readText().contains("AFTER_18")))

    // ================================================================ cursor style
    sw { TerminalPrefs.get().update { it.copy(cursorStyle = TerminalPrefs.CURSOR_BAR, cursorBlink = false) } }
    Thread.sleep(600)
    at(w, "term-pad", 0.5, 0.6)?.let { click(it) }
    waitUntil(3_000) { focusOwnerIsTerminalOf(active(engine)) }
    val t = active(engine)
    ck("[$tag] Settings bar + no blink applies to the open terminal (${cursorOf(t)})", waitUntil(3_000) { cursorOf(t) == CursorShape.STEADY_VERTICAL_BAR })
    type("printf '\\e[2 q'; echo CS_$((2+0))\n")
    ck("[$tag] a program's explicit steady block wins (${cursorOf(t)})", waitUntil(5_000) { screenOf(t).contains("CS_2") } && waitUntil(2_000) { cursorOf(t) == CursorShape.STEADY_BLOCK })
    type("printf '\\e[0 q'; echo CS_$((0+0))\n")
    ck("[$tag] the program's reset (CSI 0 SP q) goes back to the user's bar, not JediTerm's blinking block (${cursorOf(t)})",
        waitUntil(5_000) { screenOf(t).contains("CS_0") } && waitUntil(2_000) { cursorOf(t) == CursorShape.STEADY_VERTICAL_BAR })
    type("printf '\\e[1 q'; echo CS_$((1+0))\n")
    ck("[$tag] an explicit blinking block (Ps 1) is honoured, not mistaken for a reset (${cursorOf(t)})",
        waitUntil(5_000) { screenOf(t).contains("CS_1") } && waitUntil(2_000) { cursorOf(t) == CursorShape.BLINK_BLOCK })
    type("printf '\\e[ q'; clear\n")
    waitUntil(2_000) { cursorOf(t) == CursorShape.STEADY_VERTICAL_BAR }
    // vim: insert = bar (6), normal = underline (4) here so the switch is visible against the user's bar; exit resets
    type("vim -u NONE -N --cmd 'let &t_SI=\"\\e[5 q\"' --cmd 'let &t_EI=\"\\e[4 q\"' --cmd 'let &t_te.=\"\\e[0 q\"'\n")
    val inVim = waitUntil(8_000) { screenOf(t).contains("Vi IMproved") }
    ck("[$tag] vim starts on the test bed", inVim)
    if (inVim) {
        Thread.sleep(800)
        type("i")
        ck("[$tag] vim insert mode: blinking bar (${cursorOf(t)})", waitUntil(3_000) { cursorOf(t) == CursorShape.BLINK_VERTICAL_BAR })
        shot(w, File(out, "c19a-11-vim-insert-$tag.png"), 400)
        chord(KeyEvent.VK_ESCAPE)
        ck("[$tag] vim normal mode: steady underline (${cursorOf(t)})", waitUntil(3_000) { cursorOf(t) == CursorShape.STEADY_UNDERLINE })
        type(":q!\n")
        ck("[$tag] after vim quits (it resets the cursor) the user's steady bar is back (${cursorOf(t)})",
            waitUntil(3_000) { cursorOf(t) == CursorShape.STEADY_VERTICAL_BAR })
        ck("[$tag] the shell is back after vim", run(t, "echo VQ_$((4+5))", "VQ_9"))
    }
    shot(w, File(out, "c19a-12-bar-cursor-$tag.png"), 600)
    sw { TerminalPrefs.get().update { it.copy(cursorStyle = TerminalPrefs.CURSOR_BLOCK, cursorBlink = true) } }
    ck("[$tag] back to block + blink (${cursorOf(t)})", waitUntil(3_000) { cursorOf(t) == CursorShape.BLINK_BLOCK })

    // shortcut sheet shows the panes group
    sw { engine.closeTabs(engine.tabObjects.map { it.id }); app.nav = Nav.HOSTS }
    Thread.sleep(800)
    sw { com.lulabs.consolu.desktop.ui.openShortcuts(app) }
    Thread.sleep(1200)
    ck("[$tag] the shortcut sheet opens", rect("shortcuts-card") != null)
    shot(w, File(out, "c19a-13-shortcut-sheet-$tag.png"), 300)
    sw { app.modals.clear() }
}
