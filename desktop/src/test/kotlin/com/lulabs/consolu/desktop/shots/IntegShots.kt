package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.core.sftp.ConflictPolicy
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.ConsoluWindow
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.app.dev.DevTools
import com.lulabs.consolu.desktop.edit.EditorDoc
import com.lulabs.consolu.desktop.installTerminalShortcuts
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.SidePanel
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.sftp.SftpSession
import com.lulabs.consolu.desktop.term.TerminalPrefs
import com.lulabs.consolu.desktop.ui.openPalette
import com.lulabs.consolu.desktop.ui.snippets.runSnippet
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
 * Merged-app harness (build host + Xvfb + test bed only): the real main window (shell + engine) on a temp data dir
 * seeded with demo hosts and a bed host. Drives real key presses (Robot) to check the shortcut policy and the
 * snippet → terminal path, then walks the screens in dark / light × EN / zh-TW and writes PNGs to args[0].
 * Prints `CHECK PASS|FAIL <name>` lines. Run under `xvfb-run -s "-screen 0 4200x2800x24"` with `:desktop:integShots`.
 */
@Volatile private var mainWindow: java.awt.Window? = null
private val results = ArrayList<String>()
/** "checks" (real key presses; run without a compositor), "shots" (screenshots; run with one), or "all". */
private var mode = "all"

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/integ-shots" }).apply { mkdirs() }
    val langs = args.getOrElse(1) { "en,zh_TW" }.split(',')
    mode = args.getOrElse(2) { "all" }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-integ").toFile()
    installSessionEngine()
    val app = AppState.create(dir)
    DevTools.seed(app.stores)
    val raw = File(secrets, "id_ed25519").readBytes()
    val keyId = try { app.stores.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, "Lab key", "import", false).id } finally { raw.fill(0) }
    val now = System.currentTimeMillis()
    val bed = app.stores.hosts.save(Host(id = newId(), name = "lab-box", hostname = "127.0.0.1", port = 2222, username = "consolu", group = "Lab",
        auth = HostAuth.Key(keyId), forwards = listOf(ForwardSpec(newId(), ForwardKind.LOCAL, 18080, "consolu-testbed-echo", 8080, "Echo web", autoStart = true)),
        createdAt = now, updatedAt = now))
    val bed2 = app.stores.hosts.save(Host(id = newId(), name = "lab-box-2", hostname = "127.0.0.1", port = 2222, username = "consolu", group = "Lab",
        auth = HostAuth.Key(keyId), createdAt = now, updatedAt = now))
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }

    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            mainWindow = w
            Thread {
                var code = 0
                try { drive(app, engine, bed, bed2, out, langs) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    File(out, "checks.txt").writeText(results.joinToString("\n") + "\n")
                    try { engine.shutdown() } catch (_: Throwable) { }
                    dir.deleteRecursively()
                    exitProcess(if (results.any { it.contains("FAIL") }) 2 else code)
                }
            }.apply { isDaemon = true }.start()
        }
    }
}

private fun ui(block: () -> Unit) = SwingUtilities.invokeAndWait(block)
private fun waitFor(ms: Long, cond: () -> Boolean): Boolean {
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(100) }
    return cond()
}
private fun check(name: String, ok: Boolean) { results.add("CHECK ${if (ok) "PASS" else "FAIL"} $name"); println(results.last()) }

private fun contentRect(w: java.awt.Window): Rectangle {
    var r: Rectangle? = null
    ui {
        val cp = (w as? javax.swing.RootPaneContainer)?.contentPane
        r = if (cp != null && cp.isShowing) Rectangle(cp.locationOnScreen, cp.size) else w.bounds
    }
    return r!!
}

private fun capture(w: java.awt.Window, file: File, settle: Long = 1200) {
    Thread.sleep(settle)
    val r = contentRect(w)
    val img = Robot().createMultiResolutionScreenCapture(r).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
    ImageIO.write(img, "png", file)
    println("shot ${file.name} ${img.width}x${img.height}")
}

private val robot by lazy { Robot().apply { autoDelay = 40 } }
private fun press(vararg keys: Int) {
    for (k in keys) robot.keyPress(k)
    for (k in keys.reversed()) robot.keyRelease(k)
    Thread.sleep(500)
}
private fun type(text: String) {
    for (ch in text) {
        val shift = ch.isUpperCase() || ch in "_|\"&*()+:<>?~"
        val code = when (ch) {
            ' ' -> KeyEvent.VK_SPACE; '_' -> KeyEvent.VK_MINUS; '-' -> KeyEvent.VK_MINUS; '$' -> KeyEvent.VK_4
            '(' -> KeyEvent.VK_9; ')' -> KeyEvent.VK_0; '*' -> KeyEvent.VK_8; '+' -> KeyEvent.VK_EQUALS; '=' -> KeyEvent.VK_EQUALS
            else -> KeyEvent.getExtendedKeyCodeForChar(ch.code)
        }
        if (shift || ch == '$') robot.keyPress(KeyEvent.VK_SHIFT)
        robot.keyPress(code); robot.keyRelease(code)
        if (shift || ch == '$') robot.keyRelease(KeyEvent.VK_SHIFT)
    }
    Thread.sleep(300)
}

/** Clicks into the terminal (gives it the keyboard focus). */
private fun clickTerminal(tab: Tab) {
    var p: java.awt.Point? = null
    ui { val c = tab.terminal?.widget?.terminalPanel; if (c != null && c.isShowing) p = c.locationOnScreen.also { it.translate(c.width / 2, c.height / 2) } }
    val pt = p ?: return
    robot.mouseMove(pt.x, pt.y); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
    Thread.sleep(600)
}

private fun screen(tab: Tab): String { var s = ""; ui { s = tab.terminal?.screenText() ?: "" }; return s }
private fun termFocused(): Boolean { var f = false; ui { f = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner is com.jediterm.terminal.ui.TerminalPanel }; return f }

private fun drive(app: AppState, engine: SessionEngine, bed: Host, bed2: Host, out: File, langs: List<String>) {
    waitFor(20_000) { mainWindow?.isShowing == true }
    Thread.sleep(2500)
    val w = mainWindow!!
    ui { app.setTheme(Theme.DARK); app.setLanguage("en"); app.nav = Nav.HOSTS }

    // ---------------------------------------------------------------- functional checks (real keys)
    ui { app.connect(bed) }
    val tab = engine.tabObjects.first { it.host.id == bed.id }
    check("hosts connect opens a real tab (CONNECTED)", waitFor(40_000) { tab.state == TabState.CONNECTED && tab.terminal != null && tab.connector != null })
    check("nav switched to Sessions", app.nav == Nav.SESSIONS)
    Thread.sleep(1500)
    if (mode != "shots") keyChecks(app, engine, tab, bed2, w, out)
    if (mode == "checks") { endChecks(app, engine, tab, w, out, shots = false); return }

    // ---------------------------------------------------------------- demo content for the shots
    val s = run { var x: SftpSession? = null; ui { x = engine.files(tab) }; x!! }
    waitFor(20_000) { s.phase == SftpSession.Phase.READY }
    val home = s.home.trimEnd('/')
    val conf = "server {\n    listen 8080;\n    server_name example.internal;\n    # 中文註解：寬字元測試\n    location / {\n        proxy_pass http://127.0.0.1:3000;\n    }\n}\n"
    try { s.fs!!.mkdir("$home/shots-demo") } catch (_: Exception) { }
    s.fs!!.upload(conf.toByteArray().inputStream(), conf.toByteArray().size.toLong(), "$home/shots-demo/site.conf", ConflictPolicy.REPLACE)
    s.fs!!.upload("{\"name\": \"consolu\", \"debug\": false}\n".byteInputStream(), 36, "$home/shots-demo/app.json", ConflictPolicy.REPLACE)
    engine.sendToActive("clear; ls -la --color=always ~ | head -12; printf '\\e[38;2;255;120;40mtruecolor\\e[0m  中文寬字元 測試 ✓ 繁體中文  https://getconsolu.example/docs\\n'", true)
    Thread.sleep(2000)

    val combos = listOf(Theme.DARK to "en", Theme.LIGHT to "en") + langs.filter { it != "en" }.flatMap { l -> listOf(Theme.DARK to l, Theme.LIGHT to l) }
    for ((theme, lang) in combos) {
        val tag = "${if (theme == Theme.DARK) "dark" else "light"}-${if (lang == "en") "en" else "zh"}"
        ui { app.modals.clear(); app.setTheme(theme); app.setLanguage(lang); app.nav = Nav.HOSTS; tab.panel = SidePanel.NONE }
        capture(w, File(out, "01-hosts-$tag.png"), 1500)
        ui { app.nav = Nav.SESSIONS }
        capture(w, File(out, "02-terminal-$tag.png"), 1500)
        if (theme == Theme.LIGHT && lang == "en") {
            var bgOk = false
            ui { bgOk = tab.terminal!!.widget.terminalPanel.background.rgb and 0xFFFFFF == 0xFAFBFC }
            check("light theme recolours the JediTerm terminal", bgOk)
        }
        ui { openPalette(app) }
        capture(w, File(out, "03-palette-over-terminal-$tag.png"), 1200)
        ui { app.modals.clear(); tab.panel = SidePanel.FILES; s.cd("$home/shots-demo") }
        capture(w, File(out, "04-files-$tag.png"), 1800)
        ui { tab.panel = SidePanel.FORWARDS }
        capture(w, File(out, "05-forwards-$tag.png"), 1800)
        if (lang == "en") {
            ui { tab.panel = SidePanel.FILES; engine.openEditor(tab, "$home/shots-demo/site.conf") }
            waitFor(15_000) { engine.editors.open.firstOrNull()?.doc?.phase == EditorDoc.Phase.READY }
            Thread.sleep(1200)
            val ew = java.awt.Window.getWindows().first { it.isShowing && it is java.awt.Frame && it.title.contains("site.conf") }
            ui { ew.setLocation(48, 48) }
            capture(ew, File(out, "06-editor-$tag.png"), 1200)
            ui { engine.editors.closeAll() }
        }
        ui { tab.panel = SidePanel.NONE; app.nav = Nav.SETTINGS }
        capture(w, File(out, "07-settings-$tag.png"), 1500)
    }
    ui { app.setTheme(Theme.DARK); app.setLanguage("en"); app.nav = Nav.SESSIONS }
    try { s.fs?.removeTree("$home/shots-demo") } catch (_: Exception) { }
    // palette + toast over the terminal (dark EN)
    ui { tab.panel = SidePanel.NONE; openPalette(app) }
    capture(w, File(out, "10-palette-over-terminal-dark-en.png"), 1500)
    ui { app.modals.clear(); app.toast("Copied 3 lines") }
    capture(w, File(out, "11-toast-over-terminal-dark-en.png"), 1000)
    endChecks(app, engine, tab, w, out, shots = true)
}

private fun endChecks(app: AppState, engine: SessionEngine, tab: Tab, w: java.awt.Window, out: File, shots: Boolean) {
    ui { engine.disconnect(tab.id) }
    check("Disconnect keeps the tab (Reconnect)", waitFor(8_000) { tab.state == TabState.DISCONNECTED } && engine.tabObjects.contains(tab))
    if (shots) capture(w, File(out, "08-disconnected-dark-en.png"), 1500)
    ui { engine.reconnect(tab.id) }
    check("Reconnect from the kept tab", waitFor(40_000) { tab.state == TabState.CONNECTED })
    ui { engine.close(tab.id) }
    check("closing the last tab returns to Hosts", waitFor(3_000) { app.nav == Nav.HOSTS })
    check("rail Sessions entry gone with no tabs", engine.tabObjects.isEmpty())
}

private fun keyChecks(app: AppState, engine: SessionEngine, tab: Tab, bed2: Host, w: java.awt.Window, out: File) {
    clickTerminal(tab)
    check("terminal has keyboard focus after click", termFocused())
    type("echo KEYS_\$((6*7))\n")
    check("typed command reaches the shell", waitFor(8_000) { screen(tab).contains("KEYS_42") })

    // plain Ctrl+W in the terminal = shell (bash unix-word-rubout), not close tab
    type("echo AAA BBB")
    press(KeyEvent.VK_CONTROL, KeyEvent.VK_W)
    type("CCC\n")
    check("plain Ctrl+W goes to the shell (tab kept, word deleted)", waitFor(8_000) { screen(tab).lines().any { it.trim() == "AAA CCC" } } && engine.tabObjects.size == 1)
    // plain Ctrl+T = shell (transpose), no palette
    press(KeyEvent.VK_CONTROL, KeyEvent.VK_T)
    check("plain Ctrl+T in terminal opens no palette", app.modals.isEmpty())
    press(KeyEvent.VK_CONTROL, KeyEvent.VK_C)

    press(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_P)
    check("Ctrl+Shift+P in terminal opens the palette", waitFor(3_000) { app.modals.any { it.tag == "palette" } })
    press(KeyEvent.VK_ESCAPE)
    check("Esc closes the palette window", waitFor(3_000) { app.modals.isEmpty() })
    check("keyboard focus returns to the terminal after the palette", waitFor(3_000) { termFocused() })

    clickTerminal(tab)
    press(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_T)
    check("Ctrl+Shift+T in terminal opens the host palette", waitFor(3_000) { app.modals.any { it.tag == "palette" } })
    type("lab-box-2"); press(KeyEvent.VK_ENTER)
    val tab2 = run { var t: Tab? = null; waitFor(5_000) { t = engine.tabObjects.firstOrNull { it.host.id == bed2.id }; t != null }; t }
    check("palette Enter opens a second tab", tab2 != null && waitFor(40_000) { tab2.state == TabState.CONNECTED })
    check("second tab is active", engine.activeId == tab2?.id)
    Thread.sleep(1200)
    tab2?.let { clickTerminal(it) }
    press(KeyEvent.VK_CONTROL, KeyEvent.VK_TAB)
    check("Ctrl+Tab in terminal → next tab", waitFor(2_000) { engine.activeId == tab.id })
    clickTerminal(tab)
    press(KeyEvent.VK_CONTROL, KeyEvent.VK_PAGE_DOWN)
    check("Ctrl+PgDn in terminal → next tab", waitFor(2_000) { engine.activeId == tab2?.id })
    tab2?.let { clickTerminal(it) }
    press(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_TAB)
    check("Ctrl+Shift+Tab in terminal → previous tab", waitFor(2_000) { engine.activeId == tab.id })
    clickTerminal(tab)
    press(KeyEvent.VK_CONTROL, KeyEvent.VK_PAGE_UP)
    check("Ctrl+PgUp in terminal → previous tab", waitFor(2_000) { engine.activeId == tab2?.id })
    // outside the terminal (Hosts screen focused): Ctrl+Tab cycles and shows Sessions
    ui { app.nav = Nav.HOSTS }
    Thread.sleep(800)
    run { val r = contentRect(w); robot.mouseMove(r.x + r.width / 2, r.y + r.height - 40); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(500) }
    val activeBefore = engine.activeId
    press(KeyEvent.VK_CONTROL, KeyEvent.VK_TAB)
    check("Ctrl+Tab outside the terminal → next tab + Sessions view", waitFor(2_000) { engine.activeId != activeBefore && app.nav == Nav.SESSIONS })
    if (engine.activeId != tab2?.id) ui { tab2?.let { engine.activate(it.id) } }
    Thread.sleep(800)
    tab2?.let { clickTerminal(it) }
    press(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_W)
    check("Ctrl+Shift+W in terminal closes the active tab", waitFor(3_000) { engine.tabObjects.size == 1 && engine.activeId == tab.id })

    // snippet Run → active terminal
    val snip = app.stores.snippets.all().first { it.body == "df -h" }
    ui { app.nav = Nav.SNIPPETS }
    Thread.sleep(800)
    ui { runSnippet(app, snip, true) }
    check("snippet Run reaches the terminal (df -h output)", waitFor(8_000) { screen(tab).contains("Filesystem") })
    check("snippet Run shows the Sessions view", app.nav == Nav.SESSIONS)
    // toast while the terminal is focused
    clickTerminal(tab)
    ui { app.toast("Copied 3 lines") }
    Thread.sleep(1200)
    check("terminal keeps focus while the toast shows", termFocused())
    type("echo AFTER_TOAST\n")
    check("typing still reaches the shell with the toast up", waitFor(6_000) { screen(tab).contains("AFTER_TOAST") })

    // Settings → TerminalPrefs live
    val tp = TerminalPrefs.get()
    val before = tp.values
    fun cols(): Int { var c = 0; ui { c = tab.terminal!!.widget.terminalPanel.terminalSizeFromComponent?.columns ?: 0 }; return c }
    val cols0 = cols()
    ui { tp.update { it.copy(fontSize = before.fontSize + 6, copyOnSelect = true) } }
    Thread.sleep(1000)
    val cols1 = cols()
    check("terminal font follows TerminalPrefs live (cols $cols0 → $cols1)", cols1 in 1 until cols0)
    ui { tp.update { before } }
    Thread.sleep(800)
    check("terminal_prefs.properties written in the data dir", File(app.dir, "terminal_prefs.properties").isFile)

}
