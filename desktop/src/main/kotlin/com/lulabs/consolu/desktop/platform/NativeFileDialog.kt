package com.lulabs.consolu.desktop.platform

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.awt.EventQueue
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.Window
import java.io.File

/**
 * Open / Save file dialogs that are really owned by Consolu's main window.
 *
 * java.awt.FileDialog on Windows always hands the common dialog AWT's hidden toolkit window as owner
 * (OpenJDK awt_FileDialog.cpp, "Fix for 6488834"), so the dialog is not tied to our frame and can open
 * behind it. On Windows we call comdlg32 ourselves with hwndOwner = the main window's HWND (no hook, so
 * Windows shows the modern Explorer-style dialog). It runs on its own STA thread while the EDT keeps
 * pumping through a SecondaryLoop, so the app still repaints. Other OSes (dev hosts) keep AWT FileDialog.
 */
object NativeFileDialog {

    /** Last native dialog HWND, for the owner self-check (tests / CI). */
    @Volatile var lastOwnerHwnd: Long = 0
        private set

    fun open(owner: Window?, title: String, filter: Pair<String, String>? = null, multiple: Boolean = false): List<File>? {
        if (Platform.isWindows && System.getProperty("consolu.awtFileDialog") != "1") {
            try { return winDialog(owner, title, save = false, initialName = null, filter = filter, multiple = multiple) }
            catch (_: Throwable) { /* fall back to AWT below */ }
        }
        val d = FileDialog(frameOf(owner), title, FileDialog.LOAD)
        d.isMultipleMode = multiple
        if (filter != null) {
            val ext = filter.second.removePrefix("*")
            d.setFilenameFilter { _, name -> name.endsWith(ext, ignoreCase = true) }
        }
        d.isVisible = true
        return d.files?.toList()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Save dialog for [initialName] (the full remote name, extension kept), starting in [SaveTarget.startFolder]
     * (last used → Downloads), never the install folder. The chosen folder is remembered for next time.
     */
    fun save(owner: Window?, title: String, initialName: String, startDir: File? = null): File? {
        val dir = startDir ?: SaveTarget.startFolder()
        val t0 = System.nanoTime()
        var out: File? = null
        var done = false
        if (Platform.isWindows && System.getProperty("consolu.awtFileDialog") != "1") {
            try { out = winDialog(owner, title, save = true, initialName = initialName, filter = null, multiple = false, initialDir = dir)?.firstOrNull(); done = true }
            catch (e: Throwable) { AppLog.info("save dialog: native failed (${e.javaClass.simpleName}), AWT fallback") }
        }
        if (!done) {
            val d = FileDialog(frameOf(owner), title, FileDialog.SAVE).apply { directory = dir.absolutePath; file = initialName; isVisible = true }
            out = d.file?.let { File(d.directory, it) }
        }
        AppLog.info("save dialog: closed after ${(System.nanoTime() - t0) / 1_000_000} ms (first paint ${lastShownMs} ms, shell warm-up ${DialogWarmup.lastMs} ms), start=${if (dir == SaveTarget.lastUsed()) "last" else "downloads"}")
        val f = out?.let { SaveTarget.fixChosen(it, safeFileName(initialName)) } ?: return null
        SaveTarget.remember(f.parentFile)
        return f
    }

    /** Milliseconds from the save() call until the dialog window existed (measured on Windows; -1 = unknown). */
    @Volatile var lastShownMs: Long = -1
        private set

    /**
     * Loads comdlg32 / ole32 / shell32 through JNA and resolves the Downloads folder on a background thread at app
     * start, so the first Download → Save dialog doesn't pay for library loading and known-folder lookup (seen as a
     * multi-second pause on the first use in 0.1.3).
     */
    fun prewarm() {
        if (!Platform.isWindows) return
        val th = Thread({
            val t0 = System.nanoTime()
            try {
                Comdlg32.I.CommDlgExtendedError()
                Ole32.INSTANCE.hashCode()
                SaveTarget.downloadsFolder()
                User32x.I.hashCode()
            } catch (_: Throwable) { }
            AppLog.info("file dialog prewarm ${(System.nanoTime() - t0) / 1_000_000} ms")
        }, "consolu-dialog-prewarm")
        th.isDaemon = true; th.priority = Thread.MIN_PRIORITY
        th.start()
    }

    private fun frameOf(w: Window?): Frame? {
        var x = w
        while (x != null && x !is Frame) x = x.owner
        return x as? Frame
    }

    // ---- Windows ----

    @Suppress("FunctionName")
    private interface Comdlg32 : StdCallLibrary {
        fun GetOpenFileNameW(ofn: OPENFILENAMEW): Boolean
        fun GetSaveFileNameW(ofn: OPENFILENAMEW): Boolean
        fun CommDlgExtendedError(): Int
        companion object { val I: Comdlg32 by lazy { Native.load("comdlg32", Comdlg32::class.java, W32APIOptions.DEFAULT_OPTIONS) } }
    }

    @Suppress("PropertyName", "unused")
    @Structure.FieldOrder(
        "lStructSize", "hwndOwner", "hInstance", "lpstrFilter", "lpstrCustomFilter", "nMaxCustFilter", "nFilterIndex",
        "lpstrFile", "nMaxFile", "lpstrFileTitle", "nMaxFileTitle", "lpstrInitialDir", "lpstrTitle", "Flags",
        "nFileOffset", "nFileExtension", "lpstrDefExt", "lCustData", "lpfnHook", "lpTemplateName",
        "pvReserved", "dwReserved", "FlagsEx",
    )
    class OPENFILENAMEW : Structure() {
        @JvmField var lStructSize: Int = 0
        @JvmField var hwndOwner: Pointer? = null
        @JvmField var hInstance: Pointer? = null
        @JvmField var lpstrFilter: Pointer? = null
        @JvmField var lpstrCustomFilter: Pointer? = null
        @JvmField var nMaxCustFilter: Int = 0
        @JvmField var nFilterIndex: Int = 0
        @JvmField var lpstrFile: Pointer? = null
        @JvmField var nMaxFile: Int = 0
        @JvmField var lpstrFileTitle: Pointer? = null
        @JvmField var nMaxFileTitle: Int = 0
        @JvmField var lpstrInitialDir: WString? = null
        @JvmField var lpstrTitle: WString? = null
        @JvmField var Flags: Int = 0
        @JvmField var nFileOffset: Short = 0
        @JvmField var nFileExtension: Short = 0
        @JvmField var lpstrDefExt: WString? = null
        @JvmField var lCustData: Pointer? = null
        @JvmField var lpfnHook: Pointer? = null
        @JvmField var lpTemplateName: Pointer? = null
        @JvmField var pvReserved: Pointer? = null
        @JvmField var dwReserved: Int = 0
        @JvmField var FlagsEx: Int = 0
    }

    private const val OFN_OVERWRITEPROMPT = 0x00000002
    private const val OFN_HIDEREADONLY = 0x00000004
    private const val OFN_NOCHANGEDIR = 0x00000008
    private const val OFN_ALLOWMULTISELECT = 0x00000200
    private const val OFN_PATHMUSTEXIST = 0x00000800
    private const val OFN_FILEMUSTEXIST = 0x00001000
    private const val OFN_EXPLORER = 0x00080000
    private const val OFN_LONGNAMES = 0x00200000
    private const val OFN_ENABLESIZING = 0x00800000
    private const val FNERR_BUFFERTOOSMALL = 0x3003

    /** Double-null-terminated UTF-16 list ("Label\0*.ext\0...\0\0"). */
    private fun multiString(parts: List<String>): Memory {
        val chars = parts.joinToString("\u0000") + "\u0000\u0000"
        val b = chars.toByteArray(Charsets.UTF_16LE)
        val m = Memory(b.size.toLong())
        m.write(0, b, 0, b.size)
        return m
    }

    private fun hwndOf(owner: Window?): Pointer? {
        val w = owner?.takeIf { it.isDisplayable } ?: return null
        return Native.getWindowPointer(w)
    }

    @Suppress("FunctionName")
    private interface User32x : StdCallLibrary {
        fun FindWindowExW(parent: Pointer?, after: Pointer?, cls: WString?, title: WString?): Pointer?
        fun GetWindowThreadProcessId(hwnd: Pointer?, pid: com.sun.jna.ptr.IntByReference?): Int
        companion object { val I: User32x by lazy { Native.load("user32", User32x::class.java, W32APIOptions.DEFAULT_OPTIONS) } }
    }

    private fun winDialog(owner: Window?, title: String, save: Boolean, initialName: String?, filter: Pair<String, String>?, multiple: Boolean, initialDir: File? = null): List<File>? {
        lastShownMs = -1
        val tCall = System.nanoTime()
        val hwnd = hwndOf(owner)
        lastOwnerHwnd = hwnd?.let { Pointer.nativeValue(it) } ?: 0
        var result: List<File>? = null
        var error: Throwable? = null
        val work = Runnable {
            try { result = runComdlg(hwnd, title, save, initialName?.let(::safeFileName), filter, multiple, initialDir) } catch (t: Throwable) { error = t }
        }
        // Timing probe: how long until the dialog window ("#32770", our title) exists. Logged, so slow cases are measurable.
        val dialogDone = java.util.concurrent.atomic.AtomicBoolean(false)
        val probe = Thread({
            val end = System.nanoTime() + 30_000_000_000L
            try {
                while (System.nanoTime() < end && lastShownMs < 0 && !dialogDone.get()) {
                    if (User32x.I.FindWindowExW(null, null, WString("#32770"), WString(title)) != null) { lastShownMs = (System.nanoTime() - tCall) / 1_000_000; break }
                    Thread.sleep(25)
                }
            } catch (_: Throwable) { }
        }, "consolu-file-dialog-probe")
        probe.isDaemon = true
        // Always a fresh thread: the common dialog needs an STA, and a caller thread may already be MTA (or COM-less).
        val onEdt = EventQueue.isDispatchThread()
        // Keep the EDT dispatching (repaints, timers) while the modal dialog runs on its own thread.
        val loop = if (onEdt) Toolkit.getDefaultToolkit().systemEventQueue.createSecondaryLoop() else null
        val t = Thread({ try { work.run() } finally { dialogDone.set(true); loop?.exit() } }, "consolu-file-dialog")
        t.isDaemon = true
        t.start()
        probe.start()
        loop?.enter() // returns at once if the dialog already finished (exit() before enter() is allowed)
        t.join()
        error?.let { throw it }
        return result
    }

    /**
     * Windows rejects an invalid initial name with FNERR_INVALIDFILENAME before showing the dialog, which would drop us
     * to the AWT fallback (the unowned dialog). Remote (Linux) names can legally hold : ? * " < > | \ and control chars.
     */
    internal fun safeFileName(name: String): String {
        val s = buildString { for (c in name) append(if (c < ' ' || c in "<>:\"/\\|?*") '_' else c) }.trimEnd('.', ' ')
        return s.ifEmpty { "download" }
    }

    private fun runComdlg(hwnd: Pointer?, title: String, save: Boolean, initialName: String?, filter: Pair<String, String>?, multiple: Boolean, initialDir: File? = null): List<File>? {
        val hr = Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_APARTMENTTHREADED)
        val comInit = hr.toInt() >= 0 // S_OK / S_FALSE must be balanced; a failure (e.g. RPC_E_CHANGED_MODE) must not
        try {
            var cap = if (multiple) 32768 else 4096
            while (true) {
                val buf = Memory(cap * 2L).apply { clear() }
                initialName?.take(cap - 2)?.toByteArray(Charsets.UTF_16LE)?.let { buf.write(0, it, 0, it.size) }
                val ofn = OPENFILENAMEW()
                ofn.lStructSize = ofn.size()
                ofn.hwndOwner = hwnd
                val filterParts = if (save && filter == null && initialName != null) SaveTarget.filterFor(initialName) else buildList {
                    if (filter != null) { add(filter.first); add(filter.second) }
                    add("All files (*.*)"); add("*.*")
                }
                ofn.lpstrFilter = multiString(filterParts)
                ofn.nFilterIndex = 1
                // Save: the default extension = the file's own, so Windows keeps "colors.sh" even with hidden extensions.
                if (save) SaveTarget.extensionOf(initialName ?: "")?.let { ofn.lpstrDefExt = WString(it) }
                initialDir?.takeIf { it.isDirectory }?.let { ofn.lpstrInitialDir = WString(it.absolutePath) }
                ofn.lpstrFile = buf
                ofn.nMaxFile = cap
                ofn.lpstrTitle = WString(title)
                ofn.Flags = OFN_EXPLORER or OFN_LONGNAMES or OFN_HIDEREADONLY or OFN_NOCHANGEDIR or OFN_ENABLESIZING or OFN_PATHMUSTEXIST or
                    (if (save) OFN_OVERWRITEPROMPT else OFN_FILEMUSTEXIST) or (if (multiple) OFN_ALLOWMULTISELECT else 0)
                val ok = if (save) Comdlg32.I.GetSaveFileNameW(ofn) else Comdlg32.I.GetOpenFileNameW(ofn)
                if (ok) return parse(buf, cap, multiple)
                val err = Comdlg32.I.CommDlgExtendedError()
                if (err == 0) return null // cancelled
                if (err == FNERR_BUFFERTOOSMALL && cap < 1_048_576) { cap *= 4; continue }
                throw IllegalStateException("comdlg32 error 0x" + Integer.toHexString(err))
            }
        } finally {
            if (comInit) Ole32.INSTANCE.CoUninitialize()
        }
    }

    /** Single: full path. Multi: "dir\0a\0b\0\0", or just "fullpath\0\0" when one file was picked. */
    internal fun parse(buf: Pointer, cap: Int, multiple: Boolean): List<File>? {
        // UTF-16LE (WCHAR) regardless of the JVM host, so this also runs in the Linux unit tests.
        val chars = String(buf.getByteArray(0, cap * 2), Charsets.UTF_16LE).toCharArray()
        val items = ArrayList<String>()
        var start = 0
        for (i in chars.indices) {
            if (chars[i] == '\u0000') {
                if (i == start) break
                items += String(chars, start, i - start)
                start = i + 1
                if (!multiple) break
            }
        }
        if (items.isEmpty()) return null
        if (items.size == 1) return listOf(File(items[0]))
        val dir = items[0]
        return items.drop(1).map { File(dir, it) }
    }
}
