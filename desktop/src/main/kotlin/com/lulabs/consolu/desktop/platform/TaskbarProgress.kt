package com.lulabs.consolu.desktop.platform

import com.lulabs.consolu.desktop.sftp.SftpSession
import javax.swing.SwingUtilities

/**
 * 1.5.0: file transfers show on Consolu's taskbar button (Windows draws a progress bar across it), so a big upload or
 * download can be watched from another app. All running and queued transfers of every tab count as one bar; it turns
 * yellow (paused) while they wait for a dropped connection, and goes away when they're done. A small timer runs only
 * while something moves ([kick] starts it). Where the taskbar can't show progress, nothing happens.
 */
object TaskbarProgress {
    enum class Mode { OFF, NORMAL, PAUSED }
    data class Item(val done: Long, val total: Long, val status: SftpSession.Status)
    data class Shown(val mode: Mode, val percent: Int)

    /** What the bar shows for [items]. Pure (TaskbarProgressTest). */
    fun summarize(items: List<Item>): Shown {
        val active = items.filter { it.status == SftpSession.Status.QUEUED || it.status == SftpSession.Status.RUNNING || it.status == SftpSession.Status.WAITING }
        if (active.isEmpty()) return Shown(Mode.OFF, 0)
        val total = active.sumOf { maxOf(it.total, it.done, 0L) }
        val done = active.sumOf { it.done.coerceAtLeast(0L) }
        val pct = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
        val mode = if (active.all { it.status == SftpSession.Status.WAITING }) Mode.PAUSED else Mode.NORMAL
        return Shown(mode, pct)
    }

    private val sessions = java.util.Collections.newSetFromMap(java.util.WeakHashMap<SftpSession, Boolean>())

    /** The last state sent to the taskbar (tests), and how many times a bar was put up. */
    @Volatile var last = Shown(Mode.OFF, 0); private set
    @Volatile var barsShown = 0; private set
    /** Bars Windows was actually asked to draw (winAppCheck on Windows). */
    @Volatile var barsDrawn = 0; private set

    @Synchronized fun register(s: SftpSession) { sessions.add(s) }

    private val timer: javax.swing.Timer by lazy { javax.swing.Timer(400) { update() } }

    /** Something was queued, resumed or closed: look now, and keep looking while transfers move. */
    fun kick() {
        if (!SwingUtilities.isEventDispatchThread()) { SwingUtilities.invokeLater { kick() }; return }
        update()
        if (last.mode != Mode.OFF && !timer.isRunning) timer.start()
    }

    private fun update() {
        val list = synchronized(this) { sessions.toList() }
        // a closed tab's rows stay queued / waiting until the session is collected; they no longer count
        val items = list.filter { !it.isClosed }.flatMap { s -> s.transfers.toList().map { Item(it.done, it.total, it.status) } }
        val now = summarize(items)
        KeepAwake.set(KeepAwake.wants(items)) // 1.10.0: no sleep while a transfer moves (1.11.0: running rows only)
        if (now.mode == Mode.OFF && timer.isRunning) timer.stop()
        if (now == last) return
        if (last.mode == Mode.OFF && now.mode != Mode.OFF) barsShown++
        last = now
        show(now)
    }

    private fun show(s: Shown) {
        val w = FilePicker.owner ?: return
        try {
            if (java.awt.GraphicsEnvironment.isHeadless() || !java.awt.Taskbar.isTaskbarSupported()) return
            val tb = java.awt.Taskbar.getTaskbar()
            if (!tb.isSupported(java.awt.Taskbar.Feature.PROGRESS_STATE_WINDOW)) return
            when (s.mode) {
                Mode.OFF -> tb.setWindowProgressState(w, java.awt.Taskbar.State.OFF)
                Mode.NORMAL, Mode.PAUSED -> {
                    tb.setWindowProgressState(w, if (s.mode == Mode.PAUSED) java.awt.Taskbar.State.PAUSED else java.awt.Taskbar.State.NORMAL)
                    barsDrawn++
                    if (tb.isSupported(java.awt.Taskbar.Feature.PROGRESS_VALUE_WINDOW)) tb.setWindowProgressValue(w, s.percent)
                }
            }
        } catch (_: Throwable) { }
    }
}
