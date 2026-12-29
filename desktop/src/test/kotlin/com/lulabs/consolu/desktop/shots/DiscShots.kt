package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.ConsoluWindow
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.discovery.DiscoveryState
import com.lulabs.consolu.desktop.discovery.Found
import com.lulabs.consolu.desktop.ui.common.UiProbe
import java.awt.Rectangle
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * Hosts → "Found on your network" checks + screenshots with injected scan results (no network access:
 * [DiscoveryState.scanner] is a fake). Run with :desktop:discShots (-Dconsolu.uiprobe=1, Xvfb).
 * Prints `CHECK PASS|FAIL <name>`; exit 2 on any FAIL.
 */
private val res = ArrayList<String>()

private val fakeResults = listOf(
    Found("build-box", "10.0.0.20", 22, "Ubuntu", tailnet = true, tailnetAddress = "build-box.tail1234.ts.net", sshOpen = true),
    Found("Lab Box", "10.0.0.7", 2222, "OpenSSH 9.8", user = "deploy"),
    Found("pi-garden", "10.0.0.31", 22, "Raspberry Pi OS"),
    Found("10.0.0.9", "10.0.0.9", 22, "Embedded"),
    Found("nas", "nas.tail1234.ts.net", 22, "Linux", tailnet = true, tailnetAddress = "nas.tail1234.ts.net", sshOpen = true),
    Found("phone", "phone.tail1234.ts.net", 22, "Android", tailnet = true, tailnetAddress = "phone.tail1234.ts.net", sshOpen = false),
    Found("media", "10.0.0.40", 22, "Debian"),   // saved below by its address: must not be listed
)

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/disc-shots" }).apply { mkdirs() }
    val dir = Files.createTempDirectory("consolu-disc").toFile()
    val app = AppState.create(dir)
    val now = System.currentTimeMillis()
    for ((n, h) in listOf("web-1" to "web-1.example.com", "media" to "10.0.0.40"))
        app.stores.hosts.save(Host(id = newId(), name = n, hostname = h, username = "me", auth = HostAuth.AskEveryTime, createdAt = now, updatedAt = now))
    val scans = AtomicInteger()
    var results = fakeResults
    var delayMs = 0L
    DiscoveryState.reset()
    DiscoveryState.scanner = { scans.incrementAndGet(); Thread.sleep(delayMs); results }
    app.startEngine()
    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            Thread {
                var code = 0
                try {
                    waitUntil(20_000) { w.isShowing }; Thread.sleep(2500)
                    sw { app.setTheme(Theme.DARK); app.setLanguage("en"); app.nav = Nav.HOSTS }
                    ck("auto scan when Hosts opens", waitUntil(5_000) { scans.get() == 1 && DiscoveryState.scanned })
                    Thread.sleep(800)
                    ck("collapsed by default, count = 6 (saved host deduped)", UiProbe.rects["found-count"] != null && DiscoveryState.found.size == 7 && UiProbe.rects["found:build-box"] == null)
                    shot(w, File(out, "01-found-collapsed-dark.png"))
                    click(w, "found-header")
                    ck("header click expands", waitUntil(3_000) { UiProbe.rects["found:build-box"] != null })
                    ck("saved host 'media' hidden", UiProbe.rects["found:media"] == null && UiProbe.rects["found:phone"] != null)
                    shot(w, File(out, "02-found-expanded-dark.png"))
                    sw { app.setLanguage("zh_TW") }
                    shot(w, File(out, "03-found-expanded-dark-zh.png"))
                    sw { app.setLanguage("en") }
                    // refresh: forced scan, spinner while it runs, UI stays live
                    delayMs = 2500
                    click(w, "found-refresh")
                    ck("refresh forces a scan + spinner", waitUntil(2_000) { scans.get() == 2 && UiProbe.rects["found-spinner"] != null })
                    shot(w, File(out, "04-found-scanning-dark.png"), settle = 300)
                    ck("rows stay while rescanning", UiProbe.rects["found:build-box"] != null)
                    waitUntil(6_000) { !DiscoveryState.scanning }
                    delayMs = 0
                    // Add opens the editor (prefilled; see FoundPrefillTest for the field mapping)
                    val before = app.modals.size
                    robot.mouseMove(content(w).x + 20, content(w).y + content(w).height - 20); Thread.sleep(800)   // drop the refresh tooltip
                    click(w, "found-add:Lab Box")
                    ck("Add opens the host editor", waitUntil(3_000) { app.modals.size == before + 1 })
                    shot(w, File(out, "05-add-prefilled-editor-dark.png"))
                    sw { app.escape() }
                    Thread.sleep(600)
                    // reopen Hosts within 60 s: cached, no new scan
                    sw { app.nav = Nav.SETTINGS }; Thread.sleep(600); sw { app.nav = Nav.HOSTS }; Thread.sleep(900)
                    ck("cached within 60 s", scans.get() == 2)
                    // empty result
                    results = emptyList()
                    click(w, "found-refresh")
                    ck("empty state line", waitUntil(4_000) { !DiscoveryState.scanning && UiProbe.rects["found-empty"] != null })
                    shot(w, File(out, "06-found-empty-dark.png"))
                    // settings switch hides the section
                    sw { app.updatePrefs { it.copy(findOnNetwork = false) }; app.nav = Nav.SETTINGS }
                    Thread.sleep(600); UiProbe.rects.clear(); sw { app.nav = Nav.HOSTS }; Thread.sleep(1200)
                    ck("setting off hides the section", UiProbe.rects["found-section"] == null && UiProbe.rects.isNotEmpty())
                    sw { app.updatePrefs { it.copy(findOnNetwork = true) }; app.nav = Nav.SETTINGS }
                    Thread.sleep(1000)
                    click(w, "settings-sec:CONNECTIONS")
                    shot(w, File(out, "07-settings-find-hosts-dark.png"))
                    sw { app.updatePrefs { it.copy(findOnNetwork = true) }; app.nav = Nav.HOSTS }
                    // 0.1.15 integration: first run (no hosts) shows the .ssh offer card AND the Found list on the welcome
                    results = fakeResults
                    Thread.sleep(1200)
                    sw { DiscoveryState.scan() }
                    waitUntil(4_000) { !DiscoveryState.scanning && DiscoveryState.found.isNotEmpty() }
                    UiProbe.rects.clear()
                    sw {
                        app.stores.hosts.removeAll(app.stores.hosts.all().map { it.id })
                        com.lulabs.consolu.desktop.ui.keys.DotSshUi.welcome = com.lulabs.consolu.desktop.ui.keys.DotSshUi.WelcomeInfo(2, 0, 4)
                        DiscoveryState.expanded = true
                    }
                    Thread.sleep(1500)
                    val c = content(w); val sc = scale(w)
                    val hpx = c.height * sc
                    val wel = UiProbe.rects["hosts-welcome"]; val off = UiProbe.rects["welcome-dotssh"]; val fs = UiProbe.rects["found-section"]
                    ck("welcome shows .ssh line + Found list together", wel != null && off != null && fs != null && UiProbe.rects["found:build-box"] != null)
                    ck("welcome top not clipped", wel != null && wel.y >= 0)
                    ck(".ssh line above Found, no overlap", off != null && fs != null && off.y + off.height <= fs.y + 1)
                    shot(w, File(out, "08-welcome-offer-and-found-dark.png"))
                    // scroll to the end: the last Found row comes fully into view
                    robot.mouseMove(c.x + c.width / 2, c.y + c.height / 2); Thread.sleep(200)
                    repeat(12) { robot.mouseWheel(3); Thread.sleep(60) }
                    Thread.sleep(800)
                    val last = UiProbe.rects["found:phone"]
                    ck("welcome scrolls to the last Found row (${last?.y}+${last?.height} <= $hpx)", last != null && last.y + last.height <= hpx + 1)
                    shot(w, File(out, "09-welcome-scrolled-dark.png"))
                    sw { com.lulabs.consolu.desktop.ui.keys.DotSshUi.welcome = null }
                } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    File(out, "checks.txt").writeText(res.joinToString("\n") + "\n")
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
private fun click(w: java.awt.Window, name: String) {
    val r = UiProbe.rects[name] ?: run { ck("probe $name on screen", false); return }
    val c = content(w); val s = scale(w)
    robot.mouseMove(c.x + ((r.x + r.width / 2.0) / s).toInt(), c.y + ((r.y + r.height / 2.0) / s).toInt()); Thread.sleep(250)
    robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(500)
}
