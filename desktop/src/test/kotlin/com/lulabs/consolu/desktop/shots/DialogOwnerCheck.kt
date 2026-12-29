package com.lulabs.consolu.desktop.shots

import com.lulabs.consolu.desktop.platform.NativeFileDialog
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import java.awt.EventQueue
import javax.swing.JFrame
import kotlin.system.exitProcess

/**
 * Windows-only CI check (`:desktop:dialogOwnerCheck`): opens the Save and Open dialogs from a real frame and asserts
 * the native dialog's owner (GetWindow(dlg, GW_OWNER)) is that frame's HWND, not AWT's hidden toolkit window.
 * A watcher thread finds the #32770 dialog, records owner + foreground, then cancels it.
 */
fun main() {
    lateinit var frame: JFrame
    EventQueue.invokeAndWait {
        frame = JFrame("Consolu owner check").apply { setSize(900, 600); setLocationRelativeTo(null); isVisible = true; toFront() }
    }
    Thread.sleep(1500)
    val mainHwnd = Pointer.nativeValue(Native.getWindowPointer(frame))
    var failures = 0
    // -PdialogWarm=1: run the app's shell warm-up (as Main does after the first frame) and wait for it first
    val warm = System.getProperty("consolu.dialogWarm") == "1"
    if (warm) { com.lulabs.consolu.desktop.platform.DialogWarmup.start()?.join(60_000) }
    val shown = mutableListOf<String>()
    for ((i, mode) in listOf("save", "save", "open").withIndex()) {
        val seen = arrayOfNulls<String>(1)
        var ownerOk = false
        val watcher = Thread {
            val pid = Kernel32.INSTANCE.GetCurrentProcessId()
            val deadline = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < deadline) {
                var dlg: WinDef.HWND? = null
                User32.INSTANCE.EnumWindows({ h, _ ->
                    val p = IntByReference(); User32.INSTANCE.GetWindowThreadProcessId(h, p)
                    if (p.value == pid && User32.INSTANCE.IsWindowVisible(h)) {
                        val c = CharArray(64); val n = User32.INSTANCE.GetClassName(h, c, 64)
                        if (String(c, 0, n) == "#32770") { dlg = h; return@EnumWindows false }
                    }
                    true
                }, null)
                val d = dlg
                if (d != null) {
                    Thread.sleep(800)
                    val owner = User32.INSTANCE.GetWindow(d, WinDef.DWORD(WinUser.GW_OWNER.toLong()))
                    val ownerVal = owner?.let { Pointer.nativeValue(it.pointer) } ?: 0
                    val fg = User32.INSTANCE.GetForegroundWindow()?.let { Pointer.nativeValue(it.pointer) } ?: 0
                    val c = CharArray(64); val n = if (owner != null) User32.INSTANCE.GetClassName(owner, c, 64) else 0
                    ownerOk = ownerVal == mainHwnd
                    seen[0] = "dlg=0x%x owner=0x%x (%s) main=0x%x foreground=%s".format(
                        Pointer.nativeValue(d.pointer), ownerVal, String(c, 0, n), mainHwnd,
                        if (fg == Pointer.nativeValue(d.pointer)) "dialog" else "0x%x".format(fg))
                    User32.INSTANCE.PostMessage(d, 0x0111 /* WM_COMMAND */, WinDef.WPARAM(2), WinDef.LPARAM(0)) // IDCANCEL
                    return@Thread
                }
                Thread.sleep(200)
            }
        }
        watcher.start()
        var res: Any? = "unset"
        EventQueue.invokeAndWait {
            res = if (mode == "save") NativeFileDialog.save(frame, "Download", "owner-check.txt")
                  else NativeFileDialog.open(frame, "Upload", multiple = true)
        }
        watcher.join(35_000)
        val ok = ownerOk && res == null
        println("dialogOwnerCheck $mode#$i: ${if (ok) "PASS" else "FAIL"} ${seen[0] ?: "(dialog never seen)"} result=$res shown=${NativeFileDialog.lastShownMs} ms")
        shown += "$mode#$i=${NativeFileDialog.lastShownMs}"
        if (!ok) failures++
    }
    println("dialog open latency (ms, call -> dialog window): ${shown.joinToString(" ")} warm-up=${if (warm) "${com.lulabs.consolu.desktop.platform.DialogWarmup.lastMs} (${com.lulabs.consolu.desktop.platform.DialogWarmup.lastSteps})" else "off"}")
    EventQueue.invokeAndWait { frame.dispose() }
    exitProcess(if (failures == 0) 0 else 1)
}
