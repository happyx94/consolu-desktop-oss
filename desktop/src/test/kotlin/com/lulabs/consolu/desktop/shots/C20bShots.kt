package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.window.application
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.HostColor
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.ConsoluWindow
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.installTerminalShortcuts
import com.lulabs.consolu.desktop.session.Broadcast
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.term.AppShortcut
import com.lulabs.consolu.desktop.term.KeyChord
import com.lulabs.consolu.desktop.term.Keymap
import com.lulabs.consolu.desktop.ui.common.UiProbe
import com.lulabs.consolu.desktop.session.HostFocus
import com.lulabs.consolu.desktop.ui.theme.hostTint
import com.lulabs.consolu.service.Prompt
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * 0.1.20 lane B, real keyboard and mouse input against the test bed:
 *  - Type into all tabs: started from the palette (typed query + Enter), what is typed in tab A also runs in tab B, never
 *    in a disconnected tab C (and C gets no badge); the banner shows the count; a multi-line paste asks once (B runs
 *    `cat`, so the card asks although A's bash has bracketed paste) and lands in both; Esc ×2 keeps going, Esc ×3 stops; typing after a
 *    stop stays in A (negative control); the tab menu starts it again and the banner's Stop really stops; the picker
 *    leaves a tab out; a key bound in the keymap (none by default) toggles it;
 *  - per-host colour: the tab underline and the host-list icon carry the host's colour (a host without one doesn't),
 *    and picking a swatch in the host editor saves it.
 * `:desktop:c20bShots` (Xvfb + test bed, -Dconsolu.uiprobe=1). Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL.
 */
@Volatile private var cWin: java.awt.Window? = null
private val cRes = ArrayList<String>()

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/c20bshots" }).apply { mkdirs() }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-c20b").toFile()
    installSessionEngine()
    val app = AppState.create(dir)
    val raw = File(secrets, "id_ed25519").readBytes()
    val labKey = try { app.stores.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, "Lab key", "import", false).id } finally { raw.fill(0) }
    val now = System.currentTimeMillis()
    fun bed(name: String, color: HostColor?) = app.stores.hosts.save(Host(id = newId(), name = name, hostname = "127.0.0.1", port = 2222, username = "consolu",
        group = "Lab", auth = HostAuth.Key(labKey), color = color, createdAt = now, updatedAt = now))
    val hosts = listOf(bed("lab-a", HostColor.TEAL), bed("lab-b", null), bed("lab-c", null))
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            cWin = w
            Thread {
                var code = 0
                try { drive(app, engine, hosts, out) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    File(out, "checks.txt").writeText(cRes.joinToString("\n") + "\n")
                    try { Broadcast.stop(); Keymap.resetAll() } catch (_: Throwable) { }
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
private fun capture(w: java.awt.Window): BufferedImage =
    Robot().createMultiResolutionScreenCapture(content(w)).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
private fun shot(w: java.awt.Window, f: File, settle: Long = 900) {
    Thread.sleep(settle)
    val img = capture(w)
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
private fun click(p: java.awt.Point, button: Int = InputEvent.BUTTON1_DOWN_MASK) { move(p); robot.mousePress(button); robot.mouseRelease(button); Thread.sleep(500) }
private fun chord(vararg ks: Int) { for (k in ks) robot.keyPress(k); for (k in ks.reversed()) robot.keyRelease(k); Thread.sleep(400) }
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
private fun live(t: Tab?) = t != null && t.state == TabState.CONNECTED && t.terminal != null && t.shellAttached
/** Forget [names]' last bounds before an action, so [laid] only sees bounds reported after it. */
private fun forget(vararg names: String) { names.forEach { UiProbe.rects.remove(it) } }
private fun laid(name: String, ms: Long = 3_000): Rectangle? { waitUntil(ms) { UiProbe.rects[name] != null }; return UiProbe.rects[name] }
/** In the composition now ([com.lulabs.consolu.desktop.ui.common.ProbeShown]). */
private fun shown(name: String, ms: Long = 3_000): Boolean = waitUntil(ms) { name in UiProbe.shown }
private fun gone(name: String, ms: Long = 2_000): Boolean = waitUntil(ms) { name !in UiProbe.shown } && run { Thread.sleep(400); name !in UiProbe.shown }
private fun clickTerminal(w: java.awt.Window, tab: Tab) { at(w, "term-pad", 0.5, 0.6)?.let { click(it) }; waitUntil(3_000) { focusOwnerIsTerminalOf(tab) } }

/** Pixels in [r] (probe rect, window px) within [tol] per channel of [rgb]. */
private fun countNear(img: BufferedImage, w: java.awt.Window, r: Rectangle, rgb: Int, tol: Int = 28): Int {
    val k = img.width / content(w).width.toDouble() / scale(w)   // capture px per window px
    var n = 0
    val x0 = (r.x * k).toInt().coerceAtLeast(0); val y0 = (r.y * k).toInt().coerceAtLeast(0)
    val x1 = ((r.x + r.width) * k).toInt().coerceAtMost(img.width); val y1 = ((r.y + r.height) * k).toInt().coerceAtMost(img.height)
    for (y in y0 until y1) for (x in x0 until x1) {
        val p = img.getRGB(x, y)
        if (kotlin.math.abs(((p shr 16) and 255) - ((rgb shr 16) and 255)) <= tol && kotlin.math.abs(((p shr 8) and 255) - ((rgb shr 8) and 255)) <= tol &&
            kotlin.math.abs((p and 255) - (rgb and 255)) <= tol) n++
    }
    return n
}

/** Clicks the item labelled [label] of the open Swing popup menu (the tab menu). */
private fun clickMenuItem(label: String): Boolean {
    var p: java.awt.Point? = null
    waitUntil(3_000) {
        sw {
            for (win in java.awt.Window.getWindows()) if (win.isShowing) {
                fun walk(c: java.awt.Component) {
                    if (c is JMenuItem && c.text == label && c.isShowing && c.isEnabled) { val l = c.locationOnScreen; p = java.awt.Point(l.x + c.width / 2, l.y + c.height / 2) }
                    if (c is java.awt.Container) c.components.forEach { walk(it) }
                }
                walk(win)
            }
        }
        p != null
    }
    val q = p ?: return false
    click(q); return true
}

private fun drive(app: AppState, engine: SessionEngine, hosts: List<Host>, out: File) {
    waitUntil(20_000) { cWin?.isShowing == true }
    Thread.sleep(2500)
    val w = cWin!!
    val sc = scale(w)
    val tag = "s" + (if (sc % 1.0 == 0.0) sc.toInt().toString() else sc.toString())
    sw { app.modals.clear(); app.setTheme(Theme.DARK); app.setLanguage("en"); Keymap.resetAll(); Broadcast.stop() }
    val (ha, hb, hc) = hosts

    ck("[$tag] Type into all tabs has no key by default", Keymap.bindings(AppShortcut.BROADCAST).isEmpty())

    // ---- three tabs on the bed; C is then disconnected
    lateinit var c: Tab; lateinit var b: Tab; lateinit var a: Tab
    sw { c = engine.openTab(hc); b = engine.openTab(hb); a = engine.openTab(ha); app.nav = Nav.SESSIONS }
    ck("[$tag] three tabs connect", waitUntil(60_000) { live(a) && live(b) && live(c) })
    waitUntil(10_000) { screenOf(a).isNotBlank() && screenOf(b).isNotBlank() && screenOf(c).isNotBlank() }
    sw { engine.disconnect(c.id) }
    ck("[$tag] tab C is disconnected", waitUntil(5_000) { c.state == TabState.DISCONNECTED })
    sw { engine.activate(a.id) }
    Thread.sleep(1000)
    clickTerminal(w, a)
    ck("[$tag] A's terminal has the keyboard", focusOwnerIsTerminalOf(a))
    type("echo PRE_$((3+4))\n")
    ck("[$tag] negative control: before it's on, typing stays in A", waitUntil(5_000) { screenOf(a).contains("PRE_7") } && !screenOf(b).contains("PRE_7"))

    // regression (0.1.19): a space typed in the palette over a session closed it
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_P); Thread.sleep(700)
    type("new h")
    ck("[$tag] a space typed in the palette doesn't close it", waitUntil(1_000) { app.modals.any { it.tag == "palette" } } && run { Thread.sleep(500); app.modals.any { it.tag == "palette" } })
    // a click on the card's footer (no control there) keeps it open
    val pal = UiProbe.rects["palette-card"]
    ck("[$tag] the palette card is on screen", pal != null)
    if (pal != null) {
        val px = at(w, "palette-card", 0.5, 1.0)!!
        click(java.awt.Point(px.x, px.y - 8))
        ck("[$tag] a click on the palette card's footer keeps it open", app.modals.any { it.tag == "palette" })
    }
    chord(KeyEvent.VK_ESCAPE)
    ck("[$tag] Esc closes it", waitUntil(2_000) { app.modals.none { it.tag == "palette" } })
    Thread.sleep(500); clickTerminal(w, a)
    // ---- start from the palette with the keyboard
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_P)
    ck("[$tag] Ctrl+Shift+P opens the palette", waitUntil(3_000) { app.modals.any { it.tag == "palette" } })
    Thread.sleep(700)
    type("type into all")
    Thread.sleep(600)
    shot(w, File(out, "c20b-00-palette-$tag.png"), 300)
    chord(KeyEvent.VK_ENTER)
    if (!waitUntil(3_000) { Broadcast.isOn(engine) }) println("DEBUG palette open=${app.modals.map { it.tag }} A=" + screenOf(a).lines().filter { it.isNotBlank() }.takeLast(3))
    ck("[$tag] palette → Type into all tabs turns it on", waitUntil(3_000) { Broadcast.isOn(engine) })
    ck("[$tag] the banner shows", shown("bcast-banner"))
    ck("[$tag] members = A and B, not the disconnected C (${Broadcast.members(engine).map { it.title }})",
        Broadcast.members(engine).map { it.id }.toSet() == setOf(a.id, b.id))
    ck("[$tag] B's tab has the badge", shown("tab-bcast:${b.group}"))
    ck("[$tag] negative control: C's tab has no badge, nor A's (the one typed in)", "tab-bcast:${c.group}" !in UiProbe.shown && "tab-bcast:${a.group}" !in UiProbe.shown)
    ck("[$tag] the keyboard is back in A's terminal", waitUntil(3_000) { focusOwnerIsTerminalOf(a) })
    shot(w, File(out, "c20b-01-broadcast-on-$tag.png"))

    val cBefore = screenOf(c)
    val sent0 = Broadcast.relayedForTest
    type("echo BC_$((20+1))\n")
    ck("[$tag] typed in A runs in A", waitUntil(6_000) { screenOf(a).contains("BC_21") })
    ck("[$tag] … and in B", waitUntil(6_000) { screenOf(b).contains("BC_21") })
    Thread.sleep(600)
    ck("[$tag] … never in the disconnected C", !screenOf(c).contains("BC_21") && screenOf(c) == cBefore)
    ck("[$tag] one relay per key, to B only (${Broadcast.relayedForTest - sent0} relays for 15 keys)", Broadcast.relayedForTest - sent0 == "echo BC_$((20+1))\n".length)
    // arrows / Ctrl keys go along too: Up recalls the last command in both
    chord(KeyEvent.VK_UP); chord(KeyEvent.VK_ENTER)
    ck("[$tag] Up + Enter repeats it in both", waitUntil(6_000) { screenOf(a).split("BC_21").size >= 3 && screenOf(b).split("BC_21").size >= 3 })

    // ---- a multi-line paste: B runs cat (no bracketed paste there), so the card asks once, then both get it
    type("cat\n")
    Thread.sleep(800)
    sw { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection("PL_ONE\nPL_TWO\n"), null) }
    forget("paste-ok")
    var cards = 0
    val ask0 = a.terminal!!.confirmPaste!!
    a.terminal!!.confirmPaste = { r, go -> cards++; ask0(r, go) }
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_V)
    ck("[$tag] the multi-line paste card asks", laid("paste-ok") != null && cards == 1)
    shot(w, File(out, "c20b-02-paste-card-$tag.png"), 600)
    at(w, "paste-ok")?.let { click(it) }
    ck("[$tag] the paste lands in A", waitUntil(6_000) { screenOf(a).contains("PL_TWO") })
    ck("[$tag] … and in B", waitUntil(6_000) { screenOf(b).contains("PL_TWO") })
    Thread.sleep(800)
    ck("[$tag] the card asked only once ($cards)", cards == 1 && b.terminal?.lastPasteSent?.contains("PL_TWO") == true)
    a.terminal!!.confirmPaste = ask0
    ck("[$tag] … never in C", !screenOf(c).contains("PL_TWO"))
    waitUntil(3_000) { focusOwnerIsTerminalOf(a) }
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_C)
    Thread.sleep(600)
    type("clear\n"); Thread.sleep(800)

    // ---- 0.1.21: Esc twice (a vim habit) keeps going; Esc three times stops
    fun escs(n: Int) { repeat(n) { robot.keyPress(KeyEvent.VK_ESCAPE); robot.keyRelease(KeyEvent.VK_ESCAPE); Thread.sleep(150) } }
    ck("[$tag] the banner's hint says 3 presses", com.lulabs.consolu.desktop.i18n.tr("bcast.esc_hint").contains("3"))
    escs(2)
    Thread.sleep(1_200)
    ck("[$tag] negative control: Esc pressed twice keeps typing into all tabs", Broadcast.isOn(engine))
    escs(3)
    ck("[$tag] Esc pressed three times stops it", waitUntil(2_000) { !Broadcast.isOn(engine) })
    ck("[$tag] the banner is gone", gone("bcast-banner"))
    ck("[$tag] B's badge is gone", gone("tab-bcast:${b.group}"))
    // 5 Escs reached every bash (2 + 3): readline holds a pending Meta prefix; Ctrl+C clears the line, as a user would
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_C); Thread.sleep(400)
    type("echo POST_$((8+1))\n")
    ck("[$tag] negative control: after the stop, typing stays in A", waitUntil(5_000) { screenOf(a).contains("POST_9") })
    Thread.sleep(600)
    ck("[$tag] … B got nothing", !screenOf(b).contains("POST_9"))

    // ---- tab menu (right-click B) → Type into all tabs, then the banner's Stop
    at(w, "tab:${b.id}", 0.3, 0.5)?.let { click(it, InputEvent.BUTTON3_DOWN_MASK) }
    ck("[$tag] the tab menu has Type into all tabs", clickMenuItem("Type into all tabs"))
    ck("[$tag] tab menu starts it", waitUntil(3_000) { Broadcast.isOn(engine) })
    sw { engine.activate(a.id) }
    Thread.sleep(600)
    clickTerminal(w, a)
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_C); Thread.sleep(400)   // B still holds the Esc prefix from the stop
    type("echo TM_$((30+3))\n")
    ck("[$tag] typed in A reaches B again", waitUntil(6_000) { screenOf(b).contains("TM_33") })
    ck("[$tag] the banner and B's badge are back", shown("bcast-banner") && shown("tab-bcast:${b.group}"))
    Thread.sleep(500)
    ck("[$tag] the Stop button is on screen", UiProbe.rects["bcast-stop"] != null)
    at(w, "bcast-stop")?.let { click(it) }
    ck("[$tag] Stop really stops", waitUntil(2_000) { !Broadcast.isOn(engine) })
    clickTerminal(w, a)
    type("echo AFTER_$((40+4))\n")
    ck("[$tag] negative control: after Stop typing stays in A", waitUntil(5_000) { screenOf(a).contains("AFTER_44") })
    Thread.sleep(600)
    ck("[$tag] … B got nothing", !screenOf(b).contains("AFTER_44"))

    // ---- the picker: leave B out
    forget("bcast-pick-ok", "bcast-pick:${a.id}", "bcast-pick:${b.id}", "bcast-pick:${c.id}")
    sw { com.lulabs.consolu.desktop.session.openBroadcastPicker(engine) }
    ck("[$tag] the picker opens", laid("bcast-pick-ok") != null)
    ck("[$tag] it lists all three tabs, the disconnected one too", laid("bcast-pick:${a.id}") != null && laid("bcast-pick:${b.id}") != null && laid("bcast-pick:${c.id}") != null)
    shot(w, File(out, "c20b-03-picker-$tag.png"), 600)
    at(w, "bcast-pick:${b.id}", 0.1, 0.5)?.let { click(it) }
    at(w, "bcast-pick-ok")?.let { click(it) }
    ck("[$tag] picker → on with A only (${Broadcast.chosen(engine)})", waitUntil(2_000) { Broadcast.isOn(engine) && Broadcast.chosen(engine) == setOf(a.id) })
    ck("[$tag] B has no badge when left out", gone("tab-bcast:${b.group}"))
    clickTerminal(w, a)
    type("echo PK_$((5+5))\n")
    ck("[$tag] typed in A …", waitUntil(5_000) { screenOf(a).contains("PK_10") })
    Thread.sleep(600)
    ck("[$tag] … doesn't reach B, which was left out", !screenOf(b).contains("PK_10"))
    sw { Broadcast.stop() }

    // ---- a key bound in the keymap toggles it
    sw { Keymap.set(AppShortcut.BROADCAST, listOf(KeyChord(KeyEvent.VK_B, ctrl = true, alt = true))) }
    clickTerminal(w, a)
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_ALT, KeyEvent.VK_B)
    ck("[$tag] a bound key (Ctrl+Alt+B) turns it on", waitUntil(2_000) { Broadcast.isOn(engine) })
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_ALT, KeyEvent.VK_B)
    ck("[$tag] … and off", waitUntil(2_000) { !Broadcast.isOn(engine) })
    sw { Keymap.resetAll() }

    // ---- per-host colour: tab underline (A is teal and active; B has none)
    val teal = hostTint(HostColor.TEAL, true)!!.toArgb() and 0xFFFFFF
    Thread.sleep(800)
    val lineA = UiProbe.rects["tab-line:${a.group}"]; val lineB = UiProbe.rects["tab-line:${b.group}"]
    val img = capture(w)
    ck("[$tag] A's tab underline is teal ($lineA)", lineA != null && countNear(img, w, lineA, teal) >= lineA.width * lineA.height / 3)
    // B has no colour and isn't active: no underline at all, and nothing teal along its chip's bottom edge
    val chipB = UiProbe.rects["tab:${b.id}"]
    val edgeB = chipB?.let { Rectangle(it.x, it.y + it.height - (4 * sc).toInt(), it.width, (4 * sc).toInt()) }
    ck("[$tag] negative control: B (no colour) has no teal underline (${edgeB?.let { countNear(img, w, it, teal) }})", lineB == null && edgeB != null && countNear(img, w, edgeB, teal) == 0)
    shot(w, File(out, "c20b-04-tab-colour-$tag.png"), 300)

    // ---- host list icon
    forget("host-glyph:${ha.id}", "host-glyph:${hb.id}")
    sw { app.nav = Nav.HOSTS }
    val ga = laid("host-glyph:${ha.id}"); val gb = laid("host-glyph:${hb.id}")
    Thread.sleep(1000)
    val img2 = capture(w)
    ck("[$tag] lab-a's host icon is teal ($ga)", ga != null && countNear(img2, w, ga, teal) >= 6)
    ck("[$tag] negative control: lab-b's icon isn't", gb != null && countNear(img2, w, gb, teal) == 0)
    shot(w, File(out, "c20b-05-host-list-colour-$tag.png"), 300)

    // ---- host editor: pick purple for lab-b and save
    forget("host-color:purple", "host-color:none", "editor-save")
    sw { com.lulabs.consolu.desktop.ui.hosts.openHostEditor(app, hb.id, HostFocus.PORT) }
    ck("[$tag] the editor shows the swatches", laid("host-color:purple") != null && laid("host-color:none") != null)
    Thread.sleep(1000)
    // 0.1.20 merge: the editor got "Reconnect automatically" above the swatches; scroll them out from under the footer
    for (i in 0 until 12) {
        val p = UiProbe.rects["host-color:purple"]; val sv = UiProbe.rects["editor-save"]
        if (p == null || sv == null || p.y + p.height < sv.y - 8) break
        at(w, "editor-save")?.let { move(java.awt.Point(it.x - 200, it.y - 150)) }
        robot.mouseWheel(3); Thread.sleep(400)
    }
    at(w, "host-color:purple")?.let { click(it) }
    shot(w, File(out, "c20b-06-editor-swatches-$tag.png"), 500)
    at(w, "editor-save")?.let { click(it) }
    ck("[$tag] picking a swatch + Save stores it", waitUntil(3_000) { app.stores.hosts.get(hb.id)?.color == HostColor.PURPLE })
    sw { app.modals.clear() }
    val purple = hostTint(HostColor.PURPLE, true)!!.toArgb() and 0xFFFFFF
    Thread.sleep(1200)
    val gb2 = UiProbe.rects["host-glyph:${hb.id}"]
    val img3 = capture(w)
    ck("[$tag] lab-b's icon is purple now", gb2 != null && countNear(img3, w, gb2, purple) >= 6)

    // ---- light theme: A's line still teal (light palette)
    forget("tab-line:${a.group}")
    sw { app.setTheme(Theme.LIGHT); app.nav = Nav.SESSIONS; engine.activate(a.id) }
    val lineAL = laid("tab-line:${a.group}")
    Thread.sleep(1500)
    val tealL = hostTint(HostColor.TEAL, false)!!.toArgb() and 0xFFFFFF
    val img4 = capture(w)
    ck("[$tag] light: A's underline uses the light teal", lineAL != null && countNear(img4, w, lineAL, tealL) >= lineAL.width * lineAL.height / 3)
    // banner in light
    sw { Broadcast.start(engine) }
    ck("[$tag] light: banner shows", shown("bcast-banner"))
    shot(w, File(out, "c20b-07-light-banner-$tag.png"))
    sw { Broadcast.stop(); app.setTheme(Theme.DARK) }
}
