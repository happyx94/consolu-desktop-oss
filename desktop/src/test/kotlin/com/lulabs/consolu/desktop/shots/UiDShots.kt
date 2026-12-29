package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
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
import com.lulabs.consolu.desktop.platform.DesktopPrefs
import com.lulabs.consolu.desktop.session.FixAction
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.SidePanel
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.cardFor
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.sftp.SftpSession
import com.lulabs.consolu.desktop.term.TermThemes
import com.lulabs.consolu.desktop.term.TerminalPrefs
import com.lulabs.consolu.desktop.ui.common.UiProbe
import com.lulabs.consolu.service.FailureCause
import com.lulabs.consolu.service.Prompt
import java.awt.Rectangle
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import javax.swing.MenuSelectionManager
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * 0.1.7 screens: terminal theme + font settings, themed terminal, Ctrl+Shift+F find bar, tab strip (duplicate, rename,
 * "+" hint, right-click menu, drag reorder, middle-click close, Ctrl+digit / Ctrl+Tab), host groups folded + sort,
 * auth-timeout / unknown error cards, multi-file upload rows. `:desktop:uiDShots -PshotsScale=1|1.5|3` (Xvfb + test
 * bed, -Dconsolu.uiprobe=1). Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL.
 */
@Volatile private var udWin: java.awt.Window? = null
private val udRes = ArrayList<String>()

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/uid" }).apply { mkdirs() }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-ud").toFile()
    installSessionEngine()
    val app = AppState.create(dir)
    val raw = File(secrets, "id_ed25519").readBytes()
    val keyId = try { app.stores.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, "Lab key", "import", false).id } finally { raw.fill(0) }
    val now = System.currentTimeMillis()
    fun mk(n: String, group: String?, host: String = "127.0.0.1", port: Int = 2222) = app.stores.hosts.save(Host(id = newId(), name = n, hostname = host, port = port,
        username = "consolu", group = group, auth = HostAuth.Key(keyId), createdAt = now, updatedAt = now))
    val bed = mk("lab-box", "Lab"); mk("lab-box-2", "Lab"); mk("build-runner", "Build"); mk("app-server", "Build")
    val refused = mk("old-port", null, port = 1)
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            udWin = w
            Thread {
                var code = 0
                try { drive(app, engine, bed, refused, out) } catch (t: Throwable) { t.printStackTrace(); ck("harness ran to the end (${t.javaClass.simpleName}: ${t.message})", false); code = 1 } finally {
                    File(out, "checks.txt").writeText(udRes.joinToString("\n") + "\n")
                    try { engine.shutdown() } catch (_: Throwable) { }
                    dir.deleteRecursively()
                    exitProcess(if (udRes.any { it.contains("FAIL") }) 2 else code)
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
private fun ck(name: String, ok: Boolean) { synchronized(udRes) { udRes.add("CHECK ${if (ok) "PASS" else "FAIL"} $name") }; println("CHECK ${if (ok) "PASS" else "FAIL"} $name") }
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
private fun at(w: java.awt.Window, name: String, fx: Double = 0.5, fy: Double = 0.5): java.awt.Point? {
    val r = UiProbe.rects[name] ?: return null
    val c = content(w); val s = scale(w)
    return java.awt.Point(c.x + ((r.x + r.width * fx) / s).toInt(), c.y + ((r.y + r.height * fy) / s).toInt())
}
private fun move(p: java.awt.Point) { robot.mouseMove(p.x, p.y); Thread.sleep(250) }
private fun click(p: java.awt.Point, button: Int = InputEvent.BUTTON1_DOWN_MASK) { move(p); robot.mousePress(button); robot.mouseRelease(button); Thread.sleep(500) }
private fun park(w: java.awt.Window) { val c = content(w); move(java.awt.Point(c.x + 46, c.y + c.height / 2 + 60)) }
private fun keys(vararg codes: Int) { for (c in codes) robot.keyPress(c); for (c in codes.reversed()) robot.keyRelease(c); Thread.sleep(400) }
private fun type(s: String) { for (ch in s) { val c = KeyEvent.getExtendedKeyCodeForChar(ch.uppercaseChar().code); if (ch.isUpperCase()) keys(KeyEvent.VK_SHIFT, c) else keys(c) } }
private fun popupUp(): Boolean { var up = false; sw { up = MenuSelectionManager.defaultManager().selectedPath.isNotEmpty() }; return up }
private fun rgbNear(a: Int, b: Int, tol: Int = 10) = (0..2).all { i -> kotlin.math.abs(((a shr (i * 8)) and 0xFF) - ((b shr (i * 8)) and 0xFF)) <= tol }

private fun drive(app: AppState, engine: SessionEngine, bed: Host, refused: Host, out: File) {
    waitUntil(20_000) { udWin?.isShowing == true }
    Thread.sleep(2500)
    val w = udWin!!
    val tp = TerminalPrefs.get()
    for (th in listOf(Theme.DARK, Theme.LIGHT)) {
        val tag = if (th == Theme.DARK) "dark" else "light"
        sw { for (t in engine.tabObjects.toList()) engine.close(t.id); app.modals.clear(); app.setTheme(th); app.setLanguage("en"); app.nav = Nav.HOSTS
            app.updatePrefs { it.copy(collapsedGroups = emptySet(), hostSort = DesktopPrefs.SORT_RECENT) } }
        Thread.sleep(1500)

        // ---- host groups: fold "Lab" by clicking its header, then sort by name
        val g = at(w, "group:Lab", 0.2)
        ck("[$tag] group header on screen", g != null)
        if (g != null) click(g)
        ck("[$tag] click folds the group (remembered in prefs)", waitUntil(3000) { "Lab" in app.desktopPrefs.collapsedGroups })
        sw { app.updatePrefs { it.copy(hostSort = DesktopPrefs.SORT_NAME) } }
        park(w)
        shot(w, File(out, "40-hosts-folded-sorted-$tag.png"), 900)
        sw { app.updatePrefs { it.copy(collapsedGroups = emptySet(), hostSort = DesktopPrefs.SORT_RECENT) } }

        // ---- Settings → Terminal: theme + font + ligatures
        sw { tp.update { it.copy(theme = "dracula", ligatures = true) }; app.nav = Nav.SETTINGS }
        val fonts = TerminalPrefs.monospaceFamilies()
        ck("[$tag] font picker lists installed monospace families only (${fonts.take(4)})", fonts.isNotEmpty() && fonts.none { it.equals("DejaVu Sans", true) || it.equals("DejaVu Serif", true) })
        Thread.sleep(800)
        at(w, "settings-sec:TERMINAL")?.let { click(it) }
        park(w)
        shot(w, File(out, "41-settings-terminal-dracula-$tag.png"), 900)

        // ---- connect: themed terminal (Dracula regardless of the app theme)
        sw { app.connect(bed) }
        val tab = engine.tabObjects.first { it.host.id == bed.id }
        ck("[$tag] connected", waitUntil(40_000) { tab.state == TabState.CONNECTED })
        waitUntil(10_000) { var s = ""; tab.terminal?.let { v -> sw { s = v.screenText() } }; s.isNotBlank() }
        sw { engine.sendToActive("clear; printf 'FIND%s\\n' ME ME ME ME ME; ls --color=always / | head -5", true) }
        Thread.sleep(1500)
        park(w)
        val img = shot(w, File(out, "42-terminal-dracula-$tag.png"), 800)
        val px = img.getRGB(img.width - (40 * scale(w)).toInt(), img.height - (40 * scale(w)).toInt()) and 0xFFFFFF
        ck("[$tag] terminal paints the Dracula background (#${"%06X".format(px)})", rgbNear(px, TermThemes.DRACULA.colors.bg))

        // ---- find bar (Ctrl+Shift+F in the terminal), type, "n of 5"
        tab.terminal?.focus(); Thread.sleep(500)
        keys(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_F)
        Thread.sleep(600)
        type("findme")
        val found = waitUntil(4000) { tab.terminal?.findState()?.second?.contains("of 5") == true }
        ck("[$tag] Ctrl+Shift+F opens find; 'findme' → ${tab.terminal?.findState()}", found)
        shot(w, File(out, "43-find-bar-$tag.png"), 600)
        keys(KeyEvent.VK_ESCAPE)
        // plain Ctrl+F stays the shell's (readline forward-char): no find bar text change, keys reach the remote side
        sw { tp.update { it.copy(theme = TermThemes.AUTO, ligatures = false) } }

        // ---- tabs: duplicate (own session), rename, "+" hint
        var dup: Tab? = null
        sw { dup = engine.duplicate(tab.id) }
        ck("[$tag] duplicate opens a second live session", waitUntil(40_000) { dup?.state == TabState.CONNECTED } && dup?.sessionId != tab.sessionId)
        sw { engine.renameTab(tab.id, "prod logs") }
        sw { app.connect(app.stores.hosts.sorted().first { it.name == "build-runner" }) }
        val third = engine.tabObjects.first { it.host.name == "build-runner" }
        waitUntil(30_000) { third.state == TabState.CONNECTED }
        Thread.sleep(800)
        val plus = at(w, "tab-new")
        ck("[$tag] + button at the end of the strip", plus != null)
        if (plus != null) move(plus)
        shot(w, File(out, "44-tabs-plus-hint-$tag.png"), 700)

        // ---- right-click menu
        val p1 = at(w, "tab:" + tab.id, 0.4)
        if (p1 != null) click(p1, InputEvent.BUTTON3_DOWN_MASK)
        ck("[$tag] right-click opens the tab menu", waitUntil(2000) { popupUp() })
        shot(w, File(out, "45-tab-menu-$tag.png"), 500)
        keys(KeyEvent.VK_ESCAPE)
        sw { MenuSelectionManager.defaultManager().clearSelectedPath() }

        // ---- Ctrl+2 / Ctrl+Tab from the terminal
        sw { engine.activate(tab.id) }; tab.terminal?.focus(); Thread.sleep(600)
        keys(KeyEvent.VK_CONTROL, KeyEvent.VK_2)
        ck("[$tag] Ctrl+2 in the terminal → tab 2", waitUntil(2000) { engine.activeId == engine.tabObjects[1].id })
        engine.tabObjects[1].terminal?.focus(); Thread.sleep(500)
        keys(KeyEvent.VK_CONTROL, KeyEvent.VK_TAB)
        ck("[$tag] Ctrl+Tab → next tab", waitUntil(2000) { engine.activeId == engine.tabObjects[2].id })

        // ---- drag reorder: first tab dragged right past the second
        val firstId = engine.tabObjects[0].id
        val a = at(w, "tab:$firstId", 0.5); val r = UiProbe.rects["tab:$firstId"]
        if (a != null && r != null) {
            val dx = (r.width * 1.2 / scale(w)).toInt()
            move(a); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
            for (i in 1..12) { robot.mouseMove(a.x + dx * i / 12, a.y); Thread.sleep(30) }
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(600)
        }
        ck("[$tag] drag moves the tab one place right", engine.tabObjects.getOrNull(1)?.id == firstId)
        // ---- middle-click closes
        val before = engine.tabObjects.size
        val last = engine.tabObjects.last()
        at(w, "tab:" + last.id, 0.4)?.let { click(it, InputEvent.BUTTON2_DOWN_MASK) }
        // 0.1.9: a connected tab asks first; Enter (Close tab has the focus) closes it
        if (last.state == TabState.CONNECTED) {
            ck("[$tag] middle-click on a connected tab asks first", waitUntil(3000) { engine.closeAsk == listOf(last.id) && app.modals.size == 1 } && engine.tabObjects.size == before)
            Thread.sleep(800)
            keys(KeyEvent.VK_ENTER)
        }
        ck("[$tag] middle-click closes the tab", waitUntil(3000) { engine.tabObjects.size == before - 1 && engine.tabObjects.none { it.id == last.id } })
        park(w)
        Thread.sleep(400)
        shot(w, File(out, "46-tabs-after-reorder-$tag.png"), 600)

        // ---- multi-file upload: rows for every file before the first byte, queued one cancelled
        sw { engine.activate(tab.id) }
        val s = run { var x: SftpSession? = null; sw { x = engine.files(tab); tab.panel = SidePanel.FILES }; x!! }
        waitUntil(20_000) { s.phase == SftpSession.Phase.READY }
        val home = s.home.trimEnd('/')
        try { s.fs!!.mkdir("$home/drop-demo") } catch (_: Exception) { }
        sw { s.cd("$home/drop-demo") }
        Thread.sleep(800)
        val local = Files.createTempDirectory("ud-drop").toFile()
        val files = (1..7).map { i -> File(local, "report-$i.bin").apply { writeBytes(ByteArray(if (i <= 2) 24 * 1024 * 1024 else 64 * 1024)) } }
        sw { s.clearFinished(); s.upload(files) }
        ck("[$tag] one row per dropped file up front", waitUntil(3000) { s.transfers.count { it.dir == SftpSession.Dir.UP } >= 7 })
        val queued = s.transfers.firstOrNull { it.name == "report-7.bin" }
        queued?.cancel?.cancel()
        Thread.sleep(250)
        shot(w, File(out, "47-upload-rows-$tag.png"), 150)
        ck("[$tag] all done; cancelled queued file never uploaded", waitUntil(60_000) { s.transfers.filter { it.dir == SftpSession.Dir.UP }.all { it.finished } } &&
            queued?.error != null && s.fs!!.list("$home/drop-demo").let { l -> l.count { it.name.startsWith("report-") } == 6 && l.none { it.name == "report-7.bin" } })
        shot(w, File(out, "48-upload-done-$tag.png"), 600)
        try { s.fs?.removeTree("$home/drop-demo") } catch (_: Exception) { }
        local.deleteRecursively()
        sw { tab.panel = SidePanel.NONE }

        // ---- error cards: auth timeout / unknown (a refused tab, its failure cause swapped for the screen)
        sw { app.connect(refused) }
        val bad = engine.tabObjects.first { it.host.id == refused.id }
        waitUntil(20_000) { bad.state == TabState.FAILED }
        for ((cause, name) in listOf(FailureCause.AUTH_TIMED_OUT to "49-error-auth-timeout", FailureCause.UNKNOWN to "50-error-unknown")) {
            sw { bad.info = bad.info?.copy(failure = cause, failureMessage = "test: $cause") ; engine.activate(bad.id) }
            Thread.sleep(500)
            val card = cardFor(engine, bad)
            val want = if (cause == FailureCause.AUTH_TIMED_OUT) FixAction.EDIT_SIGN_IN else FixAction.COPY_DETAILS
            ck("[$tag] $cause card offers ${want.name} (${card?.title})", card != null && (card.primary == want || card.alt == want))
            park(w)
            shot(w, File(out, "$name-$tag.png"), 700)
        }
    }
    // ---- zh-TW: settings terminal card + tab menu
    sw { app.setLanguage("zh_TW"); app.setTheme(Theme.DARK); app.nav = Nav.SETTINGS }
    Thread.sleep(900)
    at(w, "settings-sec:TERMINAL")?.let { click(it) }
    park(w)
    shot(w, File(out, "60-zh-settings-terminal-dark.png"), 900)
    sw { app.nav = Nav.SESSIONS }
    Thread.sleep(800)
    engine.tabObjects.firstOrNull()?.let { t -> at(w, "tab:" + t.id, 0.4)?.let { click(it, InputEvent.BUTTON3_DOWN_MASK) } }
    waitUntil(2000) { popupUp() }
    shot(w, File(out, "61-zh-tab-menu-dark.png"), 500)
    keys(KeyEvent.VK_ESCAPE)
    sw { MenuSelectionManager.defaultManager().clearSelectedPath(); app.setLanguage("en"); for (t in engine.tabObjects.toList()) engine.close(t.id) }
}
