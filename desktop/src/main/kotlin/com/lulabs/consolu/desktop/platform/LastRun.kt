package com.lulabs.consolu.desktop.platform

import java.io.File

/**
 * 0.1.18: did the last run end the way it should? A marker (`run.marker` in the log folder) is written at start and
 * removed on a normal exit; a fatal window crash leaves it with "fatal". Found at the next start → the quiet notice
 * "Consolu closed unexpectedly last time · Copy details" ([Diagnostics.details] = that run's newest crash report, or
 * the end of the log when it died without one: killed, power cut).
 */
object LastRun {
    const val MARKER = "run.marker"

    /** What the previous run left behind. */
    data class Unclean(val startedAt: Long, val version: String, val fatal: Boolean, val crashFile: File?)

    @Volatile private var marker: File? = null
    @Volatile private var fatal = false

    /**
     * At start (after the log folder is known): reads the previous marker, then writes this run's. Returns the
     * previous run's [Unclean] or null when it ended normally / never ran. Never throws.
     */
    fun begin(version: String, dir: File = AppLog.dir(), now: Long = System.currentTimeMillis()): Unclean? {
        val f = File(dir, MARKER)
        val prev = try { if (f.isFile) parse(f.readText(), dir) else null } catch (_: Throwable) { null }
        try {
            dir.mkdirs()
            f.writeText("start=$now\nversion=$version\n")
            marker = f; fatal = false
        } catch (_: Throwable) { }
        return prev
    }

    /** A window died: the marker stays (with "fatal") even though the app then exits through the normal path. */
    fun markFatal() {
        fatal = true
        try { marker?.appendText("fatal=1\n") } catch (_: Throwable) { }
    }

    /** Normal exit (shutdown hook): removes the marker unless the run ended in [markFatal]. */
    fun end() {
        if (fatal) return
        try { marker?.delete() } catch (_: Throwable) { }
    }

    internal fun parse(text: String, dir: File): Unclean {
        val m = text.lineSequence().mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
        val start = m["start"]?.toLongOrNull() ?: 0L
        // the newest crash report written since that run started (crash-<time>.txt; mtime decides)
        val crash = dir.listFiles { x -> x.name.startsWith("crash-") && x.name.endsWith(".txt") }
            ?.filter { it.lastModified() >= start - 1000 }?.maxByOrNull { it.lastModified() }
        return Unclean(start, m["version"] ?: "?", m["fatal"] == "1", crash)
    }

    /**
     * 0.1.20 (review 3c): should the start say "closed unexpectedly" about [prev]? Not when the version changed since
     * that run (an installer upgrade closes the old app, and a kill by the installer looks like any other kill), unless
     * that run hit a window crash, which has a report worth copying whichever version wrote it.
     */
    fun noticeFor(prev: Unclean?, version: String): Unclean? =
        prev?.takeIf { it.fatal || it.version.trim() == version.trim() }

    /**
     * 0.1.20 (review 3c): Windows is ending the session (sign-out, shut down, restart, or the installer's Restart
     * Manager closing the app: WM_ENDSESSION with wParam TRUE). The process can be ended at any moment after this, before
     * the shutdown hook gets to run, so the marker goes now. A run that already crashed keeps its marker.
     */
    fun sessionEnding() {
        if (fatal) return
        try { marker?.delete() } catch (_: Throwable) { }
    }

    /** Tests only. */
    internal fun resetForTests() { marker = null; fatal = false }
}

/** "Consolu closed unexpectedly last time · Copy details" (snackbar; the click copies the diagnostics with that run's crash report). */
fun showLastRunNotice(app: com.lulabs.consolu.desktop.app.AppState, last: LastRun.Unclean) {
    javax.swing.SwingUtilities.invokeLater {
        app.toast(com.lulabs.consolu.desktop.i18n.tr("diag.last_run"), com.lulabs.consolu.desktop.i18n.tr("diag.copy_details")) { copyDiagnostics(app, last.crashFile) }
    }
}
