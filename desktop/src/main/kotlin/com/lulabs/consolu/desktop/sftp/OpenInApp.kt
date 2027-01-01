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
    /**
     * What a save looks like from outside: size + last-modified, and (1.16.0) a CRC-32 of the content for files up to
     * [HASH_CAP], so a save that keeps both size and time (same length, within the file system's time step) is still
     * seen. A save is done once this stops moving for a tick.
     */
    data class Stamp(val size: Long, val mtime: Long, val crc: Long? = null) {
        /**
         * Same file state: size and time equal, and the content too when both looks could read it. A look that couldn't
         * read the content (the program had it locked) doesn't count as a change by itself, so it can't send twice.
         */
        fun same(o: Stamp?): Boolean = o != null && size == o.size && mtime == o.mtime && (crc == null || o.crc == null || crc == o.crc)

        companion object {
            /**
             * One stat (size and time read together) plus the content check; null when the file isn't there or isn't a
             * plain file. [prev] = the last look: when the content can't be read right now (an app holding it open
             * without sharing) and size + time are unchanged, its CRC stands, so a locked file never looks saved.
             */
            fun of(f: File, prev: Stamp? = null): Stamp? = try {
                val a = Files.readAttributes(f.toPath(), BasicFileAttributes::class.java)
                if (!a.isRegularFile) null else {
                    val size = a.size(); val mtime = a.lastModifiedTime().toMillis()
                    val crc = if (size <= HASH_CAP) crc32(f) ?: prev?.takeIf { it.size == size && it.mtime == mtime }?.crc else null
                    Stamp(size, mtime, crc)
                }
            } catch (_: Exception) { null }
        }
    }

    /** Files up to this size get a content check every tick (about a millisecond for 2 MB); bigger ones go by size + time. */
    const val HASH_CAP = 2L * 1024 * 1024

    /**
     * CRC-32 of [f]'s content, or null when it can't be read. (1.16.0 review: read through NIO, which on Windows opens
     * with delete sharing, so an editor that saves by replacing or renaming the file never gets "access denied" from us.)
     */
    fun crc32(f: File): Long? = try {
        val c = java.util.zip.CRC32()
        java.nio.file.Files.newInputStream(f.toPath()).use { inp -> val buf = ByteArray(64 * 1024); while (true) { val n = inp.read(buf); if (n < 0) break; c.update(buf, 0, n) } }
        c.value
    } catch (_: Exception) { null }

    /** SHA-256 of [f]'s content (hex), or null when it's bigger than [VERIFY_CAP] or can't be read. */
    fun sha256(f: File): String? = try {
        if (f.length() > VERIFY_CAP) null else java.nio.file.Files.newInputStream(f.toPath()).use { sha256(it, VERIFY_CAP) }
    } catch (_: Exception) { null }

    /** 1.16.0: what one save or upload held: its size and SHA-256 (hex). */
    data class Sent(val size: Long, val sha: String)

    /** [f]'s size and SHA-256, read in one pass; null when it's bigger than [VERIFY_CAP] or can't be read. */
    fun sent(f: File): Sent? = try {
        if (f.length() > VERIFY_CAP) null else java.nio.file.Files.newInputStream(f.toPath()).use { inp ->
            val md = java.security.MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024); var total = 0L
            while (true) {
                val n = inp.read(buf); if (n < 0) break
                total += n; if (total > VERIFY_CAP) return@use null
                md.update(buf, 0, n)
            }
            Sent(total, md.digest().joinToString("") { "%02x".format(it) })
        }
    } catch (_: Exception) { null }

    /** SHA-256 (hex) of what [inp] holds, or null past [cap] bytes. Doesn't close [inp]. */
    fun sha256(inp: java.io.InputStream, cap: Long = VERIFY_CAP): String? {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024); var total = 0L
        while (true) {
            val n = inp.read(buf); if (n < 0) break
            total += n; if (total > cap) return null
            md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * 1.16.0: the server's copy is read back (at most this much) when its size + time say it changed, to tell our own
     * upload (one that landed just as the connection dropped) from someone else's change. Bigger files ask, as before.
     */
    const val VERIFY_CAP = 64L * 1024 * 1024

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
    fun saveDone(base: Stamp, seen: Stamp?, now: Stamp?): Boolean = now != null && !now.same(base) && now.same(seen)

    /**
     * What to do with a save: send it, stop and ask because the server's copy isn't the one that was fetched, or (1.16.0)
     * nothing, because the server already holds exactly this save.
     */
    enum class Send { UPLOAD, CONFLICT, ALREADY_THERE }

    /**
     * [fetched] = the server's size + time when the open copy was fetched (or last sent), [current] = now. Anything not
     * known for sure (no fingerprint, the file gone) counts as changed: a save never overwrites what it can't vouch for.
     */
    fun decide(force: Boolean, fetched: ResumePlan.Fingerprint?, current: ResumePlan.Fingerprint?): Send =
        if (force || (fetched != null && current != null && fetched == current)) Send.UPLOAD else Send.CONFLICT

    /**
     * 1.16.0: [decide], and when that says CONFLICT, a second look at the content before asking. [remoteHash] reads the
     * server's copy (null = can't tell: missing, unreadable, too big), [local] = this save, [ours] = what our own
     * uploads of this file sent (including one in flight when the session ended). The server holding this very save →
     * ALREADY_THERE; holding one of our own uploads → UPLOAD (it's not someone else's change); anything else → CONFLICT.
     * Never reads when the size + time already agree, or when the server's size matches none of them (1.16.0 review:
     * after a real conflict every later save would read the whole file again), and never turns an unknown into an upload.
     */
    fun decide(force: Boolean, fetched: ResumePlan.Fingerprint?, current: ResumePlan.Fingerprint?,
               local: Sent?, ours: Collection<Sent>, remoteHash: () -> String?): Send {
        val first = decide(force, fetched, current)
        if (first == Send.UPLOAD || current == null || (local == null && ours.isEmpty())) return first
        if (local?.size != current.size && ours.none { it.size == current.size }) return Send.CONFLICT
        val r = remoteHash() ?: return Send.CONFLICT
        return when {
            r == local?.sha -> Send.ALREADY_THERE
            ours.any { it.sha == r } -> Send.UPLOAD
            else -> Send.CONFLICT
        }
    }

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
