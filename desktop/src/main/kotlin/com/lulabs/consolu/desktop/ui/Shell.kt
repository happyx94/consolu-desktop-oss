package com.lulabs.consolu.desktop.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.ui.common.EmptyState
import com.lulabs.consolu.desktop.ui.common.PrimaryButton
import com.lulabs.consolu.desktop.ui.common.QuietButton
import com.lulabs.consolu.desktop.ui.common.focusRing
import com.lulabs.consolu.desktop.ui.common.probe
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.contentDescription
import com.lulabs.consolu.desktop.ui.hosts.HostsScreen
import com.lulabs.consolu.desktop.ui.keys.KeysScreen
import com.lulabs.consolu.desktop.ui.settings.SettingsScreen
import com.lulabs.consolu.desktop.ui.snippets.SnippetsScreen
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import kotlinx.coroutines.delay

/**
 * Window-level shortcuts (wired from the Window's onPreviewKeyEvent). They see keys only while a Compose element has
 * the focus: with the terminal focused, [com.lulabs.consolu.desktop.term.TerminalShortcuts] claims the Ctrl+Shift
 * variants and tab cycling, and plain Ctrl+T / Ctrl+W / Ctrl+K go to the remote shell. Outside the terminal plain
 * Ctrl+T / Ctrl+K open the palette and Ctrl+W closes the active tab.
 */
/**
 * Ctrl+/ was claimed outside the terminal: its AWT KEY_TYPED ('/' or ^_) comes separately and would land in the focused
 * text field (the Hosts search), so an AWT dispatcher (ahead of Compose) drops that one event.
 */
@Volatile private var slashTyped = false
private val slashGuard by lazy {
    java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher { ev ->
        if (!slashTyped) return@addKeyEventDispatcher false
        when {
            ev.id == java.awt.event.KeyEvent.KEY_TYPED && (ev.keyChar == '/' || ev.keyChar.code == 0x1F) -> { slashTyped = false; true }
            ev.id == java.awt.event.KeyEvent.KEY_RELEASED && ev.keyCode == java.awt.event.KeyEvent.VK_SLASH -> { slashTyped = false; false }
            else -> false
        }
    }
}

fun handleShortcut(app: AppState, e: KeyEvent): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    if (com.lulabs.consolu.desktop.term.Keymap.capturing) return false
    if (e.key == Key.Escape) return app.escape()
    val inTerminal = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner is com.jediterm.terminal.ui.TerminalPanel
    // 0.1.19: the user's keys first (Settings → Keyboard); the terminal's own dispatcher handles them while it has the keyboard
    if (!inTerminal) {
        val chord = (e.nativeKeyEvent as? java.awt.event.KeyEvent)?.let { com.lulabs.consolu.desktop.term.KeyChord.of(it) }
        val a = com.lulabs.consolu.desktop.term.Keymap.lookup(chord)
        // pane keys (Ctrl+Shift+Z, Alt+Arrow …) stay the field's while one has the keyboard (redo, word moves)
        val fieldKey = a != null && com.lulabs.consolu.desktop.term.Keymap.META[a]?.paneOnly == true && com.lulabs.consolu.desktop.ui.common.TextFocus.typing()
        if (a != null && !fieldKey && com.lulabs.consolu.desktop.runAppShortcut(app, a, inTerminal = false)) return true
    }
    if (!e.isCtrlPressed || e.isAltPressed || e.isMetaPressed) return false
    val s = app.sessions
    val shift = e.isShiftPressed
    // fixed keys outside the terminal (no shell to send them to): Ctrl+T / Ctrl+K palette, Ctrl+W close, Ctrl+1…9, Ctrl+/
    return when (e.key) {
        Key.T -> if (!shift && !inTerminal) { openPalette(app); true } else false
        Key.K -> if (!shift && !inTerminal) { openPalette(app); true } else false
        Key.W -> if (!shift && !inTerminal) {
            val id = s?.activeId
            if (id != null && app.nav == Nav.SESSIONS) { (s as? com.lulabs.consolu.desktop.session.SessionEngine)?.requestClose(listOf(id)) ?: s.close(id); true } else false
        } else false
        // Ctrl+1…9 = tab n (9 = last); in the terminal the terminal's own dispatcher decides (Settings switch)
        Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine ->
            if (!shift && !inTerminal && s != null) {
                val n = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine).indexOf(e.key) + 1
                if (s.jumpTo(n)) { app.nav = Nav.SESSIONS; true } else false
            } else false
        // 0.1.16 cheat-sheet; in the terminal Ctrl+/ stays the shell's (^_ = undo in bash / emacs): palette → Keyboard shortcuts
        Key.Slash -> if (!shift && !inTerminal) { slashGuard; slashTyped = true; openShortcuts(app); true } else false
        else -> false
    }
}

@Composable
fun Shell(app: AppState) {
    val t = LocalTokens.current
    val sessions = app.sessions
    val tabs = sessions?.tabs.orEmpty()
    // Last-connect status per host (Hosts list) + leave the Sessions view when the last tab closes.
    // 0.1.17: hosts whose session was live on the last pass; one that has none now just ended → its card says "just now"
    val wasLive = remember { arrayOf(emptySet<String>()) }
    LaunchedEffect(tabs.map { it.id to it.state }) {
        val live = HostUse.live(tabs.map { it.hostId to it.state })
        for (h in HostUse.ended(wasLive[0], live)) app.stores.hosts.markConnected(h)
        wasLive[0] = live
        for (tab in tabs) {
            val h = tab.hostId ?: continue
            when (tab.state) { TabState.CONNECTED -> app.recordResult(h, true); TabState.FAILED -> app.recordResult(h, false); else -> {} }
        }
        if (tabs.isEmpty() && app.nav == Nav.SESSIONS) app.nav = Nav.HOSTS
    }
    Box(Modifier.fillMaxSize().background(t.bg)) {
        Row(Modifier.fillMaxSize()) {
            Rail(app, tabs.size)
            Box(Modifier.width(1.dp).fillMaxHeight().background(t.line))
            Column(Modifier.fillMaxSize()) {
                if (app.loadProblems.isNotEmpty() && !app.problemsDismissed) ProblemBanner(app)
                Box(Modifier.fillMaxSize()) {
                    when (app.nav) {
                        Nav.SESSIONS -> if (sessions != null) sessions.Area(Modifier.fillMaxSize()) else EngineMissing(app)
                        Nav.HOSTS -> HostsScreen(app)
                        Nav.KEYS -> KeysScreen(app)
                        Nav.SNIPPETS -> SnippetsScreen(app)
                        Nav.SETTINGS -> SettingsScreen(app)
                    }
                }
            }
        }
        // 0.1.14: editor windows live at the shell level, not inside the Sessions view. They used to be composed by
        // SessionArea, so leaving Sessions (Hosts, Settings, ...) closed every editor window and coming back (a click
        // on the Sessions rail item, Ctrl+Shift+E, a tab switch from the palette) created them again: brand-new
        // windows that opened on top of the main window and took the keyboard, so typing went into the editor.
        (sessions as? com.lulabs.consolu.desktop.session.SessionEngine)?.let { com.lulabs.consolu.desktop.edit.EditorWindowsHost(it.editors) }
        // Dialog stack + snackbar. Over a live session dialogs go in their own (transparent, undecorated) window and the
        // snackbar moves to the tab strip: the terminal is a heavyweight Swing component, and interop blending (which
        // would let Compose draw over it) is experimental and off on Windows PCs without Direct3D.
        val overTerminal = app.nav == Nav.SESSIONS && tabs.isNotEmpty()
        for (m in app.modals.toList()) {
            key(m.id) { if (overTerminal) ModalWindow(app, m) else ModalLayer(app, m) }
        }
        if (overTerminal) SessionSnack(app, Modifier.align(Alignment.TopEnd)) else Snack(app, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun ModalLayer(app: AppState, m: com.lulabs.consolu.desktop.app.Modal) {
    val t = LocalTokens.current
    Box(
        // a click on the scrim closes; a tap handler, not clickable: clickable also took Space / Enter key presses that the
        // focused field didn't use, so a space typed in the palette over a session closed it ("new host" never got past "new")
        Modifier.fillMaxSize().then(if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) Modifier.testTag("modal-layer") else Modifier) // sweep audit: the dialog on top (harness only)
            .background(t.scrim).pointerInput(m.id) { detectTapGestures(onTap = { if (m.dismissOnEsc) app.close(m.id) }) },
        contentAlignment = if (m.tag == "palette") Alignment.TopCenter else Alignment.Center,
    ) {
        // a click on the card itself (not on one of its controls) stays there
        Box(Modifier.padding(top = if (m.tag == "palette") 90.dp else 24.dp, bottom = 24.dp, start = 24.dp, end = 24.dp)) {
            Box(Modifier.pointerInput(Unit) { detectTapGestures { } }) { m.content { app.close(m.id) } }
        }
    }
}

/**
 * Per-pixel transparent overlay windows: on Windows (DWM always composites). Elsewhere only with
 * -Dconsolu.overlay.translucent=1 (an X server without a compositor would paint the transparent parts black).
 */
private val translucent: Boolean by lazy {
    if (!com.lulabs.consolu.desktop.platform.Platform.isWindows && System.getProperty("consolu.overlay.translucent") != "1") return@lazy false
    try {
        java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
            .isWindowTranslucencySupported(java.awt.GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)
    } catch (_: Throwable) { false }
}

/** The main window's on-screen bounds (logical units = dp). */
private fun ownerBounds(): java.awt.Rectangle {
    val w = com.lulabs.consolu.desktop.platform.FilePicker.owner ?: return java.awt.Rectangle(80, 80, 1280, 800)
    return try { if (w.isShowing) java.awt.Rectangle(w.locationOnScreen, w.size) else w.bounds } catch (_: Exception) { w.bounds }
}

/** A modal in a window laid exactly over the main window: scrim + card, like [ModalLayer], but above the terminal. */
@Composable
private fun ModalWindow(app: AppState, m: com.lulabs.consolu.desktop.app.Modal) {
    val t = LocalTokens.current
    val b = remember { ownerBounds() }
    val state = rememberDialogState(position = WindowPosition(b.x.dp, b.y.dp), size = DpSize(b.width.dp, b.height.dp))
    // give the keyboard back to whoever had it (usually the terminal) when the dialog goes away
    val prevFocus = remember { java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            val prev = prevFocus
            if (prev != null) javax.swing.SwingUtilities.invokeLater {
                if (prev.isShowing && app.modals.isEmpty()) { javax.swing.SwingUtilities.getWindowAncestor(prev)?.toFront(); prev.requestFocus() }
            }
        }
    }
    DialogWindow(
        onCloseRequest = { app.close(m.id) }, state = state, title = tr("app.name"), undecorated = true, transparent = translucent, resizable = false,
        onPreviewKeyEvent = { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) app.escape() else false },
    ) {
        Box(Modifier.fillMaxSize().background(if (translucent) Color.Transparent else t.bg)) { ModalLayer(app, m) }
    }
}

/**
 * The snackbar while a session is on screen: a compact pill on the right of the tab strip, i.e. Compose content that
 * never overlaps the (heavyweight) terminal and never takes the keyboard from it. (A separate toast window was tried:
 * showing it moved the focus away from the terminal under X11.)
 */
@Composable
private fun SessionSnack(app: AppState, modifier: Modifier) {
    val t = LocalTokens.current
    val msg = app.snack ?: return
    val id = app.snackId
    val action = app.snackAction
    LaunchedEffect(id) { delay(if (action != null) NOTICE_MS else 3800); if (app.snackId == id) app.snack = null }
    Box(modifier.padding(top = 5.dp, end = 12.dp).widthIn(max = 640.dp).height(30.dp).probe("snack")
        .clip(RoundedCornerShape(15.dp)).snackClick(app, action)
        .background(if (t.dark) Color(0xFFE9EDF2) else Color(0xFF1B2028), RoundedCornerShape(15.dp))
        .border(1.dp, t.line, RoundedCornerShape(15.dp)).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        SnackText(msg, action != null, 13.sp, 1, app.snackActionLabel, app)
    }
}

/** How long a notice with an action (bell / command finished in another tab) stays. */
private const val NOTICE_MS = 8000L

/**
 * A snackbar with an action is a button: click = the action (e.g. go to the tab that rang). With two actions (1.16.0)
 * each label is its own button instead ([SnackText]).
 */
private fun Modifier.snackClick(app: AppState, action: (() -> Unit)?): Modifier = if (action == null || app.snackAction2 != null) this else
    this.pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon.Hand).probe("snack-action")
        .clickable(role = androidx.compose.ui.semantics.Role.Button) { app.snackClicked() }

@Composable
private fun SnackText(msg: String, action: Boolean, size: androidx.compose.ui.unit.TextUnit, lines: Int, label: String? = null,
                      app: AppState? = null) {
    val fg = if (LocalTokens.current.dark) Color(0xFF10141A) else Color(0xFFF2F4F7)
    val second = app?.snackAction2?.let { app.snackActionLabel2 }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(msg, Modifier.weight(1f, fill = false), color = fg, fontSize = size, maxLines = lines,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if (action && second != null && app != null) {
            // two actions: each label is a button of its own
            fun Modifier.button(probe: String, go: () -> Unit) = this.pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon.Hand)
                .probe(probe).clip(RoundedCornerShape(6.dp)).clickable(role = androidx.compose.ui.semantics.Role.Button) { go() }
                .padding(horizontal = 6.dp, vertical = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(label ?: tr("termx.banner.show"), Modifier.button("snack-action") { app.snackClicked() }, color = fg, fontSize = size,
                fontWeight = FontWeight.Bold, maxLines = 1)
            Text(second, Modifier.button("snack-action2") { app.snackClicked2() }, color = fg, fontSize = size, fontWeight = FontWeight.Bold, maxLines = 1)
        } else if (action) {
            Spacer(Modifier.width(12.dp))
            Text(label ?: tr("termx.banner.show"), color = fg, fontSize = size, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun key(k: Any, content: @Composable () -> Unit) = androidx.compose.runtime.key(k) { content() }

@Composable
private fun Rail(app: AppState, openTabs: Int) {
    val t = LocalTokens.current
    Column(Modifier.width(92.dp).fillMaxHeight().background(t.surface).padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AppMark()
        Spacer(Modifier.height(10.dp))
        // 0.1.16: a dot on Sessions while you're elsewhere and a tab has an unseen bell / finished command
        val bell = app.nav != Nav.SESSIONS && (app.sessions as? com.lulabs.consolu.desktop.session.SessionEngine)?.anyBellBadge == true
        // 0.1.17: Sessions is always there (it used to vanish with the last tab and every item below moved up under the
        // pointer: a click aimed at Hosts landed on Keys). With no tab open it's dimmed and opens the host picker.
        if (openTabs > 0) RailItem(app, Nav.SESSIONS, Icons.Outlined.Terminal, tr("nav.sessions"), badge = openTabs, bell = bell)
        // (pointer tooltip, not one above the item: up here it would land on the item itself; no terminal to cover now)
        else com.lulabs.consolu.desktop.ui.common.Tip(tr("ux.rail.sessions.empty")) {
            RailItemBody(app, Nav.SESSIONS, Icons.Outlined.Terminal, tr("nav.sessions"), 0, bell, dimmed = true) { openPalette(app) }
        }
        RailItem(app, Nav.HOSTS, Icons.Outlined.Dns, tr("nav.hosts"))
        RailItem(app, Nav.KEYS, Icons.Outlined.Key, tr("nav.keys"))
        RailItem(app, Nav.SNIPPETS, Icons.Outlined.Code, tr("nav.snippets"))
        Spacer(Modifier.weight(1f))
        RailItem(app, Nav.SETTINGS, Icons.Outlined.Settings, tr("nav.settings"), shortcut = "Ctrl+,")
    }
}

/** The Consolu mark (the launcher glyph: amber prompt chevron + cursor on the ink tile). */
@Composable
fun AppMark(size: Int = 40) {
    val shape = RoundedCornerShape((size * 0.26f).dp)
    androidx.compose.foundation.Canvas(Modifier.size(size.dp).clip(shape).border(1.dp, LocalTokens.current.line, shape)) {
        val s = this.size.width / 96f
        fun x(v: Float) = (v - 6f) * s
        drawRect(Color(0xFF10141A))
        drawRect(Color(0xFF141920), topLeft = androidx.compose.ui.geometry.Offset(0f, x(78f)), size = androidx.compose.ui.geometry.Size(this.size.width, this.size.height - x(78f)))
        val amber = Color(0xFFF4B544)
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 8.4f * s, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        val p = androidx.compose.ui.graphics.Path().apply { moveTo(x(36.5f), x(39.5f)); lineTo(x(51f), x(54.5f)); lineTo(x(36.5f), x(69.5f)) }
        drawPath(p, amber, style = stroke)
        drawLine(amber, androidx.compose.ui.geometry.Offset(x(58.5f), x(69.5f)), androidx.compose.ui.geometry.Offset(x(72f), x(69.5f)), strokeWidth = 8.4f * s, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

@Composable
private fun RailItem(app: AppState, nav: Nav, icon: ImageVector, label: String, badge: Int = 0, shortcut: String? = null, bell: Boolean = false) {
    if (shortcut != null) com.lulabs.consolu.desktop.ui.common.Tip("$label  ($shortcut)", aboveWithin = 84.dp) { RailItemBody(app, nav, icon, label, badge, bell) }
    else RailItemBody(app, nav, icon, label, badge, bell)
}

@Composable
private fun RailItemBody(app: AppState, nav: Nav, icon: ImageVector, label: String, badge: Int, bell: Boolean = false, dimmed: Boolean = false, onClick: (() -> Unit)? = null) {
    val t = LocalTokens.current
    val on = app.nav == nav && !dimmed
    val src = remember { MutableInteractionSource() }
    Column(Modifier.width(80.dp).probe("rail:" + nav.name).focusRing(src, 12.dp, outside = false).clip(RoundedCornerShape(12.dp))
        .clickable(interactionSource = src, indication = androidx.compose.foundation.LocalIndication.current, role = androidx.compose.ui.semantics.Role.Tab) { if (onClick != null) onClick() else app.nav = nav }
        .padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            Box(Modifier.width(56.dp).height(32.dp).background(if (on) t.accentSoft else Color.Transparent, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, label, tint = if (on) t.accentText else if (dimmed) t.faint else t.muted, modifier = Modifier.size(22.dp))
            }
            if (badge > 0) Box(Modifier.align(Alignment.TopEnd).size(18.dp).background(t.accent, CircleShape), contentAlignment = Alignment.Center) {
                Text(badge.toString(), color = t.onAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            if (bell) Box(Modifier.align(Alignment.TopStart).padding(start = 2.dp, top = 1.dp).size(10.dp).probe("rail-bell")
                .background(t.err, CircleShape).border(2.dp, t.surface, CircleShape)
                .semantics { contentDescription = tr("termx.rail.bell") })
        }
        Spacer(Modifier.height(4.dp))
        Text(label, color = if (on) t.text else if (dimmed) t.faint else t.muted, fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ProblemBanner(app: AppState) {
    val t = LocalTokens.current
    Row(Modifier.fillMaxWidth().background(t.errSoft).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.WarningAmber, null, tint = t.err, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(tr("banner.load_problem"), color = t.text, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
            Text(app.loadProblems.joinToString(" · "), color = t.muted, fontSize = 12.5.sp, maxLines = 2)
        }
        QuietButton(tr("banner.folder")) { com.lulabs.consolu.desktop.platform.Platform.openFolder(app.dir) }
        QuietButton(tr("banner.dismiss"), color = t.muted) { app.problemsDismissed = true }
    }
}

@Composable
private fun EngineMissing(app: AppState) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        EmptyState(Icons.Outlined.Terminal, tr("engine.missing"), app.engineProblem ?: "") {
            PrimaryButton(tr("nav.hosts")) { app.nav = Nav.HOSTS }
        }
    }
}

@Composable
private fun Snack(app: AppState, modifier: Modifier) {
    val t = LocalTokens.current
    val msg = app.snack ?: return
    val id = app.snackId
    val action = app.snackAction
    LaunchedEffect(id) { delay(if (action != null) NOTICE_MS else 3800); if (app.snackId == id) app.snack = null }
    Box(modifier.padding(bottom = 24.dp)) { SnackCard(app, msg, action) }
}

@Composable
private fun SnackCard(app: AppState, msg: String, action: (() -> Unit)?) {
    val t = LocalTokens.current
    Box(Modifier.widthIn(max = 640.dp).probe("snack").clip(RoundedCornerShape(12.dp)).snackClick(app, action)
        .background(if (t.dark) Color(0xFFE9EDF2) else Color(0xFF1B2028), RoundedCornerShape(12.dp))
        .border(1.dp, t.line, RoundedCornerShape(12.dp)).padding(horizontal = 18.dp, vertical = 12.dp)) {
        SnackText(msg, action != null, 14.sp, 2, app.snackActionLabel, app)
    }
}

/** 0.1.17: which saved hosts have a live session, and whose session just ended (pure; HostUseTest). */
object HostUse {
    fun live(tabs: List<Pair<String?, TabState>>): Set<String> = tabs.filter { it.second == TabState.CONNECTED }.mapNotNull { it.first }.toSet()
    /** Hosts live on the previous pass and not now (tab closed or disconnected): their last use is now. */
    fun ended(before: Set<String>, now: Set<String>): Set<String> = before - now
}
