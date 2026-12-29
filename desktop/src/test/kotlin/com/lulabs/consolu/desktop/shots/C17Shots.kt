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
 * 0.1.17 real-PC findings, driven with real mouse input: Files wheel scroll to the last row, double-click opens a
 * file / enters a folder, the chosen sort survives refreshes / folder changes / leaving Sessions, a host card's
 * last-used right after its session closes (and the live tick), and a rail whose items never move when the last
 * session closes. `:desktop:c17Shots` (Xvfb + test bed, -Dconsolu.uiprobe=1). Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL.
 */
@Volatile private var cWin: java.awt.Window? = null
private val cRes = ArrayList<String>()

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/c17shots" }).apply { mkdirs() }
    val mode = args.getOrElse(1) { "all" }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-c17").toFile()
    installSessionEngine()
    val app = AppState.create(dir)
    val raw = File(secrets, "id_ed25519").readBytes()
    val keyId = try { app.stores.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, "Lab key", "import", false).id } finally { raw.fill(0) }
    val now = System.currentTimeMillis()
    fun mk(n: String) = app.stores.hosts.save(Host(id = newId(), name = n, hostname = "127.0.0.1", port = 2222, username = "consolu", group = "Lab",
        auth = HostAuth.Key(keyId), createdAt = now, updatedAt = now))
    val bed = mk("lab-box"); mk("build-runner")
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            cWin = w
            Thread {
                var code = 0
                try { drive(app, engine, bed, out, mode) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    File(out, "checks.txt").writeText(cRes.joinToString("\n") + "\n")
                    try { engine.shutdown() } catch (_: Throwable) { }
                    dir.deleteRecursively()
                    exitProcess(if (cRes.any { it.contains("FAIL") }) 2 else code)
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
private val robot by lazy { Robot().apply { autoDelay = 20 } }
private fun at(w: java.awt.Window, name: String, fx: Double = 0.5, fy: Double = 0.5): java.awt.Point? {
    val r = UiProbe.rects[name] ?: return null
    val c = content(w); val s = scale(w)
    return java.awt.Point(c.x + ((r.x + r.width * fx) / s).toInt(), c.y + ((r.y + r.height * fy) / s).toInt())
}
private fun move(p: java.awt.Point) { robot.mouseMove(p.x, p.y); Thread.sleep(200) }
private fun press() { robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK) }
private fun click(p: java.awt.Point) { move(p); press(); Thread.sleep(500) }
/** Two presses [gapMs] apart (Windows' default double-click time is 500 ms; a relaxed double-click takes 300–450 ms). */
private fun doubleClick(p: java.awt.Point, gapMs: Long) { move(p); press(); Thread.sleep(gapMs); press(); Thread.sleep(700) }
private fun park(w: java.awt.Window) { val c = content(w); move(java.awt.Point(c.x + 46, c.y + c.height - 30)) }

/** Index of every composed `file-name:f###.txt` row whose probe moved since [UiProbe.rects] was cleared, sorted. */
private fun composedRows(): List<Int> = UiProbe.rects.keys.mapNotNull { k -> Regex("file-name:f(\\d{3})(\\.txt|-.*)").matchEntire(k)?.groupValues?.get(1)?.toInt() }.sorted()
private fun clearRows() { UiProbe.rects.keys.filter { it.startsWith("file-name:") || it.startsWith("file-date:") || it.startsWith("file-menu:") }.forEach { UiProbe.rects.remove(it) } }

private const val N_FILES = 80


private fun rect(name: String) = UiProbe.rects[name]
/** Last-row probe inside the visible list (probes are window pixels; the list rect bounds what's on screen). */
/** [name] = "file-name:<file>": that row is fully inside the list viewport (the panel reports its visible rows). */
private fun rowVisible(name: String): Boolean = UiProbe.texts["files-visible"].orEmpty().split('\n').contains(name.removePrefix("file-name:"))
private fun visibleSpan(): String = UiProbe.texts["files-visible"].orEmpty().split('\n').let { "${it.firstOrNull()}..${it.lastOrNull()}" }
private fun freshRows(settle: Long = 600): Unit { Thread.sleep(settle) }
private fun hostStatus(name: String) = UiProbe.texts["host-status:$name"]

private fun drive(app: AppState, engine: SessionEngine, bed: Host, out: File, mode: String) {
    waitUntil(20_000) { cWin?.isShowing == true }
    Thread.sleep(2500)
    val w = cWin!!
    val sc = scale(w)
    val tag = "s" + (if (sc % 1.0 == 0.0) sc.toInt().toString() else sc.toString())
    sw { app.modals.clear(); app.setTheme(Theme.DARK); app.setLanguage("en"); app.nav = Nav.HOSTS }
    Thread.sleep(1200)
    sw { app.connect(bed) }
    val tab = engine.tabObjects.first { it.host.id == bed.id }
    ck("[$tag] connected to the test bed", waitUntil(40_000) { tab.state == TabState.CONNECTED })
    val s = run { var x: SftpSession? = null; sw { x = engine.files(tab); tab.panel = SidePanel.FILES }; x!! }
    ck("[$tag] Files ready", waitUntil(20_000) { s.phase == SftpSession.Phase.READY })
    val home = s.home.trimEnd('/')
    val base = "$home/c17-files"
    try { s.fs!!.removeTree(base) } catch (_: Exception) { }
    s.fs!!.mkdir(base)
    s.fs!!.mkdir("$base/sub-folder")
    for (i in 1..N_FILES) {
        val n = if (mode == "diaglong") "f%03d-com.google.Chrome.a-really-long-name-clipped.txt".format(i) else "f%03d.txt".format(i)
        s.fs!!.upload("file $i\n".byteInputStream(), ("file $i\n").length.toLong(), "$base/$n", ConflictPolicy.REPLACE)
    }
    sw { s.cd(base) }
    waitUntil(8_000) { s.cwd == base && s.entries.size == N_FILES + 1 }
    Thread.sleep(1500)
    if (mode.startsWith("diag")) { wheel(w, s, out, mode); return }
    try {
        filesChecks(app, engine, w, tab, s, base, out, tag)
        hostAndRailChecks(app, engine, w, bed, tab, out, tag)
    } finally {
        try { s.fs?.removeTree(base) } catch (_: Exception) { }
    }
}

private fun filesChecks(app: AppState, engine: SessionEngine, w: java.awt.Window, tab: com.lulabs.consolu.desktop.session.Tab, s: SftpSession, base: String, out: File, tag: String) {
    // ---- 1. wheel: real notches over the list reach the last row, and every pass moves the list on
    sw { com.lulabs.consolu.desktop.sftp.FilesPrefs.get().choose(com.lulabs.consolu.desktop.sftp.FileSort.Order()) }
    Thread.sleep(600)
    val p = at(w, "file-date:f005.txt")
    ck("[$tag] file rows on screen", p != null && rect("files-list") != null)
    if (p == null) return
    move(p)
    var stalled = 0; var lastFirst = -1; var reached = false
    for (batch in 1..60) {
        for (i in 1..3) { robot.mouseWheel(1); Thread.sleep(40) }
        Thread.sleep(500)   // human pause: the hovered cell's tooltip gets time to show
        if (rowVisible("file-name:f%03d.txt".format(N_FILES))) { reached = true; break }
        val firstVis = UiProbe.texts["files-visible"].orEmpty().split('\n').firstOrNull() ?: ""
        val idx = Regex("f(\\d{3})").find(firstVis)?.groupValues?.get(1)?.toInt() ?: 0
        if (idx <= lastFirst) stalled++
        lastFirst = idx
    }
    ck("[$tag] wheel reaches the last row (f%03d) in a %d-row folder, stalls=%d".format(N_FILES, N_FILES + 1, stalled), reached && stalled == 0)
    shot(w, File(out, "c17-01-files-wheel-end-$tag.png"), 400)
    // ---- scrollbar: back to the top with the wheel, then drag the thumb to the bottom
    move(p); for (i in 1..30) { for (j in 1..3) { robot.mouseWheel(-1); Thread.sleep(30) }; Thread.sleep(150) }
    freshRows(1500)
    println("after wheel up: ${visibleSpan()}")
    ck("[$tag] wheel up returns to the first row", rowVisible("file-name:f001.txt") || rect("file-name:sub-folder")?.let { rowVisible("file-name:sub-folder") } == true)
    val bar = rect("files-scrollbar")
    ck("[$tag] Files scrollbar on screen", bar != null && bar.height > 0)
    if (bar != null) {
        val c = content(w); val sc = scale(w)
        val x = c.x + ((bar.x + bar.width / 2.0) / sc).toInt()
        move(java.awt.Point(x, c.y + ((bar.y + 6 * sc) / sc).toInt()))
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
        for (k in 1..20) { robot.mouseMove(x, c.y + ((bar.y + bar.height * k / 20.0) / sc).toInt()); Thread.sleep(30) }
        robot.mouseMove(x, c.y + ((bar.y + bar.height + 40 * sc) / sc).toInt()); Thread.sleep(200)
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        freshRows(800)
        ck("[$tag] scrollbar drag reaches the last row", rowVisible("file-name:f%03d.txt".format(N_FILES)))
        shot(w, File(out, "c17-02-files-scrollbar-end-$tag.png"), 300)
    }
    // back to the top: another folder and back (a folder change starts at the top)
    sw { s.cd("$base/sub-folder") }; waitUntil(5_000) { s.cwd == "$base/sub-folder" }
    sw { s.cd(base) }; waitUntil(5_000) { s.cwd == base }
    freshRows(1200)
    ck("[$tag] a folder change starts at the top", rowVisible("file-name:sub-folder"))

    // ---- 2. single click selects, double-click opens (file → editor, folder → enter)
    fun editorOpen(name: String) = engine.editors.open.any { it.doc.path.endsWith("/$name") }
    val f1 = at(w, "file-name:f001.txt", 0.3)
    ck("[$tag] f001 row on screen", f1 != null)
    if (f1 != null) {
        click(f1); Thread.sleep(1200)
        ck("[$tag] single click on a file selects it, opens nothing", !editorOpen("f001.txt") && s.cwd == base)
        shot(w, File(out, "c17-03-files-selected-$tag.png"), 300)
        for (gap in listOf(150L, 420L)) {
            sw { engine.editors.closeAll() }
            Thread.sleep(800)
            doubleClick(f1, gap)
            ck("[$tag] double-click (${gap} ms apart) on a file opens it in the editor", waitUntil(8_000) { editorOpen("f001.txt") })
            if (gap == 420L) shot(w, File(out, "c17-04-files-dblclick-editor-$tag.png"), 800)
        }
        sw { engine.editors.closeAll() }
        Thread.sleep(800)
    }
    freshRows(500)
    val sub = at(w, "file-name:sub-folder", 0.3)
    ck("[$tag] sub-folder row on screen", sub != null)
    if (sub != null) {
        click(sub); Thread.sleep(1000)
        ck("[$tag] single click on a folder selects it, stays in the folder", s.cwd == base)
        doubleClick(sub, 420L)
        ck("[$tag] double-click on a folder enters it (and the 2nd click doesn't open anything there)", waitUntil(5_000) { s.cwd == "$base/sub-folder" } && engine.editors.open.isEmpty())
        sw { s.cd(base) }
        waitUntil(5_000) { s.cwd == base }
        Thread.sleep(800)
    }
    // ⋮ still opens its menu (row clicks don't swallow it)
    freshRows(500)
    UiProbe.rects.remove("menu")
    at(w, "file-menu:f002.txt")?.let { click(it) }
    ck("[$tag] row ⋮ menu still opens", waitUntil(3_000) { UiProbe.rects["menu"] != null } && engine.editors.open.isEmpty())
    key(java.awt.event.KeyEvent.VK_ESCAPE); Thread.sleep(400); UiProbe.rects.remove("menu")

    // ---- 3. sort by Modified survives refreshes, folder changes, leaving Sessions
    fun sortIs(v: String) = waitUntil(3_000) { UiProbe.texts["files-sort"] == v }
    val mod = at(w, "files-sort:MODIFIED")
    ck("[$tag] Modified header on screen", mod != null)
    if (mod != null) {
        click(mod)
        ck("[$tag] click Modified → newest first", sortIs("MODIFIED:false"))
        sw { s.refreshQuiet() }; Thread.sleep(1500)
        s.fs!!.upload("x".byteInputStream(), 1, "$base/zz-new.tmp", ConflictPolicy.REPLACE)
        sw { s.refresh() }; waitUntil(5_000) { s.entries.any { it.name == "zz-new.tmp" } }; Thread.sleep(800)
        ck("[$tag] order kept after quiet + manual refresh (list changed)", sortIs("MODIFIED:false"))
        sw { s.cd("$base/sub-folder") }; waitUntil(5_000) { s.cwd == "$base/sub-folder" }; sw { s.up() }; waitUntil(5_000) { s.cwd == base }; Thread.sleep(800)
        ck("[$tag] order kept after entering a folder and going back up", sortIs("MODIFIED:false"))
        at(w, "rail:HOSTS")?.let { click(it) }; Thread.sleep(900)
        UiProbe.texts.remove("files-sort")
        at(w, "rail:SESSIONS")?.let { click(it) }; Thread.sleep(1500)
        ck("[$tag] order kept after Hosts → Sessions (panel rebuilt)", app.nav == Nav.SESSIONS && sortIs("MODIFIED:false"))
        ck("[$tag] order saved for the next start", com.lulabs.consolu.desktop.sftp.FilesPrefs.get().order == com.lulabs.consolu.desktop.sftp.FileSort.Order(com.lulabs.consolu.desktop.sftp.FileSort.Key.MODIFIED, false))
        shot(w, File(out, "c17-05-files-sorted-modified-$tag.png"), 600)
        sw { com.lulabs.consolu.desktop.sftp.FilesPrefs.get().choose(com.lulabs.consolu.desktop.sftp.FileSort.Order()) }
    }
    park(w)
}

private fun key(k: Int) { robot.keyPress(k); robot.keyRelease(k); Thread.sleep(150) }

private fun hostAndRailChecks(app: AppState, engine: SessionEngine, w: java.awt.Window, bed: Host, tab: com.lulabs.consolu.desktop.session.Tab, out: File, tag: String) {
    // ---- 4. host card: Connected while open, "just now" right after close, ticks without a navigation
    sw { val h = app.stores.hosts.get(bed.id)!!; app.stores.hosts.save(h.copy(lastConnectedAt = System.currentTimeMillis() - 12 * 60_000)) }
    sw { app.nav = Nav.HOSTS }
    park(w); Thread.sleep(1200)
    ck("[$tag] host card says Connected while its session is open (got '${hostStatus(bed.name)}')", waitUntil(3_000) { hostStatus(bed.name) == "Connected" })
    sw { app.nav = Nav.SESSIONS }
    Thread.sleep(1200)
    // rail positions with a session open
    val railBefore = listOf("SESSIONS", "HOSTS", "KEYS", "SNIPPETS").associateWith { rect("rail:$it")?.let { Rectangle(it) } }
    val hostsPt = at(w, "rail:HOSTS")
    sw { engine.close(tab.id) }
    ck("[$tag] last tab closed → Hosts", waitUntil(5_000) { engine.tabObjects.isEmpty() && app.nav == Nav.HOSTS })
    park(w); Thread.sleep(1200)
    val st = hostStatus(bed.name)
    ck("[$tag] host card says 'just now' right after the session closed (got '$st')", waitUntil(3_000) { hostStatus(bed.name) == "just now" })
    shot(w, File(out, "c17-06-host-just-now-$tag.png"), 300)

    // ---- 5. rail: Sessions stays, nothing moves; a click aimed at Hosts lands on Hosts
    for (k in railBefore.keys) UiProbe.rects.remove("rail:$k")
    sw { app.nav = Nav.SETTINGS }
    Thread.sleep(1200)
    val railAfter = railBefore.keys.associateWith { rect("rail:$it") }
    ck("[$tag] rail keeps Sessions with no tab open", railAfter["SESSIONS"] != null)
    ck("[$tag] rail items didn't move (${railBefore["HOSTS"]?.y} → ${railAfter["HOSTS"]?.y})", railBefore.all { (k, r) -> r != null && railAfter[k]?.y == r.y })
    if (hostsPt != null) {
        click(hostsPt); Thread.sleep(800)
        ck("[$tag] a click where Hosts was lands on Hosts (nav=${app.nav})", app.nav == Nav.HOSTS)
    }
    at(w, "rail:SESSIONS")?.let { move(it); shot(w, File(out, "c17-07-rail-no-sessions-tip-$tag.png"), 1100); click(it) }
    ck("[$tag] empty Sessions opens the host picker, stays off the empty Sessions view", waitUntil(3_000) { app.modals.any { it.tag == "palette" } } && app.nav == Nav.HOSTS)
    shot(w, File(out, "c17-08-rail-sessions-picker-$tag.png"), 600)
    key(java.awt.event.KeyEvent.VK_ESCAPE); Thread.sleep(600)
    sw { app.modals.clear() }

    // live tick: 50 s ago reads "just now", then turns into "1 min ago" with no navigation
    sw { val h = app.stores.hosts.get(bed.id)!!; app.stores.hosts.save(h.copy(lastConnectedAt = System.currentTimeMillis() - 50_000)) }
    park(w); Thread.sleep(1500)
    ck("[$tag] 50 s ago reads 'just now' (got '${hostStatus(bed.name)}')", hostStatus(bed.name) == "just now")
    val ticked = waitUntil(45_000) { hostStatus(bed.name) == "1 min ago" }
    ck("[$tag] …and ticks to '1 min ago' on its own (got '${hostStatus(bed.name)}')", ticked && app.nav == Nav.HOSTS)
}

private fun wheel(w: java.awt.Window, s: SftpSession, out: File, mode: String) {
    fun nm(i: Int) = UiProbe.rects.keys.firstOrNull { it.startsWith("file-name:f%03d".format(i)) }
    val c = content(w)
    val p = if (mode == "diaglong") nm(5)?.let { at(w, it, 0.3) } else at(w, "file-date:f005.txt")
    ck("file rows on screen", p != null)
    if (p == null) return
    move(p)
    for (batch in 1..20) {
        clearRows()
        if (mode == "diagchurn") { try { s.fs!!.upload("x".byteInputStream(), 1, s.cwd + "/churn-$batch.tmp", ConflictPolicy.REPLACE); if (batch > 2) s.fs!!.remove(s.cwd + "/churn-${batch - 2}.tmp") } catch (e: Exception) { println("churn $e") }; sw { s.refreshQuiet() } }
        for (i in 1..3) { robot.mouseWheel(1); Thread.sleep(40) }
        Thread.sleep(700)   // a human pause: hover tooltips get time to show
        val rows = composedRows()
        val vis = rows.filter { r -> nm(r)?.let { UiProbe.rects[it] }?.let { it.y >= 0 && it.y + it.height <= c.height * scale(w) } == true }
        println("diag batch $batch composed ${rows.firstOrNull()}..${rows.lastOrNull()} visible ${vis.firstOrNull()}..${vis.lastOrNull()}")
    }
    shot(w, File(out, "diag-wheel-$mode.png"), 300)
}
