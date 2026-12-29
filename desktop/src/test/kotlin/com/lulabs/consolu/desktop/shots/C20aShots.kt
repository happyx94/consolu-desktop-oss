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
import com.lulabs.consolu.core.sftp.ResumePlan
import com.lulabs.consolu.desktop.e2e.ReconnectE2E
import com.lulabs.consolu.desktop.session.Reconnect
import com.lulabs.consolu.desktop.session.SidePanel
import com.lulabs.consolu.desktop.session.SplitDir
import com.lulabs.consolu.desktop.sftp.SftpSession
import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.service.SessionState
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * 0.1.20 "Reliability", real mouse / keyboard input against the test bed through a TCP proxy the harness controls:
 *  - a dropped link shows "Reconnecting… (attempt N, next in X s)" with Cancel / Reconnect now; clicking Reconnect now
 *    reconnects at once; the terminal keeps its scrollback and gets a "— reconnected HH:MM —" divider; typing works;
 *  - negative controls: Cancel (a user disconnect) stops reconnecting for good; after a sign-in failure nothing retries;
 *  - Files: a slow upload shows speed + time left; Keep partial keeps the .part, Resume finishes it, a cut mid-upload
 *    resumes on its own after the auto-reconnect; both files match the source sha256;
 *  - split tab: the side panel stays with the pane it was opened on ("Files for Pane 1 · …"), Port forwards lists
 *    every pane's forwards with their pane;
 *  - Host editor shows "Reconnect automatically"; strip in dark and light.
 * `:desktop:c20aShots` (Xvfb + test bed). Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL.
 */
@Volatile private var cWin: java.awt.Window? = null
private val cRes = ArrayList<String>()
private lateinit var proxy: ReconnectE2E.CutProxy

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/c20ashots" }).apply { mkdirs() }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-c20a").toFile()
    proxy = ReconnectE2E.CutProxy(2222)
    installSessionEngine()
    val app = AppState.create(dir)
    val raw = File(secrets, "id_ed25519").readBytes()
    val labKey = try { app.stores.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, "Lab key", "import", false).id } finally { raw.fill(0) }
    val now = System.currentTimeMillis()
    val bed = app.stores.hosts.save(Host(id = newId(), name = "lab-box", hostname = "127.0.0.1", port = proxy.port, username = "consolu", group = "Lab",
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
                try { drive(app, engine, bed, out, dir) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    File(out, "checks.txt").writeText(cRes.joinToString("\n") + "\n")
                    try { engine.shutdown() } catch (_: Throwable) { }
                    try { proxy.close() } catch (_: Throwable) { }
                    dir.deleteRecursively()
                    exitProcess(if (cRes.any { it.startsWith("CHECK FAIL") }) 2 else code)
                }
            }.apply { isDaemon = true }.start()
        }
    }
}

private fun sha(f: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    f.inputStream().buffered(1 shl 20).use { i -> val b = ByteArray(1 shl 20); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
    return md.digest().joinToString("") { "%02x".format(it) }
}
private fun remoteSha(s: SftpSession, path: String): String = try {
    val md = MessageDigest.getInstance("SHA-256")
    s.fs!!.openRead(path, 0).use { i -> val b = ByteArray(1 shl 20); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
    md.digest().joinToString("") { "%02x".format(it) }
} catch (e: Exception) { "error: $e" }

private fun drive(app: AppState, engine: SessionEngine, bed: Host, out: File, dir: File) {
    waitUntil(20_000) { cWin?.isShowing == true }
    Thread.sleep(2500)
    val w = cWin!!
    val sc = scale(w)
    val tag = "s" + (if (sc % 1.0 == 0.0) sc.toInt().toString() else sc.toString())
    sw { app.modals.clear(); app.setTheme(Theme.DARK); app.setLanguage("en") }

    // ================================================================ auto-reconnect
    lateinit var a: Tab
    sw { a = engine.openTab(bed); app.nav = Nav.SESSIONS }
    ck("[$tag] lab-box connects through the proxy", waitUntil(40_000) { live(a) } && waitUntil(10_000) { screenOf(a).isNotBlank() })
    Thread.sleep(800)
    at(w, "term-pad", 0.5, 0.6)?.let { click(it) }
    ck("[$tag] typing runs a command", run(a, "echo BEFORE_$((1+1))", "BEFORE_2"))

    proxy.refuse = true
    proxy.cut()
    ck("[$tag] a drop → the tab shows Reconnecting (strip with Cancel + Reconnect now)",
        waitUntil(10_000) { a.info?.state == SessionState.RECONNECTING } &&
            waitUntil(5_000) { rect("reconnect-now:${a.id}") != null && rect("reconnect-cancel:${a.id}") != null })
    waitUntil(15_000) { (a.info?.attempt ?: 0) >= 3 && a.info?.nextRetryAtMs != null }
    val line = Reconnect.line(a.info, System.currentTimeMillis()) ?: ""
    ck("[$tag] strip text \"$line\"", Regex("""Reconnecting… \(attempt \d+, next in \d+ s\)""").matches(line))
    ck("[$tag] the terminal and its scrollback stay while reconnecting", a.terminal != null && screenOf(a).contains("BEFORE_2"))
    shot(w, File(out, "c20a-01-reconnecting-dark-$tag.png"), 400)
    sw { app.setTheme(Theme.LIGHT) }
    shot(w, File(out, "c20a-02-reconnecting-light-$tag.png"), 900)
    sw { app.setTheme(Theme.DARK) }
    sw { app.setLanguage("zh_TW") }
    Thread.sleep(600)
    val zh = Reconnect.line(a.info, System.currentTimeMillis()) ?: ""
    ck("[$tag] zh-TW strip \"$zh\"", zh.startsWith("重新連線中") || zh.startsWith("等待網路"))
    shot(w, File(out, "c20a-03-reconnecting-zh-$tag.png"), 400)
    sw { app.setLanguage("en") }
    Thread.sleep(400)

    // Reconnect now (real click) while the next scheduled try is seconds away
    proxy.refuse = false
    val due = a.info?.nextRetryAtMs ?: 0
    val t0 = System.currentTimeMillis()
    at(w, "reconnect-now:${a.id}")?.let { click(it) }
    ck("[$tag] Reconnect now reconnects at once (before the scheduled try)", waitUntil(8_000) { live(a) && a.info?.state == SessionState.CONNECTED } &&
        (System.currentTimeMillis() < due || System.currentTimeMillis() - t0 < 3_000))
    ck("[$tag] the terminal shows the \"— reconnected HH:MM —\" divider", waitUntil(8_000) { Regex("— reconnected \\d\\d:\\d\\d —").containsMatchIn(screenOf(a)) })
    ck("[$tag] … and kept the old output above it", screenOf(a).let { s -> s.indexOf("BEFORE_2") in 0 until s.indexOf("— reconnected") })
    at(w, "term-pad", 0.5, 0.6)?.let { click(it) }
    ck("[$tag] typing works on the new shell", run(a, "echo AFTER_$((2+2))", "AFTER_4"))
    shot(w, File(out, "c20a-04-reconnected-$tag.png"), 400)

    // auto: a short outage heals with no click
    proxy.cut()
    ck("[$tag] a plain drop reconnects on its own", waitUntil(10_000) { a.info?.state == SessionState.RECONNECTING || !live(a) } && waitUntil(30_000) { live(a) && a.info?.state == SessionState.CONNECTED })

    // negative control 1: Cancel (user disconnect) → never again
    proxy.refuse = true
    proxy.cut()
    waitUntil(10_000) { rect("reconnect-cancel:${a.id}") != null && a.info?.state == SessionState.RECONNECTING }
    Thread.sleep(400)
    at(w, "reconnect-cancel:${a.id}")?.let { click(it) }
    val n1 = proxy.accepted.get()
    proxy.refuse = false
    Thread.sleep(7_000)
    ck("[$tag] negative control: after Cancel no reconnect attempt (${proxy.accepted.get() - n1} tries) and the tab stays down",
        proxy.accepted.get() == n1 && a.state != TabState.CONNECTED)
    shot(w, File(out, "c20a-05-cancelled-$tag.png"), 300)

    // negative control 2: sign-in refused on reconnect → stops, no loop
    sw { engine.reconnect(a.id) }
    waitUntil(30_000) { live(a) && a.info?.state == SessionState.CONNECTED }
    val bad = app.stores.keys.add(SshKeys.generate(comment = "c20a-unauthorized"), "unauthorized", "generate", false).id
    app.stores.hosts.save(app.stores.hosts.get(bed.id)!!.copy(auth = HostAuth.Key(bad)))
    val n2 = proxy.accepted.get()
    proxy.cut()
    waitUntil(30_000) { a.info?.state == SessionState.FAILED }
    val tries = proxy.accepted.get() - n2
    Thread.sleep(7_000)
    ck("[$tag] negative control: auth failure on reconnect → FAILED (${a.info?.failure}), $tries try, none after",
        a.info?.state == SessionState.FAILED && a.info?.failure?.name?.startsWith("AUTH") == true && proxy.accepted.get() - n2 == tries && tries in 1..2)
    shot(w, File(out, "c20a-06-auth-failed-$tag.png"), 300)
    app.stores.hosts.save(app.stores.hosts.get(bed.id)!!.copy(auth = bed.auth))
    sw { engine.reconnect(a.id) }
    ck("[$tag] Reconnect after fixing the key works", waitUntil(30_000) { live(a) && a.info?.state == SessionState.CONNECTED })

    // ================================================================ Files: big / resumable transfers
    sw { engine.activate(a.id) }
    val s = run { var x: SftpSession? = null; sw { x = engine.files(a); a.panel = SidePanel.FILES }; x!! }
    waitUntil(20_000) { s.phase == SftpSession.Phase.READY }
    val rd = s.home.trimEnd('/') + "/c20a-demo"
    try { s.fs!!.mkdir(rd) } catch (_: Exception) { }
    sw { s.cd(rd) }
    Thread.sleep(800)
    val src = File(dir, "dataset.bin")
    src.outputStream().buffered().use { o -> val b = ByteArray(1 shl 20); val r = SecureRandom(); repeat(32) { r.nextBytes(b); o.write(b) } }
    proxy.bytesPerSec = 2L shl 20
    sw { s.clearFinished(); s.upload(listOf(src), rd, com.lulabs.consolu.desktop.sftp.UploadConflicts.Choice.REPLACE) }
    ck("[$tag] the upload row shows speed and time left", waitUntil(20_000) { s.transfers.firstOrNull()?.let { it.speed > 0 && it.etaSec != null && it.done > 0 } == true })
    val t1 = s.transfers.first()
    shot(w, File(out, "c20a-07-transfer-speed-$tag.png"), 300)
    waitUntil(20_000) { t1.done > src.length() / 4 }
    at(w, "xfer-keep:${t1.id}")?.let { click(it) }
    ck("[$tag] Keep partial (click) stops it and keeps the .part", waitUntil(10_000) { t1.status == SftpSession.Status.KEPT } &&
        s.fs!!.list(rd).any { it.name == "dataset.bin" + ResumePlan.SUFFIX })
    shot(w, File(out, "c20a-08-transfer-kept-$tag.png"), 300)
    proxy.bytesPerSec = 4L shl 20
    at(w, "xfer-resume:${t1.id}")?.let { click(it) }
    ck("[$tag] Resume (click) continues from the .part and finishes", waitUntil(60_000) { t1.status == SftpSession.Status.DONE } && t1.resumedFrom > 0)
    ck("[$tag] the resumed file matches the source sha256", remoteSha(s, "$rd/dataset.bin") == sha(src))
    shot(w, File(out, "c20a-09-transfer-resumed-$tag.png"), 300)

    // cut mid-upload: waits for the connection, then resumes on its own after the auto-reconnect
    proxy.bytesPerSec = 2L shl 20
    sw { s.clearFinished(); s.upload(listOf(src), rd, com.lulabs.consolu.desktop.sftp.UploadConflicts.Choice.REPLACE) }
    waitUntil(20_000) { s.transfers.firstOrNull()?.let { it.status == SftpSession.Status.RUNNING && it.done > src.length() / 3 } == true }
    val t2 = s.transfers.first()
    proxy.cut()
    ck("[$tag] a drop mid-upload: the row waits for the connection", waitUntil(10_000) { t2.status == SftpSession.Status.WAITING || t2.resumedFrom > 0 || a.info?.state == SessionState.RECONNECTING })
    shot(w, File(out, "c20a-10-transfer-waiting-$tag.png"), 100)
    proxy.bytesPerSec = 0
    ck("[$tag] … and resumes on its own after the reconnect", waitUntil(90_000) { t2.status == SftpSession.Status.DONE } && t2.resumedFrom > 0)
    ck("[$tag] the auto-resumed file matches the source sha256", remoteSha(s, "$rd/dataset.bin") == sha(src))
    ck("[$tag] no .part left behind", s.fs!!.list(rd).none { it.name.endsWith(ResumePlan.SUFFIX) })
    ck("[$tag] Files is back on the new connection", waitUntil(10_000) { s.phase == SftpSession.Phase.READY })
    try { s.fs?.removeTree(rd) } catch (_: Exception) { }
    src.delete()

    // ================================================================ split tab: panel stays with its pane
    lateinit var b: Tab
    sw { b = engine.split(a.id, SplitDir.RIGHT)!! }
    ck("[$tag] the split pane connects", waitUntil(30_000) { live(b) })
    sw { engine.activate(a.id) }
    waitUntil(5_000) { engine.panelOwner(a.group) === a }
    ck("[$tag] split: the panel names its pane (\"Files for Pane 1 · …\")", waitUntil(5_000) { rect("panel-owner") != null } && engine.paneLabel(a).startsWith("Pane 1"))
    at(w, "term-pad", 0.8, 0.6)?.let { click(it) }
    Thread.sleep(600)
    ck("[$tag] focusing the other pane leaves Files on pane 1", engine.panelOwner(a.group) === a && a.panel == SidePanel.FILES)
    shot(w, File(out, "c20a-11-panel-owner-$tag.png"), 400)
    // a forward on pane 2 shows up in pane 1's Port forwards list, named by its pane
    val port = java.net.ServerSocket(0).use { it.localPort }
    val l = java.util.concurrent.CountDownLatch(1)
    engine.forwards.start(b.sessionId!!, ForwardSpec("c20a-l", ForwardKind.LOCAL, port, "localhost", 22)) { l.countDown() }
    l.await(20, java.util.concurrent.TimeUnit.SECONDS)
    sw { a.panel = SidePanel.FORWARDS; engine.activate(a.id) }
    Thread.sleep(1200)
    ck("[$tag] Port forwards on pane 1 lists pane 2's forward", engine.panesOf(a.group).flatMap { p -> p.sessionId?.let { engine.forwards.list(it) }.orEmpty() }.any { it.spec.id == "c20a-l" } && rect("panel-owner") != null)
    shot(w, File(out, "c20a-12-forwards-all-panes-$tag.png"), 400)
    sw { a.panel = SidePanel.NONE }

    // ================================================================ host editor
    sw { com.lulabs.consolu.desktop.ui.hosts.openHostEditor(app, bed.id, com.lulabs.consolu.desktop.session.HostFocus.PORT) }
    ck("[$tag] the host editor has \"Reconnect automatically\"", waitUntil(5_000) { rect("editor-autoreconnect") != null })
    shot(w, File(out, "c20a-13-editor-$tag.png"), 600)
    sw { app.modals.clear() }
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
private fun rect(name: String): Rectangle? = UiProbe.rects[name]
private fun active(engine: SessionEngine): Tab? = engine.tabById(engine.activeId)
private fun live(t: Tab?) = t != null && t.state == TabState.CONNECTED && t.terminal != null

/** Runs [cmd] in the focused terminal and waits for [marker] in [tab]'s screen. */
private fun run(tab: Tab?, cmd: String, marker: String): Boolean { type(cmd + "\n"); return waitUntil(10_000) { screenOf(tab).contains(marker) } }
