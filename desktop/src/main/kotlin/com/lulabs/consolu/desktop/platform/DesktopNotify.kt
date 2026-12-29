package com.lulabs.consolu.desktop.platform

import java.awt.SystemTray
import java.awt.TrayIcon

/**
 * Windows notifications without an installer component (0.1.15): AWT's [TrayIcon.displayMessage], which Windows 10 / 11
 * shows as a normal toast. The tray icon exists only while a notice is pending: it is removed when the notice is
 * clicked or when any Consolu window gets the focus again. Clicking the notice runs its action (bring the window and
 * the tab forward). Where the tray isn't supported (Linux test boxes) the notice is only recorded ([last], [count]).
 */
object DesktopNotify {
    data class Notice(val title: String, val body: String)

    /** Last notice asked for (tests / harness), whether or not a tray was available. */
    @Volatile var last: Notice? = null
        private set
    val count = java.util.concurrent.atomic.AtomicInteger()
    /** Test hook: true = record only, never touch the system tray. */
    @Volatile var recordOnly = java.lang.Boolean.getBoolean("consolu.notify.recordOnly")

    private var icon: TrayIcon? = null
    private var action: (() -> Unit)? = null
    private var autoClear = false

    /** Shows [title] / [body]; a click on it runs [onClick]. Call on the UI thread. */
    fun show(title: String, body: String, onClick: () -> Unit) {
        last = Notice(title, body)
        count.incrementAndGet()
        action = onClick
        if (recordOnly) return
        try {
            if (java.awt.GraphicsEnvironment.isHeadless() || !SystemTray.isSupported()) return
            installAutoClear()
            val ic = icon ?: TrayIcon(image() ?: return, "Consolu").apply {
                isImageAutoSize = true
                addActionListener { click() }
                addMouseListener(object : java.awt.event.MouseAdapter() {
                    override fun mouseClicked(e: java.awt.event.MouseEvent) { if (e.button == java.awt.event.MouseEvent.BUTTON1) click() }
                })
            }.also { SystemTray.getSystemTray().add(it); icon = it }
            ic.displayMessage(title, body, TrayIcon.MessageType.NONE)
        } catch (_: Throwable) { }
    }

    /** The user clicked the notice (or the tray icon): run its action once and take the icon away. */
    fun click() {
        val a = action
        clear()
        java.awt.EventQueue.invokeLater { try { a?.invoke() } catch (_: Throwable) { } }
    }

    /** No notice pending any more (a Consolu window got the focus). */
    fun clear() {
        action = null
        val ic = icon ?: return
        icon = null
        try { SystemTray.getSystemTray().remove(ic) } catch (_: Throwable) { }
    }

    private fun installAutoClear() {
        if (autoClear) return
        autoClear = true
        java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().addPropertyChangeListener("activeWindow") { ev ->
            if (ev.newValue != null && icon != null) clear()
        }
    }

    private fun image(): java.awt.Image? = try {
        DesktopNotify::class.java.getResourceAsStream("/icon/consolu-64.png")?.use { javax.imageio.ImageIO.read(it) }
    } catch (_: Throwable) { null }

    /** True when no Consolu window has the keyboard (the app is in the background or minimised). */
    fun appInBackground(): Boolean = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow == null
}
