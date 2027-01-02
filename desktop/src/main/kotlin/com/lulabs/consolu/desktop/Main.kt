package com.lulabs.consolu.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.window.ApplicationScope
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.session.installSessionEngine
import com.lulabs.consolu.desktop.term.AppShortcut
import com.lulabs.consolu.desktop.term.TerminalShortcuts
import com.lulabs.consolu.desktop.ui.openPalette
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.APP_VERSION
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.dev.DevTools
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.i18n.trn
import com.lulabs.consolu.desktop.platform.DesktopPrefs
import com.lulabs.consolu.desktop.platform.FilePicker
import com.lulabs.consolu.desktop.platform.Platform
import com.lulabs.consolu.desktop.platform.SingleInstance
import com.lulabs.consolu.desktop.ui.Shell
import com.lulabs.consolu.desktop.ui.common.confirm
import com.lulabs.consolu.desktop.ui.handleShortcut
import com.lulabs.consolu.desktop.ui.importer.openBackupImport
import com.lulabs.consolu.desktop.ui.keys.importKeyFile
import com.lulabs.consolu.desktop.ui.theme.ConsoluTheme
import com.lulabs.consolu.desktop.ui.theme.tokensFor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import com.lulabs.consolu.desktop.platform.AppLog
import com.lulabs.consolu.desktop.platform.CrashReporter
import com.lulabs.consolu.desktop.platform.Foreground
import com.lulabs.consolu.desktop.platform.WindowChrome
import com.lulabs.consolu.desktop.platform.WindowMemory
import java.awt.Dimension
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetDropEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import javax.imageio.ImageIO
import kotlin.system.exitProcess

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun main() {
    StartupMarks.mark("main")
    val dir = Platform.dataDir().also { it.mkdirs() }
    val instance = SingleInstance.acquire(dir)
    if (!instance.isPrimary) { instance.signalPrimary(); exitProcess(0) }
    StartupWarmup.start()
    AppLog.captureStderr()
    CrashReporter.install(APP_VERSION)
    // 0.1.18: did the last run end normally? (the notice is shown once the window is up)
    val lastRun = com.lulabs.consolu.desktop.platform.LastRun.begin(APP_VERSION)
    Runtime.getRuntime().addShutdownHook(Thread({ com.lulabs.consolu.desktop.platform.LastRun.end() }, "consolu-lastrun"))
    com.lulabs.consolu.desktop.platform.SessionEnd.install()
    // 0.1.20: no notice after an upgrade (the installer closes the old version) or a Windows sign-out / shut down
    val lastRunNotice = com.lulabs.consolu.desktop.platform.LastRun.noticeFor(lastRun, APP_VERSION)
    if (lastRun != null) AppLog.warn("last run (${lastRun.version}) ended unexpectedly${if (lastRun.fatal) " (window crash)" else ""}${lastRun.crashFile?.let { "; report ${it.name}" } ?: ""}")
    AppLog.info("Consolu for Windows $APP_VERSION starting; ${AppLog.environment()}")

    // The real session engine first; the dev fake (-Dconsolu.dev.fakeSessions=1) may replace it right after.
    installSessionEngine()
    DevTools.installIfRequested()
    StartupMarks.mark("log")
    // 1.0.0: an earlier version's files here = an upgrade ("What's new" once); none = a fresh install (no card)
    val hadData = com.lulabs.consolu.desktop.ui.WhatsNew.hadDataAt(dir)
    val app = AppState.create(dir)
    StartupMarks.mark("state")
    com.lulabs.consolu.desktop.platform.SaveTarget.init(dir)
    com.lulabs.consolu.desktop.platform.NativeFileDialog.prewarm()
    DevTools.seedIfRequested(app)
    app.startEngine()
    installTerminalShortcuts(app)
    // 0.1.15: SSH agent as a sign-in source; keys from the user's .ssh folder; the tabs of the last run
    com.lulabs.consolu.desktop.ssh.SshAgents.install()
    com.lulabs.consolu.desktop.ssh.ConfigHints.install({ app.stores.keys.all() })
    com.lulabs.consolu.desktop.ui.keys.DotSshUi.enabled = true
    com.lulabs.consolu.desktop.ui.keys.DotSshUi.autoImport(app)
    com.lulabs.consolu.desktop.session.TabRestoreHook.atStart(app)
    StartupMarks.mark("engine")

    application {
        // A window whose composition / layout / draw throws can't recover: write a crash file, tell the user, close.
        CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides WindowExceptionHandlerFactory { _ ->
            WindowExceptionHandler { e ->
                CrashReporter.fatal("main window", e) {
                    try { app.sessions?.shutdown() } catch (_: Throwable) { }
                    instance.release()
                    exitProcess(1)
                }
            }
        }) {
            ConsoluWindow(app, instance, onExit = { exitApplication() }) { window ->
                val density = window.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
                val startMs = try { java.lang.management.ManagementFactory.getRuntimeMXBean().uptime } catch (_: Throwable) { -1L }
                StartupMarks.mark("frame")
                // after the first frame, never before it: warm the shell for the first Save / Open dialog (no UI)
                com.lulabs.consolu.desktop.platform.DialogWarmup.start()
                AppLog.info("startup phases (JVM uptime ms): ${StartupMarks.line()}")
                AppLog.info("first frame after ${startMs} ms; window ${window.width}x${window.height} scale=$density; title bar ${WindowChrome.lastResult}")
                if (System.getenv("CONSOLU_SMOKE") == "1") {
                    try { File(dir, "smoke.txt").writeText("ok $APP_VERSION ${window.width}x${window.height} density=$density startMs=$startMs phases=[${StartupMarks.line()}] chrome=[${WindowChrome.lastResult}]\n") } catch (_: Exception) { }
                }
                DevTools.startShotsIfRequested(app, window)
                if (lastRunNotice != null) com.lulabs.consolu.desktop.platform.showLastRunNotice(app, lastRunNotice)
                javax.swing.SwingUtilities.invokeLater { com.lulabs.consolu.desktop.ui.WhatsNew.atStart(app, hadData) }
            }
        }
    }
}

/**
 * Terminal-focused shortcuts (the Swing terminal swallows keys before Compose sees them): Ctrl+Shift+T new tab
 * (palette), Ctrl+Shift+W close tab, Ctrl+Tab / Ctrl+PgDn next, Ctrl+Shift+Tab / Ctrl+PgUp previous, Ctrl+Shift+P palette.
 * Plain Ctrl+T / Ctrl+W stay the remote shell's ([TerminalShortcuts.classify]).
 */
fun installTerminalShortcuts(app: AppState) {
    // AWT treats Ctrl+Tab / Ctrl+Shift+Tab as focus traversal keys and eats them before Compose's key handlers run:
    // claim them for tab cycling while a Compose element of the main window has the focus (the terminal has its own).
    java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher { e ->
        if (e.id != java.awt.event.KeyEvent.KEY_PRESSED || e.keyCode != java.awt.event.KeyEvent.VK_TAB) return@addKeyEventDispatcher false
        if (e.component is com.jediterm.terminal.ui.TerminalPanel || com.lulabs.consolu.desktop.term.Keymap.capturing) return@addKeyEventDispatcher false
        // the user's next / previous tab keys (Settings → Keyboard), when they are Tab chords
        val which = com.lulabs.consolu.desktop.term.Keymap.lookup(e)
        if (which != AppShortcut.NEXT_TAB && which != AppShortcut.PREV_TAB) return@addKeyEventDispatcher false
        val main = com.lulabs.consolu.desktop.platform.FilePicker.owner ?: return@addKeyEventDispatcher false
        if (javax.swing.SwingUtilities.getWindowAncestor(e.component) !== main && e.component !== main) return@addKeyEventDispatcher false
        val s = app.sessions ?: return@addKeyEventDispatcher false
        if (s.tabs.isEmpty() || app.modals.isNotEmpty()) return@addKeyEventDispatcher false
        if (which == AppShortcut.PREV_TAB) s.previous() else s.next()
        app.nav = Nav.SESSIONS
        e.consume()
        true
    }
    TerminalShortcuts.jumpHandler = { n -> val ok = app.sessions?.jumpTo(n) == true; if (ok) app.nav = Nav.SESSIONS; ok }
    // a terminal has the keyboard, so the Sessions screen is showing
    TerminalShortcuts.handler = { s -> runAppShortcut(app, s, inTerminal = true) }
    // 1.9.0: Enter on a pane whose session ended reconnects it (SessionEngine.enterOnPane)
    TerminalShortcuts.enterHandler = { c -> app.modals.isEmpty() && (app.sessions as? com.lulabs.consolu.desktop.session.SessionEngine)?.enterOnPane(c) == true }
    // 1.2.0: the keyboard layout decides the split keys' fallbacks (LayoutKeys)
    com.lulabs.consolu.desktop.term.LayoutKeys.refresh(0)
}

/**
 * Runs an app shortcut (the user's keys, [com.lulabs.consolu.desktop.term.Keymap]) from the terminal's key dispatcher or
 * the window's Compose handler. True = done; false = not applicable now (pane keys outside a split tab go on to the shell).
 */
fun runAppShortcut(app: AppState, s: AppShortcut, inTerminal: Boolean): Boolean {
    val sessions = app.sessions
    val engine = sessions as? com.lulabs.consolu.desktop.session.SessionEngine
    val onSessions = inTerminal || app.nav == Nav.SESSIONS
    val activeId = sessions?.activeId
    return when (s) {
        AppShortcut.NEW_TAB, AppShortcut.PALETTE -> { openPalette(app); true }
        AppShortcut.CLOSE_TAB -> if (activeId != null && onSessions) { engine?.requestClose(listOf(activeId)) ?: sessions.close(activeId); true } else false
        AppShortcut.NEXT_TAB, AppShortcut.PREV_TAB -> if (sessions == null || sessions.tabs.isEmpty()) false else {
            if (s == AppShortcut.NEXT_TAB) sessions.next() else sessions.previous(); app.nav = Nav.SESSIONS; true
        }
        AppShortcut.FILES -> if (activeId != null) { app.nav = Nav.SESSIONS; sessions.toggleFiles(); true } else false
        AppShortcut.FORWARDS -> if (activeId != null) { app.nav = Nav.SESSIONS; sessions.toggleForwards(); true } else false
        AppShortcut.DISCONNECT -> if (activeId != null && onSessions) { engine?.requestDisconnect(activeId) ?: sessions.disconnect(activeId); true } else false
        AppShortcut.SETTINGS -> { app.nav = Nav.SETTINGS; true }
        AppShortcut.FIND -> if (activeId != null && onSessions) { sessions.showFind(); true } else false
        AppShortcut.DUPLICATE -> if (activeId != null && onSessions && engine != null) { engine.duplicate(activeId); true } else false
        AppShortcut.REOPEN_CLOSED -> if (engine != null && engine.closedTabs.isNotEmpty()) { app.nav = Nav.SESSIONS; engine.reopenClosed(); true } else false
        else -> onSessions && engine?.paneAction(s) == true
    }
}

/** The main window (also used by the screenshot harness with a temp data dir; [instance] null there). */
@Composable
fun ApplicationScope.ConsoluWindow(app: AppState, instance: SingleInstance?, onExit: () -> Unit, onReady: (ComposeWindow) -> Unit = {}) {
    StartupMarks.mark("compose")
    // Every size the ICO has, so Windows picks a sharp one for the title bar (16/20/24), Alt+Tab (32+) and the taskbar.
    val icons = remember { WindowIcons.get() }
    val icon = icons.lastOrNull()
    StartupMarks.mark("icons")
    run {
        // Bounds remembered per monitor layout; a window that would open off screen is centred instead (WindowMemory).
        val saved = remember { WindowMemory.restore(app.prefs.get()) }
        val state = rememberWindowState(
            placement = if (saved.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            position = if (saved.x != null && saved.y != null) WindowPosition(saved.x.dp, saved.y.dp) else WindowPosition(androidx.compose.ui.Alignment.Center),
            size = DpSize(saved.width.dp, saved.height.dp),
        )
        fun saveBounds() {
            if (state.isMinimized || state.placement == WindowPlacement.Fullscreen) return
            val p = state.position
            val maximized = state.placement == WindowPlacement.Maximized
            if (!maximized && !p.isSpecified) return
            val b = DesktopPrefs.WindowBounds(if (p.isSpecified) p.x.value.toInt() else 80, if (p.isSpecified) p.y.value.toInt() else 80,
                state.size.width.value.toInt(), state.size.height.value.toInt(), maximized)
            // straight to the store: no prefsRev bump, so moving the window doesn't recompose the app
            app.prefs.update { WindowMemory.remember(it, b) }
        }
        fun quit() {
            saveBounds()
            com.lulabs.consolu.desktop.session.TabRestoreHook.atQuit(app)
            try { app.sessions?.shutdown() } catch (_: Exception) { }
            instance?.release()
            onExit()
        }
        fun requestQuit() {
            val live = app.sessions?.tabs.orEmpty().count { it.state == TabState.CONNECTED || it.state == TabState.CONNECTING }
            val unsaved = (app.sessions as? com.lulabs.consolu.desktop.session.SessionEngine)?.editors?.dirty().orEmpty()
            if (unsaved.isNotEmpty()) {
                // always asked (whatever "confirm on exit" says): quitting would lose the edits
                app.confirm(tr("exit.title"), trn("exit.unsaved", unsaved.size), tr("exit.quit")) { quit() }
            } else if (live > 0 && app.stores.settings.get().confirmOnExit) {
                app.confirm(tr("exit.title"), trn("exit.body", live), tr("exit.quit")) { quit() }
            } else quit()
        }

        Window(
            onCloseRequest = ::requestQuit, state = state, title = tr("app.name"),
            icon = icon?.let { remember { BitmapPainter(it.toComposeImageBitmap()) } },
            onPreviewKeyEvent = { handleShortcut(app, it) },
        ) {
            StartupMarks.mark("window")
            LaunchedEffect(Unit) {
                com.lulabs.consolu.desktop.ui.common.FocusVisible.install()
                window.minimumSize = Dimension(WindowMemory.MIN_W, WindowMemory.MIN_H)
                // 1.24.0: and kept there when Windows lets the window go smaller (seen at a high display scale)
                com.lulabs.consolu.desktop.platform.MinSizeGuard.install(window)
                if (icons.isNotEmpty()) window.iconImages = icons
                FilePicker.owner = window
                CrashReporter.owner = window
                window.addWindowFocusListener(object : WindowAdapter() {
                    override fun windowGainedFocus(e: WindowEvent?) { app.refreshSystemTheme(); com.lulabs.consolu.desktop.platform.GlobalHotkey.recheck() }
                })
                // maximize / restore / un-minimize: one full redraw of the window once the new size is laid out
                com.lulabs.consolu.desktop.platform.WindowChrome.redrawOnStateChange(window)
                window.dropTarget = object : DropTarget() {
                    override fun drop(e: DropTargetDropEvent) {
                        try {
                            e.acceptDrop(DnDConstants.ACTION_COPY)
                            @Suppress("UNCHECKED_CAST")
                            val files = e.transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<File>
                            val f = files?.firstOrNull()
                            when {
                                f == null -> {}
                                f.name.endsWith(com.lulabs.consolu.core.power.BackupCodec.FILE_EXTENSION, true) -> openBackupImport(app, f)
                                f.length() in 1..65_536 -> importKeyFile(app, f)
                                else -> app.toast(tr("drop.unknown"))
                            }
                            e.dropComplete(f != null)
                        } catch (_: Exception) { e.dropComplete(false) }
                    }
                }
            }
            // Second launch → bring this window forward.
            LaunchedEffect(Unit) {
                while (true) {
                    delay(250)
                    // the file check runs off the UI thread (a slow / network profile disk must not stall frames)
                    val asked = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { instance?.consumeFocusRequest() == true }
                    if (asked) {
                        if (state.isMinimized) state.isMinimized = false
                        Foreground.bring(window)
                        AppLog.info("second launch: focused the open window")
                    }
                }
            }
            // 1.3.0: the show / hide key from any app (Settings → Keyboard, off by default)
            val summonKey = app.desktopPrefs.summonKey
            LaunchedEffect(summonKey) {
                com.lulabs.consolu.desktop.platform.GlobalHotkey.apply(summonKey) {
                    com.lulabs.consolu.desktop.platform.GlobalHotkey.toggle(window, { state.isMinimized }, { m -> state.isMinimized = m })
                }
            }
            androidx.compose.runtime.DisposableEffect(Unit) { onDispose { com.lulabs.consolu.desktop.platform.GlobalHotkey.stop() } }
            // Remember the window as it moves / resizes / maximises (debounced), not only on a clean quit.
            LaunchedEffect(Unit) {
                snapshotFlow { Triple(state.position, state.size, state.placement) }.drop(1).collectLatest {
                    delay(700)
                    saveBounds()
                }
            }
            app.prefsRev
            val accent = if (app.desktopPrefs.accent == "windows") Platform.systemAccent() else null
            val tokens = tokensFor(app.darkNow, accent)
            // Title bar follows the app theme (dark caption on the dark theme; Win11: the rail colour, rounded corners), on the
            // main window and on every dialog / editor window the app opens (0.1.11).
            // After the first frame: the native window must exist before DWM attributes can be set.
            LaunchedEffect(tokens.dark, tokens.surface, tokens.text, tokens.line) {
                withFrameNanos { }
                WindowChrome.follow(window, tokens.dark, tokens.surface.toArgb() and 0xFFFFFF, tokens.text.toArgb() and 0xFFFFFF, tokens.line.toArgb() and 0xFFFFFF)
            }
            key(app.lang) {
                ConsoluTheme(tokens) { com.lulabs.consolu.desktop.ui.common.TextFocus.Track { Shell(app) } }
            }
            StartupMarks.mark("composed")
            // Declared after the title-bar effect so the smoke line / first-frame log see the applied chrome.
            LaunchedEffect(Unit) {
                withFrameNanos { }
                onReady(window)
            }
        }
    }
}


/** JVM-uptime timestamps of the startup phases (logged with the first frame; install-check reads them from smoke.txt). */
object StartupMarks {
    private val marks = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val order = java.util.concurrent.CopyOnWriteArrayList<String>()
    fun mark(name: String) {
        val ms = try { java.lang.management.ManagementFactory.getRuntimeMXBean().uptime } catch (_: Throwable) { -1L }
        if (marks.putIfAbsent(name, ms) == null) order.add(name)
    }
    /** "main=210 log=260 state=480 engine=520 frame=1900". */
    fun line(): String = order.joinToString(" ") { "$it=${marks[it]}" }
}

/**
 * Loads what the first window needs (Skia native library, AWT toolkit + graphics environment, Skia's font manager) on a
 * background thread while the main thread reads the data folder, so the two overlap instead of running back to back.
 * Each step is idempotent and thread-safe; a failure here is ignored (the window path loads the same things itself).
 */
object StartupWarmup {
    fun start() {
        if (System.getProperty("consolu.warmup") == "0") return
        // the window icons (ImageIO + 9 PNG decodes) on their own thread, ready before the window asks for them
        if (System.getProperty("consolu.warmIcons") != "0") Thread({ WindowIcons.get(); StartupMarks.mark("warm-icons") }, "startup-icons").apply { isDaemon = true }.start()
        Thread({
            try { org.jetbrains.skiko.Library.load() } catch (_: Throwable) { }
            StartupMarks.mark("warm-skia")
            try { java.awt.Toolkit.getDefaultToolkit(); java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice } catch (_: Throwable) { }
            try { org.jetbrains.skia.FontMgr.default.matchFamilyStyle("Segoe UI", org.jetbrains.skia.FontStyle.NORMAL) } catch (_: Throwable) { }
            // 1.24.0: the Swing menus' and find bar's fonts (which Chinese faces are installed), before the first right-click
            StartupMarks.mark("warm-fonts-start")
            com.lulabs.consolu.desktop.ui.theme.SwingFonts.warm()
            StartupMarks.mark("warm-fonts")
            StartupMarks.mark("warm-done")
        }, "startup-warmup").apply { isDaemon = true; priority = Thread.NORM_PRIORITY }.start()
    }
}

/** Every size the ICO has, decoded once (by the warm-up thread when it wins the race, else by the window). */
object WindowIcons {
    private val icons: List<java.awt.image.BufferedImage> by lazy {
        listOf(16, 20, 24, 32, 40, 48, 64, 128, 256).mapNotNull { n -> AppState::class.java.getResourceAsStream("/icon/consolu-$n.png")?.use { ImageIO.read(it) } }
    }
    fun get(): List<java.awt.image.BufferedImage> = try { icons } catch (_: Throwable) { emptyList() }
}
