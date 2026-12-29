package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.desktop.ConsoluWindow
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.installTerminalShortcuts
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.SidePanel
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.ui.common.UiProbe
import com.lulabs.consolu.desktop.ui.keys.DotSshUi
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
 * 0.1.16 first-use walk with real mouse / keys: Hosts welcome (Import from SSH config next to Import from your phone,
 * "Found N keys … in .ssh · Keys" line) → Keys link → one-click config import → Ctrl+/ shortcut sheet (and Settings →
 * About → Show, palette → Keyboard shortcuts) → connect → Ctrl+Shift+K clears the scrollback (nothing reaches the shell)
 * → palette Duplicate tab → host editor / Files / Settings shots for the first-use audit.
 * Uses a temp HOME/.ssh made from the test-bed key (never the machine's own .ssh).
 * `:desktop:uxShots -PshotsScale=1|3` (Xvfb + test bed, -Dconsolu.uiprobe=1). Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL.
 */
@Volatile private var uxWin: java.awt.Window? = null
private val uxRes = ArrayList<String>()

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/ux-shots" }).apply { mkdirs() }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-ux").toFile()
    val home = Files.createTempDirectory("consolu-ux-home").toFile()
    val ssh = File(home, ".ssh").apply { mkdirs() }
    File(secrets, "id_ed25519").copyTo(File(ssh, "id_ed25519"))
    File(ssh, "id_ed25519").setReadable(false, false); File(ssh, "id_ed25519").setReadable(true, true)
    File(ssh, "config").writeText("Host lab\n  HostName 127.0.0.1\n  Port 2222\n  User consolu\n  IdentityFile ~/.ssh/id_ed25519\n")
    System.setProperty("consolu.sshDir", ssh.path)
    System.setProperty("user.name", "consolu")

    installSessionEngine()
    val app = AppState.create(dir)
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
    DotSshUi.enabled = true
    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            uxWin = w
            Thread {
                var code = 0
                try { drive(app, engine, out) } catch (t: Throwable) { t.printStackTrace(); ck("harness ran to the end (${t.javaClass.simpleName}: ${t.message})", false); code = 1 } finally {
                    File(out, "checks.txt").writeText(uxRes.joinToString("\n") + "\n")
                    try { engine.shutdown() } catch (_: Throwable) { }
                    dir.deleteRecursively(); home.deleteRecursively()
                    exitProcess(if (uxRes.any { it.contains("FAIL") }) 2 else code)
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
private fun ck(name: String, ok: Boolean) { synchronized(uxRes) { uxRes.add("CHECK ${if (ok) "PASS" else "FAIL"} $name") }; println("CHECK ${if (ok) "PASS" else "FAIL"} $name") }
private fun content(w: java.awt.Window): Rectangle {
    var r: Rectangle? = null
    sw { val cp = (w as? javax.swing.RootPaneContainer)?.contentPane; r = if (cp != null && cp.isShowing) Rectangle(cp.locationOnScreen, cp.size) else w.bounds }
    return r!!
}
private fun scale(w: java.awt.Window): Double = w.graphicsConfiguration.defaultTransform.scaleX
private fun shot(w: java.awt.Window, f: File, settle: Long = 1000): BufferedImage {
    Thread.sleep(settle)
    val img = Robot().createMultiResolutionScreenCapture(content(w)).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
    ImageIO.write(img, "png", f)
    println("shot ${f.name} ${img.width}x${img.height}")
    return img
}
private val robot by lazy { Robot().apply { autoDelay = 30 } }
private fun fresh(name: String, ms: Long = 4000): Rectangle? { waitUntil(ms) { UiProbe.rects[name] != null }; return UiProbe.rects[name] }
private fun at(w: java.awt.Window, r: Rectangle, fx: Double = 0.5, fy: Double = 0.5): java.awt.Point {
    val c = content(w); val s = scale(w)
    return java.awt.Point(c.x + ((r.x + r.width * fx) / s).toInt(), c.y + ((r.y + r.height * fy) / s).toInt())
}
private fun click(p: java.awt.Point) { robot.mouseMove(p.x, p.y); Thread.sleep(250); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(500) }
private fun park(w: java.awt.Window) { val c = content(w); robot.mouseMove(c.x + 30, c.y + c.height - 30); Thread.sleep(200) }
private fun chord(vararg keys: Int) { for (k in keys) robot.keyPress(k); for (k in keys.reversed()) robot.keyRelease(k); Thread.sleep(400) }
private fun typeKeys(text: String) {
    for (ch in text) {
        fun tap(k: Int, shift: Boolean) { if (shift) robot.keyPress(KeyEvent.VK_SHIFT); robot.keyPress(k); robot.keyRelease(k); if (shift) robot.keyRelease(KeyEvent.VK_SHIFT) }
        when (ch) {
            '\n' -> tap(KeyEvent.VK_ENTER, false); ' ' -> tap(KeyEvent.VK_SPACE, false)
            '_' -> tap(KeyEvent.VK_MINUS, true); '$' -> tap(KeyEvent.VK_4, true)
            '(' -> tap(KeyEvent.VK_9, true); ')' -> tap(KeyEvent.VK_0, true); '+' -> tap(KeyEvent.VK_EQUALS, true)
            else -> tap(KeyEvent.getExtendedKeyCodeForChar(ch.uppercaseChar().code), ch.isUpperCase())
        }
    }
    Thread.sleep(300)
}
private fun screenOf(tab: Tab): String { var s = ""; tab.terminal?.let { v -> sw { s = v.screenText() } }; return s }
private fun history(tab: Tab): Int { var n = -1; tab.terminal?.let { v -> sw { n = v.widget.terminalTextBuffer.historyLinesCount } }; return n }
private fun modal(app: AppState, tag: String) = app.modals.any { it.tag == tag }

private fun drive(app: AppState, engine: SessionEngine, out: File) {
    waitUntil(20_000) { uxWin?.isShowing == true }
    Thread.sleep(2500)
    val w = uxWin!!
    sw { app.setTheme(Theme.DARK); app.setLanguage("en"); app.nav = Nav.HOSTS }

    // ---- 1. first run: the welcome shows both imports side by side and what .ssh holds
    sw { DotSshUi.autoImport(app) }
    ck("auto import: id_ed25519 copied into Keys", waitUntil(10_000) { app.stores.keys.all().any { it.name == "id_ed25519" } })
    ck("welcome info = 1 key, 0 locked, 1 config host (${DotSshUi.welcome})", waitUntil(6_000) { DotSshUi.welcome == DotSshUi.WelcomeInfo(1, 0, 1) })
    val phone = fresh("welcome-import-phone"); val cfg = fresh("welcome-import-config"); val line = fresh("welcome-dotssh"); val link = fresh("welcome-keys-link")
    ck("welcome: Import from your phone + Import from SSH config + .ssh line + Keys link", phone != null && cfg != null && line != null && link != null)
    ck("welcome: the two imports sit on one row, phone first", phone != null && cfg != null && cfg.x > phone.x && kotlin.math.abs((cfg.y + cfg.height / 2) - (phone.y + phone.height / 2)) <= 4)
    val wel = fresh("hosts-welcome")
    ck("welcome: .ssh line under the imports, row centred on the column", wel != null && phone != null && cfg != null && line != null && line.y >= cfg.y + cfg.height - 1 &&
        kotlin.math.abs((phone.x + cfg.x + cfg.width) / 2 - (wel.x + wel.width / 2)) <= 6)
    park(w)
    shot(w, File(out, "u01-welcome-dark.png"), 900)
    sw { app.setTheme(Theme.LIGHT) }
    shot(w, File(out, "u01b-welcome-light.png"), 900)
    sw { app.setLanguage("zh_TW") }
    shot(w, File(out, "u01c-welcome-zh-light.png"), 900)
    val cfgZh = fresh("welcome-import-config"); val phoneZh = fresh("welcome-import-phone")
    ck("welcome zh-TW: both imports on one row", cfgZh != null && phoneZh != null && kotlin.math.abs(cfgZh.y - phoneZh.y) <= 4)
    sw { app.setLanguage("en"); app.setTheme(Theme.DARK) }
    Thread.sleep(800)

    // ---- 2. the Keys link opens Keys (real click)
    click(at(w, fresh("welcome-keys-link")!!))
    ck("Keys link → Keys screen", waitUntil(3_000) { app.nav == Nav.KEYS })
    park(w)
    shot(w, File(out, "u02-keys-after-link-dark.png"), 800)
    UiProbe.rects.remove("welcome-import-config")   // before the switch: the probe re-reports when Hosts lays out
    sw { app.nav = Nav.HOSTS }
    Thread.sleep(1000)

    // ---- 3. Import from SSH config: one click lists the hosts, one more imports them
    click(at(w, fresh("welcome-import-config")!!))
    ck("Import from SSH config → the host list card", waitUntil(6_000) { modal(app, "ssh-config-import") })
    park(w)
    shot(w, File(out, "u03-config-import-card-dark.png"), 800)
    click(at(w, fresh("ssh-config-import-go")!!))
    ck("Import → 1 host saved, card closed", waitUntil(5_000) { app.stores.hosts.all().size == 1 && !modal(app, "ssh-config-import") })
    val lab = app.stores.hosts.all().first()
    ck("imported lab = consolu@127.0.0.1:2222 with id_ed25519", lab.hostname == "127.0.0.1" && lab.port == 2222 && lab.username == "consolu" &&
        (lab.auth as? HostAuth.Key)?.keyId == app.stores.keys.all().first { it.name == "id_ed25519" }.id)
    park(w)
    shot(w, File(out, "u04-hosts-after-import-dark.png"), 900)

    UiProbe.rects.remove("hosts-no-match")
    // ---- 4. Ctrl+/ (focus in the Hosts search, not a terminal) → shortcut sheet; Esc closes
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SLASH)
    ck("Ctrl+/ on Hosts → Keyboard shortcuts", waitUntil(3_000) { modal(app, "shortcuts") })
    shot(w, File(out, "u05-shortcuts-dark.png"), 800)
    sw { app.setLanguage("zh_TW") }
    shot(w, File(out, "u05b-shortcuts-zh-dark.png"), 800)
    sw { app.setLanguage("en") }
    chord(KeyEvent.VK_ESCAPE)
    ck("Esc closes the sheet", waitUntil(2_000) { !modal(app, "shortcuts") })
    Thread.sleep(800)
    ck("Ctrl+/ typed nothing into the Hosts search (no \"No hosts match\")", UiProbe.rects["hosts-no-match"] == null)

    // ---- 5. Settings → About → Keyboard shortcuts → Show
    UiProbe.rects.remove("settings-shortcuts")
    sw { app.nav = Nav.SETTINGS }
    Thread.sleep(800)
    fresh("settings-sec:ABOUT")?.let { click(at(w, it)) }
    Thread.sleep(800)
    val show = fresh("settings-shortcuts")
    ck("Settings → About has Keyboard shortcuts", show != null)
    park(w)
    shot(w, File(out, "u06-settings-about-dark.png"), 600)
    if (show != null) click(at(w, show))
    ck("Show → the sheet", waitUntil(3_000) { modal(app, "shortcuts") })
    sw { app.modals.clear() }

    // ---- 6. connect the imported host; Ctrl+Shift+K clears the scrollback and nothing reaches the shell
    sw { app.nav = Nav.HOSTS; app.connect(lab) }
    val tab = engine.tabObjects.first { it.host.id == lab.id }
    ck("lab connected", waitUntil(40_000) { tab.state == TabState.CONNECTED && tab.shellAttached })
    waitUntil(10_000) { screenOf(tab).isNotBlank() }
    sw { engine.sendToActive("seq 1 400", true) }
    val filled = waitUntil(10_000) { history(tab) > 100 }
    ck("seq output fills the scrollback (history ${history(tab)})", filled)
    var tp: java.awt.Point? = null
    sw { tab.terminal?.widget?.terminalPanel?.let { p -> val l = p.locationOnScreen; tp = java.awt.Point(l.x + p.width / 2, l.y + p.height / 2) } }
    click(tp!!)
    ck("terminal has the keyboard", waitUntil(3_000) { var f = false; sw { f = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner === tab.terminal?.widget?.terminalPanel }; f })
    // Ctrl+/ in the terminal is the shell's (^_), not the sheet
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SLASH)
    Thread.sleep(500)
    ck("Ctrl+/ in the terminal doesn't open the sheet", !modal(app, "shortcuts"))
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_C)   // whatever Ctrl+/ typed: fresh prompt
    Thread.sleep(500)
    typeKeys("echo KEEPME")
    chord(KeyEvent.VK_LEFT); chord(KeyEvent.VK_LEFT)
    shot(w, File(out, "u07-before-clear-dark.png"), 500)
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_K)
    val cleared = waitUntil(3_000) { history(tab) == 0 }
    ck("Ctrl+Shift+K → scrollback cleared (history ${history(tab)})", cleared)
    chord(KeyEvent.VK_ENTER)
    // a ^K reaching readline would have cut "ME" (cursor two to the left): the echo must print KEEPME
    ck("no ^K reached the shell (echo printed KEEPME)", waitUntil(5_000) { screenOf(tab).lines().any { it.trim() == "KEEPME" } })
    ck("kept prompt line not overwritten after the clear (top line: ${screenOf(tab).lines().firstOrNull()})", screenOf(tab).lines().firstOrNull()?.contains("echo KEEPME") == true)
    shot(w, File(out, "u08-after-clear-dark.png"), 600)

    // ---- 7. palette from the terminal: Ctrl+Shift+P → "keyboard" → Enter opens the sheet
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_P)
    ck("Ctrl+Shift+P in the terminal → palette", waitUntil(3_000) { modal(app, "palette") })
    Thread.sleep(500)
    typeKeys("keyboard")
    shot(w, File(out, "u09-palette-shortcuts-dark.png"), 500)
    chord(KeyEvent.VK_ENTER)
    ck("palette Keyboard shortcuts → the sheet", waitUntil(3_000) { modal(app, "shortcuts") && !modal(app, "palette") })
    sw { app.modals.clear() }
    Thread.sleep(400)

    // ---- 8. palette Duplicate tab → a second live session on the same host
    sw { com.lulabs.consolu.desktop.ui.openPalette(app, "duplicate") }
    Thread.sleep(900)
    chord(KeyEvent.VK_ENTER)
    ck("palette Duplicate tab → 2 tabs", waitUntil(4_000) { engine.tabObjects.size == 2 })
    val dup = engine.tabObjects.firstOrNull { it !== tab }
    ck("duplicate connects", dup != null && waitUntil(40_000) { dup.state == TabState.CONNECTED && dup.shellAttached })
    shot(w, File(out, "u10-duplicate-tab-dark.png"), 900)

    // ---- 9. audit walk: host editor, Files panel, Settings terminal (dark, at this scale)
    sw { com.lulabs.consolu.desktop.ui.hosts.openHostEditor(app, null) }
    Thread.sleep(1200)
    park(w)
    shot(w, File(out, "u11-add-host-editor-dark.png"), 600)
    sw { app.modals.clear(); engine.activate(tab.id); engine.toggleFiles() }
    waitUntil(8_000) { tab.panel == SidePanel.FILES }
    Thread.sleep(1500)
    park(w)
    shot(w, File(out, "u12-files-panel-dark.png"), 900)
    sw { engine.toggleFiles(); app.nav = Nav.SETTINGS }
    Thread.sleep(800)
    fresh("settings-sec:TERMINAL")?.let { click(at(w, it)) }
    park(w)
    shot(w, File(out, "u13-settings-terminal-dark.png"), 900)
    sw { app.nav = Nav.SESSIONS }
}
