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
import com.lulabs.consolu.desktop.session.SidePanel
import com.lulabs.consolu.desktop.session.SplitDir
import com.lulabs.consolu.desktop.sftp.SftpSession
import java.lang.management.ManagementFactory

/**
 * 0.1.20 leak / soak check against the test bed (Xvfb): a warm-up, then a baseline of threads, open file descriptors
 * (/proc/self/fd), JSch sessions (their reader threads) and channels (JSch's channel pool) and heap after GC; then
 * 50 × open a tab + split a pane + close both, 50 × open / close Files (new SFTP channel each time), a 1,000,000-line
 * output burst; everything closed, the numbers must come back to the baseline within a small tolerance.
 * args[1] = minutes of the "long session" run (0 = skip): one tab printing a line every second for that long, sampled
 * every minute; heap must stay bounded (the scrollback cap) and the baseline must come back after it closes.
 * Prints `CHECK PASS|FAIL …` and `SOAK …` lines; exit 2 on any FAIL.
 */
@Volatile private var cWin: java.awt.Window? = null
private val cRes = ArrayList<String>()

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/soak" }).apply { mkdirs() }
    val longMin = args.getOrElse(1) { "0" }.toIntOrNull() ?: 0
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-soak").toFile()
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
                try { drive(app, engine, bed, out, longMin) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    File(out, "checks.txt").writeText(cRes.joinToString("\n") + "\n")
                    try { engine.shutdown() } catch (_: Throwable) { }
                    dir.deleteRecursively()
                    exitProcess(if (cRes.any { it.startsWith("CHECK FAIL") }) 2 else code)
                }
            }.apply { isDaemon = true }.start()
        }
    }
}

private data class Snap(val threads: Int, val fds: Int, val jschSessions: Int, val jschChannels: Int, val heapMb: Long) {
    override fun toString() = "threads=$threads fds=$fds jschSessions=$jschSessions jschChannels=$jschChannels heap=${heapMb}MB"
}

/** The JSch Session a thread runs, if any: its Runnable, or a field of a wrapping Runnable (JSch's thread factory). */
private fun sessionOf(t: Thread): Any? {
    val target = try { Thread::class.java.getDeclaredField("target").apply { isAccessible = true }.get(t) } catch (_: Throwable) { null } ?: return null
    if (target.javaClass.name == "com.jcraft.jsch.Session") return target
    for (f in target.javaClass.declaredFields) try {
        f.isAccessible = true
        val v = f.get(target)
        if (v != null && v.javaClass.name == "com.jcraft.jsch.Session") return v
    } catch (_: Throwable) { }
    return null
}

/** Live JSch sessions (one "Connect thread" reader each) and the channels open on them. */
private fun jsch(): Pair<Int, Int> {
    val chans = try { Class.forName("com.jcraft.jsch.Session").getDeclaredField("channels").apply { isAccessible = true } } catch (_: Throwable) { null }
    var sessions = 0; var channels = 0; var unknown = false
    for (t in Thread.getAllStackTraces().keys) {
        if (!t.isAlive || !t.name.startsWith("Connect thread")) continue
        sessions++
        val js = sessionOf(t)
        val n = try { (chans?.get(js) as? Collection<*>)?.size } catch (_: Throwable) { null }
        if (n == null) unknown = true else channels += n
    }
    return sessions to (if (unknown) -1 else channels)
}

private fun snap(settleMs: Long = 3000): Snap {
    Thread.sleep(settleMs)
    val rt = Runtime.getRuntime()
    repeat(3) { System.gc(); Thread.sleep(200) }
    val threads = ManagementFactory.getThreadMXBean().threadCount
    val fds = File("/proc/self/fd").list()?.size ?: -1
    val (js, jc) = jsch()
    return Snap(threads, fds, js, jc, (rt.totalMemory() - rt.freeMemory()) shr 20)
}

private fun threadNames(): Map<String, Int> = Thread.getAllStackTraces().keys.filter { it.isAlive }
    .groupingBy { it.name.replace(Regex("\\d+"), "#") }.eachCount()

private fun settleBack(base: Snap, what: String, tolThreads: Int = 3, tolFds: Int = 6, tolHeapMb: Long = 48): Snap {
    // closed sessions wind down asynchronously: give them up to 30 s to get back
    var s = snap()
    val end = System.currentTimeMillis() + 30_000
    while (System.currentTimeMillis() < end && (s.threads > base.threads + tolThreads || s.fds > base.fds + tolFds || s.jschSessions > base.jschSessions ||
            s.jschChannels > base.jschChannels || s.heapMb > base.heapMb + tolHeapMb)) s = snap(2000)
    println("SOAK $what: $s (baseline $base)")
    ck("$what: threads back to baseline (${s.threads} vs ${base.threads}, tol $tolThreads)", s.threads <= base.threads + tolThreads)
    ck("$what: open fds back to baseline (${s.fds} vs ${base.fds}, tol $tolFds)", s.fds <= base.fds + tolFds)
    ck("$what: JSch sessions back to baseline (${s.jschSessions} vs ${base.jschSessions})", s.jschSessions <= base.jschSessions)
    ck("$what: JSch channels back to baseline (${s.jschChannels} vs ${base.jschChannels})", s.jschChannels <= base.jschChannels)
    ck("$what: heap after GC back to baseline (${s.heapMb} MB vs ${base.heapMb} MB, tol $tolHeapMb)", s.heapMb <= base.heapMb + tolHeapMb)
    if (s.threads > base.threads + tolThreads) println("SOAK threads now: " + threadNames())
    return s
}

private fun sendLine(t: Tab, line: String) {
    val c = t.terminal?.connector ?: throw IllegalStateException("no connector")
    c.write(line + "\r")
}

private fun drive(app: AppState, engine: SessionEngine, bed: Host, out: File, longMin: Int) {
    waitUntil(20_000) { cWin?.isShowing == true }
    Thread.sleep(2500)
    val w = cWin!!
    sw { app.modals.clear(); app.setTheme(Theme.DARK); app.setLanguage("en"); app.nav = Nav.SESSIONS }
    val report = StringBuilder()

    // ---- warm-up (class loading, pools, fonts): one of everything, then the baseline
    run {
        lateinit var t: Tab
        sw { t = engine.openTab(bed) }
        waitUntil(40_000) { live(t) }
        sw { engine.activate(t.id) }
        val s = run { var x: SftpSession? = null; sw { x = engine.files(t); t.panel = SidePanel.FILES }; x!! }
        waitUntil(20_000) { s.phase == SftpSession.Phase.READY }
        lateinit var p: Tab
        sw { p = engine.split(t.id, SplitDir.RIGHT)!! }
        waitUntil(30_000) { live(p) }
        sw { engine.closeFiles(t); engine.close(p.id) }
        Thread.sleep(500)
        sw { engine.close(t.id) }
        waitUntil(10_000) { engine.groupIds().isEmpty() }
    }
    val before = threadNames()
    val base = snap(5000)
    // the counters must see a live session (else a "0 = 0" pass means nothing)
    run {
        lateinit var t: Tab
        sw { t = engine.openTab(bed) }
        waitUntil(40_000) { live(t) }
        val s = run { var x: SftpSession? = null; sw { x = engine.files(t) }; x!! }
        waitUntil(20_000) { s.phase == SftpSession.Phase.READY }
        val one = snap(500)
        println("SOAK one tab + Files open: $one")
        ck("the probes see a live session (JSch sessions ${one.jschSessions} >= 1, channels ${one.jschChannels} >= 2)", one.jschSessions >= 1 && one.jschChannels >= 2)
        sw { engine.closeFiles(t); engine.close(t.id) }
        waitUntil(10_000) { engine.groupIds().isEmpty() }
    }
    println("SOAK baseline: $base")
    report.append("baseline: $base\n")

    // ---- 50 × tab + pane open / close
    val t0 = System.currentTimeMillis()
    var okTabs = 0
    for (i in 1..50) {
        lateinit var t: Tab
        sw { t = engine.openTab(bed) }
        if (!waitUntil(40_000) { live(t) }) { println("SOAK tab $i did not connect: ${t.info?.state} ${t.info?.failure}"); sw { engine.close(t.id) }; continue }
        lateinit var p: Tab
        sw { p = engine.split(t.id, SplitDir.RIGHT)!! }
        val paneOk = waitUntil(40_000) { live(p) }
        sw { engine.close(p.id) }
        Thread.sleep(150)
        sw { engine.close(t.id) }
        waitUntil(10_000) { engine.groupIds().isEmpty() }
        if (paneOk) okTabs++
        if (i % 10 == 0) println("SOAK tabs $i/50: ${snap(0)}")
    }
    ck("50 × tab + split pane opened (each connected) and closed ($okTabs/50, ${(System.currentTimeMillis() - t0) / 1000} s)", okTabs == 50)
    report.append("after 50 tabs+panes: ${settleBack(base, "after 50 tabs + panes")}\n")

    // ---- 50 × Files open / close (a new SFTP channel each time) on one tab
    lateinit var t: Tab
    sw { t = engine.openTab(bed) }
    ck("files tab connects", waitUntil(40_000) { live(t) })
    sw { engine.activate(t.id) }
    var okFiles = 0
    for (i in 1..50) {
        val s = run { var x: SftpSession? = null; sw { x = engine.files(t); t.panel = SidePanel.FILES }; x }
        if (s != null && waitUntil(20_000) { s.phase == SftpSession.Phase.READY } && s.entries.isNotEmpty()) okFiles++
        sw { engine.closeFiles(t) }
        Thread.sleep(100)
    }
    ck("50 × Files opened (listed) and closed ($okFiles/50)", okFiles == 50)

    // ---- 1,000,000-line burst in the same tab
    Thread.sleep(500)
    at(w, "term-pad", 0.5, 0.6)?.let { click(it) }
    val b0 = System.currentTimeMillis()
    // straight to the session (the soak is about leaks, not typing): Robot focus isn't guaranteed after 100 panel toggles
    sendLine(t, "seq 1 1000000; echo BURST_$((500+5))")
    val burstOk = waitUntil(600_000) { screenOf(t).contains("BURST_505") }
    val burstS = (System.currentTimeMillis() - b0) / 1000.0
    ck("1,000,000-line burst rendered to the end (${"%.1f".format(burstS)} s)", burstOk)
    val afterBurst = snap(1000)
    println("SOAK during (1 tab open after burst): $afterBurst")
    ck("heap with the burst's scrollback stays bounded (${afterBurst.heapMb} MB)", afterBurst.heapMb < base.heapMb + 200)
    sw { engine.close(t.id) }
    waitUntil(10_000) { engine.groupIds().isEmpty() }
    report.append("burst: ${"%.1f".format(burstS)} s, heap with it open ${afterBurst.heapMb} MB\n")
    report.append("after files + burst: ${settleBack(base, "after 50 × Files + 1M-line burst")}\n")

    // ---- long session
    if (longMin > 0) {
        lateinit var lt: Tab
        sw { lt = engine.openTab(bed) }
        ck("long-session tab connects", waitUntil(40_000) { live(lt) })
        Thread.sleep(500)
        at(w, "term-pad", 0.5, 0.6)?.let { click(it) }
        sendLine(lt, "i=0; while true; do i=$((i+1)); echo \"tick \$i $(date +%T) $(head -c 60 /dev/urandom | base64 -w0)\"; sleep 1; done")
        val start = System.currentTimeMillis()
        val heaps = ArrayList<Long>()
        var minute = 0
        while (System.currentTimeMillis() - start < longMin * 60_000L) {
            Thread.sleep(60_000); minute++
            val s = snap(0)
            heaps.add(s.heapMb)
            println("SOAK long ${minute}m: $s state=${lt.info?.state}")
            report.append("long ${minute}m: $s\n")
        }
        val stillLive = live(lt) && lt.info?.state == com.lulabs.consolu.service.SessionState.CONNECTED
        ck("long session ($longMin min) stayed connected and printing", stillLive && screenOf(lt).contains("tick "))
        val firstHalf = heaps.take(heaps.size / 2).maxOrNull() ?: 0
        val secondHalf = heaps.drop(heaps.size / 2).maxOrNull() ?: 0
        ck("long session heap bounded (max first half $firstHalf MB, second half $secondHalf MB)", secondHalf <= firstHalf + 48)
        lt.terminal?.connector?.write("\u0003")
        sw { engine.close(lt.id) }
        waitUntil(10_000) { engine.groupIds().isEmpty() }
        report.append("after long: ${settleBack(base, "after the $longMin-min session")}\n")
    }
    val after = threadNames()
    val grown = after.filter { (k, v) -> v > (before[k] ?: 0) }
    if (grown.isNotEmpty()) println("SOAK thread groups above warm-up: $grown")
    File(out, "soak.txt").writeText(report.toString() + "checks:\n" + cRes.joinToString("\n") + "\n")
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
