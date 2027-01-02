package com.lulabs.consolu.desktop.platform

import java.awt.GraphicsEnvironment
import java.awt.Rectangle

/**
 * Where the main window opens. Bounds are remembered per monitor layout (laptop alone, laptop + dock, ...): plugging the
 * same screens back in brings back the window you had there, a new layout starts from the last bounds. A window that
 * would land off screen (monitor unplugged, resolution dropped) opens centred on the main screen; a window larger than
 * every screen is shrunk to fit.
 */
object WindowMemory {
    const val MIN_W = 960
    const val MIN_H = 600
    const val DEFAULT_W = 1280
    const val DEFAULT_H = 800
    /** Remembered layouts (oldest dropped). */
    const val MAX_LAYOUTS = 8

    /** What [restore] decided: [x]/[y] null = centre on the main screen. */
    data class Placement(val x: Int?, val y: Int?, val width: Int, val height: Int, val maximized: Boolean)

    /** Screen bounds (AWT user space) of every connected monitor, main screen first. Empty when headless. */
    fun screens(): List<Rectangle> = try {
        val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
        if (GraphicsEnvironment.isHeadless()) emptyList() else {
            val main = ge.defaultScreenDevice
            (listOf(main) + ge.screenDevices.filter { it !== main }).map { it.defaultConfiguration.bounds }
        }
    } catch (_: Throwable) { emptyList() }

    /** Device scale of each screen, same order as [screens] (mixed-DPI checks). */
    fun scales(): List<Double> = try {
        val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val main = ge.defaultScreenDevice
        (listOf(main) + ge.screenDevices.filter { it !== main }).map { it.defaultConfiguration.defaultTransform.scaleX.takeIf { s -> s > 0 } ?: 1.0 }
    } catch (_: Throwable) { emptyList() }

    fun layoutKey(screens: List<Rectangle>): String = screens.map { "${it.x},${it.y},${it.width}x${it.height}" }.sorted().joinToString(";")

    fun restore(prefs: DesktopPrefs, screens: List<Rectangle> = screens(), scales: List<Double> = scales()): Placement {
        val saved = prefs.windowByLayout[layoutKey(screens)] ?: prefs.window
            ?: return Placement(null, null, fit(DEFAULT_W, screens, true), fit(DEFAULT_H, screens, false), false)
        if (saved.maximized && fillsScreen(saved.width, saved.height, screens)) {
            val d = defaultFloating(screens); return Placement(d.x, d.y, d.width, d.height, true)
        }
        val w = fit(saved.width.coerceAtLeast(MIN_W), screens, true)
        val h = fit(saved.height.coerceAtLeast(MIN_H), screens, false)
        val visible = screens.isEmpty() || titleVisible(saved.x, saved.y, w, screens, scales)
        return if (visible) Placement(saved.x, saved.y, w, h, saved.maximized) else Placement(null, null, w, h, saved.maximized)
    }

    /** New prefs after the window moved / resized (floating bounds) or was maximized ([maximized] keeps the floating bounds). */
    fun remember(prefs: DesktopPrefs, b: DesktopPrefs.WindowBounds, screens: List<Rectangle> = screens()): DesktopPrefs {
        val prev = prefs.windowByLayout[layoutKey(screens)] ?: prefs.window
        val next = when {
            b.maximized && prev != null && !fillsScreen(prev.width, prev.height, screens) -> prev.copy(maximized = true)
            // first save while maximised (or an old save that kept the maximised size): un-maximising must give a
            // normal window, not one the size of the screen
            b.maximized -> defaultFloating(screens).copy(maximized = true)
            else -> b
        }
        val key = layoutKey(screens)
        val map = LinkedHashMap(prefs.windowByLayout).apply { remove(key); put(key, next) }
        while (map.size > MAX_LAYOUTS) map.remove(map.keys.first())
        return prefs.copy(window = next, windowByLayout = if (screens.isEmpty()) prefs.windowByLayout else map)
    }

    /** True when a size is (about) a whole screen: the maximised size, not a floating one. */
    internal fun fillsScreen(w: Int, h: Int, screens: List<Rectangle>): Boolean =
        screens.any { w in (it.width - 40)..(it.width + 16) && h in (it.height - 80)..(it.height + 16) }

    /** The default size centred on the primary screen. */
    internal fun defaultFloating(screens: List<Rectangle>): DesktopPrefs.WindowBounds {
        val w = fit(DEFAULT_W, screens, true); val h = fit(DEFAULT_H, screens, false)
        val s = screens.firstOrNull() ?: return DesktopPrefs.WindowBounds(80, 80, w, h, false)
        return DesktopPrefs.WindowBounds(s.x + (s.width - w) / 2, s.y + (s.height - h) / 2, w, h, false)
    }

    /** Never bigger than the largest screen (minus a margin), never smaller than the minimum. */
    private fun fit(v: Int, screens: List<Rectangle>, width: Boolean): Int {
        if (screens.isEmpty()) return v
        val max = screens.maxOf { if (width) it.width else it.height } - 40
        return v.coerceAtMost(max).coerceAtLeast(minOf(if (width) MIN_W else MIN_H, max))
    }

    /**
     * True when enough of the title bar (64 x 24 px) lands on some screen to grab it. The JDK reports some mixed-DPI
     * monitors' origin in device pixels, so each screen is tried as reported, in device pixels and in user pixels.
     */
    internal fun titleVisible(x: Int, y: Int, w: Int, screens: List<Rectangle>, scales: List<Double>): Boolean {
        val title = Rectangle(x, y, w.coerceIn(1, 4000), 48)
        return screens.withIndex().any { (i, b) ->
            val sx = scales.getOrNull(i) ?: 1.0
            listOf(b, Rectangle(b.x, b.y, (b.width * sx).toInt(), (b.height * sx).toInt()), Rectangle((b.x / sx).toInt(), (b.y / sx).toInt(), b.width, b.height))
                .any { r -> r.intersection(title).let { !it.isEmpty && it.width >= 64 && it.height >= 24 } }
        }
    }
}

/**
 * 1.24.0: keeps the main window at its minimum size. On a Windows PC at a high display scale the window was seen well
 * under its 960-wide minimum, so the minimum Windows is told about isn't the only guard: a resize that ends below [min]
 * (while the window is neither maximised nor minimised) is put back to it, never wider or taller than the screen
 * allows (a screen narrower than the minimum keeps a window that fits it).
 */
object MinSizeGuard {
    /** The size kept; the checks lower it for their narrow-window pass. */
    @Volatile var min = java.awt.Dimension(WindowMemory.MIN_W, WindowMemory.MIN_H)
    /** How many times a too-small window was put back (checks, log). */
    @Volatile var fixes = 0
        private set
    /** Review S2: at most [BURST] fixes in [BURST_MS]; past that the platform is pushing back, so the guard stands aside. */
    private val recent = ArrayDeque<Long>()
    private var loggedAt = 0L
    const val BURST = 3
    const val BURST_MS = 2_000L

    /** True when another fix at [now] is allowed; records it (pure apart from the list; tested). */
    internal fun allow(now: Long): Boolean {
        while (recent.isNotEmpty() && now - recent.first() > BURST_MS) recent.removeFirst()
        if (recent.size >= BURST) return false
        recent.addLast(now); return true
    }
    internal fun resetForTest() { recent.clear(); loggedAt = 0L }

    /** The screen minus the taskbar, in AWT user space. */
    private fun workArea(window: java.awt.Window): Rectangle? = try {
        val gc = window.graphicsConfiguration
        val b = gc.bounds
        val i = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc)
        Rectangle(b.x + i.left, b.y + i.top, b.width - i.left - i.right, b.height - i.top - i.bottom)
    } catch (_: Throwable) { null }

    /** The size to go back to when [w] x [h] is under [min] on [screen] (AWT user space), else null (pure; tested). */
    fun fixed(w: Int, h: Int, min: java.awt.Dimension, screen: Rectangle?): java.awt.Dimension? {
        val needW = if (screen == null) min.width else minOf(min.width, screen.width - 40)
        val needH = if (screen == null) min.height else minOf(min.height, screen.height - 40)
        if (w >= needW - 1 && h >= needH - 1) return null
        return java.awt.Dimension(maxOf(w, needW), maxOf(h, needH))
    }

    fun install(window: java.awt.Frame) {
        window.addComponentListener(object : java.awt.event.ComponentAdapter() {
            override fun componentResized(e: java.awt.event.ComponentEvent?) {
                if (window.extendedState != java.awt.Frame.NORMAL) return
                val screen = workArea(window)
                val to = fixed(window.width, window.height, min, screen) ?: return
                javax.swing.SwingUtilities.invokeLater {
                    if (window.extendedState != java.awt.Frame.NORMAL || fixed(window.width, window.height, min, screen) == null) return@invokeLater
                    val now = System.currentTimeMillis()
                    if (!allow(now)) return@invokeLater
                    fixes++
                    if (now - loggedAt > 60_000) {
                        loggedAt = now
                        AppLog.info("window ${window.width}x${window.height} was under its minimum; set back to ${to.width}x${to.height}")
                    }
                    // keep the right edge on the screen after growing back
                    val x = if (screen != null && window.x + to.width > screen.x + screen.width) maxOf(screen.x, screen.x + screen.width - to.width) else window.x
                    if (x != window.x) window.setBounds(x, window.y, to.width, to.height) else window.setSize(to)
                }
            }
        })
    }
}
