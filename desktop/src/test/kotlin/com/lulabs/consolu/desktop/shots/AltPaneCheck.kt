package com.lulabs.consolu.desktop.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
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
import com.lulabs.consolu.desktop.term.AppShortcut
import com.lulabs.consolu.desktop.term.TerminalShortcuts
import com.lulabs.consolu.desktop.term.TerminalView
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.util.concurrent.LinkedBlockingQueue
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * Windows check (`:desktop:altPaneCheck`, run by CI): two terminals side by side with the app's terminal key
 * dispatcher; Alt+Right / Alt+Left move the keyboard between them, then a line is typed.
 *
 * 1.0.1: when the whole Alt+Arrow chord was ours (press and release both consumed), Windows only saw Alt go down and
 * up, took it for a lone Alt tap and put the window's menu in keyboard mode: the next key typed was lost ("echo right"
 * reached the shell as "cho right"). It showed with keys injected in one burst (SendInput, as remote-control tools do)
 * and with Alt+Arrow when no pane is that way.
 * 1.1.0: Alt+Shift+= (Split right) from the main keyboard row, injected, and from the number pad's + reaches the app once
 * per press, and the next key typed still lands. Prints `CHECK PASS|FAIL …`; exit 2 on any FAIL.
 */
private class RecConnector(private val label: String) : TtyConnector {
    val sent = StringBuffer()
    private val q = LinkedBlockingQueue<String>()
    @Volatile private var open = true
    override fun read(buf: CharArray, offset: Int, length: Int): Int {
        val s = q.take(); if (!open) return -1
        val k = minOf(length, s.length); s.toCharArray(buf, offset, 0, k); return k
    }
    override fun write(bytes: ByteArray) { sent.append(String(bytes, Charsets.UTF_8)) }
    override fun write(string: String) { sent.append(string) }
    override fun isConnected() = open
    override fun waitFor(): Int { while (open) Thread.sleep(100); return 0 }
    override fun ready() = true
    override fun getName() = label
    override fun close() { open = false; q.offer("") }
    override fun resize(termSize: TermSize) {}
    fun take(): String = sent.toString().also { sent.setLength(0) }
}

@Volatile private var apWin: ComposeWindow? = null
private val apLeft = RecConnector("left")
private val apRight = RecConnector("right")
private lateinit var apLv: TerminalView
private lateinit var apRv: TerminalView
private val apSplits = java.util.concurrent.atomic.AtomicInteger()

fun main() {
    if (!System.getProperty("os.name").lowercase().contains("win")) { println("CHECK SKIP not Windows"); return }
    apLv = TerminalView { }.also { it.attach(apLeft) }
    apRv = TerminalView { }.also { it.attach(apRight) }
    TerminalShortcuts.install()
    // like the app's split tab: the key is ours even when there's no pane that way (the keyboard stays put)
    TerminalShortcuts.handler = { s ->
        when (s) {
            AppShortcut.FOCUS_RIGHT -> { apRv.focus(); true }
            AppShortcut.FOCUS_LEFT -> { apLv.focus(); true }
            AppShortcut.SPLIT_RIGHT -> { apSplits.incrementAndGet(); true }
            else -> false
        }
    }
    Thread({ drive() }, "alt-pane-driver").apply { isDaemon = true }.start()
    application {
        Window(onCloseRequest = ::exitApplication, title = "Consolu Alt pane check",
            state = rememberWindowState(size = DpSize(1000.dp, 600.dp), position = WindowPosition(80.dp, 80.dp))) {
            LaunchedEffect(Unit) { apWin = window }
            Row(Modifier.fillMaxSize().background(Color(0xFF101418))) {
                Box(Modifier.width(490.dp).fillMaxHeight()) { SwingPanel(background = Color.Black, factory = { apLv.widget }, modifier = Modifier.fillMaxSize()) }
                Box(Modifier.width(10.dp).fillMaxHeight())
                Box(Modifier.fillMaxSize()) { SwingPanel(background = Color.Black, factory = { apRv.widget }, modifier = Modifier.fillMaxSize()) }
            }
        }
    }
}

private fun kin(vk: Int, scan: Int, flags: Int) = WinUser.INPUT().apply {
    type = WinDef.DWORD(WinUser.INPUT.INPUT_KEYBOARD.toLong())
    input.setType("ki")
    input.ki.wVk = WinDef.WORD(vk.toLong())
    input.ki.wScan = WinDef.WORD(scan.toLong())
    input.ki.dwFlags = WinDef.DWORD(flags.toLong())
}

/** One SendInput call: [keys] = (virtual key, flags), flags bit 0 = extended key, bit 1 = key up. */
private fun sendVk(keys: List<Pair<Int, Int>>) {
    @Suppress("UNCHECKED_CAST")
    val arr = WinUser.INPUT().toArray(keys.size) as Array<WinUser.INPUT>
    for ((n, kf) in keys.withIndex()) {
        val x = kin(kf.first, 0, kf.second)
        arr[n].type = x.type; arr[n].input.setType("ki"); arr[n].input.ki.wVk = x.input.ki.wVk; arr[n].input.ki.dwFlags = x.input.ki.dwFlags
    }
    User32.INSTANCE.SendInput(WinDef.DWORD(keys.size.toLong()), arr, arr[0].size())
}

/** [s] as Unicode key packets (KEYEVENTF_UNICODE), one SendInput call per key event. */
private fun sendUnicode(s: String) {
    for (c in s) for (flags in listOf(4, 6)) {
        @Suppress("UNCHECKED_CAST")
        val arr = WinUser.INPUT().toArray(1) as Array<WinUser.INPUT>
        arr[0].type = WinDef.DWORD(WinUser.INPUT.INPUT_KEYBOARD.toLong()); arr[0].input.setType("ki")
        arr[0].input.ki.wScan = WinDef.WORD(c.code.toLong()); arr[0].input.ki.dwFlags = WinDef.DWORD(flags.toLong())
        User32.INSTANCE.SendInput(WinDef.DWORD(1), arr, arr[0].size())
        Thread.sleep(15)
    }
}

private fun drive() {
    val r = Robot(); r.autoDelay = 40
    val t0 = System.currentTimeMillis()
    while (apWin == null && System.currentTimeMillis() - t0 < 30_000) Thread.sleep(100)
    if (apWin == null) { println("CHECK FAIL no window"); exitProcess(2) }
    Thread.sleep(3000)
    var p = java.awt.Point()
    SwingUtilities.invokeAndWait { p = apLv.widget.terminalPanel.locationOnScreen }
    r.mouseMove(p.x + 40, p.y + 40); r.mousePress(InputEvent.BUTTON1_DOWN_MASK); r.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
    val f0 = System.currentTimeMillis()
    var focused = false
    while (!focused && System.currentTimeMillis() - f0 < 15_000) { SwingUtilities.invokeAndWait { focused = apLv.widget.terminalPanel.isFocusOwner }; if (!focused) Thread.sleep(100) }
    if (!focused) { println("CHECK FAIL the left terminal never got the keyboard"); println("::error title=altPaneCheck::the left terminal never got the keyboard"); exitProcess(2) }
    Thread.sleep(300)
    fun type(s: String) { for (c in s) { val k = KeyEvent.getExtendedKeyCodeForChar(c.code); r.keyPress(k); r.keyRelease(k) } }
    fun alt(k: Int) { r.keyPress(KeyEvent.VK_ALT); r.keyPress(k); r.keyRelease(k); r.keyRelease(KeyEvent.VK_ALT) }
    var fails = 0
    fun check(step: String, conn: RecConnector, want: String) {
        Thread.sleep(800)
        val got = conn.take()
        val ok = got == want
        if (!ok) fails++
        println("CHECK ${if (ok) "PASS" else "FAIL"} $step: sent '$got' (want '$want')")
        if (!ok) println("::error title=altPaneCheck::$step: sent '$got' (want '$want')")
    }
    apLeft.take(); apRight.take()
    alt(KeyEvent.VK_RIGHT); Thread.sleep(700); type("echo right"); check("Alt+Right, typed", apRight, "echo right")
    sendVk(listOf(0x12 to 0, 0x25 to 1, 0x25 to 3, 0x12 to 2)); Thread.sleep(700); sendUnicode("echo left"); check("Alt+Left injected, Unicode typing", apLeft, "echo left")
    sendVk(listOf(0x12 to 0, 0x27 to 1, 0x27 to 3, 0x12 to 2)); Thread.sleep(700); type("echo right"); check("Alt+Right injected, typed", apRight, "echo right")
    alt(KeyEvent.VK_RIGHT); Thread.sleep(700); type("echo edge"); check("Alt+Right with no pane that way, typed", apRight, "echo edge")
    sendVk(listOf(0x12 to 0, 0x27 to 1, 0x27 to 3, 0x12 to 2)); Thread.sleep(700); sendUnicode("echo edge"); check("Alt+Right injected with no pane that way", apRight, "echo edge")
    sendVk(listOf(0x12 to 0, 0x25 to 1, 0x12 to 2, 0x25 to 3)); Thread.sleep(700); sendUnicode("echo left"); check("Alt+Left injected, Alt let go first", apLeft, "echo left")
    // 1.1.0: Split right = Alt+Shift+= (or the number pad's +); the app takes it once, the shell gets nothing, typing goes on
    fun splitCheck(step: String, want: Int, conn: RecConnector, text: String, unicode: Boolean) {
        Thread.sleep(700)
        val n = apSplits.get()
        val ok = n == want
        if (!ok) fails++
        println("CHECK ${if (ok) "PASS" else "FAIL"} $step: split requests $n (want $want)")
        if (!ok) println("::error title=altPaneCheck::$step: split requests $n (want $want)")
        if (unicode) sendUnicode(text) else type(text)
        check("$step, then typed", conn, text)
    }
    r.keyPress(KeyEvent.VK_ALT); r.keyPress(KeyEvent.VK_SHIFT); r.keyPress(KeyEvent.VK_EQUALS); r.keyRelease(KeyEvent.VK_EQUALS); r.keyRelease(KeyEvent.VK_SHIFT); r.keyRelease(KeyEvent.VK_ALT)
    splitCheck("Alt+Shift+= typed", 1, apLeft, "echo one", unicode = false)
    sendVk(listOf(0x12 to 0, 0x10 to 0, 0xBB to 0, 0xBB to 2, 0x10 to 2, 0x12 to 2))
    splitCheck("Alt+Shift+= injected", 2, apLeft, "echo two", unicode = true)
    sendVk(listOf(0x12 to 0, 0x10 to 0, 0xBB to 0, 0x12 to 2, 0x10 to 2, 0xBB to 2))
    splitCheck("Alt+Shift+= injected, Alt let go first", 3, apLeft, "echo three", unicode = true)
    sendVk(listOf(0x12 to 0, 0x10 to 0, 0x6B to 0, 0x6B to 2, 0x10 to 2, 0x12 to 2))
    splitCheck("Alt+Shift+number pad +", 4, apLeft, "echo four", unicode = true)
    println(if (fails == 0) "CHECK PASS all" else "CHECK FAIL $fails step(s)")
    exitProcess(if (fails == 0) 0 else 2)
}
