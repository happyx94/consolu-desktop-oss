package com.lulabs.consolu.desktop.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.jediterm.core.util.TermSize
import com.jediterm.terminal.TtyConnector
import com.lulabs.consolu.desktop.term.TerminalView
import java.awt.Frame
import java.awt.Rectangle
import java.awt.Robot
import java.awt.event.InputEvent
import java.io.File
import javax.imageio.ImageIO
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * Windows check (`:desktop:chromeRepaintCheck`): the app's layout in miniature — a Compose rail and tab strip around
 * a real terminal (JediTerm in a SwingPanel) — then the actions that blanked the chrome on a real PC in 0.1.8:
 * a heavyweight tab menu (pick an item that adds a tab / just dismiss it), maximize, restore, a terminal relayout.
 * After each step the rail and tab-strip pixels are read back from the SCREEN (what DWM shows, not what Compose
 * thinks it drew). Prints `CHECK PASS|FAIL <step> …`; exit 2 on any FAIL (unless -Dconsolu.probe=1).
 */
private val RAIL = 0xFF2A6FDB.toInt()
private val STRIP = 0xFFC2410C.toInt()
private val TABC = 0xFF15803D.toInt()

@Volatile private var crWin: ComposeWindow? = null
private val crTabs = mutableStateListOf(1)

private class TickConnector : TtyConnector {
    @Volatile private var open = true
    private var n = 0
    override fun read(buf: CharArray, offset: Int, length: Int): Int {
        if (!open) return -1
        Thread.sleep(400)
        val s = "tick ${n++}\r\n"
        val k = minOf(length, s.length); s.toCharArray(buf, offset, 0, k); return k
    }
    override fun write(bytes: ByteArray) {}
    override fun write(string: String) {}
    override fun isConnected() = open
    override fun waitFor(): Int { while (open) Thread.sleep(100); return 0 }
    override fun ready() = true
    override fun getName() = "tick"
    override fun close() { open = false }
    override fun resize(termSize: TermSize) {}
}

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "build/chrome-repaint" }).apply { mkdirs() }
    Thread({ drive(out) }, "chrome-driver").apply { isDaemon = true }.start()
    application {
        Window(onCloseRequest = ::exitApplication, title = "Consolu chrome check",
            state = rememberWindowState(size = DpSize(1000.dp, 700.dp), position = WindowPosition(80.dp, 80.dp))) {
            LaunchedEffect(Unit) { com.lulabs.consolu.desktop.platform.WindowChrome.redrawOnStateChange(window); crWin = window }
            Row(Modifier.fillMaxSize().background(Color(0xFF101418))) {
                Box(Modifier.width(80.dp).fillMaxHeight().background(Color(RAIL)))
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().height(40.dp).background(Color(STRIP))) {
                        for (t in crTabs) Box(Modifier.width(100.dp).fillMaxHeight().padding(4.dp).background(Color(TABC)))
                    }
                    key(crTabs.size) {
                        val view = remember { TerminalView { }.also { it.attach(TickConnector()) } }
                        Box(Modifier.fillMaxSize().background(Color.Black).padding(start = 8.dp, top = 4.dp)) {
                            SwingPanel(background = Color.Black, factory = { view.widget }, modifier = Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
    }
}

private fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)
private fun near(a: Int, b: Int): Boolean {
    fun ch(v: Int, s: Int) = (v shr s) and 255
    return listOf(16, 8, 0).all { kotlin.math.abs(ch(a, it) - ch(b, it)) <= 24 }
}

private fun drive(out: File) {
    val probe = System.getProperty("consolu.probe") == "1"
    val robot = Robot()
    var fails = 0
    val t0 = System.currentTimeMillis()
    while (crWin == null && System.currentTimeMillis() - t0 < 30_000) Thread.sleep(100)
    val w = crWin ?: run { println("CHECK FAIL no window"); exitProcess(2) }
    Thread.sleep(2500)
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    val api = try { w.renderApi.toString() } catch (_: Throwable) { "?" }
    println("INFO renderApi=$api blending=${System.getProperty("compose.interop.blending")} os=${System.getProperty("os.name")} java=${System.getProperty("java.version")}")

    fun sample(step: String) {
        Thread.sleep(1500)
        var loc = java.awt.Point(); var ins = java.awt.Insets(0, 0, 0, 0); var size = java.awt.Dimension()
        SwingUtilities.invokeAndWait { loc = w.locationOnScreen; ins = w.insets; size = w.size }
        val ox = loc.x + ins.left; val oy = loc.y + ins.top
        val rail = robot.getPixelColor(ox + 40, oy + 300).rgb
        val strip = robot.getPixelColor(ox + 80 + 700, oy + 20).rgb
        val term = robot.getPixelColor(ox + 400, oy + 400).rgb
        val tabsOnScreen = (0 until 4).count { i -> near(robot.getPixelColor(ox + 80 + 50 + i * 100, oy + 20).rgb, TABC) }
        val ok = near(rail, RAIL) && near(strip, STRIP) && tabsOnScreen == crTabs.size.coerceAtMost(4)
        if (!ok) fails++
        println("CHECK ${if (ok) "PASS" else "FAIL"} $step rail=${hex(rail)} strip=${hex(strip)} term=${hex(term)} tabs=$tabsOnScreen/${crTabs.size} window=${size.width}x${size.height}")
        try {
            val img = robot.createScreenCapture(Rectangle(loc.x, loc.y, size.width, size.height))
            ImageIO.write(img, "png", File(out, "$step.png"))
        } catch (_: Throwable) { }
    }

    fun menu(pick: Boolean, action: () -> Unit) {
        var item: JMenuItem? = null; var m: JPopupMenu? = null
        SwingUtilities.invokeAndWait {
            // the app's own tab menu (own popup window, theme, Win11 corners, repaint on close)
            val entries = listOf("uic.tab.rename" to true, "uic.tab.duplicate" to true, "uic.tab.close_others" to true, "session.tab.close" to true)
            val menu = com.lulabs.consolu.desktop.session.TabMenu.popup(true, entries, w.contentPane, 120, 30) { k -> if (k == "uic.tab.duplicate") action() }
            item = menu.components.filterIsInstance<JMenuItem>()[1]; m = menu
        }
        Thread.sleep(700)
        if (pick) {
            var p = java.awt.Point(); var h = 0
            SwingUtilities.invokeAndWait { p = item!!.locationOnScreen; h = item!!.height }
            robot.mouseMove(p.x + 20, p.y + h / 2); Thread.sleep(200)
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        } else {
            SwingUtilities.invokeAndWait { m!!.isVisible = false }
        }
        // park the mouse over the terminal (as a user would after picking)
        var loc = java.awt.Point(); SwingUtilities.invokeAndWait { loc = w.locationOnScreen }
        robot.mouseMove(loc.x + 500, loc.y + 450)
    }

    sample("01-initial")
    menu(pick = true) { crTabs.add(crTabs.size + 1) }
    sample("02-menu-duplicate")
    menu(pick = false) { }
    sample("03-menu-dismissed")
    SwingUtilities.invokeAndWait { w.extendedState = Frame.MAXIMIZED_BOTH }
    sample("04-maximized")
    SwingUtilities.invokeAndWait { w.extendedState = Frame.NORMAL }
    sample("05-restored")
    menu(pick = true) { crTabs.add(crTabs.size + 1) }
    sample("06-menu-duplicate-again")
    println("CHECK SUMMARY ${if (fails == 0) "PASS" else "FAIL ($fails)"}")
    Thread.sleep(300)
    exitProcess(if (fails == 0 || probe) 0 else 2)
}
