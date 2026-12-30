package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.ConsoluWindow
import com.lulabs.consolu.desktop.app.APP_VERSION
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.installTerminalShortcuts
import com.lulabs.consolu.desktop.platform.DesktopPrefsStore
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.ui.WhatsNew
import com.lulabs.consolu.desktop.ui.common.UiProbe
import com.lulabs.consolu.desktop.ui.settings.SettingsSection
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
 * 1.0.0 lane c100a, real keyboard and mouse input:
 *  - "What's new": a fresh data folder records the version and shows no card (negative control); a data folder left by
 *    0.1.20 (desktop_prefs.json without last_seen_version) shows the card once at start, the real "Got it" click closes
 *    it and stores the version, the same start check then shows nothing (negative control), Settings → About → Show
 *    reopens it, Esc closes it; the card in EN + zh-TW × dark + light stays inside the window;
 *  - deleting a host (real right-click → Delete) names the hosts that jump through it AND those that reach it through
 *    another hop's chain; a host nobody uses gets the plain text (negative control). Every dialog is cancelled.
 * `:desktop:c100aShots` (Xvfb, -Dconsolu.uiprobe=1; needs no test bed). Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL.
 */
@Volatile private var nWin: java.awt.Window? = null
private val nRes = ArrayList<String>()

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/c100ashots" }).apply { mkdirs() }
    installSessionEngine()

    // ---- 0. fresh install: no earlier data → no card, the version is recorded
    val fresh = Files.createTempDirectory("consolu-c100a-fresh").toFile()
    val freshHad = WhatsNew.hadDataAt(fresh)
    val freshApp = AppState.create(fresh)
    var opened = true
    SwingUtilities.invokeAndWait { opened = WhatsNew.atStart(freshApp, freshHad) }
    ck("[fresh] no earlier data found", !freshHad)
    ck("[fresh] negative control: no card on a first run", !opened && freshApp.modals.none { it.tag == WhatsNew.TAG })
    ck("[fresh] the version is recorded ('${DesktopPrefsStore(fresh).get().lastSeenVersion}')", DesktopPrefsStore(fresh).get().lastSeenVersion == APP_VERSION)
    fresh.deleteRecursively()

    // ---- the upgrade: a data folder as 0.1.20 left it
    val dir = Files.createTempDirectory("consolu-c100a").toFile()
    File(dir, "desktop_prefs.json").writeText("{\"v\":1,\"language\":\"en\",\"accent\":\"consolu\",\"host_sort\":\"name\"}\n")
    val hadData = WhatsNew.hadDataAt(dir)
    val app = AppState.create(dir)
    val now = System.currentTimeMillis()
    fun save(h: Host) = app.stores.hosts.save(h.copy(group = "Lab", createdAt = now, updatedAt = now))
    val gateway = save(Host(id = newId(), name = "gateway", hostname = "gw.example.com", username = "ops", auth = HostAuth.AskEveryTime))
    val relay = save(Host(id = newId(), name = "relay", hostname = "relay.internal", username = "ops", route = Route.Jump(listOf(gateway.id))))
    val deep = save(Host(id = newId(), name = "deep", hostname = "deep.internal", username = "ops", route = Route.Jump(listOf(relay.id))))
    save(Host(id = newId(), name = "deeper", hostname = "deeper.internal", username = "ops", route = Route.Jump(listOf(deep.id))))
    save(Host(id = newId(), name = "solo", hostname = "solo.example.com", username = "ops"))
    app.setTheme(Theme.DARK)
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            nWin = w
            // what Main does after the first frame
            SwingUtilities.invokeLater { WhatsNew.atStart(app, hadData) }
            Thread {
                var code = 0
                try { drive(app, dir, hadData, out) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    File(out, "checks.txt").writeText(nRes.joinToString("\n") + "\n")
                    try { engine.shutdown() } catch (_: Throwable) { }
                    dir.deleteRecursively()
                    exitProcess(if (nRes.any { it.startsWith("CHECK FAIL") }) 2 else code)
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
private fun ck(name: String, ok: Boolean) { nRes.add("CHECK ${if (ok) "PASS" else "FAIL"} $name"); println(nRes.last()) }
private fun content(w: java.awt.Window): Rectangle {
    var r: Rectangle? = null
    sw { val cp = (w as? javax.swing.RootPaneContainer)?.contentPane; r = if (cp != null && cp.isShowing) Rectangle(cp.locationOnScreen, cp.size) else w.bounds }
    return r!!
}
private fun scale(w: java.awt.Window): Double = w.graphicsConfiguration.defaultTransform.scaleX
private fun capture(w: java.awt.Window): BufferedImage =
    Robot().createMultiResolutionScreenCapture(content(w)).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
private fun shot(w: java.awt.Window, f: File, settle: Long = 900) {
    Thread.sleep(settle)
    val img = capture(w)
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
private fun click(p: java.awt.Point, button: Int = InputEvent.BUTTON1_DOWN_MASK) { move(p); robot.mousePress(button); robot.mouseRelease(button); Thread.sleep(500) }
private fun clickProbe(w: java.awt.Window, name: String, button: Int = InputEvent.BUTTON1_DOWN_MASK): Boolean {
    val p = at(w, name) ?: return false
    click(p, button); return true
}
private fun key(k: Int) { robot.keyPress(k); robot.keyRelease(k); Thread.sleep(300) }
private fun forget(vararg names: String) { names.forEach { UiProbe.rects.remove(it) } }
private fun laid(name: String, ms: Long = 3_000): Rectangle? { waitUntil(ms) { UiProbe.rects[name] != null }; return UiProbe.rects[name] }
private fun shown(name: String, ms: Long = 3_000): Boolean = waitUntil(ms) { name in UiProbe.shown }
private fun gone(name: String, ms: Long = 2_000): Boolean = waitUntil(ms) { name !in UiProbe.shown } && run { Thread.sleep(400); name !in UiProbe.shown }
private fun cardOpen(app: AppState): Boolean { var b = false; sw { b = app.modals.any { it.tag == WhatsNew.TAG } }; return b }

/** The card and its button sit inside the window (pixels of the composition), every highlight row is laid out. */
private fun cardFits(w: java.awt.Window): Boolean {
    val c = content(w); val s = scale(w)
    val win = Rectangle(0, 0, (c.width * s).toInt(), (c.height * s).toInt())
    val card = UiProbe.rects["whats-new-card"] ?: return false
    val ok = UiProbe.rects["whats-new-ok"] ?: return false
    val rows = WhatsNew.HIGHLIGHTS.map { UiProbe.rects["whats-new-item:$it"] }
    val fits = win.contains(card) && win.contains(ok) && rows.all { it != null && it.height > 0 && card.contains(it) }
    if (!fits) println("cardFits: win=$win card=$card ok=$ok rows=$rows")
    return fits
}

/** Real right-click on the host row, then Up (the menu's last item = Delete) and Enter. */
private fun openDelete(w: java.awt.Window, app: AppState, name: String): Boolean {
    UiProbe.texts.remove("host-delete-body")
    if (laid("host:$name", 5_000) == null) return false
    if (!clickProbe(w, "host:$name", InputEvent.BUTTON3_DOWN_MASK)) return false
    Thread.sleep(500)
    key(KeyEvent.VK_UP); key(KeyEvent.VK_ENTER)
    return waitUntil(3_000) { UiProbe.texts["host-delete-body"] != null && app.modals.isNotEmpty() }
}

private fun drive(app: AppState, dir: File, hadData: Boolean, out: File) {
    val w = nWin!!
    waitUntil(20_000) { w.isShowing }
    sw { w.setSize(1280, 800); w.setLocation(0, 0) }
    Thread.sleep(1500)
    val tag = "s${scale(w).toInt()}"
    println("C100A ui scale ${scale(w)}")

    // ---- 1. upgrade: the card shows once at start
    ck("[$tag] an earlier version's data found", hadData)
    ck("[$tag] the card shows after the upgrade", shown("whats-new-card", 8_000) && cardOpen(app))
    ck("[$tag] the version is stored as soon as it shows", DesktopPrefsStore(dir).get().lastSeenVersion == APP_VERSION)
    ck("[$tag] the old prefs are kept (language, sort)", DesktopPrefsStore(dir).get().let { it.language == "en" && it.hostSort == "name" })
    ck("[$tag] all ${WhatsNew.HIGHLIGHTS.size} highlights laid out inside the window", waitUntil(3_000) { cardFits(w) })
    shot(w, File(out, "c100a-01-whats-new-start-$tag.png"))
    ck("[$tag] Got it (real click) closes the card", clickProbe(w, "whats-new-ok") && gone("whats-new-card") && !cardOpen(app))

    // ---- 2. not again: the same start check, and a fresh read of the stored prefs
    var again = true
    sw { again = WhatsNew.atStart(app, hadData) }
    Thread.sleep(800)
    ck("[$tag] negative control: the start check shows nothing a second time", !again && !cardOpen(app) && "whats-new-card" !in UiProbe.shown)
    ck("[$tag] negative control: a restart would show nothing", WhatsNew.decide(DesktopPrefsStore(dir).get().lastSeenVersion, APP_VERSION, true) == WhatsNew.Decision.NOTHING)
    // a later patch release after seeing the 1.0.0 card: no card, the new version is recorded
    sw { app.updatePrefs { it.copy(lastSeenVersion = WhatsNew.WHATS_NEW_VERSION) } }
    var patch = true
    sw { patch = WhatsNew.atStart(app, hadData, current = "1.1.1") }
    Thread.sleep(800)
    ck("[$tag] negative control: a patch upgrade (1.0.0 → 1.0.1) shows nothing", !patch && !cardOpen(app) && "whats-new-card" !in UiProbe.shown)
    ck("[$tag] the patch version is recorded", DesktopPrefsStore(dir).get().lastSeenVersion == "1.1.1")
    sw { app.updatePrefs { it.copy(lastSeenVersion = APP_VERSION) } }

    // ---- 3. Settings → About → Show reopens it (real click), Esc closes it
    forget("settings-whats-new", "whats-new-ok", "whats-new-card")
    sw { app.nav = Nav.SETTINGS; app.settingsJump = SettingsSection.ABOUT }
    ck("[$tag] About has the What's new row", laid("settings-whats-new", 5_000) != null)
    Thread.sleep(1200) // the jump scroll settles
    shot(w, File(out, "c100a-02-about-row-$tag.png"))
    ck("[$tag] About → Show reopens the card (real click)", clickProbe(w, "settings-whats-new") && shown("whats-new-card", 4_000) && cardOpen(app))
    for ((lang, th) in listOf("en" to Theme.DARK, "en" to Theme.LIGHT, "zh_TW" to Theme.LIGHT, "zh_TW" to Theme.DARK)) {
        sw { app.setLanguage(lang); app.setTheme(th) }
        Thread.sleep(900)
        val v = "$lang-${th.name.lowercase()}"
        ck("[$tag] $v: card inside the window", waitUntil(3_000) { cardFits(w) })
        shot(w, File(out, "c100a-03-whats-new-$v-$tag.png"), 300)
    }
    sw { app.setLanguage("en"); app.setTheme(Theme.DARK) }
    Thread.sleep(600)
    key(KeyEvent.VK_ESCAPE)
    ck("[$tag] Esc closes the reopened card", gone("whats-new-card") && !cardOpen(app))
    ck("[$tag] reopening leaves the stored version alone", DesktopPrefsStore(dir).get().lastSeenVersion == APP_VERSION)

    // ---- 4. delete warnings name nested users
    sw { app.modals.clear(); app.nav = Nav.HOSTS }
    Thread.sleep(1200)
    ck("[$tag] delete gateway: the confirm opens (right-click → Delete)", openDelete(w, app, "gateway"))
    val body = UiProbe.texts["host-delete-body"].orEmpty()
    println("delete gateway body: $body")
    ck("[$tag] it names the direct user (relay)", body.contains("jump host for relay"))
    ck("[$tag] it names the nested users (deep, deeper)", body.contains("jump path of deep, deeper"))
    ck("[$tag] the warning matches the shared text", body == tr("hosts.delete.body_hop_nested", "gateway", "relay", "deep, deeper"))
    shot(w, File(out, "c100a-04-delete-nested-$tag.png"))
    key(KeyEvent.VK_ESCAPE)
    ck("[$tag] Esc cancels; nothing deleted", waitUntil(2_000) { app.modals.isEmpty() } && app.stores.hosts.all().size == 5)

    sw { app.setLanguage("zh_TW"); app.setTheme(Theme.LIGHT) }
    Thread.sleep(1200)
    ck("[$tag] zh-TW: delete relay opens", openDelete(w, app, "relay"))
    val zh = UiProbe.texts["host-delete-body"].orEmpty()
    println("delete relay body: $zh")
    ck("[$tag] zh-TW: relay is deep's hop and on deeper's path", zh == tr("hosts.delete.body_hop_nested", "relay", "deep", "deeper") && zh.contains("deeper 的連線路徑"))
    shot(w, File(out, "c100a-05-delete-nested-zh-light-$tag.png"))
    key(KeyEvent.VK_ESCAPE)
    waitUntil(2_000) { app.modals.isEmpty() }
    sw { app.setLanguage("en"); app.setTheme(Theme.DARK) }
    Thread.sleep(1200)

    ck("[$tag] negative control: delete solo (nobody uses it) opens", openDelete(w, app, "solo"))
    val plain = UiProbe.texts["host-delete-body"].orEmpty()
    ck("[$tag] negative control: plain text, no jump warning ('$plain')", plain == tr("hosts.delete.body", "solo") && !plain.contains("jump"))
    key(KeyEvent.VK_ESCAPE)
    ck("[$tag] negative control: deeper (last in the chain) gets the plain text too", openDelete(w, app, "deeper") &&
        UiProbe.texts["host-delete-body"] == tr("hosts.delete.body", "deeper"))
    key(KeyEvent.VK_ESCAPE)
    ck("[$tag] all cancelled; 5 hosts left", waitUntil(2_000) { app.modals.isEmpty() } && app.stores.hosts.all().size == 5)
}
