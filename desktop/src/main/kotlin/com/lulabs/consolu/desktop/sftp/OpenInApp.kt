package com.lulabs.consolu.desktop.sftp

import com.lulabs.consolu.core.sftp.ResumePlan
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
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
            /** One stat (size and time read together); null when the file isn't there or isn't a plain file. */
            fun of(f: File): Stamp? = try {
                val a = Files.readAttributes(f.toPath(), BasicFileAttributes::class.java)
                if (a.isRegularFile) Stamp(a.size(), a.lastModifiedTime().toMillis()) else null
            } catch (_: Exception) { null }
        }
    }

    /**
     * Types Windows runs (or hands to an interpreter, or that carry macros or mount as a drive) instead of just showing:
     * opening one would run something from the server on this PC, so those stay Download only.
     */
    private val RUNS = setOf(
        "exe", "com", "scr", "pif", "cpl", "msc", "msi", "msp", "mst", "msix", "msixbundle", "appx", "appxbundle", "appref-ms",
        "appinstaller", "application", "gadget", "bat", "cmd", "ps1", "psm1", "psd1", "ps1xml", "ps2", "psc1", "psc2", "vb",
        "vbs", "vbe", "js", "jse", "ws", "wsf", "wsh", "wsc", "msh", "msh1", "msh2", "mshxml", "hta", "jar", "jnlp", "py", "pyw",
        "pyz", "rb", "pl", "sh", "lnk", "url", "scf", "inf", "reg", "sct", "chm", "library-ms", "searchconnector-ms", "search-ms",
        "settingcontent-ms", "diagcab", "xbap", "website", "xll", "iqy", "slk", "ins", "isp", "rdp", "theme", "themepack",
        // Office files that carry macros, and Access / OneNote files that run code
        "docm", "dotm", "xlsm", "xltm", "xlam", "xlsb", "pptm", "potm", "ppam", "ppsm", "sldm", "one", "mdb", "mde", "accde",
        "ade", "adp",
        // disk images Windows mounts as a drive (whatever is inside then runs from there)
        "iso", "img", "vhd", "vhdx",
        // installers and code Windows loads (update packages, cabinets, libraries, drivers, old help files)
        "msu", "cab", "dll", "ocx", "sys", "drv", "hlp",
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

    /** What to do with a save: send it, or stop and ask because the server's copy isn't the one that was fetched. */
    enum class Send { UPLOAD, CONFLICT }

    /**
     * [fetched] = the server's size + time when the open copy was fetched (or last sent), [current] = now. Anything not
     * known for sure (no fingerprint, the file gone) counts as changed: a save never overwrites what it can't vouch for.
     */
    fun decide(force: Boolean, fetched: ResumePlan.Fingerprint?, current: ResumePlan.Fingerprint?): Send =
        if (force || (fetched != null && current != null && fetched == current)) Send.UPLOAD else Send.CONFLICT

    /** Bigger than this asks first (a whole video or disk image to the temp folder is rarely what was meant). */
    const val LARGE_BYTES = 200L * 1024 * 1024

    /** Room to leave on the temp drive besides the file itself. */
    const val SPARE_BYTES = 64L * 1024 * 1024

    /** True when [size] bytes fit in [free] with some room to spare. */
    fun fits(size: Long, free: Long): Boolean = free <= 0L || size + SPARE_BYTES <= free

    /** [name] cut to [max] characters, keeping its extension (long names hit Windows' path limit in the temp folder). */
    fun shortName(name: String, max: Int = 120): String {
        if (name.length <= max) return name
        val dot = name.lastIndexOf('.')
        val ext = if (dot > 0 && name.length - dot <= 16) name.substring(dot) else ""
        return name.substring(0, max - ext.length).trimEnd(' ', '.') + ext
    }

    /** The folder every opened file gets its own subfolder in. */
    fun root(): File = File(System.getProperty("java.io.tmpdir"), "consolu-open")

    /** A fresh folder for one opened file (its own, so two files of the same name never meet). */
    fun newFolder(): File {
        val dir = File(root(), java.util.UUID.randomUUID().toString().take(8))
        dir.mkdirs()
        return dir
    }

    /**
     * At start: folders left by earlier runs, older than [minAgeMs], are deleted (a file still open in a program is
     * locked on Windows and stays). Returns how many folders went.
     */
    fun sweep(root: File = root(), now: Long = System.currentTimeMillis(), minAgeMs: Long = SWEEP_AGE_MS): Int {
        var n = 0
        for (d in root.listFiles().orEmpty()) {
            if (now - newest(d) < minAgeMs) continue
            if (d.deleteRecursively()) n++
        }
        return n
    }

    private fun newest(f: File): Long = if (f.isDirectory) maxOf(f.lastModified(), f.listFiles().orEmpty().maxOfOrNull { newest(it) } ?: 0L) else f.lastModified()

    /** Left-over folders are kept this long, so a save that never reached the server can still be found. */
    const val SWEEP_AGE_MS = 7L * 24 * 3600 * 1000

    /**
     * Marks [f] as downloaded from the internet (the Zone.Identifier stream Windows browsers write), so Office opens it in
     * Protected View and Windows warns before running anything in it. Windows only; best effort.
     */
    fun markFromInternet(f: File, windows: Boolean = System.getProperty("os.name").orEmpty().lowercase().contains("win")): Boolean {
        if (!windows) return false
        return try {
            val t = f.lastModified()
            java.io.FileOutputStream(f.absolutePath + ":Zone.Identifier").use { it.write(ZONE_IDENTIFIER.toByteArray(Charsets.US_ASCII)) }
            if (t > 0) f.setLastModified(t) // the copy keeps its own time (writing the stream can touch it), so it never looks saved
            true
        } catch (_: Exception) { false }
    }

    const val ZONE_IDENTIFIER = "[ZoneTransfer]\r\nZoneId=3\r\n"

    /** One daemon thread looks at every opened file once a second (a stat each; no file system watcher needed). */
    internal val ticker: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "consolu-open-in-app").apply { isDaemon = true } }
    }

    const val TICK_MS = 1_000L
}
