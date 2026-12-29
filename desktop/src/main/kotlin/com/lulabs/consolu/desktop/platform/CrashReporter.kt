package com.lulabs.consolu.desktop.platform

import com.lulabs.consolu.desktop.i18n.tr
import java.awt.Window
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JOptionPane
import javax.swing.SwingUtilities

/**
 * Uncaught errors: every one is written to a crash file ([AppLog.crash]). The user sees one friendly dialog per run with
 * "Open logs folder": for a UI-thread error it offers to keep going; for a failure that killed the window
 * ([fatal]) the app closes after the dialog.
 */
object CrashReporter {
    private val shown = AtomicBoolean(false)
    private val closing = AtomicBoolean(false)
    @Volatile private var version = "?"
    /** The main window, when there is one (dialog parent). */
    @Volatile var owner: Window? = null

    fun install(appVersion: String) {
        version = appVersion
        Thread.setDefaultUncaughtExceptionHandler { th, e -> onUncaught(th, e) }
    }

    private fun onUncaught(th: Thread, e: Throwable) {
        val f = AppLog.crash("uncaught on ${th.name}", e, version)
        // Only errors on the UI thread can leave the window half-broken; background ones are logged and that's it.
        val ui = th.name.startsWith("AWT-EventQueue") || SwingUtilities.isEventDispatchThread()
        if (ui && !headless()) show(fatal = false, crashFile = f)
    }

    /** A Compose window died (composition / layout / draw threw). Logs, tells the user, then [exit]s. */
    fun fatal(where: String, e: Throwable, exit: () -> Unit) {
        // The dialog below pumps events, so the broken window can fail again while it's up: no second dialog, no
        // nested exit, just a log line (the first call closes the app).
        if (!closing.compareAndSet(false, true)) { AppLog.crash(where, e, version); return }
        LastRun.markFatal() // 0.1.18: the next start says so (the exit below goes through the normal path)
        val f = AppLog.crash(where, e, version)
        if (!headless()) show(fatal = true, crashFile = f)
        exit()
    }

    private fun headless() = java.awt.GraphicsEnvironment.isHeadless() || System.getProperty("consolu.noDialogs") == "1" || System.getenv("CONSOLU_SMOKE") == "1" && System.getenv("CONSOLU_CRASH_DIALOG") != "1"

    private fun show(fatal: Boolean, crashFile: java.io.File?) {
        if (!shown.compareAndSet(false, true) && !fatal) return
        val run = Runnable {
            try {
                val open = tr("crash.open_logs")
                val other = if (fatal) tr("crash.close") else tr("crash.continue")
                val body = (if (fatal) tr("crash.body.fatal") else tr("crash.body")) + "\n\n" + tr("crash.where", (crashFile ?: AppLog.file).absolutePath)
                // fatal: not parented to the window that just failed (it may throw again while painting under the dialog)
                val pick = JOptionPane.showOptionDialog(if (fatal) null else owner?.takeIf { it.isShowing }, body, tr("crash.title"), JOptionPane.DEFAULT_OPTION,
                    JOptionPane.ERROR_MESSAGE, null, arrayOf(open, other), other)
                if (pick == 0) openLogsFolder()
            } catch (_: Throwable) { }
        }
        if (SwingUtilities.isEventDispatchThread()) run.run() else try { SwingUtilities.invokeAndWait(run) } catch (_: Throwable) { }
    }

    /** Tests only. */
    internal fun resetForTests() { shown.set(false); closing.set(false) }

    fun openLogsFolder(): Boolean {
        val d = AppLog.dir().also { it.mkdirs() }
        return Platform.openFolder(d)
    }
}
