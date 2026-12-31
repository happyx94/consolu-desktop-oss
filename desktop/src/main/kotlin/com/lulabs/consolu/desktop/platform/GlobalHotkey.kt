package com.lulabs.consolu.desktop.platform

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import javax.swing.SwingUtilities

/**
 * 1.3.0: a key that brings Consolu to the front from any app, and sends it back down when it's already in front
 * (Settings → Keyboard; off by default). Windows only: a system-wide hot key ([RegisterHotKey]) owned by a small
 * thread with its own message loop. If another app already holds the key (Windows Terminal's quake key is Win+`),
 * Windows refuses it and Settings says so.
 *
 * The key is the one left of 1 on the keyboard (scan code 0x29: ` on US / UK keyboards, ^ on German, ² on French …),
 * so the shortcut sits in the same place whatever the layout; its label shows what the key types here.
 */
object GlobalHotkey {
    const val OFF = "off"
    const val WIN = "win"
    const val CTRL_ALT = "ctrlalt"
    val CHOICES = listOf(OFF, WIN, CTRL_ALT)

    enum class Status { OFF, ON, IN_USE, ALTGR, UNSUPPORTED }

    /** What the last [apply] got (Compose-observable; Settings shows IN_USE). */
    var status by mutableStateOf(Status.OFF)
        private set

    /** How many times the key fired (tests). */
    @Volatile var presses = 0
        private set

    private const val ID = 0x4C55
    private const val MOD_ALT = 0x1
    private const val MOD_CONTROL = 0x2
    private const val MOD_WIN = 0x8
    private const val MOD_NOREPEAT = 0x4000
    private const val WM_HOTKEY = 0x0312
    private const val WM_QUIT = 0x0012
    private const val SCAN_LEFT_OF_1 = 0x29
    private const val VK_OEM_3 = 0xC0

    private class Runner(val thread: Thread) { @Volatile var threadId = 0; val ready = java.util.concurrent.CountDownLatch(1) }
    private var runner: Runner? = null
    private var current = OFF
    private var lastOnPress: (() -> Unit)? = null

    /**
     * Ctrl+Alt is AltGr on Windows: on layouts where AltGr + the key left of 1 types something (\\ on Spanish), taking
     * Ctrl+Alt+that key would stop it typing in every app. True when it types a character here.
     */
    fun altGrTypes(): Boolean = try {
        val u = com.sun.jna.platform.win32.User32.INSTANCE
        val state = ByteArray(256)
        for (k in intArrayOf(0x11, 0x12, 0xA2, 0xA5)) state[k] = 0x80.toByte() // CONTROL, MENU, LCONTROL, RMENU
        val out = CharArray(8)
        // flag 4: don't change the keyboard state (dead keys) while asking
        u.ToUnicodeEx(vk(), SCAN_LEFT_OF_1, state, out, out.size, 4, layout()) > 0
    } catch (_: Throwable) { false }

    /** The virtual key the running hot key was registered with (0 = none). */
    @Volatile private var registeredVk = 0

    /**
     * 1.4.0: whether the key has to be taken again when Consolu comes back to the front. Pure (GlobalHotkeyTest).
     *  - another app held it ([Status.IN_USE]): it may have let go;
     *  - the keyboard layout changed since it was taken: the key left of 1 maps to another virtual key now ([nowVk] ≠
     *    [registeredVk]), so the old registration would only fire on the old layout's key;
     *  - Ctrl+Alt: AltGr + that key types a character on the new layout (take it back) or no longer does ([Status.ALTGR]).
     */
    fun needsReapply(choice: String, status: Status, registeredVk: Int, nowVk: Int, altGrNow: Boolean): Boolean {
        val c = normalize(choice)
        if (c == OFF) return false
        return when (status) {
            Status.IN_USE -> true
            Status.ALTGR -> !altGrNow
            Status.ON -> nowVk != registeredVk || (c == CTRL_ALT && altGrNow)
            else -> false
        }
    }

    /** Consolu came back to the front: take the key again if another app let go of it or the keyboard layout changed. */
    fun recheck() {
        val cb = lastOnPress ?: return
        val c = current
        if (c == OFF || !Platform.isWindows) return
        // 1.5.0: Windows sends focus twice when the window comes back (activate + focus); the status of the first take
        // lands a moment later, so the second used to take the key again for nothing
        val now = System.currentTimeMillis()
        if (!recheckDue(now, lastRecheck)) return
        if (needsReapply(c, status, registeredVk, vk(), c == CTRL_ALT && altGrTypes())) {
            // only a take blocks the next second: a check that found nothing to do never hides a later layout change
            lastRecheck = now
            AppLog.info("show/hide key: taken again (${status.name.lowercase()}, keyboard layout may have changed)")
            apply(c, force = true, onPress = cb)
        }
    }

    @Volatile private var lastRecheck = 0L
    const val RECHECK_GAP_MS = 1_000L

    /** At most one recheck per [RECHECK_GAP_MS]. Pure (GlobalHotkeyTest). */
    fun recheckDue(now: Long, last: Long): Boolean = last <= 0L || now - last >= RECHECK_GAP_MS || now < last

    /** Older name kept for callers. */
    fun retryIfBusy() = recheck()

    fun normalize(choice: String?): String = if (choice in CHOICES) choice!! else OFF

    /** The Windows modifier flags for [choice] (0 = off). Pure; GlobalHotkeyTest. */
    fun modifiers(choice: String): Int = when (normalize(choice)) {
        WIN -> MOD_WIN or MOD_NOREPEAT
        CTRL_ALT -> MOD_CONTROL or MOD_ALT or MOD_NOREPEAT
        else -> 0
    }

    /** "Win+`" / "Ctrl+Alt+`" with what the key left of 1 types on this keyboard; "" for off. */
    fun label(choice: String, keyChar: String = keyLabel()): String = when (normalize(choice)) {
        WIN -> "Win+$keyChar"
        CTRL_ALT -> "Ctrl+Alt+$keyChar"
        else -> ""
    }

    /** The virtual key in the place left of 1 on the current keyboard layout (VK_OEM_3 when Windows can't say). */
    private fun vk(): Int = try {
        val u = com.sun.jna.platform.win32.User32.INSTANCE
        u.MapVirtualKeyEx(SCAN_LEFT_OF_1, 1 /* MAPVK_VSC_TO_VK */, layout()).takeIf { it != 0 } ?: VK_OEM_3
    } catch (_: Throwable) { VK_OEM_3 }

    /**
     * The keyboard layout in use: the one of the window in front (ours, when this runs on focus). GetKeyboardLayout(0)
     * would ask about the calling thread, and the thread this runs on owns no window, so it never sees a layout switch.
     */
    private fun layout(): com.sun.jna.platform.win32.WinDef.HKL {
        val u = com.sun.jna.platform.win32.User32.INSTANCE
        val fg = u.GetForegroundWindow() ?: return u.GetKeyboardLayout(0)
        val tid = u.GetWindowThreadProcessId(fg, null)
        return if (tid != 0) u.GetKeyboardLayout(tid) else u.GetKeyboardLayout(0)
    }

    private fun keyLabel(): String {
        if (!Platform.isWindows) return "`"
        return try {
            val u = com.sun.jna.platform.win32.User32.INSTANCE
            val ch = u.MapVirtualKeyEx(vk(), 2 /* MAPVK_VK_TO_CHAR */, layout()) and 0xFFFF
            if (ch in 0x21..0xFFFF && !Character.isISOControl(ch)) ch.toChar().toString() else "`"
        } catch (_: Throwable) { "`" }
    }

    /**
     * Uses [choice] from now on ([OFF] = none), calling [onPress] on the UI thread each time the key is pressed.
     * Call from the UI thread. Same choice again = nothing changes.
     */
    @Synchronized fun apply(choice: String?, force: Boolean = false, onPress: () -> Unit) {
        val c = normalize(choice)
        lastOnPress = onPress
        if (!force && c == current && (c == OFF || runner?.thread?.isAlive == true)) return
        stop()
        current = c
        registeredVk = 0
        if (c == OFF) { status = Status.OFF; return }
        if (!Platform.isWindows) { status = Status.UNSUPPORTED; return }
        if (c == CTRL_ALT && altGrTypes()) { status = Status.ALTGR; AppLog.info("show/hide key ${label(c)}: types a character with AltGr here, not taken"); return }
        val mods = modifiers(c)
        val key = vk()
        registeredVk = key
        lateinit var r: Runner
        val t = Thread({
            val u = com.sun.jna.platform.win32.User32.INSTANCE
            r.threadId = com.sun.jna.platform.win32.Kernel32.INSTANCE.GetCurrentThreadId()
            val msg = com.sun.jna.platform.win32.WinUser.MSG()
            // makes this thread's message queue, so stop()'s WM_QUIT can't get lost
            u.PeekMessage(msg, null, 0, 0, 0)
            val ok = try { u.RegisterHotKey(null, ID, mods, key) } catch (_: Throwable) { false }
            SwingUtilities.invokeLater { if (runner === r) status = if (ok) Status.ON else Status.IN_USE }
            r.ready.countDown()
            if (!ok) { AppLog.info("show/hide key ${label(c)}: Windows refused it (in use by another app)"); return@Thread }
            AppLog.info("show/hide key ${label(c)} on")
            try {
                while (u.GetMessage(msg, null, 0, 0) > 0) {
                    if (msg.message == WM_HOTKEY && msg.wParam.toInt() == ID) {
                        presses++
                        SwingUtilities.invokeLater { try { onPress() } catch (_: Throwable) { } }
                    }
                }
            } finally {
                try { u.UnregisterHotKey(null, ID) } catch (_: Throwable) { }
            }
        }, "show-hide-key").apply { isDaemon = true }
        r = Runner(t)
        runner = r
        t.start()
        try { r.ready.await(2, java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) { }
    }

    /** Lets go of the key (quit, or another choice). */
    @Synchronized fun stop() {
        current = OFF
        val r = runner ?: return
        runner = null
        try { r.ready.await(2, java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) { }
        if (r.thread.isAlive && r.threadId != 0) try {
            com.sun.jna.platform.win32.User32.INSTANCE.PostThreadMessage(r.threadId, WM_QUIT,
                com.sun.jna.platform.win32.WinDef.WPARAM(0), com.sun.jna.platform.win32.WinDef.LPARAM(0))
        } catch (_: Throwable) { }
        try { r.thread.join(1_000) } catch (_: InterruptedException) { }
    }

    /**
     * What the key does: Consolu in front with the keyboard → minimise it; anything else (minimised, behind another app)
     * → restore and bring it forward.
     */
    fun toggle(w: java.awt.Frame, minimized: () -> Boolean, setMinimized: (Boolean) -> Unit) {
        if (w.isActive && !minimized()) setMinimized(true)
        else {
            if (minimized()) setMinimized(false)
            Foreground.bring(w)
        }
    }
}
