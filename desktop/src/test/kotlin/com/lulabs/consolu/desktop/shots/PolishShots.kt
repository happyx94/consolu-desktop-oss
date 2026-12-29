package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.AccessAuth
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.RouteOption
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.data.ServiceTokenSave
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.ConsoluWindow
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.app.dev.DevTools
import com.lulabs.consolu.desktop.installTerminalShortcuts
import com.lulabs.consolu.desktop.session.HostFocus
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.session.statusLine
import com.lulabs.consolu.desktop.ui.hosts.openHostEditor
import com.lulabs.consolu.desktop.ui.openPalette
import com.lulabs.consolu.service.Prompt
import java.awt.Rectangle
import java.awt.Robot
import java.awt.image.BufferedImage
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * 0.1.4 UI polish harness (build host + Xvfb + test bed): the real main window at 1280×800 dp, seeded demo data plus
 * test-bed hosts; walks the changed screens (chrome row, connecting stages, error cards, host editor, palette) in dark
 * and light and writes PNGs to args[0]. Also checks: Cancel really cancels a connect, and a first-time host shows the
 * host-key prompt (not a silent "Checking the server…"). Prints `CHECK PASS|FAIL <name>`.
 * `xvfb-run -s "-screen 0 4200x2800x24" ./gradlew :desktop:polishShots -PshotsScale=1.5 -PshotsOut=…`
 */
@Volatile private var win: java.awt.Window? = null
private val results = ArrayList<String>()

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/polish-shots" }).apply { mkdirs() }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-polish").toFile()
    installSessionEngine()
    val app = AppState.create(dir)
    DevTools.seed(app.stores)
    val raw = File(secrets, "id_ed25519").readBytes()
    val keyId = try { app.stores.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, "Lab key", "import", false).id } finally { raw.fill(0) }
    val now = System.currentTimeMillis()
    fun host(name: String, hn: String, port: Int, user: String = "consolu", auth: HostAuth = HostAuth.Key(keyId), group: String? = "Lab") =
        app.stores.hosts.save(Host(id = newId(), name = name, hostname = hn, port = port, username = user, group = group, auth = auth, createdAt = now, updatedAt = now))
    val bed = host("lab-box", "127.0.0.1", 2222)
    val bed2 = host("lab-box-2", "127.0.0.1", 2222)
    // fresh: same server under another name → its own trust decision → the host-key prompt
    val fresh = host("first-time", "localhost", 2222)
    val legacyKey = app.stores.keys.newest().first { it.name == "Legacy RSA" }.id
    val wrongKey = host("wrong-key", "127.0.0.1", 2222, auth = HostAuth.Key(legacyKey))
    val badName = host("typo-host", "web-01.exmaple.internal", 22, user = "deploy", group = null)
    val refused = host("old-port", "127.0.0.1", 1, user = "deploy", group = null)
    // 0.1.17: a NAME that resolves to a machine refusing the port (the imported-alias case): the card names the address
    val refusedName = host("short-name", "localhost", 1, user = "deploy", group = null)
    val hold = ServerSocket(0)  // accepts, never says hello → "Verifying server…"
    Thread { val held = ArrayList<Socket>(); while (true) try { held += hold.accept() } catch (_: Exception) { break } }.apply { isDaemon = true }.start()
    val slow = host("slow-server", "127.0.0.1", hold.localPort, user = "deploy", group = null)
    // a Cloudflare route with a made-up service token (the real test token is never used here)
    val fake = app.stores.cfIdentities.saveServiceToken("CI bot", "ssh-test.example.com", "0000aaaa1111bbbb.access".toCharArray(),
        "f".repeat(64).toCharArray(), keep = null, otherHosts = { emptyList() }) as ServiceTokenSave.Saved
    val cfHost = app.stores.hosts.save(Host(id = newId(), name = "cf-test", hostname = "localhost", port = 22, username = "consolu", auth = HostAuth.Key(keyId),
        createdAt = now, updatedAt = now).withRoutes(listOf(RouteOption(RouteOption.PRIMARY_ID, "", Route.CloudflareAccess("ssh-test.example.com",
        AccessAuth.ServiceToken(fake.identity.id)), "localhost", 22))))
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    engine.prompts.auto = { p -> if (p is Prompt.HostKey && p.session.host.id != fresh.id) { p.accept(); true } else false }

    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            win = w
            Thread {
                var code = 0
                try { drive(app, engine, Hosts(bed, bed2, fresh, wrongKey, badName, refused, slow, cfHost, refusedName), out) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    File(out, "checks.txt").writeText(results.joinToString("\n") + "\n")
                    try { engine.shutdown() } catch (_: Throwable) { }
                    try { hold.close() } catch (_: Throwable) { }
                    dir.deleteRecursively()
                    exitProcess(if (results.any { it.startsWith("CHECK FAIL") }) 2 else code)
                }
            }.apply { isDaemon = true }.start()
        }
    }
}

private class Hosts(val bed: Host, val bed2: Host, val fresh: Host, val wrongKey: Host, val badName: Host, val refused: Host, val slow: Host, val cf: Host, val refusedName: Host)

private fun ui(block: () -> Unit) = SwingUtilities.invokeAndWait(block)
private fun waitFor(ms: Long, cond: () -> Boolean): Boolean {
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(100) }
    return cond()
}
private fun check(name: String, ok: Boolean, detail: String = "") { results.add("CHECK ${if (ok) "PASS" else "FAIL"} $name${if (detail.isNotEmpty()) " ($detail)" else ""}"); println(results.last()) }

private fun capture(w: java.awt.Window, file: File, settle: Long = 900) {
    Thread.sleep(settle)
    var r: Rectangle? = null
    ui { val cp = (w as? javax.swing.RootPaneContainer)?.contentPane; r = if (cp != null && cp.isShowing) Rectangle(cp.locationOnScreen, cp.size) else w.bounds }
    val img = Robot().createMultiResolutionScreenCapture(r!!).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
    ImageIO.write(img, "png", file)
    println("shot ${file.name} ${img.width}x${img.height}")
}

private fun tabOf(engine: SessionEngine, h: Host): Tab? { var t: Tab? = null; ui { t = engine.tabObjects.lastOrNull { it.host.id == h.id } }; return t }
private fun open(app: AppState, engine: SessionEngine, h: Host): Tab { ui { app.connect(h) }; waitFor(5000) { tabOf(engine, h) != null }; return tabOf(engine, h)!! }
private fun line(engine: SessionEngine, t: Tab): String { var s = ""; ui { s = statusLine(t, engine) }; return s }

private fun drive(app: AppState, engine: SessionEngine, h: Hosts, out: File) {
    waitFor(20_000) { win?.isShowing == true }
    Thread.sleep(2000)
    val w = win!!
    ui { w.setSize(1280, 800); w.setLocation(0, 0); app.setTheme(Theme.DARK); app.setLanguage("en"); app.nav = Nav.HOSTS }
    Thread.sleep(800)

    // ---------------------------------------------------------------- checks
    val fresh = open(app, engine, h.fresh)
    val prompted = waitFor(8000) { var up = false; ui { up = engine.prompts.pending.any { it is Prompt.HostKey && !it.isDone && it.session.host.id == h.fresh.id } }; up }
    check("first-time localhost:2222 shows the host-key prompt within 8 s", prompted)
    check("connecting line says it waits for the key check", line(engine, fresh).contains("check the server"), line(engine, fresh))
    val promptWin = java.awt.Window.getWindows().firstOrNull { it.isShowing && it !== w && it is java.awt.Dialog }
    if (promptWin != null) capture(promptWin, File(out, "40-hostkey-prompt-window-dark.png"), 600)
    capture(w, File(out, "40-hostkey-waiting-dark.png"), 600)
    ui { engine.close(fresh.id) }

    val slow = open(app, engine, h.slow)
    waitFor(4000) { line(engine, slow).startsWith("Verifying") }
    Thread.sleep(3500)
    check("accept-and-hold server shows 'Verifying server…' with elapsed", line(engine, slow).startsWith("Verifying server"), line(engine, slow))
    capture(w, File(out, "12-connecting-verifying-dark.png"), 300)
    val t0 = System.currentTimeMillis()
    ui { engine.disconnect(slow.id) }
    val cancelled = waitFor(3000) { slow.state != TabState.CONNECTING }
    check("Cancel ends a hanging connect", cancelled, "${System.currentTimeMillis() - t0} ms → ${slow.state}")
    ui { engine.close(slow.id) }

    // ---------------------------------------------------------------- shots
    val bed = open(app, engine, h.bed)
    check("bed connects", waitFor(40_000) { bed.state == TabState.CONNECTED && bed.terminal != null })
    val bed2 = open(app, engine, h.bed2)
    waitFor(40_000) { bed2.state == TabState.CONNECTED && bed2.terminal != null }
    Thread.sleep(1000)
    engine.sendToActive("clear; printf 'consolu test bed\\n'; uname -a", true)
    ui { engine.disconnect(bed2.id) }
    waitFor(5000) { bed2.state == TabState.DISCONNECTED }
    val errs = listOf(h.badName to "13-error-bad-host", h.refused to "14-error-refused", h.refusedName to "14b-error-refused-name", h.wrongKey to "15-error-auth-key", h.cf to "16-error-cf-token")
    val errTabs = errs.map { (host, name) -> open(app, engine, host) to name }
    for ((t, name) in errTabs) {
        val ok = waitFor(45_000) { t.state == TabState.FAILED }
        var pend = ""; ui { pend = engine.prompts.pending.joinToString { it.javaClass.simpleName + (if (it.isDone) "(done)" else "") } }
        check("$name ends FAILED", ok, "${t.info?.state} ${t.info?.failure} ${t.info?.netCode} exit=${t.lastExit} sid=${t.sessionId} msg=${t.info?.failureMessage} prompts=[$pend]")
    }
    run {
        // 0.1.17: the refused name's card says which address it tried, offers Edit host first and shows the hint line
        val t = errTabs.first { it.second == "14b-error-refused-name" }.first
        val msg = t.info?.failureMessage.orEmpty()
        check("0.1.17 refused name: the error names the address it dialled", Regex("localhost \\((127\\.0\\.0\\.1|::1)\\):1 refused").containsMatchIn(msg), msg)
        var c: com.lulabs.consolu.desktop.session.ErrorCard? = null
        ui { c = com.lulabs.consolu.desktop.session.cardFor(engine, t) }
        check("0.1.17 refused name: card title names the address, Edit host first, hint line",
            c != null && c!!.title.contains("localhost (") && c!!.primary == com.lulabs.consolu.desktop.session.FixAction.EDIT_ADDRESS &&
                c!!.primary.label() == "Edit host" && c!!.hint != null, "${c?.title} | ${c?.primary} | ${c?.hint}")
        val plain = errTabs.first { it.second == "14-error-refused" }.first
        var p: com.lulabs.consolu.desktop.session.ErrorCard? = null
        ui { p = com.lulabs.consolu.desktop.session.cardFor(engine, plain) }
        check("0.1.17 refused IP: port first, no hint line", p != null && p!!.primary == com.lulabs.consolu.desktop.session.FixAction.EDIT_PORT && p!!.hint == null, "${p?.title} | ${p?.primary} | ${p?.hint}")
    }

    for (theme in listOf(Theme.DARK, Theme.LIGHT)) {
        val tag = if (theme == Theme.DARK) "dark" else "light"
        ui { app.modals.clear(); app.setTheme(theme); app.nav = Nav.SESSIONS; engine.activate(bed.id) }
        capture(w, File(out, "10-chrome-connected-$tag.png"), 1500)
        ui { engine.activate(bed2.id) }
        capture(w, File(out, "11-disconnected-strip-$tag.png"))
        for ((t, name) in errTabs) { ui { engine.activate(t.id) }; capture(w, File(out, "$name-$tag.png")) }
        ui { app.nav = Nav.HOSTS; openHostEditor(app, null) }
        capture(w, File(out, "20-editor-new-$tag.png"))
        ui { app.modals.clear(); openHostEditor(app, h.bed.id) }
        capture(w, File(out, "21-editor-edit-$tag.png"))
        val web1 = app.stores.hosts.sorted().first { it.name == "web-1" }
        ui { app.modals.clear(); openHostEditor(app, web1.id) }
        capture(w, File(out, "22-editor-multiroute-$tag.png"))
        ui { app.modals.clear(); openHostEditor(app, h.cf.id) }
        capture(w, File(out, "23-editor-cf-$tag.png"))
        ui { app.modals.clear(); openHostEditor(app, h.refused.id, HostFocus.PORT) }
        capture(w, File(out, "24-editor-fix-port-$tag.png"))
        ui { app.modals.clear(); openPalette(app) }
        capture(w, File(out, "30-palette-$tag.png"))
        ui { app.modals.clear(); openPalette(app, ">") }
        capture(w, File(out, "31-palette-actions-$tag.png"))
        ui { app.modals.clear(); openPalette(app, "lab") }
        capture(w, File(out, "32-palette-query-$tag.png"))
        ui { app.modals.clear(); app.nav = Nav.SESSIONS; engine.activate(bed.id); openPalette(app) }
        capture(w, File(out, "33-palette-over-terminal-$tag.png"))
        ui { app.modals.clear() }
    }
    ui { app.setLanguage("zh_TW"); app.setTheme(Theme.DARK); app.nav = Nav.SESSIONS; engine.activate(errTabs[2].first.id) }
    capture(w, File(out, "50-zh-error-auth-dark.png"), 1200)
    ui { app.nav = Nav.HOSTS; openHostEditor(app, null) }
    capture(w, File(out, "51-zh-editor-new-dark.png"))
    ui { app.modals.clear(); openPalette(app, ">") }
    capture(w, File(out, "52-zh-palette-actions-dark.png"))
    ui { app.modals.clear(); app.setLanguage("en") }
}
