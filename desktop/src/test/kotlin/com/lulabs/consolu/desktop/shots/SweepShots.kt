package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.window.application
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.AccessAuth
import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.HostColor
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.RouteOption
import com.lulabs.consolu.core.model.Snippet
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.ConsoluWindow
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.discovery.DiscoveryState
import com.lulabs.consolu.desktop.discovery.Found
import com.lulabs.consolu.desktop.installTerminalShortcuts
import com.lulabs.consolu.desktop.session.Broadcast
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.SidePanel
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.TabMenu
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.sftp.SftpSession
import com.lulabs.consolu.desktop.term.AppShortcut
import com.lulabs.consolu.desktop.term.Keymap
import com.lulabs.consolu.desktop.ui.common.UiProbe
import com.lulabs.consolu.desktop.ui.keys.DotSshUi
import com.lulabs.consolu.desktop.ui.settings.SettingsSection
import com.lulabs.consolu.service.Prompt
import com.lulabs.consolu.service.SessionState
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Window
import java.awt.event.InputEvent
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.Properties
import javax.accessibility.Accessible
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * 0.1.21 bar F, the polish sweep: every screen and dialog in EN and zh-TW, dark and light, at the JVM's UI scale
 * (`-PshotsScale=1|1.5|3`), main window 1280×800 logical. Each step writes `<out>/<lang>-<theme>/NN-name.png` and audits
 * the Compose semantics tree of what is on top (the open dialog, else the screen):
 *  - CLIP   a UI string (one from the string tables) is ellipsized or overflows its box, or its box is cut by a parent
 *           that isn't a scroll container;
 *  - OVER   two texts, or two controls that aren't nested, overlap;
 *  - OUT    a text or control reaches past the window and no scroll container holds it;
 *  - EN     a zh-TW screen shows a text that is an English sentence from the tables.
 * Data (host names, paths) may ellipsize; strings with placeholders are reported as WARN, not FAIL.
 * `:desktop:sweepShots` (Xvfb + test bed; -Dconsolu.uiprobe=1). Writes `issues.txt`, prints `CHECK PASS|FAIL …`;
 * exit 2 on any FAIL. -PsweepOnly=regex limits the steps; -PshotsLangs / -PsweepThemes limit the variants.
 */
@Volatile private var sWin: Window? = null
private val sRes = ArrayList<String>()
private val issues = ArrayList<String>()
private var outDir = File("/tmp/sweep")
private var variant = ""
private var step = 0
private val steps = HashMap<String, Int>()
private var only: Regex? = null
private var shotCount = 0

private val fakeFound = listOf(
    Found("build-box", "10.0.0.20", 22, "Ubuntu", tailnet = true, tailnetAddress = "build-box.tail1234.ts.net", sshOpen = true),
    Found("Lab Box", "10.0.0.7", 2222, "OpenSSH 9.8", user = "deploy"),
    Found("pi-garden", "10.0.0.31", 22, "Raspberry Pi OS"),
    Found("phone", "phone.tail1234.ts.net", 22, "Android", tailnet = true, tailnetAddress = "phone.tail1234.ts.net", sshOpen = false),
)

fun main(args: Array<String>) {
    outDir = File(args.getOrElse(0) { "/tmp/sweep" }).apply { mkdirs() }
    val langs = args.getOrElse(1) { "en,zh_TW" }.split(',').filter { it.isNotBlank() }
    val themes = args.getOrElse(2) { "dark,light" }.split(',').filter { it.isNotBlank() }
    only = args.getOrNull(3)?.takeIf { it.isNotBlank() && it != "all" }?.let { Regex(it) }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-sweep").toFile()
    val home = Files.createTempDirectory("consolu-sweep-home").toFile()
    val ssh = File(home, ".ssh").apply { mkdirs() }
    File(ssh, "config").writeText(
        "Host build\n  HostName build.example.com\n  User deploy\n\n" +
            "Host db-primary\n  HostName 10.20.0.5\n  Port 2200\n  ProxyJump build\n\n" +
            "Host lab\n  HostName 127.0.0.1\n  Port 2222\n  User consolu\n\n" +
            "Host nas\n  HostName nas.local\n"
    )
    System.setProperty("consolu.sshDir", ssh.path)
    installSessionEngine()
    val app = AppState.create(dir)
    val raw = File(secrets, "id_ed25519").readBytes()
    val labKey = try { app.stores.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, "Lab key", "import", false).id } finally { raw.fill(0) }
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
    DiscoveryState.reset()
    DiscoveryState.scanner = { fakeFound }
    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            sWin = w
            Thread {
                var code = 0
                try { drive(app, engine, labKey, langs, themes, w) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    File(outDir, "checks.txt").writeText(sRes.joinToString("\n") + "\n")
                    File(outDir, "issues.txt").writeText(issues.joinToString("\n") + "\n")
                    println("SWEEP shots=$shotCount issues=${issues.size} fail=${issues.count { it.startsWith("FAIL") }}")
                    try { Broadcast.stop(); Keymap.resetAll() } catch (_: Throwable) { }
                    try { engine.shutdown() } catch (_: Throwable) { }
                    dir.deleteRecursively(); home.deleteRecursively()
                    exitProcess(if (sRes.any { it.startsWith("CHECK FAIL") }) 2 else code)
                }
            }.apply { isDaemon = true }.start()
        }
    }
}

// ------------------------------------------------------------------------------------------------ the walk

private fun drive(app: AppState, engine: SessionEngine, labKey: String, langs: List<String>, themes: List<String>, w: Window) {
    waitUntil(20_000) { w.isShowing }
    sw { w.setSize(1280, 800); w.setLocation(0, 0) }
    Thread.sleep(2500)
    // Linux JDKs honour whole-number sun.java2d.uiScale only: 1.5 renders at 1 here (real 150% needs Windows)
    println("SWEEP ui scale ${scale(w)} (asked ${System.getProperty("sun.java2d.uiScale")})")
    val variants = langs.flatMap { l -> themes.map { th -> l to th } }
    fun each(block: (String, String) -> Unit) {
        for ((l, th) in variants) {
            variant = "$l-$th"; step = steps.getOrDefault(variant, 0)
            File(outDir, variant).mkdirs()
            sw { app.modals.clear(); app.setLanguage(l); app.setTheme(if (th == "dark") Theme.DARK else Theme.LIGHT) }
            Thread.sleep(700)
            block(l, th)
            steps[variant] = step
        }
    }

    // ---- 1. first run (no hosts): welcome, with the .ssh line, then with network finds
    each { _, _ ->
        sw { app.nav = Nav.HOSTS; app.updatePrefs { it.copy(findOnNetwork = false) }; DotSshUi.welcome = DotSshUi.WelcomeInfo(2, 1, 3) }
        cap("first-run")
        sw { app.updatePrefs { it.copy(findOnNetwork = true) }; DiscoveryState.scan(); DiscoveryState.expanded = true }
        waitUntil(4_000) { !DiscoveryState.scanning && DiscoveryState.found.isNotEmpty() }
        pages("first-run-found")
        sw { DotSshUi.welcome = null; app.updatePrefs { it.copy(findOnNetwork = false) } }
    }

    // ---- data: hosts in groups with colours, routes, forwards; a token; snippets; a generated key
    val now = System.currentTimeMillis()
    fun host(name: String, hn: String, group: String?, color: HostColor? = null, port: Int = 22, user: String = "deploy",
             auth: HostAuth = HostAuth.AskEveryTime, pinned: Boolean = false, route: Route = Route.Direct,
             alt: List<RouteOption> = emptyList(), fwd: List<ForwardSpec> = emptyList(), tags: List<String> = emptyList()) =
        app.stores.hosts.save(Host(id = newId(), name = name, hostname = hn, port = port, username = user, group = group, color = color, pinned = pinned,
            route = route, auth = auth, altRoutes = alt, forwards = fwd, tags = tags, createdAt = now, updatedAt = now))
    val lab = host("lab", "127.0.0.1", "Lab", HostColor.TEAL, 2222, "consolu", HostAuth.Key(labKey), pinned = true,
        fwd = listOf(ForwardSpec(newId(), ForwardKind.LOCAL, 18080, "localhost", 80), ForwardSpec(newId(), ForwardKind.DYNAMIC, 11080)))
    val build = host("build-server", "build.example.com", "Work", HostColor.PURPLE, tags = listOf("ci", "linux"))
    val tok = app.stores.cfIdentities.addServiceToken("Office token", "ssh.example.com", "a1b2c3d4.access".toCharArray(), "sweep-not-a-secret".toCharArray())
    val dbHost = host("db-primary-with-a-long-descriptive-name", "10.20.0.5", "Work", HostColor.RED, 2200, "postgres",
        route = Route.Jump(listOf(build.id)),
        alt = listOf(RouteOption(id = newId(), label = "Office", route = Route.CloudflareAccess("ssh.example.com", AccessAuth.ServiceToken(tok.id)), hostname = "localhost"),
            RouteOption(id = newId(), label = "lan-b", hostname = "192.0.2.10", port = 22)))
    host("nas", "nas.local", "Home", HostColor.GREEN, user = "admin")
    host("pi-garden", "10.0.0.31", "Home", null, user = "pi")
    host("router", "192.0.2.1", null, HostColor.AMBER, user = "root")
    host("web-1", "web-1.example.com", "Work", HostColor.BLUE, tags = listOf("prod"))
    val refused = host("offline-box", "127.0.0.1", "Lab", null, 1, "nobody")
    app.stores.keys.add(SshKeys.generate(comment = "sweep"), "Laptop ed25519", "generate", false)
    app.stores.snippets.save(Snippet(newId(), "Disk usage", "df -h", sendEnter = true, createdAt = now, updatedAt = now))
    app.stores.snippets.save(Snippet(newId(), "Tail a service log", "journalctl -u {{service:nginx}} -f", hostIds = listOf(lab.id, build.id), createdAt = now, updatedAt = now))
    app.stores.snippets.save(Snippet(newId(), "Restart", "sudo systemctl restart {{service}}", createdAt = now, updatedAt = now))

    // one live tab on the test bed (Files, Forwards, broadcast, reconnect strip) and one failed tab
    lateinit var a: Tab
    lateinit var b: Tab
    sw { a = engine.openTab(lab) }
    ck("test-bed tab connects", waitUntil(30_000) { a.state == TabState.CONNECTED && a.shellAttached })
    sw { b = engine.duplicate(a.id)!! }
    waitUntil(30_000) { b.state == TabState.CONNECTED }
    lateinit var f: Tab
    sw { f = engine.openTab(refused); engine.activate(a.id) }
    waitUntil(20_000) { f.state == TabState.FAILED }
    val sftp = run { var x: SftpSession? = null; sw { x = engine.files(a) }; x!! }
    waitUntil(20_000) { sftp.phase == SftpSession.Phase.READY }

    each { l, _ ->
        // ---- Hosts
        sw { engine.activate(a.id); app.nav = Nav.HOSTS; app.updatePrefs { it.copy(findOnNetwork = false) } }
        pages("hosts")
        sw { app.updatePrefs { it.copy(findOnNetwork = true) }; DiscoveryState.scan(); DiscoveryState.expanded = true }
        waitUntil(4_000) { !DiscoveryState.scanning }
        pages("hosts-found")
        sw { app.updatePrefs { it.copy(findOnNetwork = false) } }
        // host card menu (Swing popup) by a real right-click
        Thread.sleep(400)
        at(w, "host:lab")?.let { click(it, InputEvent.BUTTON3_DOWN_MASK) }
        cap("host-menu")
        robot.keyPress(java.awt.event.KeyEvent.VK_ESCAPE); robot.keyRelease(java.awt.event.KeyEvent.VK_ESCAPE); Thread.sleep(300)

        // ---- host editor: new, and the multi-route host, every section open
        sw { com.lulabs.consolu.desktop.ui.hosts.openHostEditor(app, null) }
        expandAll(); pages("editor-new")
        sw { app.modals.clear(); com.lulabs.consolu.desktop.ui.hosts.openHostEditor(app, dbHost.id) }
        expandAll(); pages("editor-routes")
        sw { app.modals.clear(); com.lulabs.consolu.desktop.ui.hosts.openHostEditor(app, lab.id) }
        expandAll(); pages("editor-lab")
        sw { app.modals.clear() }

        // ---- palette, quick connect, shortcuts
        sw { com.lulabs.consolu.desktop.ui.openPalette(app) }; cap("palette")
        sw { app.modals.clear(); com.lulabs.consolu.desktop.ui.openPalette(app, ">") }; cap("palette-actions")
        sw { app.modals.clear(); com.lulabs.consolu.desktop.ui.openPalette(app, "#") }; cap("palette-snippets")
        sw { app.modals.clear(); com.lulabs.consolu.desktop.ui.openPalette(app, "deploy@203.0.113.7:2200") }; cap("quick-connect")
        sw { app.modals.clear(); com.lulabs.consolu.desktop.ui.openPalette(app, "zzzz-nothing") }; cap("palette-nothing")
        sw { app.modals.clear(); com.lulabs.consolu.desktop.ui.openShortcuts(app) }; pages("shortcuts")
        sw { app.modals.clear(); com.lulabs.consolu.desktop.ui.WhatsNew.open(app) }; pages("whats-new")
        sw { app.modals.clear() }

        // ---- Settings, every page
        for (sec in SettingsSection.entries) {
            sw { app.nav = Nav.SETTINGS; app.settingsJump = sec }
            pages("settings-" + sec.name.lowercase())
        }
        sw { com.lulabs.consolu.desktop.ui.settings.openKeyCapture(app, AppShortcut.entries.first(), null) }; cap("key-capture")
        sw { app.modals.clear() }

        // ---- Keys
        sw { app.nav = Nav.KEYS }
        pages("keys")
        sw { com.lulabs.consolu.desktop.ui.keys.openGenerate(app) }; pages("keys-generate")
        val k = app.stores.keys.newest().first { it.id == labKey }
        sw { app.modals.clear(); com.lulabs.consolu.desktop.ui.keys.openRename(app, k) }; cap("keys-rename")
        sw { app.modals.clear(); com.lulabs.consolu.desktop.ui.keys.openKeyInstall(app, k) }; pages("keys-install")
        sw { app.modals.clear(); DotSshUi.openConfigImport(app) }; Thread.sleep(800); pages("ssh-config-import")
        sw { app.modals.clear() }

        // ---- Snippets
        sw { app.nav = Nav.SNIPPETS }
        pages("snippets")
        sw { com.lulabs.consolu.desktop.ui.snippets.openSnippetEditor(app, null) }; pages("snippet-new")
        val sn = app.stores.snippets.all().first { it.hostIds.isNotEmpty() }
        sw { app.modals.clear(); com.lulabs.consolu.desktop.ui.snippets.openSnippetEditor(app, sn.id) }; pages("snippet-edit")
        sw { app.modals.clear(); com.lulabs.consolu.desktop.ui.importer.openBackupImport(app) }; pages("backup-import")
        sw { app.modals.clear() }

        // ---- toasts (Hosts: bottom snackbar), incl. the crash notice of the last run
        sw { app.nav = Nav.HOSTS; app.toast(com.lulabs.consolu.desktop.i18n.tr("hosts.deleted", "build-server")) }; cap("toast")
        sw { app.toast(com.lulabs.consolu.desktop.i18n.tr("diag.last_run"), com.lulabs.consolu.desktop.i18n.tr("diag.copy_details")) { } }; cap("toast-last-run")
        sw { app.snack = null }

        // ---- Sessions: terminal, Files with transfer rows, Forwards, reconnect strip, broadcast, paste card
        sw { app.nav = Nav.SESSIONS; engine.activate(a.id); a.panel = SidePanel.NONE }
        cap("session")
        sw { a.panel = SidePanel.FILES }
        Thread.sleep(800)
        val fake = fakeTransfers()
        sw { sftp.transfers.clear(); sftp.transfers.addAll(fake) }
        cap("files-transfers")
        sw { sftp.transfers.clear(); a.panel = SidePanel.FORWARDS }
        cap("forwards")
        sw { a.panel = SidePanel.NONE }
        val info0 = a.info
        sw { a.info = info0?.copy(state = SessionState.RECONNECTING, attempt = 3, nextRetryAtMs = System.currentTimeMillis() + 60_000) }
        cap("reconnect-strip")
        sw { a.info = info0?.copy(state = SessionState.RECONNECTING, attempt = 4, nextRetryAtMs = null) }
        cap("reconnect-offline")
        sw { a.info = info0 }
        sw { Broadcast.start(engine) }; cap("broadcast-banner")
        sw { Broadcast.stop(); com.lulabs.consolu.desktop.session.openBroadcastPicker(engine) }; cap("broadcast-picker")
        sw { app.modals.clear() }
        val paste = (1..12).joinToString("\n") { "echo line $it  # a fairly long command line to show the preview" }
        sw { app.push { close -> com.lulabs.consolu.desktop.session.PasteCard(com.lulabs.consolu.desktop.term.PasteRequest(paste, 12), { _ -> }, close) { } } }
        cap("paste-card")
        sw { app.modals.clear(); engine.requestDisconnect(b.id) }; cap("disconnect-confirm")
        sw { app.modals.clear(); engine.activate(f.id) }; cap("connect-failed")
        sw { engine.activate(a.id) }
        // tab menu (Swing)
        val tr0 = UiProbe.rects["tab:" + a.id]
        if (tr0 != null) { at(w, "tab:" + a.id)?.let { click(it, InputEvent.BUTTON3_DOWN_MASK) }; cap("tab-menu", swingOnly = true)
            robot.keyPress(java.awt.event.KeyEvent.VK_ESCAPE); robot.keyRelease(java.awt.event.KeyEvent.VK_ESCAPE); Thread.sleep(300) }
        robot.mouseMove(content(w).x + 400, content(w).y + 400); Thread.sleep(300)
        sw { app.toast(com.lulabs.consolu.desktop.i18n.tr("log.stopped", "C:\\Users\\me\\Documents\\consolu-session.log")) }; cap("toast-session")
        sw { app.snack = null; app.nav = Nav.HOSTS }

        // ---- crash notice (Swing option pane, owned by the window)
        crashNotice(w)
        if (l == langs.last()) Unit
    }
    sw { engine.closeTabs(engine.tabObjects.map { it.id }, discardUnsaved = true) }
    ck("sweep made screenshots ($shotCount)", shotCount > 0)
    ck("no FAIL issues (${issues.count { it.startsWith("FAIL") }})", issues.none { it.startsWith("FAIL") })
}

private fun fakeTransfers(): List<SftpSession.Transfer> {
    val mb = 1L shl 20
    return listOf(
        SftpSession.Transfer(9001, "ubuntu-24.04-live-server-amd64.iso", SftpSession.Dir.DOWN, 2600 * mb).apply {
            status = SftpSession.Status.RUNNING; done = 940 * mb; speed = 11 * mb; etaSec = 151 },
        SftpSession.Transfer(9002, "dataset-2026-12.tar.zst", SftpSession.Dir.UP, 512 * mb).apply {
            status = SftpSession.Status.KEPT; done = 200 * mb; finished = true },
        SftpSession.Transfer(9003, "backup.sql.gz", SftpSession.Dir.UP, 64 * mb).apply {
            status = SftpSession.Status.WAITING; done = 30 * mb },
        SftpSession.Transfer(9004, "notes.md", SftpSession.Dir.DOWN, 4096).apply {
            status = SftpSession.Status.FAILED; finished = true; error = com.lulabs.consolu.desktop.i18n.tr("sftp.err.denied") },
        SftpSession.Transfer(9005, "photos.zip", SftpSession.Dir.UP, 90 * mb).apply {
            status = SftpSession.Status.DONE; done = 90 * mb; finished = true; resumedFrom = 40 * mb },
    )
}

private fun crashNotice(w: Window) {
    if (only?.containsMatchIn("crash-notice") == false) return
    val m = com.lulabs.consolu.desktop.platform.CrashReporter::class.java.getDeclaredMethod("show", Boolean::class.javaPrimitiveType, File::class.java).apply { isAccessible = true }
    com.lulabs.consolu.desktop.platform.CrashReporter.owner = w
    com.lulabs.consolu.desktop.platform.CrashReporter.resetForTests()
    val t = Thread { try { m.invoke(com.lulabs.consolu.desktop.platform.CrashReporter, false, File(System.getProperty("java.io.tmpdir"), "consolu-crash-20261228-080000.txt")) } catch (_: Throwable) { } }
    t.isDaemon = true; t.start()
    var dlg: java.awt.Dialog? = null
    waitUntil(5_000) { dlg = Window.getWindows().filterIsInstance<javax.swing.JDialog>().firstOrNull { it.isShowing }; dlg != null }
    val d = dlg
    if (d == null) { ck("[$variant] crash notice shows", false); return }
    Thread.sleep(700)
    step++; shotCount++
    val f = File(outDir, "$variant/%02d-crash-notice.png".format(step))
    val img = Robot().createMultiResolutionScreenCapture(Rectangle(d.locationOnScreen, d.size)).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
    ImageIO.write(img, "png", f)
    // Swing: every label / button gets its preferred width
    sw {
        fun walk(c: java.awt.Component) {
            if (c is javax.swing.JLabel || c is javax.swing.AbstractButton) {
                val txt = if (c is javax.swing.JLabel) c.text else (c as javax.swing.AbstractButton).text
                if (!txt.isNullOrBlank() && c.width in 1 until c.preferredSize.width) issue("FAIL", "crash-notice", "CLIP", "\"$txt\" ${c.width} < ${c.preferredSize.width}")
            }
            if (c is java.awt.Container) c.components.forEach { walk(it) }
        }
        walk(d)
        val sc = d.graphicsConfiguration.bounds
        if (d.width > 1280 || d.x + d.width > sc.x + sc.width) issue("FAIL", "crash-notice", "OUT", "dialog ${d.width} wide")
    }
    sw { d.dispose() }
    t.join(3_000)
}

// ------------------------------------------------------------------------------------------------ capture + audit

private fun wanted(name: String) = only?.containsMatchIn(name) != false

private fun cap(name: String, swingOnly: Boolean = false, settle: Long = 900): Boolean {
    if (!wanted(name)) return false
    val w = sWin ?: return false
    Thread.sleep(settle)
    step++; shotCount++
    val f = File(outDir, "$variant/%02d-$name.png".format(step))
    val img = capture(w)
    ImageIO.write(img, "png", f)
    if (!swingOnly) audit("%02d-$name".format(step), w)
    else auditSwingPopups("%02d-$name".format(step))
    return true
}

/** [cap], then page the biggest scroll container on top down to its end (up to 6 pages). */
private fun pages(name: String) {
    if (!cap(name)) return
    for (p in 2..6) {
        var moved = false
        sw {
            val sc = topNodes().filter { it.node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
                .maxByOrNull { it.node.boundsInWindow.height * it.node.boundsInWindow.width } ?: return@sw
            val r = sc.node.config[SemanticsProperties.VerticalScrollAxisRange]
            if (r.value() < r.maxValue() - 1f) {
                val by = sc.node.boundsInWindow.height * 0.8f
                sc.node.config.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, by)
                moved = true
            }
        }
        if (!moved) break
        cap("$name-p$p", settle = 700)
    }
}

/** Opens every folded section (Collapsible: a button whose state reads "collapsed"), a few rounds. */
private fun expandAll() {
    Thread.sleep(700)
    val collapsed = setOf(I18nTables.en["ui.a11y.collapsed"], I18nTables.zh["ui.a11y.collapsed"])
    repeat(4) {
        var n = 0
        sw {
            for (s in topNodes()) {
                val st = s.node.config.getOrNull(SemanticsProperties.StateDescription) ?: continue
                if (st in collapsed && s.node.config.getOrNull(SemanticsProperties.Role) == androidx.compose.ui.semantics.Role.Button) {
                    s.node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke(); n++
                }
            }
        }
        if (n == 0) return
        Thread.sleep(500)
    }
}

private class SNode(val node: SemanticsNode, val win: Window, val depth: Int, val ancestors: List<Int>, val popup: Boolean = false)

private fun owners(): List<Pair<Window, SemanticsOwner>> {
    val out = ArrayList<Pair<Window, SemanticsOwner>>()
    for (win in Window.getWindows()) {
        if (!win.isShowing) continue
        val seen = HashSet<SemanticsOwner>()
        fun visit(a: Accessible, depth: Int) {
            if (a.javaClass.name == "androidx.compose.ui.platform.a11y.ComposeAccessible") {
                // internal in Compose: reach the node by reflection (harness only)
                val sn = try { a.javaClass.getMethod("getSemanticsNode").invoke(a) as SemanticsNode } catch (_: Throwable) { return }
                val o = sn.root?.semanticsOwner ?: return
                if (seen.add(o)) out += win to o
                return
            }
            if (depth > 7) return
            val ctx = try { a.accessibleContext } catch (_: Throwable) { null } ?: return
            val n = try { ctx.accessibleChildrenCount } catch (_: Throwable) { 0 }
            for (i in 0 until n) { val c = try { ctx.getAccessibleChild(i) } catch (_: Throwable) { null } ?: continue; visit(c, depth + 1) }
        }
        if (win is Accessible) visit(win, 0)
    }
    return out
}

/** Nodes of what is on top: the last showing window other than the main one with Compose content, else the main window;
 *  inside it, the last owner (popup) if any, and the last "modal-layer" subtree if one is open. */
private fun topNodes(): List<SNode> {
    val main = sWin
    val all = owners()
    val others = all.filter { it.first !== main }
    val pick = if (others.isNotEmpty()) others.filter { it.first === others.last().first } else all.filter { it.first === main }
    val out = ArrayList<SNode>()
    for ((idx, wo) in pick.withIndex()) {
        val (win, o) = wo
        fun walk(n: SemanticsNode, d: Int, anc: List<Int>) {
            out += SNode(n, win, d, anc, popup = idx > 0)
            val next = anc + n.id
            for (c in n.children) walk(c, d + 1, next)
        }
        walk(o.unmergedRootSemanticsNode, 0, emptyList())
    }
    // a dialog in the main window: only its layer counts
    val layers = out.filter { it.node.config.getOrNull(SemanticsProperties.TestTag) == "modal-layer" }
    if (layers.isNotEmpty()) {
        val top = layers.last()
        return out.filter { it === top || top.node.id in it.ancestors }
    }
    return out
}

private fun textOf(n: SemanticsNode): String? =
    n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }?.takeIf { it.isNotBlank() }

private fun audit(shot: String, w: Window) {
    var nodes: List<SNode> = emptyList()
    var winW = 0f; var winH = 0f
    sw {
        nodes = topNodes()
        val root = nodes.firstOrNull { it.depth == 0 }?.node
        winW = root?.size?.width?.toFloat() ?: 0f; winH = root?.size?.height?.toFloat() ?: 0f
    }
    val byId = nodes.associateBy { it.node.id }
    fun inScroll(s: SNode) = s.ancestors.any { id -> byId[id]?.node?.config?.let { c ->
        c.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null || c.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null } == true }
    val zh = variant.startsWith("zh")
    val px = (sWin?.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0).toFloat()
    val texts = ArrayList<Pair<SNode, Rect>>()
    val controls = ArrayList<Pair<SNode, Rect>>()
    sw {
        for (s in nodes) {
            val n = s.node
            val cfg = n.config
            val clipped = try { n.boundsInWindow } catch (_: Throwable) { continue }
            val pos = n.positionInWindow
            val full = Rect(pos.x, pos.y, pos.x + n.size.width, pos.y + n.size.height)
            val visible = clipped.width > 0.5f && clipped.height > 0.5f
            val editable = cfg.getOrNull(SemanticsProperties.EditableText) != null
            val txt = textOf(n)
            if (txt != null && !editable) {
                val cls = I18nTables.classify(txt)
                val lr = arrayListOf<TextLayoutResult>()
                val got = try { cfg.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(lr) == true } catch (_: Throwable) { false }
                val layout = lr.firstOrNull()
                if (visible && got && layout != null) {
                    val ell = (0 until layout.lineCount).any { layout.isLineEllipsized(it) }
                    // width overflow or lines cut by maxLines (height overflow alone is the font's line box, not a cut)
                    val wide = (0 until layout.lineCount).any { layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width + 1f }
                    val cut = layout.multiParagraph.didExceedMaxLines
                    // Compose's own context menu (a popup owner) measures its items in a way this check misreads: WARN only
                    if ((ell || wide || cut) && cls != I18nTables.Kind.DATA)
                        issue(if (cls == I18nTables.Kind.UI && !(s.popup && wide && !ell)) "FAIL" else "WARN", shot, "CLIP", "${if (ell) "ellipsized" else if (cut) "lines cut" else "too wide"} \"${txt.take(80)}\" box ${n.size.width}x${n.size.height}")
                }
                if (visible && !inScroll(s) && cls != I18nTables.Kind.DATA && (clipped.width < full.width - 1.5f * px || clipped.height < full.height - 1.5f * px))
                    issue(if (cls == I18nTables.Kind.UI) "FAIL" else "WARN", shot, "CLIP", "cut by parent \"${txt.take(80)}\" ${full.width.toInt()}x${full.height.toInt()} shown ${clipped.width.toInt()}x${clipped.height.toInt()}")
                if (zh && cls == I18nTables.Kind.UI && I18nTables.isEnglishOnly(txt))
                    issue("FAIL", shot, "EN", "English text on a zh-TW screen: \"${txt.take(80)}\"")
                if (visible) texts += s to clipped
            }
            val clickable = cfg.getOrNull(SemanticsActions.OnClick) != null
            if (clickable && visible) controls += s to clipped
            if ((txt != null || clickable) && !inScroll(s) && winW > 0 && (full.right > winW + 1 || full.bottom > winH + 1 || full.left < -1 || full.top < -1))
                issue("FAIL", shot, "OUT", "\"${(txt ?: cfg.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: "control").take(60)}\" at ${full.left.toInt()},${full.top.toInt()} ${full.width.toInt()}x${full.height.toInt()} window ${winW.toInt()}x${winH.toInt()}")
        }
    }
    fun related(x: SNode, y: SNode) = x.node.id in y.ancestors || y.node.id in x.ancestors
    val tol = 2f * px
    fun overlap(r1: Rect, r2: Rect): Boolean {
        val i = r1.intersect(r2)
        return i.width > tol && i.height > tol
    }
    for (i in texts.indices) for (j in i + 1 until texts.size) {
        val (x, rx) = texts[i]; val (y, ry) = texts[j]
        if (!related(x, y) && overlap(rx, ry)) issue(if (inScroll(x) || inScroll(y)) "WARN" else "FAIL", shot, "OVER", "text \"${textOf(x.node)?.take(40)}\" overlaps \"${textOf(y.node)?.take(40)}\"")
    }
    for (i in controls.indices) for (j in i + 1 until controls.size) {
        val (x, rx) = controls[i]; val (y, ry) = controls[j]
        if (!related(x, y) && overlap(rx, ry)) issue("WARN", shot, "OVER", "controls overlap: ${label(x.node)} / ${label(y.node)} ${rx.toShort()} ${ry.toShort()}")
    }
}

private fun Rect.toShort() = "[${left.toInt()},${top.toInt()} ${width.toInt()}x${height.toInt()}]"
private fun label(n: SemanticsNode): String {
    var t = textOf(n) ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
    if (t == null) for (c in n.children) { t = textOf(c) ?: c.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(); if (t != null) break }
    return "\"${(t ?: "?").take(30)}\""
}

private fun auditSwingPopups(shot: String) {
    sw {
        val menus = Window.getWindows().filter { it.isShowing && it !== sWin }.flatMap { w ->
            val out = ArrayList<javax.swing.JMenuItem>()
            fun walk(c: java.awt.Component) { if (c is javax.swing.JMenuItem) out += c; if (c is java.awt.Container) c.components.forEach { walk(it) } }
            walk(w); out
        }
        val popups = javax.swing.MenuSelectionManager.defaultManager().selectedPath.filterIsInstance<javax.swing.JPopupMenu>()
        val items = menus + popups.flatMap { p -> p.components.filterIsInstance<javax.swing.JMenuItem>() }
        if (items.isEmpty()) issue("WARN", shot, "MENU", "no popup menu found")
        for (it in items.distinct()) if (it.isShowing && it.width < it.preferredSize.width) issue("FAIL", shot, "CLIP", "menu item \"${it.text}\" ${it.width} < ${it.preferredSize.width}")
        val zh = variant.startsWith("zh")
        if (zh) for (it in items.distinct()) if (it.text != null && I18nTables.classify(it.text) == I18nTables.Kind.UI && I18nTables.isEnglishOnly(it.text))
            issue("FAIL", shot, "EN", "English menu item on zh-TW: \"${it.text}\"")
    }
}

private fun issue(level: String, shot: String, kind: String, msg: String) {
    val line = "$level $variant/$shot $kind $msg"
    if (issues.add(line)) println(line)
}

/** The string tables, to tell UI strings from data (host names, paths) and English left in zh-TW. */
internal object I18nTables {
    enum class Kind { UI, TEMPLATE, DATA }
    private val areas = listOf("app", "session", "ui", "ssh", "disc", "termx", "ux", "power")
    private fun load(tag: String): Map<String, String> {
        val m = HashMap<String, String>()
        for (a in areas) I18nTables::class.java.getResourceAsStream("/i18n/${a}_$tag.properties")?.reader(Charsets.UTF_8)?.use { r ->
            Properties().apply { load(r) }.forEach { (k, v) -> m[k.toString()] = v.toString() } }
        return m
    }
    val en = load("en")
    val zh = load("zh_TW")
    private val fmt = Regex("%(\\d+\\$)?[sd]|%%")
    private val exact: Set<String> = (en.values + zh.values).filter { !fmt.containsMatchIn(it) }.map { it.trim() }.toSet()
    private val templates: List<Regex> = (en.values + zh.values).filter { fmt.containsMatchIn(it) && it.replace(fmt, "").trim().length >= 2 }.map { v ->
        Regex(fmt.split(v).joinToString(".+?") { Regex.escape(it) }.let { "^\\s*$it\\s*$" }, RegexOption.DOT_MATCHES_ALL)
    }
    private val enOnly: Set<String> = en.filter { (k, v) -> zh[k] != v }.values.map { it.trim() }.toSet()
    fun classify(t: String): Kind = when {
        t.trim() in exact -> Kind.UI
        templates.any { it.matches(t) } -> Kind.TEMPLATE
        else -> Kind.DATA
    }
    /** An English value that zh-TW translates differently (so it shows only when the translation is missing). */
    fun isEnglishOnly(t: String) = t.trim() in enOnly && Regex("[A-Za-z]{3,}").containsMatchIn(t)
}

// ------------------------------------------------------------------------------------------------ plumbing

private fun sw(block: () -> Unit) = SwingUtilities.invokeAndWait(block)
private fun waitUntil(ms: Long, cond: () -> Boolean): Boolean {
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(100) }
    return cond()
}
private fun ck(name: String, ok: Boolean) { sRes.add("CHECK ${if (ok) "PASS" else "FAIL"} $name"); println(sRes.last()) }
private fun content(w: Window): Rectangle {
    var r: Rectangle? = null
    sw { val cp = (w as? javax.swing.RootPaneContainer)?.contentPane; r = if (cp != null && cp.isShowing) Rectangle(cp.locationOnScreen, cp.size) else w.bounds }
    return r!!
}
private fun scale(w: Window): Double = w.graphicsConfiguration.defaultTransform.scaleX
private fun capture(w: Window): BufferedImage =
    Robot().createMultiResolutionScreenCapture(content(w)).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
private val robot by lazy { Robot().apply { autoDelay = 15 } }
private fun at(w: Window, name: String, fx: Double = 0.5, fy: Double = 0.5): java.awt.Point? {
    val r = UiProbe.rects[name] ?: return null
    val c = content(w); val s = scale(w)
    return java.awt.Point(c.x + ((r.x + r.width * fx) / s).toInt(), c.y + ((r.y + r.height * fy) / s).toInt())
}
private fun click(p: java.awt.Point, button: Int = InputEvent.BUTTON1_DOWN_MASK) {
    robot.mouseMove(p.x, p.y); Thread.sleep(200); robot.mousePress(button); robot.mouseRelease(button); Thread.sleep(500)
}
