package com.lulabs.consolu.desktop.platform

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.io.File

/**
 * Warms the Windows shell for the first Save / Open dialog, without showing anything.
 *
 * After a cold boot the first common dialog pays for loading comdlg32 / shell32 / the Explorer frame from disk, for the
 * shell's icon-overlay handlers (cloud-sync clients register several) and for reading the start folder: seen as a
 * 6 s wait on a real PC. This runs those same steps once on a low-priority STA thread started after the first frame:
 * COM init, the known Downloads folder, SHGetFileInfo on the start folder (loads the overlay handlers), and an
 * IFileSaveDialog created, pointed at the start folder and released without Show(). Nothing here blocks the UI.
 * `-Dconsolu.dialogWarm=0` turns it off (A/B).
 */
object DialogWarmup {
    /** Total warm-up time in ms once finished (-1 = not run / still running). */
    @Volatile var lastMs: Long = -1
        private set
    @Volatile var lastSteps: String = ""
        private set

    private var thread: Thread? = null

    /** Starts the warm-up once (Windows only; no-op elsewhere or when disabled). Returns the thread, if any. */
    @Synchronized
    fun start(): Thread? {
        if (!Platform.isWindows || System.getProperty("consolu.dialogWarm") == "0") return null
        thread?.let { return it }
        val th = Thread({ run() }, "consolu-dialog-warmup")
        th.isDaemon = true; th.priority = Thread.MIN_PRIORITY
        th.start()
        thread = th
        return th
    }

    private interface Shell32x : StdCallLibrary {
        fun SHCreateItemFromParsingName(path: WString, bindCtx: Pointer?, riid: Guid.GUID, out: PointerByReference): Int
        fun SHGetFileInfoW(path: WString, attrs: Int, info: Pointer, size: Int, flags: Int): Pointer?
        companion object { val I: Shell32x by lazy { Native.load("shell32", Shell32x::class.java, W32APIOptions.DEFAULT_OPTIONS) } }
    }

    private val CLSID_FileSaveDialog = Guid.GUID("{C0B4E2F3-BA21-4773-8DBA-335EC946EB8B}")
    private val IID_IFileSaveDialog = Guid.GUID("{84BCCD23-5FDE-4CDB-AEA4-AF64B83D78AB}")
    private val IID_IShellItem = Guid.GUID("{43826D1E-E718-42EE-BC55-A1E261C37BFE}")

    /** Calls vtable slot [idx] of COM object [obj] (x64 calling convention; `this` first). */
    private fun vcall(obj: Pointer, idx: Int, vararg args: Any?): Int {
        val fn = Function.getFunction(obj.getPointer(0).getPointer(idx.toLong() * Native.POINTER_SIZE))
        return fn.invokeInt(arrayOf<Any?>(obj, *args))
    }
    private fun release(obj: Pointer?) { if (obj != null) try { vcall(obj, 2) } catch (_: Throwable) { } }

    private fun run() {
        val t0 = System.nanoTime()
        fun ms(from: Long) = (System.nanoTime() - from) / 1_000_000
        val steps = StringBuilder()
        val hr = try { Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_APARTMENTTHREADED).toInt() } catch (_: Throwable) { -1 }
        try {
            var s = System.nanoTime()
            val start = try { SaveTarget.downloadsFolder(); SaveTarget.startFolder() } catch (_: Throwable) { null }
            steps.append("folder=").append(ms(s))
            // the folder's listing, so a cold disk is read here rather than while the dialog fills
            s = System.nanoTime()
            try { start?.list() } catch (_: Throwable) { }
            steps.append(" list=").append(ms(s))
            // icon + overlay index: loads shell32's icon cache and every registered overlay handler
            s = System.nanoTime()
            if (start != null) try {
                val info = Memory(1024).apply { clear() }
                val SHGFI_ICON = 0x100; val SHGFI_DISPLAYNAME = 0x200; val SHGFI_OVERLAYINDEX = 0x40; val SHGFI_SMALLICON = 0x1
                val r = Shell32x.I.SHGetFileInfoW(WString(start.absolutePath), 0, info, 696, SHGFI_ICON or SHGFI_SMALLICON or SHGFI_OVERLAYINDEX or SHGFI_DISPLAYNAME)
                val hIcon = info.getPointer(0)
                if (r != null && hIcon != null) User32.INSTANCE.DestroyIcon(WinDef.HICON(hIcon))
            } catch (_: Throwable) { }
            steps.append(" fileinfo=").append(ms(s))
            // the dialog object itself (Explorer frame + its DLLs), pointed at the start folder, never shown
            s = System.nanoTime()
            if (hr >= 0) {
                val dlg = PointerByReference()
                val item = PointerByReference()
                try {
                    if (Ole32.INSTANCE.CoCreateInstance(CLSID_FileSaveDialog, null, 1 /* CLSCTX_INPROC_SERVER */, IID_IFileSaveDialog, dlg).toInt() >= 0) {
                        val d = dlg.value
                        if (start != null && Shell32x.I.SHCreateItemFromParsingName(WString(start.absolutePath), null, IID_IShellItem, item) >= 0) {
                            vcall(d, 12 /* IFileDialog::SetFolder */, item.value)
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    release(item.value); release(dlg.value)
                }
            }
            steps.append(" dialog=").append(ms(s))
        } finally {
            if (hr >= 0) try { Ole32.INSTANCE.CoUninitialize() } catch (_: Throwable) { }
        }
        lastSteps = steps.toString()
        lastMs = ms(t0)
        AppLog.info("file dialog warm-up $lastMs ms ($lastSteps)")
    }
}
