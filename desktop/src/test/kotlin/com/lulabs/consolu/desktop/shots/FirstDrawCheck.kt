package com.lulabs.consolu.desktop.shots

import androidx.compose.ui.window.application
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
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.SidePanel
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.service.Prompt
import java.awt.Rectangle
import java.awt.Robot
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * Regression check for the blank terminal seen on a 4K / 300 % PC (0.1.5): after connecting, the terminal must be on
 * screen with a real grid (cols × rows > 0) and show the shell's first output within [LIMIT_MS], WITHOUT opening Files
 * or resizing anything. Run with -Dconsolu.test.shellDelayMs=1500 too: the shell opens after the tab already reads
 * CONNECTED (the order that left the pane on an empty card). Build host + Xvfb + test bed; `:desktop:firstDrawCheck`.
 * Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL.
 */
private const val LIMIT_MS = 15_000L
@Volatile private var fdWin: java.awt.Window? = null
private val fdRes = ArrayList<String>()

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "/tmp/first-draw" }).apply { mkdirs() }
    val tag = args.getOrElse(1) { "x" }
    val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    val dir = Files.createTempDirectory("consolu-fd").toFile()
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
            fdWin = w
            Thread {
                var code = 0
                try { drive(app, engine, bed, out, tag) } catch (t: Throwable) { t.printStackTrace(); code = 1 } finally {
                    File(out, "checks-$tag.txt").writeText(fdRes.joinToString("\n") + "\n")
                    try { engine.shutdown() } catch (_: Throwable) { }
                    dir.deleteRecursively()
                    exitProcess(if (fdRes.any { it.contains("FAIL") }) 2 else code)
                }
            }.apply { isDaemon = true }.start()
        }
    }
}

private fun fdSw(block: () -> Unit) = SwingUtilities.invokeAndWait(block)
private fun fdWait(ms: Long, cond: () -> Boolean): Boolean {
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(50) }
    return cond()
}
private fun fdCk(name: String, ok: Boolean) { fdRes.add("CHECK ${if (ok) "PASS" else "FAIL"} $name"); println(fdRes.last()) }

private fun drive(app: AppState, engine: SessionEngine, bed: Host, out: File, tag: String) {
    fdWait(20_000) { fdWin?.isShowing == true }
    Thread.sleep(2000)
    val w = fdWin!!
    val scale = w.graphicsConfiguration.defaultTransform.scaleX
    val delay = Integer.getInteger("consolu.test.shellDelayMs", 0)
    fdSw { app.setTheme(Theme.DARK); app.setLanguage("en"); app.nav = Nav.HOSTS }
    Thread.sleep(800)
    val t0 = System.currentTimeMillis()
    fdSw { app.connect(bed) }
    val tab = engine.tabObjects.first { it.host.id == bed.id }
    fdCk("[$tag] tab connects", fdWait(40_000) { tab.state == TabState.CONNECTED })
    // the terminal is composed into the pane and laid out: a real grid, on screen, without touching Files
    var grid = java.awt.Dimension(0, 0)
    val shown = fdWait(LIMIT_MS) {
        val v = tab.terminal ?: return@fdWait false
        var g = java.awt.Dimension(0, 0); fdSw { g = v.gridSize() }
        grid = g
        g.width > 0 && g.height > 0
    }
    val ms = System.currentTimeMillis() - t0
    fdCk("[$tag] terminal on screen with a grid ${grid.width}x${grid.height} after $ms ms (scale $scale, shell delay $delay ms)", shown)
    fdCk("[$tag] Files never opened", tab.panel == SidePanel.NONE)
    // first output drawn: the prompt (or anything) in the screen buffer, and the pane is not a flat colour
    val v = tab.terminal
    val gotText = v != null && fdWait(LIMIT_MS) { var s = ""; fdSw { s = v.screenText() }; s.isNotBlank() }
    fdCk("[$tag] first shell output reached the screen within ${LIMIT_MS / 1000} s", gotText)
    // typed keys reach the shell (focus followed the terminal once it was ready)
    if (v != null) {
        val focused = fdWait(5_000) { var f = false; fdSw { f = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner === v.widget.terminalPanel }; f }
        fdCk("[$tag] terminal has the keyboard focus", focused)
        val r = Robot().apply { autoDelay = 20 }
        for (ch in "echo FD_\$((40+2))_OK\n") {
            val code = when (ch) {
                '\n' -> java.awt.event.KeyEvent.VK_ENTER; ' ' -> java.awt.event.KeyEvent.VK_SPACE; '_' -> -1; '$' -> -2; '(' -> -3; ')' -> -4; '+' -> -5
                else -> java.awt.event.KeyEvent.getExtendedKeyCodeForChar(ch.uppercaseChar().code)
            }
            fun tap(k: Int, shift: Boolean) { if (shift) r.keyPress(java.awt.event.KeyEvent.VK_SHIFT); r.keyPress(k); r.keyRelease(k); if (shift) r.keyRelease(java.awt.event.KeyEvent.VK_SHIFT) }
            when (code) {
                -1 -> tap(java.awt.event.KeyEvent.VK_MINUS, true)
                -2 -> tap(java.awt.event.KeyEvent.VK_4, true)
                -3 -> tap(java.awt.event.KeyEvent.VK_9, true)
                -4 -> tap(java.awt.event.KeyEvent.VK_0, true)
                -5 -> tap(java.awt.event.KeyEvent.VK_EQUALS, true)
                else -> tap(code, ch.isUpperCase())
            }
        }
        val echoed = fdWait(10_000) { var s = ""; fdSw { s = v.screenText() }; s.contains("FD_42_OK") }
        fdCk("[$tag] typed command ran and drew (FD_42_OK)", echoed)
    }
    Thread.sleep(800)
    val c = run { var r: Rectangle? = null; fdSw { val cp = (w as javax.swing.RootPaneContainer).contentPane; r = Rectangle(cp.locationOnScreen, cp.size) }; r!! }
    val img = Robot().createMultiResolutionScreenCapture(c).resolutionVariants.maxByOrNull { it.getWidth(null) } as BufferedImage
    ImageIO.write(img, "png", File(out, "first-draw-$tag.png"))
    println("shot first-draw-$tag.png ${img.width}x${img.height}")
}
