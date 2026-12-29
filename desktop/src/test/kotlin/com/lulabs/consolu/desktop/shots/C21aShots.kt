package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.ConsoluWindow
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.installTerminalShortcuts
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.ui.common.UiProbe
import com.lulabs.consolu.desktop.ui.keys.DotSshUi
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

/**
 * 0.1.21 lane A, real keyboard and mouse input against the test bed:
 *  - jump chains in the host editor: pick Jump, add two saved hops from the menu, reorder them (down, then up), a typed
 *    `user@host:port` that isn't one is refused (negative control), Save stores the chain in order, and the tab connects
 *    through bed → hop → target (a command typed in the terminal runs on the target);
 *  - a chain whose 2nd hop can't be reached fails on that hop and the card names it ("… (hop 2 of 2)"); the working tab
 *    shows no card (negative control);
 *  - a loop (this host → a hop that goes through this host) is named under the list and Save refuses it; removing the
 *    hop clears it (negative control);
 *  - the ~/.ssh/config import preview shows a nested ProxyJump chain in dial order; a host without one shows none.
 * `:desktop:c21aShots` (Xvfb + test bed, -Dconsolu.uiprobe=1). Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL.
 */
@Volatile private var aWin: java.awt.Window? = null
private val aRes = ArrayList<String>()

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/c21ashots" }).apply { mkdirs() }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-c21a").toFile()
    val sshDir = File(dir, "dot-ssh").apply { mkdirs() }
    System.setProperty("consolu.sshDir", sshDir.path)
    installSessionEngine()
    val app = AppState.create(dir)
    fun key(file: String, name: String): String {
        val raw = File(secrets, file).readBytes()
        return try { app.stores.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, name, "import", false).id } finally { raw.fill(0) }
    }
    val labKey = key("id_ed25519", "Lab key"); val hopKey = key("id_ed25519_hop", "Hop key")
    val now = System.currentTimeMillis()
    fun save(h: Host) = app.stores.hosts.save(h.copy(group = "Lab", createdAt = now, updatedAt = now))
    val bed = save(Host(id = newId(), name = "bastion", hostname = "127.0.0.1", port = 2222, username = "consolu", auth = HostAuth.Key(labKey)))
    val hop = save(Host(id = newId(), name = "relay", hostname = "consolu-testbed-hop", port = 22, username = "hopper", auth = HostAuth.Key(hopKey)))
    val inner = save(Host(id = newId(), name = "inner", hostname = "consolu-testbed", port = 22, username = "consolu", auth = HostAuth.Key(labKey)))
    val dead = save(Host(id = newId(), name = "dead-relay", hostname = "consolu-testbed-nohost", port = 22, username = "hopper", auth = HostAuth.Key(hopKey)))
    val far = save(Host(id = newId(), name = "far", hostname = "consolu-testbed", port = 22, username = "consolu", auth = HostAuth.Key(labKey),
        route = Route.Jump(listOf(bed.id, dead.id))))
    // loop material: "edge" goes through "spoke", the editor will try to send "spoke" through "edge"... via "hub"
    val spoke = save(Host(id = newId(), name = "spoke", hostname = "127.0.0.1", port = 2222, username = "consolu", auth = HostAuth.Key(labKey)))
    val hub = save(Host(id = newId(), name = "hub", hostname = "127.0.0.1", port = 2222, username = "consolu", auth = HostAuth.Key(labKey),
        route = Route.Jump(listOf(spoke.id))))
    File(sshDir, "config").writeText("""
        Host c21-bastion
          HostName bastion.example.com
          User ops
        Host c21-mid
          HostName mid.example.com
          User ops
          ProxyJump c21-bastion
        Host c21-db
          HostName db.internal
          User app
          ProxyJump c21-mid,admin@relay.example.net:2200
    """.trimIndent() + "\n")
    app.startEngine()
    installTerminalShortcuts(app)
    val engine = app.sessions as SessionEngine
    engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
    application(exitProcessOnExit = false) {
        ConsoluWindow(app, null, onExit = { exitApplication() }) { w ->
            aWin = w
            Thread {
                var code = 0
                try { drive(app, engine, Lab(bed, hop, inner, far, spoke, hub), out) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    File(out, "checks.txt").writeText(aRes.joinToString("\n") + "\n")
                    try { engine.shutdown() } catch (_: Throwable) { }
                    dir.deleteRecursively()
                    exitProcess(if (aRes.any { it.startsWith("CHECK FAIL") }) 2 else code)
                }
            }.apply { isDaemon = true }.start()
        }
    }
}

private class Lab(val bed: Host, val hop: Host, val inner: Host, val far: Host, val spoke: Host, val hub: Host)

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
private fun click(p: java.awt.Point) { move(p); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(500) }
private fun clickProbe(w: java.awt.Window, name: String, fx: Double = 0.5, fy: Double = 0.5): Boolean {
    val p = at(w, name, fx, fy) ?: return false
    click(p); return true
}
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
private fun chord(vararg ks: Int) { for (k in ks) robot.keyPress(k); for (k in ks.reversed()) robot.keyRelease(k); Thread.sleep(300) }
private fun forget(vararg names: String) { names.forEach { UiProbe.rects.remove(it) } }
private fun laid(name: String, ms: Long = 3_000): Rectangle? { waitUntil(ms) { UiProbe.rects[name] != null }; return UiProbe.rects[name] }
private fun shown(name: String, ms: Long = 3_000): Boolean = waitUntil(ms) { name in UiProbe.shown }
private fun gone(name: String, ms: Long = 2_000): Boolean = waitUntil(ms) { name !in UiProbe.shown } && run { Thread.sleep(400); name !in UiProbe.shown }
private fun text(name: String): String = UiProbe.texts[name].orEmpty()
private fun screenOf(tab: Tab?): String { var s = ""; tab?.terminal?.let { v -> sw { s = v.screenText() } }; return s }
private fun live(t: Tab?) = t != null && t.state == TabState.CONNECTED && t.terminal != null && t.shellAttached

/** Wheel-scrolls the open editor until [name] sits fully above the footer (Save), so a click lands on it at 300 % too. */
private fun reveal(w: java.awt.Window, name: String) {
    for (i in 0 until 14) {
        val p = UiProbe.rects[name]; val sv = UiProbe.rects["editor-save"]
        if (p != null && sv != null && p.y >= 0 && p.y + p.height < sv.y - 8) return
        val anchor = at(w, "editor-save") ?: return
        move(java.awt.Point(anchor.x - 200, anchor.y - 150))
        robot.mouseWheel(if (p != null && sv != null && p.y < 0) -2 else 2); Thread.sleep(400)
    }
}

/** Picks [label] from the "Add a saved host" menu (real clicks: open it, click the item). */
private fun addSaved(w: java.awt.Window, app: AppState, selfId: String, current: List<String>, label: String): Boolean {
    reveal(w, "jump-add-saved")
    val candidates = app.stores.hosts.sorted().filter { it.id != selfId && it.id !in current }
    val idx = candidates.indexOfFirst { it.displayName == label }
    if (idx < 0) { println("no candidate $label in ${candidates.map { it.displayName }}"); return false }
    forget("jump-add-saved-item:$idx")
    if (!clickProbe(w, "jump-add-saved")) return false
    if (laid("jump-add-saved-item:$idx") == null) { println("menu item $idx not laid out"); chord(KeyEvent.VK_ESCAPE); return false }
    Thread.sleep(300)
    return clickProbe(w, "jump-add-saved-item:$idx")
}

/** The editor's route switch: click the Jump option (the last of Direct / Cloudflare / Jump) until the hop list shows. */
private fun pickJump(w: java.awt.Window): Boolean {
    for (fx in listOf(0.9, 0.83, 0.75, 0.7)) {
        forget("jump-add-text")
        if (!clickProbe(w, "route-kind", fx, 0.5)) return false
        if (laid("jump-add-text", 1_500) != null) return true
    }
    return false
}

private fun drive(app: AppState, engine: SessionEngine, lab: Lab, out: File) {
    val w = aWin!!
    waitUntil(20_000) { w.isShowing }
    Thread.sleep(2500)
    val tag = "s" + scale(w).toString().removeSuffix(".0")
    println("scale=${scale(w)} content=${content(w)}")

    // ---- 1. build a 2-hop chain for "inner" in the editor, with reorder and a refused typed hop
    sw { app.nav = Nav.HOSTS }
    Thread.sleep(800)
    forget("route-kind", "editor-save")
    sw { com.lulabs.consolu.desktop.ui.hosts.openHostEditor(app, lab.inner.id) }
    ck("[$tag] editor open with the route switch", laid("route-kind", 5_000) != null && laid("editor-save") != null)
    ck("[$tag] Jump picked with a click: the hop list shows", pickJump(w))
    ck("[$tag] an empty chain says so", text("jump-hops").isEmpty())
    ck("[$tag] add hop 1 (bastion) from the menu", addSaved(w, app, lab.inner.id, emptyList(), "bastion") &&
        waitUntil(3_000) { text("jump-hops") == "bastion" })
    ck("[$tag] add hop 2 (relay) from the menu", addSaved(w, app, lab.inner.id, listOf(lab.bed.id), "relay") &&
        waitUntil(3_000) { text("jump-hops") == "bastion | relay" })
    ck("[$tag] the path line reads bastion → relay → inner", waitUntil(2_000) { text("jump-chain") == "bastion → relay → inner" })
    reveal(w, "jump-hop:1")
    shot(w, File(out, "c21a-01-editor-chain-$tag.png"))
    reveal(w, "jump-hop-down:0")
    clickProbe(w, "jump-hop-down:0")
    ck("[$tag] move hop 1 down: relay | bastion", waitUntil(2_000) { text("jump-hops") == "relay | bastion" })
    reveal(w, "jump-hop-up:1")
    clickProbe(w, "jump-hop-up:1")
    ck("[$tag] move it back up: bastion | relay", waitUntil(2_000) { text("jump-hops") == "bastion | relay" })
    // negative control: a typed hop that isn't an address is refused and leaves the list alone
    reveal(w, "jump-add-text")
    clickProbe(w, "jump-add-text")
    type("two words\n")
    Thread.sleep(600)
    ck("[$tag] negative control: 'two words' is refused, list unchanged", text("jump-hops") == "bastion | relay")
    chord(KeyEvent.VK_CONTROL, KeyEvent.VK_A); chord(KeyEvent.VK_BACK_SPACE)
    shot(w, File(out, "c21a-02-editor-typed-refused-$tag.png"), 300)
    reveal(w, "editor-save")
    clickProbe(w, "editor-save")
    ck("[$tag] Save stores the chain in order", waitUntil(4_000) {
        (app.stores.hosts.get(lab.inner.id)?.route as? Route.Jump)?.via == listOf(lab.bed.id, lab.hop.id) })
    sw { app.modals.clear() }

    // ---- 2. connect through it; a command typed in the terminal runs on the target
    lateinit var tab: Tab
    sw { tab = engine.openTab(app.stores.hosts.get(lab.inner.id)!!); app.nav = Nav.SESSIONS; engine.activate(tab.id) }
    ck("[$tag] the chained tab connects (bed → hop → target)", waitUntil(45_000) { live(tab) })
    Thread.sleep(800)
    at(w, "term-pad", 0.5, 0.6)?.let { click(it) }
    type("echo CHAIN_\$(id -un)_\$((6*7))\n")
    ck("[$tag] typed command ran on the target (CHAIN_consolu_42)", waitUntil(8_000) { screenOf(tab).contains("CHAIN_consolu_42") })
    ck("[$tag] negative control: the working tab shows no error card", gone("err-title", 1_000))
    shot(w, File(out, "c21a-03-connected-through-chain-$tag.png"))

    // ---- 3. a chain whose 2nd hop can't be reached names it
    UiProbe.texts.remove("err-title"); forget("err-title", "err-hint")
    lateinit var bad: Tab
    sw { bad = engine.openTab(lab.far); engine.activate(bad.id) }
    ck("[$tag] the broken chain fails", waitUntil(45_000) { bad.state == TabState.FAILED })
    val want = tr("session.hop_failed", "dead-relay", 2, 2, tr("fail.hop.unreachable"))
    ck("[$tag] the card names hop 2 of 2 ('${text("err-title")}')", shown("err-title", 5_000) && waitUntil(3_000) { text("err-title") == want })
    ck("[$tag] the card shows the hop's address, not the target's ('${text("err-address")}')", text("err-address") == "hopper@consolu-testbed-nohost")
    ck("[$tag] no target-name hint on a hop failure", UiProbe.rects["err-hint"] == null)
    ck("[$tag] the failure sits on hop 2 (dead-relay)", bad.info?.hop?.index == 2 && bad.info?.hop?.host?.id == lab.far.let { (it.route as Route.Jump).via[1] })
    shot(w, File(out, "c21a-04-hop-named-$tag.png"))
    sw { engine.activate(tab.id) }
    ck("[$tag] negative control: back on the working tab the card is gone", gone("err-title", 3_000))

    // ---- 4. a loop is named before Save and Save refuses it; removing the hop clears it
    sw { app.nav = Nav.HOSTS }
    Thread.sleep(600)
    forget("route-kind", "editor-save", "jump-chain-err")
    sw { com.lulabs.consolu.desktop.ui.hosts.openHostEditor(app, lab.spoke.id) }
    ck("[$tag] loop: editor open", laid("route-kind", 5_000) != null)
    ck("[$tag] loop: Jump picked", pickJump(w))
    ck("[$tag] loop: add 'hub' (which goes through spoke)", addSaved(w, app, lab.spoke.id, emptyList(), "hub") && waitUntil(3_000) { text("jump-hops") == "hub" })
    ck("[$tag] the loop is named under the list ('${text("jump-chain")}')", shown("jump-chain-err", 3_000) && text("jump-chain") == "ERR LOOP")
    reveal(w, "jump-chain-err")
    shot(w, File(out, "c21a-05-loop-named-$tag.png"))
    reveal(w, "editor-save")
    clickProbe(w, "editor-save")
    Thread.sleep(1200)
    ck("[$tag] Save refuses the loop (spoke stays direct, editor still open)",
        app.stores.hosts.get(lab.spoke.id)?.route == Route.Direct && app.modals.isNotEmpty())
    reveal(w, "jump-hop-remove:0")
    clickProbe(w, "jump-hop-remove:0")
    ck("[$tag] negative control: removing the hop clears the loop", gone("jump-chain-err", 3_000) && text("jump-hops").isEmpty())
    sw { app.modals.clear() }
    Thread.sleep(400)

    // ---- 5. the ~/.ssh/config import preview shows nested chains in dial order
    UiProbe.texts.keys.filter { it.startsWith("cfg-via-") }.forEach { UiProbe.texts.remove(it) }
    forget("ssh-config-import")
    sw { app.nav = Nav.KEYS; DotSshUi.openConfigImport(app) }
    ck("[$tag] the import preview opens", laid("ssh-config-import", 15_000) != null)
    ck("[$tag] c21-db shows c21-bastion → c21-mid → admin@relay.example.net:2200 ('${text("cfg-via-c21-db")}')",
        waitUntil(5_000) { text("cfg-via-c21-db") == "c21-bastion → c21-mid → admin@relay.example.net:2200" } && laid("cfg-notes-c21-db") != null)
    ck("[$tag] c21-mid shows its one hop", text("cfg-via-c21-mid") == "c21-bastion")
    ck("[$tag] negative control: c21-bastion has no chain", !UiProbe.texts.containsKey("cfg-via-c21-bastion") || text("cfg-via-c21-bastion").isEmpty())
    shot(w, File(out, "c21a-06-import-preview-$tag.png"))
    sw { app.setTheme(Theme.LIGHT) }
    shot(w, File(out, "c21a-07-import-preview-light-$tag.png"), 1200)
    sw { app.modals.clear(); app.setTheme(Theme.DARK) }

    // ---- 6. light theme editor with the chain (readability at this scale)
    forget("route-kind", "editor-save", "jump-hop:1")
    sw { app.setTheme(Theme.LIGHT); app.nav = Nav.HOSTS; com.lulabs.consolu.desktop.ui.hosts.openHostEditor(app, lab.inner.id) }
    ck("[$tag] light: saved chain reopens as 2 rows", laid("jump-hop:1", 5_000) != null && waitUntil(2_000) { text("jump-hops") == "bastion | relay" })
    reveal(w, "jump-hop:1")
    shot(w, File(out, "c21a-08-editor-chain-light-$tag.png"))
    sw { app.modals.clear(); app.setTheme(Theme.DARK) }
}
