package com.lulabs.consolu.desktop.platform

import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.channels.FileLock

/**
 * One Consolu per Windows user. The first instance holds an exclusive lock on `instance.lock` in the data dir; a second
 * launch can't get it, drops `focus.request` and exits; the first one sees the file (polled by the shell) and brings its
 * window to the front. File-based on purpose: no sockets, nothing listening.
 */
class SingleInstance private constructor(private val dir: File, private val channel: FileChannel?, private val lock: FileLock?, val isPrimary: Boolean) {
    private val request = File(dir, "focus.request")

    /**
     * Second instance: ask the first one to show itself. This process was just started by the user, so it may hand
     * the foreground right to the primary (AllowSetForegroundWindow); without that Windows only flashes the taskbar.
     */
    fun signalPrimary() {
        Foreground.allowAny()
        try { request.writeText(System.currentTimeMillis().toString()) } catch (_: Exception) { }
    }

    /** Primary: true (once) when another launch asked for focus. */
    fun consumeFocusRequest(): Boolean = request.exists() && request.delete()

    fun release() {
        try { lock?.release() } catch (_: Exception) { }
        try { channel?.close() } catch (_: Exception) { }
    }

    companion object {
        fun acquire(dir: File): SingleInstance {
            return try {
                val ch = RandomAccessFile(File(dir, "instance.lock"), "rw").channel
                val l = try { ch.tryLock() } catch (_: Exception) { null }
                if (l == null) { ch.close(); SingleInstance(dir, null, null, false) } else SingleInstance(dir, ch, l, true).also { File(dir, "focus.request").delete() }
            } catch (_: Exception) {
                // Can't tell: behave as the primary rather than refusing to start.
                SingleInstance(dir, null, null, true)
            }
        }
    }
}

/** Bringing the main window to the front on Windows, where a plain toFront() only flashes the taskbar button. */
object Foreground {
    private const val ASFW_ANY = -1

    private interface U32 : com.sun.jna.win32.StdCallLibrary {
        fun AllowSetForegroundWindow(pid: Int): Boolean
    }

    private val u32: U32? by lazy { if (!Platform.isWindows) null else try { com.sun.jna.Native.load("user32", U32::class.java) } catch (_: Throwable) { null } }

    fun allowAny() { try { u32?.AllowSetForegroundWindow(ASFW_ANY) } catch (_: Throwable) { } }

    /** Restore if minimised, then raise and focus [w]. */
    fun bring(w: java.awt.Frame) {
        val iconic = w.extendedState and java.awt.Frame.ICONIFIED != 0
        if (iconic) w.extendedState = w.extendedState and java.awt.Frame.ICONIFIED.inv()
        if (Platform.isWindows) try {
            val hwnd = com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Native.getWindowPointer(w))
            val user32 = com.sun.jna.platform.win32.User32.INSTANCE
            if (iconic) user32.ShowWindow(hwnd, 9) // SW_RESTORE
            user32.SetForegroundWindow(hwnd)
        } catch (_: Throwable) { }
        w.toFront()
        w.requestFocus()
    }
}
