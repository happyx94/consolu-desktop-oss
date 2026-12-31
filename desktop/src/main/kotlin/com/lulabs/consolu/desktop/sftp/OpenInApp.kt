package com.lulabs.consolu.desktop.sftp

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService

/**
 * 1.14.0: open a remote file in the program Windows uses for it (VS Code, Notepad++, Excel, an image viewer…). The file is
 * downloaded to its own temp folder and opened; each time it's saved there, it goes back to the server (see
 * [SftpSession.openInApp]). Pure helpers here (tested).
 */
object OpenInApp {
    /** What a save looks like from outside: size + last-modified. A save is done once this stops moving for a tick. */
    data class Stamp(val size: Long, val mtime: Long) {
        companion object {
            fun of(f: File): Stamp? = if (f.isFile) Stamp(f.length(), f.lastModified()) else null
        }
    }

    /**
     * Types Windows runs (or hands to an interpreter) instead of showing: opening one would run a file from the server on
     * this PC, so those stay Download only.
     */
    private val RUNS = setOf(
        "exe", "com", "scr", "pif", "cpl", "msc", "msi", "msp", "mst", "msix", "msixbundle", "appx", "appxbundle", "appref-ms",
        "application", "gadget", "bat", "cmd", "ps1", "psm1", "psd1", "ps1xml", "psc1", "vb", "vbs", "vbe", "js", "jse", "wsf",
        "wsh", "wsc", "hta", "jar", "py", "pyw", "pyz", "rb", "pl", "sh", "lnk", "url", "scf", "inf", "reg", "sct", "chm",
        "library-ms", "searchconnector-ms", "settingcontent-ms", "diagcab", "xbap", "website", "xll", "iqy", "slk", "ins", "isp",
    )

    /** True for a name that would run when opened (checked on the name as it'd be saved on Windows). */
    fun runsWhenOpened(remoteName: String): Boolean {
        val n = LocalNames.safe(remoteName)
        val dot = n.lastIndexOf('.')
        if (dot < 0) return false
        return n.substring(dot + 1).lowercase() in RUNS
    }

    /** True once [now] differs from what was last sent or fetched ([base]) and didn't move since the last look ([seen]). */
    fun saveDone(base: Stamp, seen: Stamp?, now: Stamp?): Boolean = now != null && now != base && now == seen

    /** A fresh folder for one opened file (its own, so two files of the same name never meet). */
    fun newFolder(): File {
        val root = File(System.getProperty("java.io.tmpdir"), "consolu-open")
        val dir = File(root, java.util.UUID.randomUUID().toString().take(8))
        dir.mkdirs()
        dir.deleteOnExit() // registered before the file inside, so it's removed after it
        return dir
    }

    /** One daemon thread looks at every opened file once a second (a stat each; no file system watcher needed). */
    internal val ticker: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "consolu-open-in-app").apply { isDaemon = true } }
    }

    const val TICK_MS = 1_000L
}
