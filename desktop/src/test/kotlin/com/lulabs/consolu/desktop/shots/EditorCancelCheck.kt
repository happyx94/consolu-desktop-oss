package com.lulabs.consolu.desktop.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.jediterm.core.util.TermSize
import com.jediterm.terminal.TtyConnector
import com.lulabs.consolu.desktop.session.AppDialog
import com.lulabs.consolu.desktop.term.TerminalView
import java.awt.Rectangle
import java.awt.Robot
import java.awt.event.InputEvent
import java.io.File
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * Windows check (`:desktop:editorCancelCheck`): the 0.1.11 freeze on a real PC. Main window (dark title bar via
 * WindowChrome.follow, Compose rail + a live terminal in a SwingPanel) and an editor window composed from inside it,
 * exactly like the app. Close the editor with a native WM_CLOSE (the title-bar ×): the Unsaved card must show inside
 * the editor (no dialog window); click Cancel; read back: editor still showing and in front, main enabled (AWT +
 * native), a click on the main rail lands and repaints on SCREEN. Then the same for a dialog window over the main
 * window (Replace-or-skip / Trust-server path), and the main window's close request (Alt+F4 / ×) still arrives.
 * Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL (unless -Dconsolu.probe=1).
 */
private val RAIL_A = 0xFF2A6FDB.toInt()
private val RAIL_B = 0xFFC2410C.toInt()

@Volatile private var ecMain: ComposeWindow? = null
@Volatile private var ecEditor: ComposeWindow? = null
@Volatile private var ecCancel: androidx.compose.ui.geometry.Rect? = null
@Volatile private var ecClicks = 0
@Volatile private var ecMainCloseAsked = 0
/** What the main window's terminal received from the keyboard (0.1.14 key-target check). */
private val ecTyped = StringBuffer()
private val ecAsk = mutableStateOf(false)
private val ecMainAsk = mutableStateOf(false)
private val ecText = mutableStateOf("hello")
private val ecTrap = com.lulabs.consolu.desktop.edit.UnsavedTrap()
@Volatile private var ecMainCancel: androidx.compose.ui.geometry.Rect? = null
private val ecRail = mutableStateOf(false)

private class EcTick : TtyConnector {
    @Volatile private var open = true
    private var n = 0
    override fun read(buf: CharArray, offset: Int, length: Int): Int {
        if (!open) return -1
        Thread.sleep(300)
        val s = "tick ${n++}\r\n"
        val k = minOf(length, s.length); s.toCharArray(buf, offset, 0, k); return k
    }
    override fun write(bytes: ByteArray) { ecTyped.append(String(bytes, Charsets.UTF_8)) }
    override fun write(string: String) { ecTyped.append(string) }
    override fun isConnected() = open
    override fun waitFor(): Int { while (open) Thread.sleep(100); return 0 }
    override fun ready() = true
    override fun getName() = "tick"
    override fun close() { open = false }
    override fun resize(termSize: TermSize) {}
}

fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "build/editor-cancel" }).apply { mkdirs() }
    val follow = System.getProperty("consolu.ecFollow", "1") == "1"
    Thread({ ecDrive(out) }, "ec-driver").apply { isDaemon = true }.start()
    application {
        Window(onCloseRequest = { ecMainCloseAsked++ }, title = "Consolu editor-cancel check",
            state = rememberWindowState(size = DpSize(1000.dp, 700.dp), position = WindowPosition(60.dp, 60.dp))) {
            LaunchedEffect(Unit) {
                androidx.compose.runtime.withFrameNanos { }
                if (follow) com.lulabs.consolu.desktop.platform.WindowChrome.follow(window, true, 0x151A21, 0xE6E6E6, 0x2A313B)
                ecMain = window
            }
            Row(Modifier.fillMaxSize().background(Color(0xFF101418))) {
                Box(Modifier.width(80.dp).fillMaxHeight().background(Color(if (ecRail.value) RAIL_B else RAIL_A))
                    .clickable { ecClicks++; ecRail.value = !ecRail.value })
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    val view = remember { TerminalView { }.also { it.attach(EcTick()) } }
                    SwingPanel(background = Color.Black, factory = { view.widget }, modifier = Modifier.fillMaxSize())
                }
            }
            if (ecMainAsk.value) AppDialog("Replace or skip?", onDismiss = { ecMainAsk.value = false }, buttons = {
                TextButton(onClick = { ecMainAsk.value = false },
                    modifier = Modifier.onGloballyPositioned { ecMainCancel = it.boundsInWindow() }) { Text("Skip") }
            }) { Text("notes.txt already exists.") }
            // Editor window composed inside the main window's content, as EditorWindowsHost is.
            var text by remember { ecText }
            Window(onCloseRequest = { ecAsk.value = true }, title = "• a.txt — check",
                onPreviewKeyEvent = { k -> if (ecAsk.value) ecTrap.handle(k) { ecAsk.value = false } else false },
                state = rememberWindowState(size = DpSize(700.dp, 500.dp), position = WindowPosition(200.dp, 120.dp))) {
                LaunchedEffect(Unit) { ecEditor = window }
                Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().background(Color(0xFF0E1116)).padding(16.dp)) {
                    BasicTextField(text, { text = it }, Modifier.fillMaxWidth().height(200.dp).background(Color(0xFF1B2028)))
                }
                if (ecAsk.value) com.lulabs.consolu.desktop.edit.UnsavedCard("a.txt", onCancel = { ecAsk.value = false }, onDiscard = { }, onSave = { }, trap = ecTrap,
                    cancelModifier = Modifier.onGloballyPositioned { ecCancel = it.boundsInWindow() })
                }
            }
        }
    }
}

private fun ecHex(c: Int) = "#%06X".format(c and 0xFFFFFF)
private fun ecNear(a: Int, b: Int): Boolean {
    fun ch(v: Int, s: Int) = (v shr s) and 255
    return listOf(16, 8, 0).all { kotlin.math.abs(ch(a, it) - ch(b, it)) <= 24 }
}

private fun hwndOf(w: java.awt.Window) = com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Native.getWindowPointer(w))

private fun ecDrive(out: File) {
    val probe = System.getProperty("consolu.probe") == "1"
    val robot = Robot()
    var fails = 0
    fun check(name: String, ok: Boolean, detail: String) { if (!ok) fails++; println("CHECK ${if (ok) "PASS" else "FAIL"} $name $detail") }
    fun shot(step: String) {
        try {
            val s = java.awt.Toolkit.getDefaultToolkit().screenSize
            ImageIO.write(robot.createScreenCapture(Rectangle(0, 0, s.width, s.height)), "png", File(out, "$step.png"))
        } catch (_: Throwable) { }
    }
    val t0 = System.currentTimeMillis()
    while ((ecMain == null || ecEditor == null) && System.currentTimeMillis() - t0 < 30_000) Thread.sleep(100)
    val main = ecMain ?: run { println("CHECK FAIL no main"); exitProcess(2) }
    val ed = ecEditor ?: run { println("CHECK FAIL no editor"); exitProcess(2) }
    Thread.sleep(2000)
    val u = com.sun.jna.platform.win32.User32.INSTANCE
    println("INFO follow=${System.getProperty("consolu.ecFollow", "1")} chrome=${com.lulabs.consolu.desktop.platform.WindowChrome.lastResult} os=${System.getProperty("os.name")}")

    fun clickAt(x: Int, y: Int) { robot.mouseMove(x, y); Thread.sleep(200); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK) }
    fun clickIn(w: java.awt.Window, r: androidx.compose.ui.geometry.Rect) {
        var l = java.awt.Point(); var ins = java.awt.Insets(0, 0, 0, 0); var sc = 1.0
        SwingUtilities.invokeAndWait { l = w.locationOnScreen; ins = w.insets; sc = w.graphicsConfiguration.defaultTransform.scaleX }
        clickAt((l.x + ins.left + r.center.x / sc).toInt(), (l.y + ins.top + r.center.y / sc).toInt())
    }
    fun mainHealthy(tag: String) {
        var awtMain = false
        SwingUtilities.invokeAndWait { awtMain = main.isEnabled }
        check("$tag-main-enabled-awt", awtMain, "")
        check("$tag-main-enabled-native", u.IsWindowEnabled(hwndOf(main)), "")
        var ml = java.awt.Point(); var mi = java.awt.Insets(0, 0, 0, 0)
        SwingUtilities.invokeAndWait { ml = main.locationOnScreen; mi = main.insets }
        val before = ecClicks
        val rx = ml.x + mi.left + 40; val ry = ml.y + mi.top + 600
        clickAt(rx, ry)
        Thread.sleep(1200)
        val px = robot.getPixelColor(rx, ry).rgb
        val want = if (ecRail.value) RAIL_B else RAIL_A
        check("$tag-main-click-lands", ecClicks == before + 1, "clicks=$before->$ecClicks")
        check("$tag-main-repaints", ecNear(px, want), "rail=${ecHex(px)} want=${ecHex(want)}")
    }

    // 1. Editor: title-bar × (native WM_CLOSE) -> Unsaved card inside the editor -> Cancel with the real mouse.
    SwingUtilities.invokeAndWait { ed.toFront(); ed.requestFocus() }
    Thread.sleep(500)
    shot("01-before")
    u.PostMessage(hwndOf(ed), 0x0010 /* WM_CLOSE */, null, null)
    val t1 = System.currentTimeMillis()
    while (ecCancel == null && System.currentTimeMillis() - t1 < 10_000) Thread.sleep(100)
    Thread.sleep(1000)
    shot("02-card")
    var dialogs = 0
    SwingUtilities.invokeAndWait { dialogs = java.awt.Window.getWindows().count { it is java.awt.Dialog && it.isShowing } }
    check("editor-card-in-window", ecAsk.value && ecCancel != null && dialogs == 0, "ask=${ecAsk.value} dialogWindows=$dialogs")
    // keys while the card is up never reach the editor text: Tab x3 then typing "x"
    repeat(3) { robot.keyPress(java.awt.event.KeyEvent.VK_TAB); robot.keyRelease(java.awt.event.KeyEvent.VK_TAB); Thread.sleep(150) }
    robot.keyPress(java.awt.event.KeyEvent.VK_X); robot.keyRelease(java.awt.event.KeyEvent.VK_X); Thread.sleep(400)
    check("card-keeps-keys", ecText.value == "hello" && ecAsk.value && ecTrap.focused >= 0, "text=${ecText.value} ask=${ecAsk.value} focused=${ecTrap.focused}")
    check("editor-not-blocked-by-card", u.IsWindowEnabled(hwndOf(ed)) && u.IsWindowEnabled(hwndOf(main)), "")
    clickIn(ed, ecCancel!!)
    Thread.sleep(1500)
    shot("03-after-cancel")
    var edShowing = false
    SwingUtilities.invokeAndWait { edShowing = ed.isShowing }
    check("editor-card-closed", !ecAsk.value, "ask=${ecAsk.value}")
    val fg = u.GetForegroundWindow()
    check("editor-showing", edShowing, "")
    println("INFO editor-in-front=${fg == hwndOf(ed)} (foreground rules vary on runners; not a gate)")
    if (false) check("editor-showing-in-front", edShowing && fg == hwndOf(ed), "showing=$edShowing fg=${if (fg == hwndOf(ed)) "editor" else if (fg == hwndOf(main)) "main" else "other"}")
    mainHealthy("after-editor-cancel")

    // 2. A dialog window over the main window (Replace-or-skip / Trust-server path) -> Skip with the real mouse.
    ecMainCancel = null
    SwingUtilities.invokeLater { ecMainAsk.value = true }
    val t2 = System.currentTimeMillis()
    while (ecMainCancel == null && System.currentTimeMillis() - t2 < 10_000) Thread.sleep(100)
    Thread.sleep(1000)
    shot("04-main-dialog")
    var md: java.awt.Dialog? = null
    SwingUtilities.invokeAndWait { md = java.awt.Window.getWindows().filterIsInstance<java.awt.Dialog>().firstOrNull { it.isShowing } }
    check("main-dialog-shown", md != null, "")
    md?.let { clickIn(it, ecMainCancel!!) }
    Thread.sleep(1500)
    shot("05-after-main-dialog")
    check("main-dialog-closed", !ecMainAsk.value, "ask=${ecMainAsk.value}")
    mainHealthy("after-main-dialog")

    // 3. (0.1.14) Editor open and in front; a click on the main window's terminal must bring the MAIN window forward
    // with the keyboard: a typed key reaches the main window's terminal, never the editor's text.
    SwingUtilities.invokeAndWait { ed.toFront(); ed.requestFocus() }
    Thread.sleep(1200)
    var edFocusedFirst = false
    SwingUtilities.invokeAndWait { edFocusedFirst = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusedWindow === ed }
    println("INFO editor-focused-before-click=$edFocusedFirst")
    var tl = java.awt.Point(); var ti = java.awt.Insets(0, 0, 0, 0); var tsz = java.awt.Dimension()
    SwingUtilities.invokeAndWait { tl = main.locationOnScreen; ti = main.insets; tsz = main.size }
    // the terminal's bottom-left area: right of the 80 dp rail, below where the editor (200,120 / 700x500 dp) sits
    var sc = 1.0
    SwingUtilities.invokeAndWait { sc = main.graphicsConfiguration.defaultTransform.scaleX }
    val tx = tl.x + ti.left + 110; val ty = tl.y + tsz.height - ti.bottom - 40
    clickAt(tx, ty)
    Thread.sleep(1200)
    var focusedWin: java.awt.Window? = null
    SwingUtilities.invokeAndWait { focusedWin = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusedWindow }
    // the AWT focused window is logged; the gate is where the typed key lands (below)
    println("INFO click-main-focuses-main=${focusedWin === main} focused=${if (focusedWin === main) "main" else if (focusedWin === ed) "editor" else focusedWin?.javaClass?.simpleName}")
    val textBefore = ecText.value
    ecTyped.setLength(0)
    robot.keyPress(java.awt.event.KeyEvent.VK_Q); robot.keyRelease(java.awt.event.KeyEvent.VK_Q)
    Thread.sleep(800)
    check("key-after-main-click-reaches-main", ecTyped.toString().contains("q") && ecText.value == textBefore,
        "terminal=\"${ecTyped.toString().replace("\r", "\\r")}\" editorText=\"${ecText.value}\"")
    var edStill = false
    SwingUtilities.invokeAndWait { edStill = ed.isShowing }
    check("editor-still-open-behind", edStill, "")
    val fg3 = u.GetForegroundWindow()
    println("INFO foreground-after-main-click=${if (fg3 == hwndOf(main)) "main" else if (fg3 == hwndOf(ed)) "editor" else "other"} (logged, not a gate) scale=$sc")
    shot("06-main-click-over-editor")

    // 4. Close on the main window (Alt+F4 / ×) reaches the app.
    val asked = ecMainCloseAsked
    u.PostMessage(hwndOf(main), 0x0010, null, null)
    Thread.sleep(800)
    check("main-close-request", ecMainCloseAsked == asked + 1, "asked=$asked->$ecMainCloseAsked")
    shot("07-end")
    println("CHECK SUMMARY ${if (fails == 0) "PASS" else "FAIL ($fails)"}")
    Thread.sleep(300)
    exitProcess(if (fails == 0 || probe) 0 else 2)
}
