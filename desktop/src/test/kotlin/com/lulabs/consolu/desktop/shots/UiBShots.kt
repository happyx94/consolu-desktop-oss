package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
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
import com.lulabs.consolu.desktop.app.dev.DevTools
import com.lulabs.consolu.desktop.edit.EditorDoc
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.i18n.trn
import com.lulabs.consolu.desktop.installTerminalShortcuts
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.SidePanel
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.sftp.SftpSession
import com.lulabs.consolu.desktop.ui.common.UiProbe
import com.lulabs.consolu.desktop.ui.common.confirm
import com.lulabs.consolu.desktop.ui.snippets.openSnippetEditor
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
 * UI lane B screen checks + screenshots (build host + Xvfb + test bed only; run with :desktop:uiBShots, -Dconsolu.uiprobe=1).
 * Real mouse input (Robot) aimed with [UiProbe] bounds: host row click / double-click / Enter / hover Connect,
 * Settings wheel scrolling, the file ⋮ menu staying inside the window. Then screenshots in dark / light.
 * Prints `CHECK PASS|FAIL <name>`; exit 2 on any FAIL.
 */
@Volatile private var win: java.awt.Window? = null
private val res = ArrayList<String>()

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/uib-shots" }).apply { mkdirs() }
    val mode = args.getOrElse(1) { "all" }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-uib").toFile()
    installSessionEngine()
    val app = AppState.create(dir)
    if (mode == "empty") {
        app.startEngine()
        application(exitProcessOnExit = false) {
            ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
                win = w
                Thread {
                    try {
                        waitUntil(20_000) { w.isShowing }; Thread.sleep(2500)
                        for (th in listOf(Theme.DARK, Theme.LIGHT)) {
                            val tag = if (th == Theme.DARK) "dark" else "light"
                            sw { app.setTheme(th); app.setLanguage("en"); app.nav = Nav.HOSTS }
                            shot(w, File(out, "01-hosts-empty-$tag.png"))
                        }
                        sw { app.setTheme(Theme.DARK); app.setLanguage("zh_TW"); app.nav = Nav.HOSTS }
                        shot(w, File(out, "01-hosts-empty-dark-zh.png"))
                        sw { app.setLanguage("en") }
                    } finally { dir.deleteRecursively(); exitProcess(0) }
                }.apply { isDaemon = true }.start()
            }
        }
        return
    }
    DevTools.seed(app.stores)
    val raw = File(secrets, "id_ed25519").readBytes()
    val keyId = try { app.stores.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, "Lab key", "import", false).id } finally { raw.fill(0) }
    val now = System.currentTimeMillis()
    val bed = app.stores.hosts.save(Host(id = newId(), name = "lab-box", hostname = "127.0.0.1", port = 2222, username = "consolu", group = "Lab",
        auth = HostAuth.Key(keyId), createdAt = now, updatedAt = now))
    val bed2 = app.stores.hosts.save(Host(id = newId(), name = "lab-box-2", hostname = "127.0.0.1", port = 2222, username = "consolu", group = "Lab",
        auth = HostAuth.Key(keyId), createdAt = now, updatedAt = now))
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            win = w
            Thread {
                var code = 0
                try { drive(app, engine, bed, bed2, out, mode) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    File(out, "checks.txt").writeText(res.joinToString("\n") + "\n")
                    try { engine.shutdown() } catch (_: Throwable) { }
                    dir.deleteRecursively()
                    exitProcess(if (res.any { it.contains("FAIL") }) 2 else code)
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
private fun ck(name: String, ok: Boolean) { res.add("CHECK ${if (ok) "PASS" else "FAIL"} $name"); println(res.last()) }

private fun content(w: java.awt.Window): Rectangle {
    var r: Rectangle? = null
    sw { val cp = (w as? javax.swing.RootPaneContainer)?.contentPane; r = if (cp != null && cp.isShowing) Rectangle(cp.locationOnScreen, cp.size) else w.bounds }
    return r!!
}
private fun scale(w: java.awt.Window): Double = w.graphicsConfiguration.defaultTransform.scaleX

private fun shot(w: java.awt.Window, f: File, settle: Long = 1300) {
    Thread.sleep(settle)
    val img = Robot().createMultiResolutionScreenCapture(content(w)).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
    ImageIO.write(img, "png", f)
    println("shot ${f.name} ${img.width}x${img.height}")
}

private val robot by lazy { Robot().apply { autoDelay = 30 } }

/** Screen point (AWT user space) of the centre of probe [name]; null if it isn't on screen. */
private fun at(w: java.awt.Window, name: String, fx: Double = 0.5, fy: Double = 0.5): java.awt.Point? {
    val r = UiProbe.rects[name] ?: return null
    val c = content(w); val s = scale(w)
    return java.awt.Point(c.x + ((r.x + r.width * fx) / s).toInt(), c.y + ((r.y + r.height * fy) / s).toInt())
}
private fun move(p: java.awt.Point) { robot.mouseMove(p.x, p.y); Thread.sleep(250) }
private fun click(p: java.awt.Point, n: Int = 1) {
    move(p)
    repeat(n) { robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); if (n > 1) Thread.sleep(60) }
    Thread.sleep(500)
}
private fun key(vararg k: Int) { for (x in k) robot.keyPress(x); for (x in k.reversed()) robot.keyRelease(x); Thread.sleep(500) }

private fun closeAll(engine: SessionEngine, app: AppState) {
    sw { for (t in engine.tabObjects.toList()) engine.close(t.id) }
    waitUntil(5_000) { engine.tabObjects.isEmpty() }
    sw { app.nav = Nav.HOSTS }
    Thread.sleep(800)
}

private fun drive(app: AppState, engine: SessionEngine, bed: Host, bed2: Host, out: File, mode: String) {
    waitUntil(20_000) { win?.isShowing == true }
    Thread.sleep(2500)
    val w = win!!
    sw { app.setTheme(Theme.DARK); app.setLanguage("en"); app.nav = Nav.HOSTS }
    Thread.sleep(1500)

    if (mode != "shots") {
        // ---- 1. host rows: click selects, double-click / Enter / hover Connect connect
        val row = "host:lab-box-2"
        ck("host row on screen", waitUntil(5_000) { UiProbe.rects[row] != null })
        val p = at(w, row, fx = 0.3)!!
        click(p)
        ck("single click on a host row doesn't connect", engine.tabObjects.isEmpty() && app.nav == Nav.HOSTS)
        ck("hover shows the Connect button", waitUntil(2_000) { UiProbe.rects["host-connect:lab-box-2"] != null })
        shot(w, File(out, "check-host-hover.png"), 400)
        click(p, n = 2)
        ck("double-click on a host row connects", waitUntil(5_000) { engine.tabObjects.any { it.host.id == bed2.id } } && app.nav == Nav.SESSIONS)
        closeAll(engine, app)
        val p1 = at(w, "host:lab-box", fx = 0.3)!!
        click(p1)
        key(KeyEvent.VK_ENTER)
        ck("Enter on the clicked host row connects", waitUntil(5_000) { engine.tabObjects.any { it.host.id == bed.id } })
        closeAll(engine, app)
        UiProbe.rects.remove("host-connect:lab-box")
        move(at(w, "host:lab-box", fx = 0.3)!!)
        val cb = run { waitUntil(2_000) { UiProbe.rects["host-connect:lab-box"] != null }; at(w, "host-connect:lab-box") }
        if (cb != null) click(cb)
        ck("hover Connect button connects", cb != null && waitUntil(5_000) { engine.tabObjects.any { it.host.id == bed.id } })
        closeAll(engine, app)

        // ---- 5. Settings scrolls with the wheel, About reachable
        sw { app.nav = Nav.SETTINGS }
        Thread.sleep(1500)
        val y0 = UiProbe.rects["settings-about"]?.y ?: -1
        move(at(w, "settings-scroll", fx = 0.6, fy = 0.5)!!)
        repeat(6) { robot.mouseWheel(3); Thread.sleep(120) }
        Thread.sleep(800)
        val y1 = UiProbe.rects["settings-about"]?.y ?: -1
        ck("mouse wheel scrolls Settings (About y $y0 → $y1)", y1 in 0 until y0)
        repeat(40) { robot.mouseWheel(5); Thread.sleep(40) }
        Thread.sleep(800)
        val about = UiProbe.rects["settings-about"]; val box = UiProbe.rects["settings-scroll"]
        ck("About card fully reachable at the end ($about in $box)", about != null && box != null && about.y + about.height <= box.y + box.height)
        shot(w, File(out, "check-settings-bottom.png"), 300)

        // ---- 4. file ⋮ menu stays inside the window
        sw { app.nav = Nav.HOSTS; app.connect(bed) }
        val tab = engine.tabObjects.first { it.host.id == bed.id }
        waitUntil(40_000) { tab.state == TabState.CONNECTED }
        val s = run { var x: SftpSession? = null; sw { x = engine.files(tab); tab.panel = SidePanel.FILES }; x!! }
        waitUntil(20_000) { s.phase == SftpSession.Phase.READY }
        val home = s.home.trimEnd('/')
        try { s.fs!!.mkdir("$home/uib-demo") } catch (_: Exception) { }
        s.fs!!.upload("echo hi\n".byteInputStream(), 8, "$home/uib-demo/colors.sh", ConflictPolicy.REPLACE)
        sw { s.cd("$home/uib-demo") }
        waitUntil(10_000) { UiProbe.rects["file-menu:colors.sh"] != null }
        Thread.sleep(800)
        UiProbe.rects.remove("menu")
        at(w, "file-menu:colors.sh")?.let { click(it) }
        val m = run { waitUntil(3_000) { UiProbe.rects["menu"] != null }; UiProbe.rects["menu"] }
        val c = content(w); val sc = scale(w)
        val cw = (c.width * sc).toInt(); val chh = (c.height * sc).toInt()
        ck("file ⋮ menu opens inside the window ($m in ${cw}x$chh)", m != null && m.x >= 0 && m.y >= 0 && m.x + m.width <= cw && m.y + m.height <= chh)
        shot(w, File(out, "check-file-menu.png"), 400)
        key(KeyEvent.VK_ESCAPE)
        try { s.fs?.removeTree("$home/uib-demo") } catch (_: Exception) { }
        closeAll(engine, app)
        if (mode == "checks") return
    }

    // ---- screenshots
    sw { app.connect(bed) }
    val tab = engine.tabObjects.first { it.host.id == bed.id }
    waitUntil(40_000) { tab.state == TabState.CONNECTED }
    val s = run { var x: SftpSession? = null; sw { x = engine.files(tab) }; x!! }
    waitUntil(20_000) { s.phase == SftpSession.Phase.READY }
    val home = s.home.trimEnd('/')
    val conf = "server {\n    listen 8080;\n    server_name example.internal;\n    location / {\n        proxy_pass http://127.0.0.1:3000;\n    }\n}\n"
    try { s.fs!!.mkdir("$home/shots-demo") } catch (_: Exception) { }
    try { s.fs!!.mkdir("$home/shots-demo/logs") } catch (_: Exception) { }
    s.fs!!.upload(conf.toByteArray().inputStream(), conf.toByteArray().size.toLong(), "$home/shots-demo/site.conf", ConflictPolicy.REPLACE)
    s.fs!!.upload("{\"name\": \"consolu\"}\n".byteInputStream(), 20, "$home/shots-demo/app.json", ConflictPolicy.REPLACE)
    s.fs!!.upload(ByteArray(48_000).inputStream(), 48_000, "$home/shots-demo/archive.tar.gz", ConflictPolicy.REPLACE)
    // ANSI swatches: fg on page, then black text on each background (htop-style bars)
    val sw16 = (0..7).joinToString("") { "\\e[3${it}m fg$it \\e[0m" } + "\\n" + (0..7).joinToString("") { "\\e[30;4${it}m bg$it \\e[0m" } + "\\n" +
        (0..7).joinToString("") { "\\e[9${it}m br$it \\e[0m" } + "\\n" + (0..7).joinToString("") { "\\e[30;10${it}m BG$it \\e[0m" } + "\\n"
    engine.sendToActive("clear; ls -la --color=always ~ | head -8; printf '$sw16'; printf '\\e[30;46m F1Help  F2Setup  F3Search  F10Quit \\e[0m\\n'", true)
    Thread.sleep(2000)

    for (th in listOf(Theme.DARK, Theme.LIGHT)) {
        val tag = if (th == Theme.DARK) "dark" else "light"
        sw { app.modals.clear(); app.setTheme(th); app.setLanguage("en"); tab.panel = SidePanel.NONE; app.nav = Nav.HOSTS }
        shot(w, File(out, "02-hosts-$tag.png"), 1600)
        sw { app.nav = Nav.KEYS }
        shot(w, File(out, "06-keys-$tag.png"))
        sw { app.nav = Nav.SNIPPETS }
        shot(w, File(out, "07-snippets-$tag.png"))
        val sn = app.stores.snippets.all().firstOrNull { it.hostIds.isNotEmpty() } ?: app.stores.snippets.all().first()
        sw { openSnippetEditor(app, sn.id) }
        shot(w, File(out, "07b-snippet-edit-$tag.png"))
        sw { app.modals.clear(); app.nav = Nav.SETTINGS }
        shot(w, File(out, "08-settings-$tag.png"), 1600)
        sw { app.confirm(tr("exit.title"), trn("ui.exit.sessions", 2), tr("exit.quit")) { } }
        shot(w, File(out, "10-quit-confirm-$tag.png"))
        sw { app.modals.clear(); app.nav = Nav.SESSIONS }
        shot(w, File(out, "20-terminal-$tag.png"), 1600)
        sw { tab.panel = SidePanel.FILES; s.cd("$home/shots-demo") }
        shot(w, File(out, "22-files-$tag.png"), 1800)
        sw { engine.openEditor(tab, "$home/shots-demo/site.conf") }
        waitUntil(15_000) { engine.editors.open.firstOrNull()?.doc?.phase == EditorDoc.Phase.READY }
        Thread.sleep(1000)
        val ed = engine.editors.open.first().doc
        sw { ed.text = ed.text.replace("8080", "9090") }
        val ew = java.awt.Window.getWindows().first { it.isShowing && it is java.awt.Frame && it.title.contains("site.conf") }
        sw { ew.setLocation(48, 48) }
        shot(ew, File(out, "24-editor-dirty-$tag.png"), 1200)
        sw { ed.text = ed.text.replace("9090", "8080"); engine.editors.closeAll() }
        Thread.sleep(600)
    }
    sw { app.setTheme(Theme.DARK); app.setLanguage("zh_TW"); tab.panel = SidePanel.NONE; app.nav = Nav.HOSTS }
    shot(w, File(out, "02-hosts-dark-zh.png"), 1600)
    sw { app.nav = Nav.SETTINGS }
    shot(w, File(out, "08-settings-dark-zh.png"), 1600)
    sw { app.setLanguage("en") }
    try { s.fs?.removeTree("$home/shots-demo") } catch (_: Exception) { }
    closeAll(engine, app)
}
