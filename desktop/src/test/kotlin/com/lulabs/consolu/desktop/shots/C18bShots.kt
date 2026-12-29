package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.ConsoluWindow
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.discovery.DiscoveryState
import com.lulabs.consolu.desktop.discovery.Found
import com.lulabs.consolu.desktop.installTerminalShortcuts
import com.lulabs.consolu.desktop.platform.LastRun
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.ssh.DotSsh
import com.lulabs.consolu.desktop.term.TermLinks
import com.lulabs.consolu.desktop.term.TerminalPrefs
import com.lulabs.consolu.desktop.ui.common.UiProbe
import com.lulabs.consolu.desktop.ui.keys.DotSshUi
import com.lulabs.consolu.service.Prompt
import java.awt.Rectangle
import java.awt.Robot
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * 0.1.18 "solid basics" (lane B) with real Robot input on the test bed (127.0.0.1:2222) under Xvfb:
 *  - multi-line paste card (preview, Paste / Paste as one line / Cancel), CRLF → CR, bracketed paste skips the card,
 *    the setting turns it off; right-click (Paste mode) on a link → Open link / Copy link, elsewhere it pastes;
 *  - network discovery progress + Stop, and the Settings switch stopping every scan;
 *  - .ssh passphrase unlock off the UI thread (a real encrypted key) and "Import from .ssh" queued while a scan runs;
 *  - "closed unexpectedly" notice → Copy details, Settings → About → Copy diagnostics (masked).
 * Negative controls: Esc pastes nothing, bracketed paste shows no card, the off switch runs no scan, a wrong
 * passphrase keeps the card. `:desktop:c18bShots -PshotsScale=1|3`. Prints `CHECK PASS|FAIL`; exit 2 on any FAIL.
 */
private val res = ArrayList<String>()
@Volatile private var win: java.awt.Window? = null

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/c18b-shots" }).apply { mkdirs() }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-c18b").toFile()
    System.setProperty("consolu.logDir", File(dir, "logs").path)
    installSessionEngine()
    val app = AppState.create(dir)
    val raw = File(secrets, "id_ed25519").readBytes()
    val keyId = try { app.stores.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, "Lab key", "import", false).id } finally { raw.fill(0) }
    val now = System.currentTimeMillis()
    val bed = app.stores.hosts.save(Host(id = newId(), name = "lab-box", hostname = "127.0.0.1", port = 2222, username = "consolu",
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
                try { drive(app, engine, bed, out, dir) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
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
private fun shot(w: java.awt.Window, f: File, settle: Long = 1000) {
    Thread.sleep(settle)
    val img = Robot().createMultiResolutionScreenCapture(content(w)).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
    ImageIO.write(img, "png", f)
    println("shot ${f.name} ${img.width}x${img.height}")
}
private val robot by lazy { Robot().apply { autoDelay = 30 } }
private fun at(w: java.awt.Window, name: String): java.awt.Point? {
    val r = UiProbe.rects[name] ?: return null
    val c = content(w); val s = scale(w)
    return java.awt.Point(c.x + ((r.x + r.width / 2.0) / s).toInt(), c.y + ((r.y + r.height / 2.0) / s).toInt())
}
private fun move(p: java.awt.Point) { robot.mouseMove(p.x, p.y); Thread.sleep(250) }
private fun press(btn: Int) { robot.mousePress(btn); robot.mouseRelease(btn); Thread.sleep(450) }
private fun click(w: java.awt.Window, name: String): Boolean {
    val p = at(w, name) ?: run { ck("probe $name on screen", false); return false }
    move(p); press(InputEvent.BUTTON1_DOWN_MASK); return true
}
private fun park(w: java.awt.Window) { val c = content(w); move(java.awt.Point(c.x + 46, c.y + c.height - 30)) }
private fun chord(vararg keys: Int) { for (k in keys) robot.keyPress(k); for (k in keys.reversed()) robot.keyRelease(k); Thread.sleep(200) }
private fun typeKeys(text: String) {
    for (ch in text) {
        fun tap(k: Int, shift: Boolean) { if (shift) robot.keyPress(KeyEvent.VK_SHIFT); robot.keyPress(k); robot.keyRelease(k); if (shift) robot.keyRelease(KeyEvent.VK_SHIFT) }
        when (ch) {
            '\n' -> tap(KeyEvent.VK_ENTER, false); ' ' -> tap(KeyEvent.VK_SPACE, false)
            '_' -> tap(KeyEvent.VK_MINUS, true); '-' -> tap(KeyEvent.VK_MINUS, false); '"' -> tap(KeyEvent.VK_QUOTE, true)
            else -> tap(KeyEvent.getExtendedKeyCodeForChar(ch.uppercaseChar().code), ch.isUpperCase())
        }
    }
    Thread.sleep(300)
}
private fun clip(): String? = try { java.awt.Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String } catch (_: Throwable) { null }
private fun setClip(s: String) { sw { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(s), null) }; Thread.sleep(200) }
private fun screenOf(tab: Tab): String { var s = ""; tab.terminal?.let { v -> sw { s = v.screenText() } }; return s }
private fun lines(tab: Tab, exact: String) = screenOf(tab).lines().count { it.trimEnd() == exact }

private fun drive(app: AppState, engine: SessionEngine, bed: Host, out: File, dir: File) {
    waitUntil(20_000) { win?.isShowing == true }
    Thread.sleep(2500)
    val w = win!!
    sw { app.setTheme(Theme.DARK); app.setLanguage("en") }

    // ================================================================ 1. paste
    sw { app.connect(bed) }
    val tab = engine.tabObjects.first { it.host.id == bed.id }
    ck("lab connected", waitUntil(40_000) { tab.state == TabState.CONNECTED && tab.shellAttached && tab.terminal != null })
    Thread.sleep(1500)
    val view = tab.terminal!!
    sw { view.focus() }
    Thread.sleep(400)
    typeKeys("bind \"set enable-bracketed-paste off\"\nclear\n")
    for (th in listOf(Theme.DARK, Theme.LIGHT)) {
        val tag = if (th == Theme.DARK) "dark" else "light"
        sw { app.setTheme(th); view.focus() }
        Thread.sleep(700)
        // CRLF text (copied in a Windows app): the card, a preview, one Enter per line
        val a = "C18A$tag"; val b = "C18B$tag"
        setClip((1..7).joinToString("\r\n") { i -> if (i == 1) "echo $a" else if (i == 2) "echo $b" else "true $i" } + "\r\n")
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
        ck("[$tag] Ctrl+V of 7 lines without bracketed paste shows the card", waitUntil(3_000) { app.modals.size == 1 && UiProbe.rects["paste-preview"] != null })
        ck("[$tag] card: preview + '…and 2 more lines' + Paste as one line", UiProbe.rects["paste-more"] != null && UiProbe.rects["paste-one-line"] != null && UiProbe.rects["paste-ok"] != null)
        shot(w, File(out, "01-paste-card-$tag.png"), 700)
        // negative control: Esc pastes nothing
        chord(KeyEvent.VK_ESCAPE)
        ck("[$tag] Esc: card gone, nothing pasted", waitUntil(2_000) { app.modals.isEmpty() } && !screenOf(tab).contains(a))
        sw { view.focus() }; Thread.sleep(300)
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
        waitUntil(3_000) { UiProbe.rects["paste-ok"] != null && app.modals.size == 1 }
        click(w, "paste-ok")
        ck("[$tag] Paste runs each line once (CRLF → CR)", waitUntil(5_000) { lines(tab, a) >= 1 && lines(tab, b) >= 1 })
        ck("[$tag] sent bytes have no LF and no double CR", view.lastPasteSent?.let { !it.contains('\n') && !it.contains("\r\r") && it.count { c -> c == '\r' } == 7 } == true)
        // Paste as one line
        val one = "C18J$tag"
        setClip("echo $one \\\n  part2\n")
        sw { view.focus() }; Thread.sleep(300)
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
        waitUntil(3_000) { UiProbe.rects["paste-one-line"] != null && app.modals.size == 1 }
        click(w, "paste-one-line")
        Thread.sleep(400)
        ck("[$tag] Paste as one line sends one line, no Enter", view.lastPasteSent == "echo $one part2" && lines(tab, "$one part2") == 0)
        sw { view.focus() }; chord(KeyEvent.VK_ENTER)
        ck("[$tag] … which runs after Enter", waitUntil(4_000) { lines(tab, "$one part2") >= 1 })
        typeKeys("clear\n")
    }
    sw { app.setTheme(Theme.DARK); view.focus() }
    Thread.sleep(500)
    // negative control: bracketed paste on → no card, the block is wrapped
    typeKeys("bind \"set enable-bracketed-paste on\"\n")
    Thread.sleep(500)
    setClip("echo C18BR1\necho C18BR2\n")
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
    Thread.sleep(1200)
    ck("bracketed paste on: no card", app.modals.isEmpty())
    ck("bracketed paste on: wrapped in ESC[200~ … ESC[201~", view.lastPasteSent?.let { it.startsWith("\u001b[200~") && it.endsWith("\u001b[201~") } == true)
    chord(KeyEvent.VK_ENTER)
    ck("bracketed block runs on Enter", waitUntil(4_000) { lines(tab, "C18BR2") >= 1 })
    // the setting turns the card off
    typeKeys("bind \"set enable-bracketed-paste off\"\nclear\n")
    TerminalPrefs.get().update { it.copy(warnMultiLinePaste = false) }
    setClip("echo C18OFF1\necho C18OFF2\n")
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V)
    ck("setting off: pasted without a card", waitUntil(4_000) { lines(tab, "C18OFF2") >= 1 } && app.modals.isEmpty())
    TerminalPrefs.get().update { it.copy(warnMultiLinePaste = true) }

    // ================================================================ 2. right-click on a link (Paste mode)
    val opened = java.util.concurrent.CopyOnWriteArrayList<String>()
    TermLinks.testOpener = { u -> opened.add(u) }
    try {
        TerminalPrefs.get().update { it.copy(rightClick = TerminalPrefs.RIGHT_PASTE) }
        typeKeys("clear\n")
        setClip("echo see https://example.com/c18b-link now"); chord(KeyEvent.VK_CONTROL, KeyEvent.VK_V); Thread.sleep(300); chord(KeyEvent.VK_ENTER)
        Thread.sleep(800)
        var lp: java.awt.Point? = null
        sw { view.locate("https://example.com/c18b-link")?.let { c -> lp = view.cellOnScreen(c.x + 5, c.y) } }
        ck("link on screen", lp != null)
        lp?.let { p ->
            move(p); press(InputEvent.BUTTON3_DOWN_MASK); Thread.sleep(500)
            var items = emptyList<String>(); var copy: javax.swing.JMenuItem? = null; var open: javax.swing.JMenuItem? = null
            sw { view.lastMenu?.takeIf { it.isShowing }?.let { m -> val all = m.components.filterIsInstance<javax.swing.JMenuItem>(); items = all.map { it.text }
                copy = all.firstOrNull { it.text == "Copy link" }; open = all.firstOrNull { it.text == "Open link" } } }
            ck("Paste mode right-click on a link: Open link / Copy link / Paste ($items)", items == listOf("Open link", "Copy link", "Paste"))
            shot(w, File(out, "02-link-menu-paste-mode-dark.png"), 400)
            setClip("before")
            copy?.let { mi -> sw { mi.doClick() } }
            ck("Copy link copies the URL", waitUntil(1_500) { clip() == "https://example.com/c18b-link" })
            sw { view.lastMenu?.isVisible = false }
            move(p); press(InputEvent.BUTTON3_DOWN_MASK); Thread.sleep(400)
            sw { view.lastMenu?.components?.filterIsInstance<javax.swing.JMenuItem>()?.firstOrNull { it.text == "Open link" }?.let { open = it } }
            open?.let { mi -> sw { mi.doClick() } }
            ck("Open link opens it", waitUntil(1_500) { opened.toList() == listOf("https://example.com/c18b-link") })
            sw { view.lastMenu?.isVisible = false }
            // negative control: right-click away from the link pastes (no menu)
            sw { view.lastMenu = null; view.focus() }
            typeKeys("clear\n")
            setClip("echo C18RCP")
            var blank: java.awt.Point? = null
            sw { blank = view.cellOnScreen(40, 10) }
            move(blank!!); press(InputEvent.BUTTON3_DOWN_MASK); Thread.sleep(500)
            ck("right-click off a link pastes, no menu", view.lastMenu == null && view.lastPasteSent == "echo C18RCP")
            chord(KeyEvent.VK_ENTER)
            ck("… the pasted line runs", waitUntil(4_000) { lines(tab, "C18RCP") >= 1 })
        }
    } finally { TermLinks.testOpener = null; TerminalPrefs.get().update { it.copy(rightClick = TerminalPrefs.RIGHT_MENU) } }
    sw { for (t in engine.tabObjects.toList()) engine.close(t.id); app.modals.clear() }
    Thread.sleep(800)

    // ================================================================ 3. discovery progress / Stop / off switch
    val scans = AtomicInteger()
    val total = 40
    val found = listOf(Found("build-box", "10.0.0.20", 22, "Ubuntu"), Found("pi-garden", "10.0.0.31", 22, "Raspberry Pi OS"))
    DiscoveryState.reset()
    DiscoveryState.setEnabled(true)
    val slowFlag = java.util.concurrent.atomic.AtomicBoolean(false)
    DiscoveryState.scanner = { c ->
        scans.incrementAndGet()
        for (i in 1..total) { if (c.cancelled) break; Thread.sleep(if (slowFlag.get()) 150 else 5); c.onProgress(i, total) }
        found
    }
    for (th in listOf(Theme.DARK, Theme.LIGHT)) {
        val tag = if (th == Theme.DARK) "dark" else "light"
        sw { app.setTheme(th); app.nav = Nav.HOSTS; DiscoveryState.expanded = true }
        if (!waitUntil(3_000) { !DiscoveryState.scanning && DiscoveryState.found.size == 2 }) { sw { DiscoveryState.scan() } }
        ck("[$tag] a finished scan lists 2 machines", waitUntil(5_000) { !DiscoveryState.scanning && DiscoveryState.found.size == 2 })
        Thread.sleep(800)
        slowFlag.set(true)
        if (UiProbe.rects["found-refresh"] == null) ck("[$tag] refresh button", false) else click(w, "found-refresh")
        ck("[$tag] scan shows progress % + Stop", waitUntil(3_000) { DiscoveryState.scanning && UiProbe.rects["found-progress"] != null && UiProbe.rects["found-stop"] != null })
        waitUntil(3_000) { DiscoveryState.progress > 0.3f }
        shot(w, File(out, "03-found-progress-$tag.png"), 200)
        val before = DiscoveryState.found.map { it.name }
        val t0 = System.currentTimeMillis()
        click(w, "found-stop")
        ck("[$tag] Stop ends the scan at once (${System.currentTimeMillis() - t0} ms incl. click)", waitUntil(1_500) { !DiscoveryState.scanning })
        ck("[$tag] Stop keeps the last list ($before)", before.size == 2 && DiscoveryState.found.map { it.name } == before && UiProbe.rects["found-refresh"] != null)
        shot(w, File(out, "04-found-stopped-$tag.png"), 600)
        slowFlag.set(false)
    }
    sw { app.setTheme(Theme.DARK) }
    // negative control: the Settings switch stops traffic; refresh can't start a scan
    slowFlag.set(true)
    sw { DiscoveryState.scan() }
    waitUntil(2_000) { DiscoveryState.scanning }
    sw { app.updatePrefs { it.copy(findOnNetwork = false) } }
    ck("switch off cancels a running scan", waitUntil(1_500) { !DiscoveryState.scanning && !DiscoveryState.enabled })
    val n0 = scans.get()
    sw { DiscoveryState.scan() }
    Thread.sleep(800)
    ck("switch off: no scan runs", scans.get() == n0 && !DiscoveryState.scanning && DiscoveryState.found.isEmpty())
    sw { app.updatePrefs { it.copy(findOnNetwork = true) } }
    slowFlag.set(false)

    // ================================================================ 4. .ssh passphrase off the UI thread + queued import
    val sshDir = File(dir, "dot-ssh").apply { mkdirs() }
    val keyFile = File(sshDir, "id_c18_locked")
    val gen = ProcessBuilder("ssh-keygen", "-q", "-t", "ed25519", "-a", "400", "-N", "c18pass", "-C", "c18", "-f", keyFile.path).redirectErrorStream(true).start()
    ck("encrypted test key made", gen.waitFor() == 0 && keyFile.isFile)
    val cand = DotSsh.scan(sshDir).firstOrNull { it.name == "id_c18_locked" }
    ck("scan sees it as encrypted (${cand?.kind})", cand?.kind == DotSsh.Kind.ENCRYPTED)
    if (cand != null) {
        sw { app.nav = Nav.KEYS; DotSshUi.askPassphrase(app, cand, wrong = false) }
        ck("passphrase card", waitUntil(3_000) { UiProbe.rects["dotssh-pass-field"] != null })
        click(w, "dotssh-pass-field")
        typeKeys("wrong")
        click(w, "dotssh-pass-go")
        // negative control: a wrong passphrase keeps the card, says so
        ck("wrong passphrase: card stays", waitUntil(8_000) { DotSshUi.lastUnlockThread != null && app.modals.size == 1 } && app.stores.keys.all().none { it.name == "id_c18_locked" })
        Thread.sleep(800)
        shot(w, File(out, "05-passphrase-wrong-dark.png"), 300)
        click(w, "dotssh-pass-field")
        typeKeys("c18pass")
        DotSshUi.lastUnlockThread = null
        click(w, "dotssh-pass-go")
        // while bcrypt runs (400 rounds), the UI thread answers quickly
        var worst = 0L
        val end = System.currentTimeMillis() + 600
        while (System.currentTimeMillis() < end) { val t = System.nanoTime(); sw { }; worst = maxOf(worst, (System.nanoTime() - t) / 1_000_000); Thread.sleep(40) }
        ck("UI thread stays responsive during the unlock (worst ${worst} ms)", worst < 250)
        ck("unlock ran on a worker thread (${DotSshUi.lastUnlockThread})", waitUntil(15_000) { app.stores.keys.all().any { it.name == "id_c18_locked" } } &&
            DotSshUi.lastUnlockThread == "consolu-dotssh-unlock")
        ck("card closes after the unlock", waitUntil(3_000) { app.modals.isEmpty() })
    }
    keyFile.delete(); File(keyFile.path + ".pub").delete()

    // ================================================================ 5. crash notice + Copy diagnostics
    sw { app.nav = Nav.HOSTS }
    Thread.sleep(600)
    com.lulabs.consolu.desktop.platform.AppLog.info("connect lab-box consolu@127.0.0.1:2222 via build.example.com 10.9.8.7")
    com.lulabs.consolu.desktop.platform.showLastRunNotice(app, LastRun.Unclean(System.currentTimeMillis() - 60_000, "0.1.17", fatal = true, crashFile = null))
    ck("notice shown with Copy details", waitUntil(3_000) { app.snack == "Consolu closed unexpectedly last time" && UiProbe.rects["snack-action"] != null })
    shot(w, File(out, "06-last-run-notice-dark.png"), 400)
    setClip("before")
    click(w, "snack-action")
    ck("Copy details: report on the clipboard", waitUntil(4_000) { clip()?.startsWith("Consolu for Windows") == true })
    val text = clip().orEmpty()
    ck("report: OS, scale, Java, log lines", listOf("OS: ", "Display scale: ", "Java: ", "log lines").all { text.contains(it) })
    ck("report masks host names / users / IPs", !text.contains("lab-box") && !text.contains("build.example.com") && !text.contains("10.9.8.7") && !text.contains("consolu@"))
    sw { app.nav = Nav.SETTINGS }
    Thread.sleep(1200)
    click(w, "settings-sec:ABOUT")
    Thread.sleep(800)
    ck("About: Copy diagnostics button", UiProbe.rects["settings-copy-diag"] != null)
    shot(w, File(out, "07-settings-about-dark.png"), 400)
    setClip("before")
    click(w, "settings-copy-diag")
    ck("Copy diagnostics copies + says so", waitUntil(4_000) { clip()?.startsWith("Consolu for Windows") == true && app.snack?.startsWith("Diagnostics copied") == true })
    sw { app.setTheme(Theme.LIGHT) }
    shot(w, File(out, "08-settings-about-light.png"), 900)
    park(w)
}
