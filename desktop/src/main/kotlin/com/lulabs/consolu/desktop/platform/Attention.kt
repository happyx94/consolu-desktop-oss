package com.lulabs.consolu.desktop.platform

import java.awt.Window

/**
 * Getting the user's attention without sound: on Windows the taskbar button flashes until the window comes to the
 * front (FlashWindowEx, FLASHW_TRAY | FLASHW_TIMERNOFG); elsewhere AWT's own request (a no-op on most X11 WMs).
 */
object Attention {
    private val lastFlash = java.util.WeakHashMap<Any, Long>()

    /** One bell can reach here twice (visual bell + bell notice): a second request within [DEDUPE_MS] is dropped. */
    @Synchronized internal fun shouldFlash(w: Any, now: Long = System.currentTimeMillis()): Boolean {
        val last = lastFlash[w]
        if (last != null && now - last in 0 until DEDUPE_MS) return false
        lastFlash[w] = now
        return true
    }
    internal const val DEDUPE_MS = 1_000L

    fun flashTaskbar(w: Window) {
        if (!shouldFlash(w)) return
        if (Platform.isWindows) {
            try {
                val hwnd = com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Native.getWindowPointer(w))
                val info = com.sun.jna.platform.win32.WinUser.FLASHWINFO()
                info.cbSize = info.size()
                info.hWnd = hwnd
                info.dwFlags = 0x2 or 0xC // FLASHW_TRAY | FLASHW_TIMERNOFG
                info.uCount = 0
                info.dwTimeout = 0
                com.sun.jna.platform.win32.User32.INSTANCE.FlashWindowEx(info)
                return
            } catch (_: Throwable) { }
        }
        try { java.awt.Taskbar.getTaskbar().requestWindowUserAttention(w) } catch (_: Throwable) { }
    }
}
