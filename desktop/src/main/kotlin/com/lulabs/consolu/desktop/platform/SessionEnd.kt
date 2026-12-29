package com.lulabs.consolu.desktop.platform

/**
 * 0.1.20 (review 3c): tells [LastRun] when Windows ends the session (sign-out, shut down, restart, or an installer's
 * Restart Manager closing the app), so the next start doesn't call that "closed unexpectedly". Windows sends
 * WM_QUERYENDSESSION / WM_ENDSESSION to every top-level window, hidden ones included, so a hidden 0×0 tool window on its
 * own thread hears it without touching the Compose / AWT windows. Windows only; elsewhere [install] does nothing.
 */
object SessionEnd {
    internal const val WM_QUERYENDSESSION = 0x0011
    internal const val WM_ENDSESSION = 0x0016

    @Volatile private var thread: Thread? = null
    // JNA callbacks must stay reachable while the window exists.
    @Volatile private var proc: com.sun.jna.platform.win32.WinUser.WindowProc? = null

    /**
     * Pure part (tests): what the hidden window does with [msg]. Returns the LRESULT for the two session messages
     * (and calls [ending] for a session that really ends), null for anything else (DefWindowProc).
     */
    internal fun handle(msg: Int, wParam: Long, ending: () -> Unit): Long? = when (msg) {
        WM_QUERYENDSESSION -> 1L // never block sign-out / shut down / the installer
        WM_ENDSESSION -> { if (wParam != 0L) ending(); 0L }
        else -> null
    }

    fun install(onEnding: () -> Unit = { LastRun.sessionEnding() }) {
        if (!Platform.isWindows || thread != null) return
        thread = Thread({
            try { loop(onEnding) } catch (e: Throwable) { AppLog.warn("session-end watcher unavailable: ${e.javaClass.simpleName}") }
        }, "consolu-session-end").apply { isDaemon = true; start() }
    }

    private fun loop(onEnding: () -> Unit) {
        val u = com.sun.jna.platform.win32.User32.INSTANCE
        val hInst = com.sun.jna.platform.win32.Kernel32.INSTANCE.GetModuleHandle(null)
        val cls = "ConsoluSessionEnd"
        val p = com.sun.jna.platform.win32.WinUser.WindowProc { hwnd, uMsg, wParam, lParam ->
            val r = handle(uMsg, wParam.toLong(), onEnding)
            if (r != null) com.sun.jna.platform.win32.WinDef.LRESULT(r) else u.DefWindowProc(hwnd, uMsg, wParam, lParam)
        }
        proc = p
        val wc = com.sun.jna.platform.win32.WinUser.WNDCLASSEX()
        wc.hInstance = hInst
        wc.lpfnWndProc = p
        wc.lpszClassName = cls
        if (u.RegisterClassEx(wc).toInt() == 0) error("RegisterClassEx")
        // WS_EX_TOOLWINDOW (0x80): never on the taskbar / Alt+Tab; no WS_VISIBLE: never shown.
        val hwnd = u.CreateWindowEx(0x80, cls, "Consolu", 0, 0, 0, 0, 0, null, null, hInst, null) ?: error("CreateWindowEx")
        val msg = com.sun.jna.platform.win32.WinUser.MSG()
        while (u.GetMessage(msg, hwnd, 0, 0) > 0) {
            u.TranslateMessage(msg)
            u.DispatchMessage(msg)
        }
    }
}
