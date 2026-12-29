package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.KeyType
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.ConsoluWindow
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.installTerminalShortcuts
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.SidePanel
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.sftp.FilesPrefs
import com.lulabs.consolu.desktop.sftp.SftpSession
import com.lulabs.consolu.desktop.ui.common.UiProbe
import com.lulabs.consolu.service.Prompt
import java.awt.Rectangle
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.Base64
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * 0.1.18 lane A, real mouse input against the test bed: Keys → Install on host… (the hover action and the ⋯ menu open
 * the picker; Install stays disabled until a host is picked; a fresh key is refused before and signs in after; the host
 * switches to it; a second install reports "already has"), and Files → Follow terminal folder (off: the panel stays;
 * on: it follows OSC 7 and title reports; browsing by hand stays put until the shell moves). `:desktop:c18aShots`
 * (Xvfb + test bed, -Dconsolu.uiprobe=1). Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL. The added authorized_keys
 * line is removed at the end.
 */
@Volatile private var aWin: java.awt.Window? = null
private val aRes = ArrayList<String>()

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/c18ashots" }).apply { mkdirs() }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-c18a").toFile()
    installSessionEngine()
    val app = AppState.create(dir)
    val raw = File(secrets, "id_ed25519").readBytes()
    val labKey = try { app.stores.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, "Lab key", "import", false).id } finally { raw.fill(0) }
    val fresh = app.stores.keys.add(SshKeys.generate(KeyType.ED25519, "laptop@test", null), "Laptop key", "generated", false)
    val now = System.currentTimeMillis()
    fun mk(n: String, key: String) = app.stores.hosts.save(Host(id = newId(), name = n, hostname = "127.0.0.1", port = 2222, username = "consolu", group = "Lab",
        auth = HostAuth.Key(key), createdAt = now, updatedAt = now))
    val bed = mk("lab-box", labKey)
    val probe = mk("fresh-box", fresh.id)
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
    val b64 = Base64.getEncoder().encodeToString(SshKeys.parsePublicLine(fresh.publicKeyOpenSsh)!!.second)
    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            aWin = w
            Thread {
                var code = 0
                try { drive(app, engine, bed, probe, fresh.id, out) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    try { cleanup(engine, app.stores.hosts.get(bed.id)!!, b64) } catch (t: Throwable) { println("cleanup: $t") }
                    File(out, "checks.txt").writeText(aRes.joinToString("\n") + "\n")
                    try { engine.shutdown() } catch (_: Throwable) { }
                    dir.deleteRecursively()
                    exitProcess(if (aRes.any { it.startsWith("CHECK FAIL") }) 2 else code)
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
private fun ck(name: String, ok: Boolean) { aRes.add("CHECK ${if (ok) "PASS" else "FAIL"} $name"); println(aRes.last()) }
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
private fun move(p: java.awt.Point) { robot.mouseMove(p.x, p.y); Thread.sleep(250) }
private fun click(p: java.awt.Point) { move(p); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(600) }
private fun key(k: Int) { robot.keyPress(k); robot.keyRelease(k); Thread.sleep(150) }
private fun park(w: java.awt.Window) { val c = content(w); move(java.awt.Point(c.x + 46, c.y + c.height - 30)) }
private fun modal(app: AppState, tag: String) = app.modals.any { it.tag == tag }

/** Opens [h] in a new tab and waits for CONNECTED / FAILED. */
private fun dial(app: AppState, engine: SessionEngine, h: Host): Tab {
    // callers make sure [h] has no open tab (Connect on a host with an open tab only focuses it)
    lateinit var tab: Tab
    sw { tab = engine.openTab(h); app.nav = Nav.SESSIONS }
    waitUntil(40_000) { tab.state == TabState.CONNECTED || tab.state == TabState.FAILED }
    return tab
}

private fun drive(app: AppState, engine: SessionEngine, bed: Host, probe: Host, freshId: String, out: File) {
    waitUntil(20_000) { aWin?.isShowing == true }
    Thread.sleep(2500)
    val w = aWin!!
    val sc = scale(w)
    val tag = "s" + (if (sc % 1.0 == 0.0) sc.toInt().toString() else sc.toString())
    sw { app.modals.clear(); app.setTheme(Theme.DARK); app.setLanguage("en"); app.nav = Nav.HOSTS }
    Thread.sleep(1200)

    // ---- negative control: the fresh key is refused before the install
    val t0 = dial(app, engine, probe)
    ck("[$tag] negative control: fresh-box (Laptop key) is refused before the install (state=${t0.state})", t0.state == TabState.FAILED)
    sw { engine.close(t0.id) }
    Thread.sleep(800)

    // ---- Keys: hover shows Install on host; the picker opens with nothing picked and Install disabled
    sw { app.modals.clear(); app.nav = Nav.KEYS }
    Thread.sleep(1500)
    val row = at(w, "key-row:Laptop key", 0.3)
    ck("[$tag] Laptop key row on screen", row != null)
    if (row == null) return
    move(row); Thread.sleep(700)
    val hov = at(w, "key-install:Laptop key")
    ck("[$tag] hovering the row shows the Install on host action", hov != null)
    shot(w, File(out, "c18a-01-keys-hover-$tag.png"), 300)
    hov?.let { move(it); shot(w, File(out, "c18a-02-keys-install-tip-$tag.png"), 1200); click(it) }
    ck("[$tag] the hover action opens the host picker", waitUntil(3_000) { modal(app, "key-install") })
    Thread.sleep(800)
    ck("[$tag] both hosts listed", at(w, "key-install-host:lab-box") != null && at(w, "key-install-host:fresh-box") != null)
    shot(w, File(out, "c18a-03-install-picker-$tag.png"), 300)
    at(w, "key-install-go")?.let { click(it) }
    ck("[$tag] negative control: Install with no host picked does nothing (dialog stays, no tab opened)", modal(app, "key-install") && engine.tabObjects.isEmpty())
    key(KeyEvent.VK_ESCAPE); Thread.sleep(600)
    ck("[$tag] Esc closes the picker", !modal(app, "key-install"))
    // the ⋯ menu has it too (first item)
    sw { app.modals.clear() }
    UiProbe.rects.remove("menu")
    at(w, "key-more:Laptop key")?.let { click(it) }
    ck("[$tag] the ⋯ menu opens", waitUntil(3_000) { UiProbe.rects["menu"] != null })
    shot(w, File(out, "c18a-04-keys-more-menu-$tag.png"), 300)
    // Install on host… is the first of five items
    at(w, "menu", 0.5, 0.11)?.let { click(it) }
    UiProbe.rects.remove("menu")
    ck("[$tag] the ⋯ menu's first item opens the picker", waitUntil(3_000) { modal(app, "key-install") })
    Thread.sleep(800)

    // ---- pick lab-box (signs in with the lab key), keep "Sign in with this key", Install
    at(w, "key-install-host:lab-box", 0.4)?.let { click(it) }
    ck("[$tag] picking lab-box offers 'Sign in to lab-box with this key'", waitUntil(2_000) { at(w, "key-install-use") != null })
    shot(w, File(out, "c18a-05-install-picked-$tag.png"), 300)
    at(w, "key-install-go")?.let { click(it) }
    ck("[$tag] Install closes the picker and goes to Sessions for the new login", waitUntil(3_000) { !modal(app, "key-install") && app.nav == Nav.SESSIONS })
    val added = waitUntil(60_000) { app.snack?.startsWith("Key added on lab-box") == true }
    ck("[$tag] snackbar: '${app.snack}'", added)
    shot(w, File(out, "c18a-06-installed-snackbar-$tag.png"), 200)
    val nowBed = app.stores.hosts.get(bed.id)!!
    ck("[$tag] lab-box now signs in with the Laptop key", (nowBed.auth as? HostAuth.Key)?.keyId == freshId)

    // ---- after the install the fresh key signs in by itself (a new tab, real login)
    val t1 = dial(app, engine, probe)
    ck("[$tag] fresh-box (Laptop key) connects after the install (state=${t1.state})", t1.state == TabState.CONNECTED)
    sw { engine.close(t1.id) }
    Thread.sleep(800)

    // ---- install again over the open lab-box tab: already there
    sw { app.nav = Nav.KEYS }
    Thread.sleep(1200)
    at(w, "key-row:Laptop key", 0.3)?.let { move(it) }; Thread.sleep(700)
    UiProbe.rects.remove("key-install-use")
    at(w, "key-install:Laptop key")?.let { click(it) }
    waitUntil(3_000) { modal(app, "key-install") }; Thread.sleep(600)
    shot(w, File(out, "c18a-07-picker-connected-uses-$tag.png"), 300)
    at(w, "key-install-host:lab-box", 0.4)?.let { click(it) }
    ck("[$tag] lab-box already uses the key: no switch offered", at(w, "key-install-use") == null)
    at(w, "key-install-go")?.let { click(it) }
    ck("[$tag] second install: '${app.snack}'", waitUntil(20_000) { app.snack == "lab-box already has this key." })
    ck("[$tag] second install ran on the open tab (stayed on Keys)", app.nav == Nav.KEYS)

    // light theme picker at the end of the key part
    sw { app.setTheme(Theme.LIGHT) }
    at(w, "key-row:Laptop key", 0.3)?.let { move(it) }; Thread.sleep(700)
    at(w, "key-install:Laptop key")?.let { click(it) }
    waitUntil(3_000) { modal(app, "key-install") }
    at(w, "key-install-host:fresh-box", 0.4)?.let { click(it) }
    shot(w, File(out, "c18a-08-install-picker-light-$tag.png"), 600)
    key(KeyEvent.VK_ESCAPE); Thread.sleep(500)
    sw { app.modals.clear(); app.setTheme(Theme.DARK) }

    followChecks(app, engine, w, out, tag)
}

private fun followChecks(app: AppState, engine: SessionEngine, w: java.awt.Window, out: File, tag: String) {
    val tab = engine.tabObjects.firstOrNull { it.state == TabState.CONNECTED } ?: run { ck("[$tag] a connected tab for Files", false); return }
    sw { app.nav = Nav.SESSIONS; engine.select(tab.id) }
    val s = run { var x: SftpSession? = null; sw { x = engine.files(tab); tab.panel = SidePanel.FILES }; x!! }
    ck("[$tag] Files ready", waitUntil(20_000) { s.phase == SftpSession.Phase.READY })
    sw { FilesPrefs.get().setFollow(false) }
    Thread.sleep(1200)
    val firstTab = tab
    val home = s.home.trimEnd('/')
    val c = tab.connector ?: run { ck("[$tag] shell connector", false); return }
    fun osc7(path: String) = c.write("cd $path && printf '\\033]7;file://lab%s\\007' \"\$PWD\"\r")
    // negative control: following is off → a reported folder change leaves the panel where it is
    val before = s.cwd
    osc7("/etc")
    ck("[$tag] the shell's report arrives (shellCwd=${tab.shellCwd})", waitUntil(5_000) { tab.shellCwd == "/etc" })
    Thread.sleep(1500)
    ck("[$tag] negative control: Follow off → panel stays in $before (cwd=${s.cwd})", s.cwd == before)
    // turn it on with a real click: the panel jumps to the shell's folder at once
    val tg = at(w, "files-follow")
    ck("[$tag] Follow terminal folder toggle on screen", tg != null)
    if (tg == null) return
    move(tg); shot(w, File(out, "c18a-09-follow-tip-$tag.png"), 1200)
    click(tg)
    ck("[$tag] click → following (saved)", waitUntil(2_000) { FilesPrefs.get().followTerminal })
    ck("[$tag] the panel goes to the shell's folder /etc (cwd=${s.cwd})", waitUntil(6_000) { s.cwd == "/etc" })
    osc7("/var/log")
    ck("[$tag] cd /var/log in the terminal → panel follows (cwd=${s.cwd})", waitUntil(6_000) { s.cwd == "/var/log" })
    shot(w, File(out, "c18a-10-follow-on-$tag.png"), 600)
    // browsing by hand stays put until the shell moves again
    sw { s.cd("/usr") }
    waitUntil(5_000) { s.cwd == "/usr" }
    Thread.sleep(2500)
    ck("[$tag] browsing by hand stays put while the shell doesn't move (cwd=${s.cwd})", s.cwd == "/usr")
    osc7("/tmp")
    ck("[$tag] …until the shell moves again: cd /tmp → panel follows", waitUntil(6_000) { s.cwd == "/tmp" })
    // off again with a real click: the shell moves, the panel doesn't
    at(w, "files-follow")?.let { click(it) }
    ck("[$tag] click again → not following", waitUntil(2_000) { !FilesPrefs.get().followTerminal })
    osc7("/etc")
    Thread.sleep(2000)
    ck("[$tag] Follow off again → panel stays in /tmp (cwd=${s.cwd})", s.cwd == "/tmp")
    shot(w, File(out, "c18a-11-follow-off-$tag.png"), 300)

    // title fallback on a tab whose shell never sent an exact report (bash prompts set "user@host: ~/dir")
    at(w, "files-follow")?.let { click(it) }
    waitUntil(2_000) { FilesPrefs.get().followTerminal }
    // Duplicate tab = a second, independent shell on the same host
    var t2x: Tab? = null
    sw { t2x = engine.duplicate(firstTab.id) }
    val t2 = t2x ?: run { ck("[$tag] duplicate tab", false); return }
    waitUntil(40_000) { t2.state == TabState.CONNECTED || t2.state == TabState.FAILED }
    ck("[$tag] second lab-box tab connected", t2.state == TabState.CONNECTED)
    val c2 = t2.connector ?: return
    sw { engine.select(t2.id) }
    val s2 = run { var x: SftpSession? = null; sw { x = engine.files(t2); t2.panel = SidePanel.FILES }; x!! }
    ck("[$tag] Files ready on the second tab", waitUntil(20_000) { s2.phase == SftpSession.Phase.READY })
    sw { s2.cd("/tmp") }
    waitUntil(5_000) { s2.cwd == "/tmp" }
    c2.write("cd ~ && printf '\\033]0;consolu@lab: ~\\007'\r")
    ck("[$tag] a prompt title 'consolu@lab: ~' moves the panel home", waitUntil(6_000) { s2.cwd == home })
    c2.write("cd /etc && printf '\\033]0;consolu@lab: /etc\\007'\r")
    ck("[$tag] title 'consolu@lab: /etc' → /etc", waitUntil(6_000) { s2.cwd == "/etc" })
    c2.write("cd /tmp && printf '\\033]7;file://lab/tmp\\007'\r")
    ck("[$tag] OSC 7 on the same tab → /tmp", waitUntil(6_000) { s2.cwd == "/tmp" })
    c2.write("printf '\\033]0;consolu@lab: /var\\007'\r")
    Thread.sleep(2000)
    ck("[$tag] after an exact report a title guess no longer moves the panel (cwd=${s2.cwd})", s2.cwd == "/tmp")
    shot(w, File(out, "c18a-12-follow-title-$tag.png"), 300)
    sw { FilesPrefs.get().setFollow(false); engine.close(t2.id); engine.select(firstTab.id) }
    park(w)
}

/** Removes the Laptop key's line from the test bed's authorized_keys again (the file keeps its mode). */
private fun cleanup(engine: SessionEngine, bed: Host, b64: String) {
    val tab = engine.tabObjects.firstOrNull { it.host.id == bed.id && it.state == TabState.CONNECTED }
        ?: run { lateinit var t: Tab; sw { t = engine.openTab(bed) }; waitUntil(30_000) { t.state == TabState.CONNECTED }; t.takeIf { it.state == TabState.CONNECTED } }
        ?: run { println("cleanup: could not reach lab-box"); return }
    val latch = java.util.concurrent.CountDownLatch(1)
    sw {
        engine.registry.exec(tab.sessionId!!, "f=~/.ssh/authorized_keys; grep -vF '$b64' \"\$f\" > \"\$f.c18a\"; cat \"\$f.c18a\" > \"\$f\"; rm -f \"\$f.c18a\"; echo left=\$(grep -cF '$b64' \"\$f\") mode=\$(stat -c %a \"\$f\")", 20_000) { o, _ ->
            println("cleanup: " + (o?.stdoutText()?.trim() ?: "exec failed")); latch.countDown()
        }
    }
    latch.await(30, java.util.concurrent.TimeUnit.SECONDS)
}
