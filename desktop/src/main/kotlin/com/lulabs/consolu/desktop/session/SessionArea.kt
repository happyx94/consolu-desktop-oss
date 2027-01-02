package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.desktop.ui.common.UiProbe
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VerticalSplit
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.zIndex
import com.lulabs.consolu.desktop.ui.common.probe
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.Terminal
import com.lulabs.consolu.desktop.ui.common.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.lulabs.consolu.desktop.ui.common.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.lulabs.consolu.desktop.ui.common.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.fwd.ForwardsPanel
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.i18n.trn
import com.lulabs.consolu.desktop.sftp.FilesPanel
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import com.lulabs.consolu.desktop.ui.theme.Tokens
import com.lulabs.consolu.service.FailureCause
import com.lulabs.consolu.service.Prompt
import com.lulabs.consolu.service.SessionState
import kotlinx.coroutines.delay

/** Status colours shared by the tab strip and panels. */
object SessionColors {
    val connected = Color(0xFF3FB77A)
    val connecting = Color(0xFFE0A030)
    val failed = Color(0xFFE5534B)
}

/** Fast, subtle motion everywhere in the session chrome (≤ 150 ms). */
private const val ANIM_MS = 120

@Composable
internal fun SessionArea(engine: SessionEngine, modifier: Modifier) {
    // the shell's own dark/light signal (ConsoluTheme tokens: System → Windows theme, refreshed on window focus)
    val dark = LocalTokens.current.dark
    SideEffect {
        if (engine.dark != dark) {
            engine.dark = dark
            engine.tabObjects.forEach { it.terminal?.setDark(dark) }
        }
    }
    LaunchedEffect(Unit) { while (true) { delay(400); engine.prompts.prune() } }

    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        Column(modifier.background(MaterialTheme.colorScheme.background)) {
            val tab = engine.tabById(engine.activeId)
            ChromeRow(engine, tab)
            Box(Modifier.fillMaxWidth().height(1.dp).background(LocalTokens.current.line))
            BroadcastBanner(engine, tab)
            // keyed by the tab (group), not the pane: moving the focus between panes keeps every terminal in place
            if (tab == null) EmptyState() else key(tab.group) { TabContent(engine, tab) }
        }
    }
    engine.prompts.current()?.let { p -> key(p) { PromptDialog(engine, p) } }
    // 1.22.0: Tell me when text shows (tab menu)
    engine.watchAsk?.let { id -> key(id) { WatchDialog(engine, id) } }
    // editor windows are composed by the Shell (0.1.14), so they outlive a switch to Hosts / Settings
}

/**
 * 1.22.0: "Tell me when text shows": the text to watch the pane's output for. Its own small window (the terminal is
 * heavyweight, so a field drawn over it wouldn't get the keys). Enter starts watching, Esc cancels.
 */
@Composable
private fun WatchDialog(engine: SessionEngine, id: String) {
    val tab = engine.tabById(id)
    fun done() { if (engine.watchAsk == id) engine.watchAsk = null; engine.tabById(id)?.terminal?.focus() }
    if (tab == null || tab.terminal == null) { SideEffect { done() }; return }
    var v by remember { mutableStateOf(tab.watching ?: "") }
    val ok = com.lulabs.consolu.desktop.term.TextWatch.clean(v) != null
    val fr = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(id) { delay(80); try { fr.requestFocus() } catch (_: Exception) { } }
    fun go() { if (ok && engine.watchFor(id, v)) done() }
    // 1.23.0: 270 squeezed the field on Windows (the two-line note is taller in Segoe UI): the text inside it was cut off
    // and typing looked like nothing happened. Room for the whole field now; AppDialog scrolls if a font is taller still.
    AppDialog(tr("watch.title"), onDismiss = { done() }, width = 480, height = 330, buttons = {
        TextButton(onClick = { done() }, modifier = Modifier.probe("watch-cancel")) { Text(tr("common.cancel")) }
        Button(onClick = { go() }, enabled = ok, modifier = Modifier.probe("watch-ok")) { Text(tr("watch.ok")) }
    }) {
        Text(tr("watch.body", tab.title), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.material3.OutlinedTextField(v, { v = it.take(com.lulabs.consolu.desktop.term.TextWatch.MAX) }, singleLine = true,
            placeholder = { Text(tr("watch.placeholder")) },
            modifier = Modifier.fillMaxWidth().focusRequester(fr).probe("watch-field").onPreviewKeyEvent { e ->
                if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown &&
                    (e.key == androidx.compose.ui.input.key.Key.Enter || e.key == androidx.compose.ui.input.key.Key.NumPadEnter)) { go(); true } else false
            })
    }
}

/**
 * 1.22.0: the pane is watching its output for [text]: a small chip above the terminal says what, and its × stops it.
 */
@Composable
private fun WatchChip(engine: SessionEngine, tab: Tab, text: String, textMax: Dp, onHint: (String?) -> Unit) =
    // 1.25.0 review: one chip at a time; a quiet wait behind it is named in the hint
    AskedChip(tr("watch.chip", text), tr("watch.chip.hint", text) + if (tab.quieting) "\n" + tr("watch.chip.also_quiet") else "",
        tr("watch.menu.stop"), "watch", textMax, onHint) { engine.stopWatch(tab.id) }

/** 1.25.0: the chip while the tab waits for its output to go quiet; × stops waiting. */
@Composable
private fun QuietChip(engine: SessionEngine, tab: Tab, textMax: Dp, onHint: (String?) -> Unit) {
    val secs = com.lulabs.consolu.desktop.term.QuietWatch.QUIET_SECONDS
    AskedChip(tr("quiet.chip"), tr("quiet.chip.hint", secs), tr("quiet.menu.stop"), "quiet", textMax, onHint) { engine.stopQuiet(tab.id) }
}

/** A chip for something the tab was asked to tell (probes "<probe>-chip" and "<probe>-stop"): [label], its [hint] on hover, × runs [stop]. */
@Composable
private fun AskedChip(label: String, hint: String, stopLabel: String, probe: String, textMax: Dp, onHint: (String?) -> Unit, stop: () -> Unit) {
    val t = LocalTokens.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    // 1.23.0 (review N10): only its own hint, as the server glance does: showing up doesn't clear another one
    var showing by remember { mutableStateOf(false) }
    LaunchedEffect(hovered, hint) {
        if (hovered) { onHint(hint); showing = true } else if (showing) { onHint(null); showing = false }
    }
    val hintTo = androidx.compose.runtime.rememberUpdatedState(onHint)
    DisposableEffect(Unit) { onDispose { if (showing) hintTo.value(null) } }
    com.lulabs.consolu.desktop.ui.common.ProbeShown("$probe-chip")
    if (UiProbe.enabled) androidx.compose.runtime.SideEffect { UiProbe.texts["$probe-chip"] = label }
    Row(Modifier.padding(horizontal = 4.dp).height(24.dp).clip(RoundedCornerShape(12.dp)).background(t.accentSoft).hoverable(hover)
        .probe("$probe-chip").semantics { contentDescription = hint }.padding(start = 10.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        // 1.23.0 (review N5): at most 160 dp, less when the window is narrow ([ChromeBudget])
        Text(label, color = t.accentText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = textMax))
        Box(Modifier.size(20.dp).clip(CircleShape).clickable { stop(); onHint(null) }.probe("$probe-stop"), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Close, stopLabel, Modifier.size(12.dp), tint = t.accentText)
        }
    }
}

/**
 * "Disconnect <host>?" with a labelled Don't ask again: the same in-window card as Quit (the shell's dialog stack puts
 * it above the terminal, in the app theme), not a native dialog with a second title bar.
 */
@Composable
internal fun DisconnectCard(engine: SessionEngine, id: String, close: () -> Unit) {
    val tab = engine.tabById(id)
    if (tab == null || tab.state != TabState.CONNECTED) { SideEffect { close(); engine.disconnectAsk = null }; return }
    var dontAsk by remember { mutableStateOf(false) }
    // the keyboard starts on Disconnect: Enter confirms what the shortcut asked for, Esc cancels, Tab cycles in the card
    val confirmFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(id) { delay(50); try { confirmFocus.requestFocus() } catch (_: Exception) { } }
    // Esc / scrim click close the card without [close]: clear the pending ask either way
    androidx.compose.runtime.DisposableEffect(id) { onDispose { if (engine.disconnectAsk == id) engine.disconnectAsk = null } }
    com.lulabs.consolu.desktop.ui.common.DialogCard(tr("ui.disc.title", tab.title), width = 460.dp, scroll = false, buttons = {
        com.lulabs.consolu.desktop.ui.common.QuietButton(tr("common.cancel"), color = LocalTokens.current.muted) { close() }
        com.lulabs.consolu.desktop.ui.common.DangerButton(tr("session.disconnect"), modifier = Modifier.focusRequester(confirmFocus)) {
            if (dontAsk) DisconnectConfirm.set(false)
            close()
            engine.disconnect(id)
        }
    }) {
        com.lulabs.consolu.desktop.ui.common.MutedText(tr("ui.disc.body"))
        com.lulabs.consolu.desktop.ui.hosts.CheckRow(tr("ui.disc.dont_ask"), dontAsk) { dontAsk = it }
    }
}

/** How a close request splits: tabs kept for their unsaved editors, tabs that will really close, and whether to ask. */
internal class CloseSplit<T>(val held: List<T>, val closing: List<T>, val ask: Boolean) {
    companion object {
        fun <T> of(tabs: List<T>, dirty: (T) -> Boolean, ask: (T) -> Boolean): CloseSplit<T> {
            val (held, closing) = tabs.partition(dirty)
            return CloseSplit(held, closing, closing.any(ask))
        }
    }
}

/** "Close tab?" for tabs whose session is still connected (tab ×, middle-click, Ctrl+Shift+W, tab menu). */
@Composable
internal fun CloseTabsCard(engine: SessionEngine, ids: List<String>, close: () -> Unit) {
    val tabs = ids.mapNotNull { engine.tabById(it) }
    val live = tabs.count { it.state == TabState.CONNECTED }
    if (tabs.isEmpty()) { SideEffect { close(); engine.closeAsk = null }; return }
    var dontAsk by remember { mutableStateOf(false) }
    val confirmFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(ids) { delay(50); try { confirmFocus.requestFocus() } catch (_: Exception) { } }
    androidx.compose.runtime.DisposableEffect(ids) { onDispose { if (engine.closeAsk == ids) engine.closeAsk = null } }
    // the panes of one split tab close as that one tab
    val groups = tabs.map { it.group }.distinct().size
    val one = tabs.size == 1 || groups == 1
    com.lulabs.consolu.desktop.ui.common.DialogCard(if (one) tr("ui.close.title", tabs[0].title) else tr("ui.close.title_n", groups), width = 460.dp, scroll = false, buttons = {
        com.lulabs.consolu.desktop.ui.common.QuietButton(tr("common.cancel"), color = LocalTokens.current.muted) { close(); engine.tabById(engine.activeId)?.terminal?.focus() }
        com.lulabs.consolu.desktop.ui.common.DangerButton(tr(if (one) "ui.close.confirm" else "ui.close.confirm_n"), modifier = Modifier.focusRequester(confirmFocus).probe("close-confirm")) {
            if (dontAsk) DisconnectConfirm.set(false)
            close()
            engine.closeTabs(tabs.map { it.id }, remember = true)
        }
    }) {
        com.lulabs.consolu.desktop.ui.common.MutedText(if (one) tr("ui.close.body") else trn("ui.close.body_n", live))
        com.lulabs.consolu.desktop.ui.hosts.CheckRow(tr("ui.disc.dont_ask"), dontAsk) { dontAsk = it }
    }
}

/**
 * "Paste N lines?" (any paste route, the remote didn't ask for bracketed paste): a preview of the first lines, then
 * Cancel / Paste as one line / Paste. Enter pastes, Esc cancels. "Don't ask again" = Settings → Terminal → the
 * multi-line paste check off (0.1.18: preview + one-line paste).
 */
@Composable
internal fun PasteCard(req: com.lulabs.consolu.desktop.term.PasteRequest, paste: (oneLine: Boolean) -> Unit, close: () -> Unit, refocus: () -> Unit) {
    val t = LocalTokens.current
    var dontAsk by remember { mutableStateOf(false) }
    val confirmFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val preview = remember(req) { req.preview }
    LaunchedEffect(req) { delay(50); try { confirmFocus.requestFocus() } catch (_: Exception) { } }
    fun go(one: Boolean) {
        if (dontAsk) com.lulabs.consolu.desktop.term.TerminalPrefs.get().update { it.copy(warnMultiLinePaste = false) }
        close(); paste(one); refocus()
    }
    com.lulabs.consolu.desktop.ui.common.DialogCard(tr("ui.paste.title", req.lines), width = 520.dp, scroll = false, buttons = {
        Box(Modifier.probe("paste-cancel")) { com.lulabs.consolu.desktop.ui.common.QuietButton(tr("common.cancel"), color = t.muted) { close(); refocus() } }
        Box(Modifier.probe("paste-one-line")) { com.lulabs.consolu.desktop.ui.common.QuietButton(tr("ui.paste.one_line"), color = t.text) { go(true) } }
        com.lulabs.consolu.desktop.ui.common.Button(onClick = { go(false) }, modifier = Modifier.focusRequester(confirmFocus).probe("paste-ok"),
            colors = ButtonDefaults.buttonColors(containerColor = t.accent, contentColor = t.onAccent)) {
            Text(tr("term.menu.paste"), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
        }
    }) {
        com.lulabs.consolu.desktop.ui.common.MutedText(tr("ui.paste.body"))
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).background(t.surface2, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .border(1.dp, t.line, androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 8.dp).probe("paste-preview")) {
            for (l in preview) Text(l.ifEmpty { " " }, color = t.text, fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono, fontSize = 12.sp,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            val more = req.lines - preview.size
            if (more > 0) Text(trn("ui.paste.more", more), color = t.muted, fontSize = 11.5.sp, modifier = Modifier.padding(top = 4.dp).probe("paste-more"))
        }
        com.lulabs.consolu.desktop.ui.hosts.CheckRow(tr("ui.disc.dont_ask"), dontAsk) { dontAsk = it }
    }
}

@Composable
private fun EmptyState() {
    val t = LocalTokens.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.Terminal, null, Modifier.size(40.dp), tint = t.muted)
            Text(tr("session.empty.title"), style = MaterialTheme.typography.titleMedium, color = t.text)
            Text(tr("session.empty.hint"), style = MaterialTheme.typography.bodyMedium, color = t.muted)
        }
    }
}

// ------------------------------------------------------------------------------------------------ the one chrome row

/**
 * The single row above the terminal: tabs (status dot, close) on the left, the active tab's actions on the right
 * (Files · Port forwards · Disconnect, or Cancel while connecting). Hints for whatever the mouse is over show in the
 * row itself, left of the actions: a Compose popup would be hidden under the heavyweight terminal.
 */
@Composable
private fun ChromeRow(engine: SessionEngine, active: Tab?) {
    val t = LocalTokens.current
    var hint by remember { mutableStateOf<String?>(null) }
    if (UiProbe.enabled) SideEffect { UiProbe.texts["chrome-hint"] = hint ?: "" }
    // 1.23.0: in a narrow window the tab strip keeps room for a tab and +, and the buttons on the right stay whole: the
    // watch chip, the server glance and the hover hint shrink (ellipsized) into what is left, instead of pushing the
    // tabs and Files / Forwards / Disconnect out of the window
    val density = androidx.compose.ui.platform.LocalDensity.current
    var rowW by remember { mutableStateOf(0) }
    var actionsW by remember { mutableStateOf(0) }
    val row = with(density) { rowW.toDp() }
    val chipShown = active?.watching != null || active?.quieting == true
    val room = ChromeBudget.of(row, chipShown)
    val hintMax = ChromeBudget.hint(row, with(density) { actionsW.toDp() }, chipShown)
    Row(Modifier.fillMaxWidth().height(40.dp).probe("chrome-row").onSizeChanged { rowW = it.width }.background(t.surface).focusTerminalOnBareClick(engine).padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            // one chip per tab; a split tab shows its focused (or last focused) pane
            val groups = engine.groupIds()
            val activeGroup = active?.group
            for ((i, g) in groups.withIndex()) key(g) {
                val tab = engine.shownPane(g)
                if (tab != null) TabChip(engine, tab, i, groups.size, g == activeGroup) { hint = it }
            }
            NewTabButton(engine) { hint = it }
        }
        AnimatedVisibility(hint != null && !engine.shell.snackShowing(), enter = fadeIn(tween(ANIM_MS)), exit = fadeOut(tween(ANIM_MS))) {
            Text(hint ?: "", color = t.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = hintMax).padding(horizontal = 8.dp))
        }
        if (active != null) Box(Modifier.onSizeChanged { actionsW = it.width }) { TabActions(engine, active, room) { hint = it } }
    }
}

/** Tooltip text of a tab: name · state · user@host. */
internal fun tabHint(tab: Tab, engine: SessionEngine? = null): String = listOf(tab.title, statusLine(tab, engine), tab.host.address).distinct().joinToString(" · ")

/** "+" at the end of the tab strip: the host palette (Ctrl+Shift+T / Ctrl+Shift+P). */
@Composable
private fun NewTabButton(engine: SessionEngine, onHint: (String?) -> Unit) {
    val t = LocalTokens.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val label = tr("uic.tab.new")
    val keys = com.lulabs.consolu.desktop.term.Keymap.label(com.lulabs.consolu.desktop.term.AppShortcut.NEW_TAB)
    LaunchedEffect(hovered, keys) { onHint(if (hovered) label + (if (keys.isEmpty()) "" else "  ($keys)") else null) }
    Box(Modifier.padding(start = 2.dp).size(32.dp).probe("tab-new").clip(RoundedCornerShape(6.dp)).background(if (hovered) t.surface2 else Color.Transparent)
        .hoverable(hover).clickable { engine.shell.openPalette() }
        .semantics { contentDescription = label; role = androidx.compose.ui.semantics.Role.Button },
        contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Add, null, Modifier.size(18.dp), tint = if (hovered) t.text else t.muted)
    }
}

/**
 * One tab: status dot, name, close. Click = switch, middle-click = close, double-click = rename in place,
 * right-click = Rename / Duplicate / Close others / Close (a heavyweight Swing menu: Compose popups sit under the
 * terminal), drag sideways = reorder.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TabChip(engine: SessionEngine, tab: Tab, index: Int, count: Int, active: Boolean, onHint: (String?) -> Unit) {
    val t = LocalTokens.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    var renaming by remember { mutableStateOf(false) }
    var dragX by remember { mutableStateOf(0f) }
    var chipW by remember { mutableStateOf(1) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val zoomHint = engine.zoomedPane(tab.group)?.let { _ -> keyLabel(com.lulabs.consolu.desktop.term.AppShortcut.ZOOM_PANE).let { k -> if (k.isEmpty()) tr("pane.zoomed_hint_nokey") else tr("pane.zoomed_hint", k) } }
    LaunchedEffect(hovered, tab.state, tab.info?.stage, zoomHint) {
        if (hovered) onHint(tabHint(tab, engine) + (zoomHint?.let { "  ·  $it" } ?: "") + if (index < 9) "  ·  Ctrl+${index + 1}" else "") else onHint(null)
    }
    // a chip that goes away while hovered (middle-click / close button / Close others) takes its hint with it
    DisposableEffect(tab.id) { onDispose { onHint(null) } }
    if (engine.renameRequest == tab.id) { renaming = true; engine.renameRequest = null }
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    // the chip only exists on the Sessions screen: active + window focused = the tab is in front of the user
    val panes = engine.panesOf(tab.group)
    val badge = panes.any { it.bellBadge }
    LaunchedEffect(active, windowFocused, badge) {
        if (badge && com.lulabs.consolu.desktop.session.BellNotices.viewed(engine.windowFocusedForTest ?: windowFocused, true, active)) panes.forEach { if (it.bellBadge) engine.seen(it) }
    }
    Box(Modifier.height(40.dp).probe("tab:" + tab.id).probe("tabg:" + tab.group)
        .zIndex(if (dragX != 0f) 1f else 0f)
        .graphicsLayer { translationX = dragX }
        .onSizeChanged { chipW = it.width.coerceAtLeast(1) }
        .pointerInput(tab.id, index, count) {
            detectHorizontalDragGestures(
                onDragEnd = {
                    val steps = kotlin.math.round(dragX / chipW).toInt()
                    dragX = 0f
                    if (steps != 0) engine.moveTab(tab.id, index + steps)
                },
                onDragCancel = { dragX = 0f },
            ) { change, dx ->
                change.consume()
                val minX = -index * chipW.toFloat(); val maxX = (count - 1 - index) * chipW.toFloat()
                dragX = (dragX + dx).coerceIn(minX, maxX)
            }
        }) {
        Row(
            Modifier.align(Alignment.Center).height(32.dp).widthIn(min = 112.dp, max = 220.dp).clip(RoundedCornerShape(8.dp))
                .background(when { active -> t.bg; hovered -> t.surface2; else -> Color.Transparent })
                .hoverable(hover)
                .combinedClickable(onDoubleClick = { engine.select(tab.id); renaming = true }) { engine.activate(tab.id) }
                .onClick(matcher = PointerMatcher.mouse(PointerButton.Tertiary)) { engine.requestCloseTab(tab.id) }
                .pointerInput(tab.id) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent()
                            if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press) (e.nativeEvent as? java.awt.event.MouseEvent)?.component?.let { engine.renameFocusHost = it }
                            if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press && e.buttons.isSecondaryPressed) {
                                val p = e.changes.first().position
                                val awt = e.nativeEvent as? java.awt.event.MouseEvent
                                TabMenu.show(engine, tab, awt?.component, awt?.x ?: p.x.toInt(), awt?.y ?: p.y.toInt())
                            }
                        }
                    }
                }
                .semantics { role = androidx.compose.ui.semantics.Role.Tab; selected = active }
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(tab.state)
            Spacer(Modifier.width(8.dp))
            if (renaming) {
                RenameField(tab.title, Modifier.weight(1f, fill = false), engine.renameFocusHost, onDone = { name -> com.lulabs.consolu.desktop.term.TermFocus.hold = false; renaming = false; if (name != null) engine.renameTab(tab.id, name); tab.terminal?.focus() })
            } else {
                Text(tab.title, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, color = if (active) t.text else t.muted)
            }
            if (panes.size > 1) {
                // 0.1.19: a split tab: the split mark and how many panes it has. 1.12.0: while one pane is zoomed the mark
                // says so (full-size icon, accent), so the other panes never look gone
                val zoomedNow = engine.zoomedPane(tab.group) != null
                Spacer(Modifier.width(6.dp))
                Row(Modifier.probe("tab-split:" + tab.group).probe(if (zoomedNow) "tab-zoomed:" + tab.group else "tab-unzoomed:" + tab.group)
                    .clip(RoundedCornerShape(4.dp)).background(if (zoomedNow) t.accentSoft else t.surface2).padding(horizontal = 4.dp, vertical = 1.dp)
                    .semantics { contentDescription = if (zoomedNow) tr("pane.count_zoomed", panes.size) else tr("pane.count", panes.size) }, verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (zoomedNow) Icons.Outlined.Fullscreen else Icons.Outlined.VerticalSplit, null, Modifier.size(12.dp), tint = if (zoomedNow) t.accentText else t.muted)
                    Spacer(Modifier.width(2.dp))
                    Text(panes.size.toString(), fontSize = 11.sp, color = if (zoomedNow) t.accentText else t.muted, maxLines = 1)
                }
            }
            val logging = panes.firstOrNull { it.terminal?.logFile != null }?.terminal?.logFile
            if (logging != null) {
                // 0.1.19: Log to file… is on for a pane of this tab
                Spacer(Modifier.width(6.dp))
                com.lulabs.consolu.desktop.ui.common.Tip(tr("log.rec_tip", logging.name)) {
                    Box(Modifier.probe("tab-rec:" + tab.group).size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(t.err)
                        .semantics { contentDescription = tr("log.rec_tip", logging.name) })
                }
            }
            if (receivesBroadcast(engine, tab.group)) {
                // 0.1.20: this tab gets what you type in the focused one
                Spacer(Modifier.width(6.dp))
                BroadcastBadge(tab.group)
            }
            if (badge) {
                // 0.1.15: a bell / notification arrived here while you were elsewhere (cleared once the tab is viewed)
                Spacer(Modifier.width(6.dp))
                Box(Modifier.size(7.dp).probe("tab-bell:" + tab.id).clip(CircleShape).background(t.accent).semantics { contentDescription = tr("termx.tab.bell") })
            }
            Spacer(Modifier.width(4.dp))
            Box(Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)).clickable { engine.requestCloseTab(tab.id) }, contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Close, tr("session.tab.close"), Modifier.size(14.dp), tint = if (active || hovered) t.muted else t.faint)
            }
        }
        // 0.1.20: a host colour shows as the underline (full on the active tab, softer on the others)
        val own = com.lulabs.consolu.desktop.ui.theme.hostTint(HostTints.colorOf(engine.stores, tab.host), t.dark)
        if (active || own != null) Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp).width(88.dp).height(if (active) 2.dp else 1.5.dp)
            .probe("tab-line:" + tab.group).background((own ?: t.accent).copy(alpha = if (active) 1f else 0.6f), RoundedCornerShape(1.dp)))
    }
}

/** In-place tab rename: Enter keeps it, Esc (or an empty name = the host's name again) cancels. */
@Composable
private fun RenameField(initial: String, modifier: Modifier, focusHost: java.awt.Component?, onDone: (String?) -> Unit) {
    val t = LocalTokens.current
    var v by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(initial, androidx.compose.ui.text.TextRange(0, initial.length))) }
    val fr = remember { androidx.compose.ui.focus.FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val opened = remember { System.currentTimeMillis() }
    var refocus by remember { mutableStateOf(0) }
    androidx.compose.foundation.text.BasicTextField(v, { v = it }, singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(color = t.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(t.accent),
        modifier = modifier.widthIn(min = 60.dp, max = 160.dp).focusRequester(fr)
            .onFocusChanged { if (it.isFocused) focused = true else if (focused && System.currentTimeMillis() - opened > 400) onDone(v.text) else if (focused) { focused = false; refocus++ } }
            .onPreviewKeyEvent { e ->
                if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    androidx.compose.ui.input.key.Key.Enter, androidx.compose.ui.input.key.Key.NumPadEnter -> { focused = false; onDone(v.text); true }
                    androidx.compose.ui.input.key.Key.Escape -> { focused = false; onDone(null); true }
                    else -> false
                }
            }
            .semantics { contentDescription = tr("uic.tab.rename") })
    // The keyboard is usually in the terminal (a Swing component) when the field opens: give the window's Compose
    // surface the AWT focus first, or the field's focus request goes nowhere and the typing lands in the shell.
    // A focus loss in the first moments (the terminal grabbing it back) re-requests instead of closing the field.
    LaunchedEffect(refocus) {
        for (i in 0 until 4) {
            focusHost?.let { h -> if (!h.isFocusOwner) h.requestFocusInWindow() }
            delay(if (i == 0) 0L else 40L)
            try { fr.requestFocus() } catch (_: Exception) { }
            delay(60)
            if (focused) break
        }
        // never leave an open field without the keyboard (the typing would go to the shell behind it)
        if (!focused) onDone(null)
    }
    DisposableEffect(Unit) {
        com.lulabs.consolu.desktop.term.TermFocus.hold = true
        onDispose { com.lulabs.consolu.desktop.term.TermFocus.hold = false }
    }
}

/** Filled dot = connected / connecting / failed; a hollow amber ring = disconnected (visible on both themes). */
@Composable
internal fun StatusDot(state: TabState, size: Int = 8) {
    // not colour-only: screen readers get the state as text (sighted users get it in the tab's hover hint)
    val m = Modifier.size(size.dp).clip(CircleShape).semantics { contentDescription = com.lulabs.consolu.desktop.ui.tabStateText(state) }
    when (state) {
        TabState.CONNECTED -> Box(m.background(SessionColors.connected))
        TabState.CONNECTING -> Box(m.background(SessionColors.connecting))
        TabState.FAILED -> Box(m.background(SessionColors.failed))
        TabState.DISCONNECTED -> Box(m.border(1.5.dp, SessionColors.connecting, CircleShape))
    }
}

@Composable
private fun TabActions(engine: SessionEngine, tab: Tab, room: ChromeBudget.Room, onHint: (String?) -> Unit) {
    val t = LocalTokens.current
    when (tab.state) {
        TabState.CONNECTED -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            val shown = engine.panelOwner(tab.group)?.takeIf { it === tab || it.state == TabState.CONNECTED }?.panel ?: SidePanel.NONE
            // 1.25.0: one chip: the text watched for, else the wait for quiet
            if (room.chip) {
                val w = tab.watching
                if (w != null) WatchChip(engine, tab, w, room.chipText, onHint)
                else if (tab.quieting) QuietChip(engine, tab, room.chipText, onHint)
            }
            // 1.20.0: the server at a glance (load, memory, disk), details in the hint
            // (still asked while there's no room to show it, so it's current the moment the window is wider again)
            rememberServerGlance(engine, tab)?.takeIf { room.glance > 0.dp }?.let { g -> ServerGlanceText(g, rememberAway(tab), tab.host.displayName, tab.host.hostname, tab.cwdHost, room.glance, onHint) }
            ChromeIcon(Icons.Outlined.Folder, tr("session.panel.files"), keyLabel(com.lulabs.consolu.desktop.term.AppShortcut.FILES), shown == SidePanel.FILES, onHint, toggle = true, probeName = "files-button") { engine.activate(tab.id); engine.toggleFiles() }
            // 1.12.0: forwards at a glance: a badge on the button (how many listen, "!" when one failed), the ports in its hint
            val glance = rememberForwardGlance(engine, tab.group)
            ChromeIcon(Icons.Outlined.SettingsEthernet, tr("session.panel.forwards"), keyLabel(com.lulabs.consolu.desktop.term.AppShortcut.FORWARDS), shown == SidePanel.FORWARDS, onHint, toggle = true,
                badge = glance.badge, badgeErr = glance.failed.isNotEmpty(), extra = com.lulabs.consolu.desktop.fwd.ForwardGlance.text(glance), probeName = "fwd-button") { engine.activate(tab.id); engine.toggleForwards() }
            Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(20.dp).background(t.line))
            ChromeIcon(Icons.Outlined.LinkOff, tr("session.disconnect"), keyLabel(com.lulabs.consolu.desktop.term.AppShortcut.DISCONNECT), false, onHint, probeName = "session-disconnect") { engine.requestDisconnect(tab.id) }
        }
        // 0.1.20: while reconnecting, the pane's strip carries Cancel / Reconnect now (no second Cancel up here)
        TabState.CONNECTING -> if (tab.info?.state != SessionState.RECONNECTING) {
            val hover = remember { MutableInteractionSource() }
            val hovered by hover.collectIsHoveredAsState()
            val keys = keyLabel(com.lulabs.consolu.desktop.term.AppShortcut.DISCONNECT)
            val hint = if (tab.info?.state == SessionState.RECONNECTING) tr("reconnect.cancel.hint") else tr("session.cancel.hint")
            LaunchedEffect(hovered, keys, hint) { onHint(if (hovered) hint + (if (keys.isEmpty()) "" else "  $keys") else null) }
            TextButton(onClick = { engine.disconnect(tab.id) }, modifier = Modifier.height(32.dp).hoverable(hover), shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 12.dp)) {
                Icon(Icons.Outlined.Close, null, Modifier.size(16.dp), tint = t.text); Spacer(Modifier.width(6.dp))
                Text(tr("common.cancel"), color = t.text, fontSize = 13.sp)
            }
        }
        else -> {}
    }
}

/**
 * 1.20.0: what [ServerGlance] last read from [tab]'s server, asking again every [ServerGlance.EVERY_MS] while the tab is
 * in front and connected, the setting is on and Consolu is the window in use; null = nothing to show.
 */
@Composable
private fun rememberServerGlance(engine: SessionEngine, tab: Tab): ServerGlance.Glance? {
    val on = com.lulabs.consolu.desktop.term.TerminalPrefs.get().values.serverGlance
    val sid = tab.sessionId
    val connected = tab.state == TabState.CONNECTED
    var g by remember(sid) { mutableStateOf(sid?.let { ServerGlance.lastOf(it) }) }
    LaunchedEffect(sid, on, connected) {
        if (!on || sid == null || !connected) { g = null; return@LaunchedEffect }
        while (true) {
            // 1.21.0: a server that kept answering out of shape is asked again once every few minutes, not never
            if (ServerGlance.resting(sid)) { g = null; delay(minOf(ServerGlance.everyMs, ServerGlance.retryMs)); continue }
            val active = try { java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow != null } catch (_: Throwable) { true }
            if (active) {
                // one question at a time per session, even when tabs are switched quickly (review S2)
                val read = kotlinx.coroutines.CompletableDeferred<Pair<ServerGlance.Glance?, Boolean>>()
                if (ServerGlance.begin(sid)) {
                    // 1.22.0 (1.21 review N6): an answer that lands after the link dropped and came back belongs to the
                    // old connection; [ServerGlance.record] drops it instead of counting it against the new one
                    val epoch = ServerGlance.epochOf(sid)
                    engine.registry.exec(sid, ServerGlance.COMMAND, ServerGlance.TIMEOUT_MS, ServerGlance.MAX_OUTPUT) { out, _ ->
                        ServerGlance.end(sid)
                        read.complete((out?.takeIf { !it.timedOut }?.let { o -> ServerGlance.parse(String(o.stdout, Charsets.UTF_8)) }) to (out?.timedOut == true))
                    }
                    val (got, timedOut) = read.await()
                    g = ServerGlance.record(sid, got, timedOut, epoch = epoch)
                } else g = ServerGlance.lastOf(sid)
                if (ServerGlance.gaveUp(sid)) g = null
            }
            delay(ServerGlance.everyMs)
        }
    }
    return if (on && connected) g else null
}

/**
 * 1.21.0 (review S4 of 1.20.0): the other machine [tab]'s shell is on right now (a nested ssh), or null when it's the
 * tab's own. [NestedShell] is plain state, so it's read again every second while the glance shows (a cheap, local read).
 */
@Composable
private fun rememberAway(tab: Tab): String? {
    val term = tab.terminal
    var away by remember(term) { mutableStateOf(term?.nested?.away()) }
    LaunchedEffect(term) {
        while (term != null) { away = term.nested.away(); delay(1_000) }
    }
    return away
}

/**
 * [away] set = the shell is inside another ssh: the figures are still [host]'s (the tab's own server), so the text
 * names it (cut short, 1.22.0, so a long saved name doesn't push the figures out) and the hint says whose figures they
 * are. It stays muted then, except for a full disk (1.22.0): that is still worth a look, and the name says whose disk.
 * An ssh back into the tab's own server ([host] or [address]) isn't "another" one: the figures are that shell's.
 */
@Composable
private fun ServerGlanceText(g: ServerGlance.Glance, away0: String?, host: String, address: String, own: String?, max: Dp, onHint: (String?) -> Unit) {
    // 1.23.0 (review N8): nor is one that reports the same name the tab's own shell reported ([own], e.g. ip-10-0-0-5)
    val away = away0?.takeUnless { ServerGlance.sameHost(it, host) || ServerGlance.sameHost(it, address) || (own != null && ServerGlance.sameHost(it, own)) }
    val t = LocalTokens.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val nested = away != null
    val text = ServerGlance.text(g, if (nested) ServerGlance.prefix(host) else null)
    val hint = ServerGlance.hint(g, host, away)
    val amber = if (nested) g.diskFull else g.busy
    // only its own hint: leaving clears it once, a new figure while hovered updates it, another hint isn't touched (review S3)
    var showing by remember { mutableStateOf(false) }
    LaunchedEffect(hovered, hint) {
        if (hovered) { onHint(hint); showing = true } else if (showing) { onHint(null); showing = false }
    }
    // the glance can go away under the pointer (give-up, reconnect, tab switch): don't leave its hint behind
    val hintTo = androidx.compose.runtime.rememberUpdatedState(onHint)
    DisposableEffect(Unit) { onDispose { if (showing) hintTo.value(null) } }
    com.lulabs.consolu.desktop.ui.common.ProbeShown("server-glance")
    if (UiProbe.enabled) androidx.compose.runtime.SideEffect { UiProbe.texts["server-glance"] = text; UiProbe.texts["server-glance-hint"] = hint; UiProbe.texts["server-glance-busy"] = amber.toString() }
    Text(text, color = if (amber) SessionColors.connecting else t.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = max).padding(horizontal = 6.dp).probe("server-glance").hoverable(hover)
            .semantics { contentDescription = hint })
}

/** 1.12.0: the forwards of every pane of [group], summed up, kept current by the forward manager's change calls. */
@Composable
private fun rememberForwardGlance(engine: SessionEngine, group: String): com.lulabs.consolu.desktop.fwd.ForwardGlance.Summary {
    val panes = engine.panesOf(group)
    val sids = panes.mapNotNull { it.sessionId }.toSet()
    // saved forwards added, edited or removed (the panel saves the host; nothing starts or stops for a failed one)
    val hosts = panes.map { it.host }
    var tick by remember { mutableStateOf(0) }
    DisposableEffect(sids) {
        val l: (String) -> Unit = { s -> if (s in sids) tick++ }   // the forward manager calls on the UI thread
        engine.forwards.addListener(l)
        onDispose { engine.forwards.removeListener(l) }
    }
    return remember(sids, tick, hosts) {
        try { com.lulabs.consolu.desktop.fwd.ForwardGlance.of(sids.flatMap { engine.forwards.list(it) }) } catch (_: Exception) { com.lulabs.consolu.desktop.fwd.ForwardGlance.NONE }
    }
}

@Composable
private fun ChromeIcon(icon: ImageVector, label: String, shortcut: String, checked: Boolean, onHint: (String?) -> Unit, toggle: Boolean = false,
                       badge: String? = null, badgeErr: Boolean = false, extra: String? = null, probeName: String? = null, onClick: () -> Unit) {
    val t = LocalTokens.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val base = if (shortcut.isEmpty()) label else "$label  $shortcut"
    val full = if (extra == null) base else "$extra  ·  $base"
    LaunchedEffect(hovered, full) { onHint(if (hovered) full else null) }
    if (probeName != null && com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) androidx.compose.runtime.SideEffect {
        com.lulabs.consolu.desktop.ui.common.UiProbe.texts["$probeName-badge"] = badge ?: ""
        com.lulabs.consolu.desktop.ui.common.UiProbe.texts["$probeName-hint"] = full
    }
    Box(
        Modifier.size(32.dp).then(if (probeName != null) Modifier.probe(probeName) else Modifier).clip(RoundedCornerShape(6.dp))
            .background(when { checked -> t.accentSoft; hovered -> t.surface2; else -> Color.Transparent })
            .hoverable(hover).clickable(onClick = onClick)
            .semantics {
                role = androidx.compose.ui.semantics.Role.Button
                contentDescription = (if (shortcut.isEmpty()) label else "$label ($shortcut)") + (extra?.let { ", $it" } ?: "")
                // Files / Port forwards open a side panel: say whether it's open
                if (toggle) stateDescription = tr(if (checked) "ui.a11y.expanded" else "ui.a11y.collapsed")
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = if (checked) t.accentText else t.muted)
        if (badge != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 1.dp).then(if (probeName != null) Modifier.probe("$probeName-badge") else Modifier)
            .height(13.dp).widthIn(min = 13.dp).clip(RoundedCornerShape(7.dp)).background(if (badgeErr) t.err else t.accent).padding(horizontal = 3.dp),
            contentAlignment = Alignment.Center) {
            Text(badge, fontSize = 9.sp, lineHeight = 9.sp, fontWeight = FontWeight.Bold, color = if (badgeErr) (if (t.dark) Color(0xFF2A0A0A) else Color.White) else t.onAccent, maxLines = 1)
        }
    }
}

// ------------------------------------------------------------------------------------------------ tab content

/** The user's key for [a] (Settings → Keyboard), "" when it has none. */
internal fun keyLabel(a: com.lulabs.consolu.desktop.term.AppShortcut): String = com.lulabs.consolu.desktop.term.Keymap.label(a)

@Composable
private fun TabContent(engine: SessionEngine, tab: Tab) {
    val t = LocalTokens.current
    Row(Modifier.fillMaxSize()) {
        // [tab] = the focused pane; a split tab shows all its panes ([PaneArea]), a plain tab its one terminal
        Box(Modifier.weight(1f).fillMaxHeight()) { PaneArea(engine, tab) }
        // 0.1.20: the panel belongs to the pane it was opened on (its session), whichever pane has the focus
        val owner = engine.panelOwner(tab.group)
        if (owner != null && owner.state == TabState.CONNECTED) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(t.line))
            Column(Modifier.width(380.dp).fillMaxHeight().background(t.surface)) {
                if (engine.isSplit(owner)) PanelOwnerLine(engine, owner, focused = owner.id == engine.activeId)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    key(owner.id) {
                        when (owner.panel) {
                            SidePanel.FILES -> FilesPanel(engine, owner)
                            SidePanel.FORWARDS -> ForwardsPanel(engine, owner)
                            SidePanel.NONE -> {}
                        }
                    }
                }
            }
        }
    }
}

/** Split tab: which pane the side panel shows ("Files for Pane 2 · lab-box"); a click focuses that pane. */
@Composable
private fun PanelOwnerLine(engine: SessionEngine, owner: Tab, focused: Boolean) {
    val t = LocalTokens.current
    val label = engine.paneLabel(owner)
    val text = tr(if (owner.panel == SidePanel.FORWARDS) "panel.forwards_for" else "panel.files_for", label)
    Row(Modifier.fillMaxWidth().height(30.dp).probe("panel-owner").background(if (focused) t.accentSoft else t.surface2)
        .clickable { engine.activate(owner.id) }.padding(horizontal = 12.dp).semantics { contentDescription = text },
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.VerticalSplit, null, Modifier.size(14.dp), tint = if (focused) t.accentText else t.muted)
        Spacer(Modifier.width(6.dp))
        Text(text, color = if (focused) t.accentText else t.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

internal fun targetOf(engine: SessionEngine, tab: Tab): ConnectTarget = ConnectFeedback.target(
    tab.info?.host ?: tab.host, tab.info?.routeId,
    keyName = { id -> if (id == com.lulabs.consolu.service.AgentAuth.KEY_ID) tr("ssh.agent.name") else try { engine.stores.keys.get(id)?.name } catch (_: Exception) { null } },
    tokenName = { id -> try { engine.stores.cfIdentities.get(id)?.let { c -> c.label.ifBlank { c.accessHostname } } } catch (_: Exception) { null } },
).let { if (tab.originHostId != null) it.copy(saved = true) else it } // a duplicated tab still edits its saved host

internal fun hostKeyPromptUp(engine: SessionEngine, tab: Tab): Boolean {
    val sid = tab.sessionId ?: return false
    return engine.prompts.pending.any { it is Prompt.HostKey && !it.isDone && it.session.id == sid }
}

/** The one-line state of a tab (tab hint, terminal strip). With [engine]: the staged connecting text. */
internal fun statusLine(tab: Tab, engine: SessionEngine? = null): String {
    val i = tab.info
    return when {
        tab.sessionId == null && tab.lastExit != null -> tr("session.status.disconnected")
        i == null -> tr("session.status.disconnected")
        i.state == SessionState.CONNECTING -> if (engine != null) ConnectFeedback.stageText(i.stage, targetOf(engine, tab), hostKeyPromptUp(engine, tab))
            else i.stage?.let { tr("session.stage.${it.key}") } ?: tr("session.status.connecting")
        i.state == SessionState.RECONNECTING -> Reconnect.line(i, System.currentTimeMillis()) ?: tr("session.status.reconnecting", i.attempt)
        i.state == SessionState.CONNECTED && i.shellEnded -> tr("session.status.shellEnded")
        i.state == SessionState.CONNECTED -> listOfNotNull(tr("session.status.connected"), i.routeId?.let { r -> i.host.routeById(r)?.label?.takeIf { it.isNotBlank() } }).joinToString(" · ")
        i.state == SessionState.FAILED -> failureText(i.failure, i.failureMessage)
        else -> tr("session.status.disconnected")
    }
}

internal fun failureText(cause: FailureCause?, message: String?): String {
    val key = "fail." + (cause?.name ?: "UNKNOWN")
    val t = tr(key)
    return if (t == key) (message ?: tr("fail.UNKNOWN")) else t
}

/** 0.1.21: why a jump hop failed, as the tail of "Couldn't reach B (hop 2 of 3): …" (the card's own title names the target). */
internal fun hopReason(cause: com.lulabs.consolu.service.FailureCause?, netCode: String?): String = when {
    netCode == "jump_unreachable" -> tr("fail.hop.unreachable")
    netCode == "jump_prohibited" -> tr("fail.hop.prohibited")
    cause != null && I18n.has("fail.${cause.name}") -> tr("fail.${cause.name}")
    else -> tr("fail.UNKNOWN")
}

/** The card for a failed / ended tab (null while connected or connecting). */
internal fun cardFor(engine: SessionEngine, tab: Tab): ErrorCard? {
    val i = tab.info
    if ((tab.state == TabState.DISCONNECTED || tab.state == TabState.FAILED) && engine.originGone(tab))
        return ErrorCard(tr("session.dup_gone", tab.title), FixAction.CLOSE_TAB, null, reconnect = false, details = "")
    return when (tab.state) {
        // 0.1.21: a failure on a jump host names it and its place in the chain ("Couldn't reach B (hop 2 of 3): …")
        TabState.FAILED -> ConnectFeedback.errorCard(i?.failure, i?.netCode, i?.failureMessage, targetOf(engine, tab), i?.routeFailures.orEmpty())
            ?.let { c -> val h = i?.hop; if (h == null) c else c.copy(title = tr("session.hop_failed", h.label, h.index, h.count, hopReason(i.failure, i.netCode)),
                // the address hints are about the target's name; on a hop they'd point at the wrong host
                hint = c.hint.takeIf { i.failure == com.lulabs.consolu.service.FailureCause.JUMP_INVALID }) }
        TabState.DISCONNECTED -> ErrorCard(
            if (i?.shellEnded == true) tr("session.ended.shell", tab.title) else tr("session.ended.title", tab.title),
            FixAction.RECONNECT, null, reconnect = false, details = "")
        else -> null
    }
}

/** Runs an error card's action. */
internal fun runFix(engine: SessionEngine, tab: Tab, a: FixAction) {
    val f = a.focus
    val hostId = tab.hostId
    when {
        a == FixAction.CLOSE_TAB -> engine.close(tab.id)
        a == FixAction.TRY_PASSWORD -> engine.retryWithPassword(tab.id)
        a == FixAction.SIGN_IN_AGAIN -> engine.signInAgain(tab.id)
        a == FixAction.COPY_DETAILS -> engine.copyDetails(cardFor(engine, tab)?.details?.takeIf { it.isNotBlank() } ?: statusLine(tab, engine))
        f != null && hostId != null -> engine.shell.editHost(hostId, f.name)
        else -> engine.reconnect(tab.id)
    }
}

/** Milliseconds since [key] last changed, ticking twice a second while [running]. */
@Composable
private fun stageElapsed(key: Any?, running: Boolean): Long {
    val since = remember(key) { System.currentTimeMillis() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(key, running) { while (running) { now = System.currentTimeMillis(); delay(500) } }
    return (now - since).coerceAtLeast(0)
}

/**
 * 0.1.16: a click on session chrome that isn't a control (the terminal's padding strip, the gaps around the status
 * strip, empty tab-strip space) gives the keyboard to the active terminal. Before, Compose kept its focus on the last
 * focused control (the Files panel's ⋮ button): typing went nowhere and Enter opened that menu. Controls consume their
 * clicks, so only bare surface reaches this (Final pass, unconsumed release).
 */
internal fun Modifier.focusTerminalOnBareClick(engine: SessionEngine): Modifier = composed {
    val fm = androidx.compose.ui.platform.LocalFocusManager.current
    this.pointerInput(engine) {
        awaitPointerEventScope {
            var primary = false
            while (true) {
                val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final)
                // left button only (a right / middle click isn't a "give me the keyboard" click)
                if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press) primary = e.buttons.isPrimaryPressed && !e.buttons.isSecondaryPressed && !e.buttons.isTertiaryPressed
                if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Release && primary && e.changes.none { it.isConsumed }) {
                    primary = false
                    val tab = engine.tabById(engine.activeId) ?: continue
                    val term = tab.terminal ?: continue
                    // a card in place of the terminal (host key changed, …): the hidden terminal must not take the keyboard
                    if (engine.prompts.changedKey(tab) != null) continue
                    // the find bar is typing: leave the keyboard there (the next Enter is the find bar's)
                    if (term.findWasTyping()) { term.refocusFind(); continue }
                    fm.clearFocus(force = true)
                    term.focusFromClick()
                }
            }
        }
    }
}

@Composable
internal fun TerminalPane(engine: SessionEngine, tab: Tab, padProbe: String = "term-pad") {
    val state = tab.state
    // a changed host key always gets the full card (old / new fingerprints + Replace)
    val view = tab.terminal?.takeIf { engine.prompts.changedKey(tab) == null }
    Column(Modifier.fillMaxSize().focusTerminalOnBareClick(engine)) {
        if (view != null) {
            // the in-terminal status strip (heavyweight Swing content can't have Compose drawn over it)
            AnimatedVisibility(state != TabState.CONNECTED, enter = expandVertically(tween(ANIM_MS)) + fadeIn(tween(ANIM_MS)),
                exit = shrinkVertically(tween(ANIM_MS)) + fadeOut(tween(ANIM_MS))) {
                TerminalStrip(engine, tab)
            }
            SessionExtrasLine(engine, tab)
            val theme by rememberTermTheme()
            val bg = Color(0xFF000000 or com.lulabs.consolu.desktop.term.TermThemes.resolve(theme, engine.dark).bg.toLong())
            Box(Modifier.fillMaxSize().probe(padProbe).background(bg).padding(start = 8.dp, top = 4.dp)) {
                SwingPanel(background = bg, factory = { view.widget }, modifier = Modifier.fillMaxSize())
            }
            // only the focused pane takes the keyboard (every pane of a split tab composes at once)
            LaunchedEffect(tab.id, view) { if (engine.activeId == tab.id) view.focus() }
        } else {
            ConnectCard(engine, tab)
        }
    }
}

/** One slim line over a kept terminal: the connecting stage, or what ended it + its fix. */
@Composable
private fun TerminalStrip(engine: SessionEngine, tab: Tab) {
    val t = LocalTokens.current
    val state = tab.state
    val elapsed = stageElapsed(tab.info?.stage to tab.info?.state, state == TabState.CONNECTING)
    val card = cardFor(engine, tab)
    val failed = state == TabState.FAILED
    // 0.1.20: a dropped session reconnecting on its own: attempt + countdown, Cancel / Reconnect now
    val reconnecting = tab.info?.state == SessionState.RECONNECTING
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(reconnecting) { while (reconnecting) { now = System.currentTimeMillis(); delay(250) } }
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).probe("term-strip:" + tab.id).background(if (failed) t.errSoft else t.surface2).padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        when {
            state == TabState.CONNECTING -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = t.accent)
            failed -> Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(16.dp), tint = t.err)
            else -> StatusDot(state)
        }
        Spacer(Modifier.width(8.dp))
        val text = when {
            reconnecting -> Reconnect.line(tab.info, now) ?: statusLine(tab, engine)
            state == TabState.CONNECTING -> statusLine(tab, engine) + ConnectFeedback.elapsedSuffix(elapsed)
            else -> card?.title ?: statusLine(tab, engine)
        }
        Text(text, Modifier.weight(1f).semantics { contentDescription = text }, color = t.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (reconnecting) {
            StripButton(tr("common.cancel"), primary = false, probe = "reconnect-cancel:" + tab.id) { engine.disconnect(tab.id) }
            StripButton(tr("reconnect.now"), primary = true, probe = "reconnect-now:" + tab.id, key = tr("reconnect.enterKey")) { engine.reconnect(tab.id) }
        }
        if (card != null) {
            // 1.9.0: Enter in the terminal does the same (DeadEnter); the button that does it shows the key
            val enterKey = tr("reconnect.enterKey")
            if (card.reconnect) StripButton(FixAction.RECONNECT.label(), primary = false, probe = "strip-reconnect:" + tab.id, key = enterKey.takeIf { card.primary != FixAction.RECONNECT }) { engine.reconnect(tab.id) }
            card.alt?.let { a -> StripButton(a.label(), primary = false) { runFix(engine, tab, a) } }
            StripButton(card.primary.label(), primary = true, probe = "strip-primary:" + tab.id, key = enterKey.takeIf { card.primary == FixAction.RECONNECT }) { runFix(engine, tab, card.primary) }
        }
    }
}

@Composable
private fun StripButton(label: String, primary: Boolean, probe: String? = null, key: String? = null, onClick: () -> Unit) {
    val t = LocalTokens.current
    TextButton(onClick = onClick, modifier = Modifier.height(28.dp).let { if (probe != null) it.probe(probe) else it }
        .let { if (key != null) it.semantics { contentDescription = "$label ($key)" } else it },
        shape = RoundedCornerShape(6.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
        Text(label, color = if (primary) t.accentText else t.text, fontSize = 13.sp, fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Normal)
        if (key != null) {
            Spacer(Modifier.width(6.dp))
            Text(key, Modifier.border(1.dp, t.line, RoundedCornerShape(3.dp)).padding(horizontal = 4.dp), color = t.muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun ConnectCard(engine: SessionEngine, tab: Tab) {
    val t = LocalTokens.current
    val state = tab.state
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(8.dp), color = t.surface, border = androidx.compose.foundation.BorderStroke(1.dp, t.line),
            modifier = Modifier.padding(24.dp).widthIn(min = 440.dp, max = 600.dp)) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // CONNECTED without a terminal yet = the shell channel is opening: still "connecting", never an empty card
                if (state == TabState.CONNECTING || (state == TabState.CONNECTED && engine.prompts.changedKey(tab) == null)) ConnectingBody(engine, tab)
                else {
                    val changed = engine.prompts.changedKey(tab)
                    if (changed != null) ChangedKeyCard(engine, tab, changed) else ErrorBody(engine, tab)
                }
            }
        }
    }
}

@Composable
private fun ConnectingBody(engine: SessionEngine, tab: Tab) {
    val t = LocalTokens.current
    val elapsed = stageElapsed(tab.info?.stage to tab.info?.state, true)
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = t.accent)
        Spacer(Modifier.width(12.dp))
        Text(if (tab.state == TabState.CONNECTED) tr("session.stage.shell") else statusLine(tab, engine), style = MaterialTheme.typography.titleMedium, color = t.text, modifier = Modifier.weight(1f, fill = false))
        Text(ConnectFeedback.elapsedSuffix(elapsed), color = t.muted, fontSize = 13.sp)
    }
    val target = targetOf(engine, tab)
    val sub = listOfNotNull(
        tab.host.address,
        target.access?.let { tr("session.via_access", it) },
        tab.info?.routeId?.let { r -> tab.host.routeById(r)?.label?.takeIf { it.isNotBlank() }?.let { tr("session.via_route", it) } },
    ).joinToString(" · ")
    Text(sub, style = MaterialTheme.typography.bodyMedium, color = t.muted, fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono, maxLines = 2, overflow = TextOverflow.Ellipsis)
    tab.info?.hop?.let { h -> Text(tr("session.hop", h.index, h.count, h.label), style = MaterialTheme.typography.bodySmall, color = t.muted) }
}

@Composable
private fun ErrorBody(engine: SessionEngine, tab: Tab) {
    val t = LocalTokens.current
    val card = cardFor(engine, tab) ?: return
    val failed = tab.state == TabState.FAILED
    var details by remember(card.details) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.Top) {
        if (failed) Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(22.dp), tint = t.err)
        else Box(Modifier.padding(top = 7.dp)) { StatusDot(TabState.DISCONNECTED, 10) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (UiProbe.enabled) UiProbe.texts["err-title"] = card.title
            com.lulabs.consolu.desktop.ui.common.ProbeShown("err-title")
            Text(card.title, Modifier.probe("err-title"), style = MaterialTheme.typography.titleMedium, color = t.text)
            // 0.1.21: a failure on a jump host shows that hop's address, not the target's
            val where = tab.info?.hop?.takeIf { failed }?.host?.address ?: tab.host.address
            if (UiProbe.enabled) UiProbe.texts["err-address"] = where
            Text(where, style = MaterialTheme.typography.bodyMedium, color = t.muted, fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono, maxLines = 1, overflow = TextOverflow.Ellipsis)
            card.hint?.let { Text(it, Modifier.probe("err-hint"), style = MaterialTheme.typography.bodyMedium, color = t.text, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        }
    }
    if (card.details.isNotBlank()) {
        Text(if (details) tr("session.details.hide") else tr("session.details.show"), color = t.accentText, fontSize = 13.sp,
            modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable { details = !details }.padding(vertical = 2.dp))
        AnimatedVisibility(details, enter = expandVertically(tween(ANIM_MS)) + fadeIn(tween(ANIM_MS)), exit = shrinkVertically(tween(ANIM_MS)) + fadeOut(tween(ANIM_MS))) {
            SelectionContainer {
                Text(card.details, Modifier.fillMaxWidth().background(t.surface2, RoundedCornerShape(6.dp)).padding(12.dp),
                    color = t.text, fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono, fontSize = 12.sp)
            }
        }
    }
    // the tab's own × closes it; the card offers the fix first, Reconnect second
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
        if (card.reconnect) CardButton(FixAction.RECONNECT.label(), t, primary = false) { engine.reconnect(tab.id) }
        card.alt?.let { a -> CardButton(a.label(), t, primary = false) { runFix(engine, tab, a) } }
        CardButton(card.primary.label(), t, primary = true) { runFix(engine, tab, card.primary) }
    }
}

@Composable
private fun CardButton(label: String, t: Tokens, primary: Boolean, onClick: () -> Unit) {
    if (primary) Button(onClick = onClick, shape = RoundedCornerShape(6.dp), colors = ButtonDefaults.buttonColors(containerColor = t.accent, contentColor = t.onAccent)) {
        Text(label, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    } else OutlinedButton(onClick = onClick, shape = RoundedCornerShape(6.dp), border = androidx.compose.foundation.BorderStroke(1.dp, t.line),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = t.text)) { Text(label, maxLines = 1, softWrap = false) }
}

@Composable
private fun ChangedKeyCard(engine: SessionEngine, tab: Tab, changed: PromptCenter.ChangedKey) {
    val t = LocalTokens.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(22.dp), tint = t.err)
        Spacer(Modifier.width(12.dp))
        Text(tr("hostkey.changed.title"), style = MaterialTheme.typography.titleMedium, color = t.text)
    }
    ChangedKeyBody(changed)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        TextButton(onClick = { engine.close(tab.id) }, shape = RoundedCornerShape(6.dp)) { Text(tr("session.tab.close"), color = t.muted) }
        Button(onClick = { engine.prompts.replaceKey(tab) }, shape = RoundedCornerShape(6.dp),
            colors = ButtonDefaults.buttonColors(containerColor = t.err, contentColor = if (t.dark) Color(0xFF1B0505) else Color.White)) {
            Text(tr("hostkey.changed.replace"))
        }
    }
}

@Composable
private fun ChangedKeyBody(c: PromptCenter.ChangedKey) {
    val t = LocalTokens.current
    Text(tr("hostkey.changed.body", c.hopLabel ?: c.hostLabel), style = MaterialTheme.typography.bodyMedium, color = t.text)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(t.surface2).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(tr("hostkey.changed.old"), style = MaterialTheme.typography.labelMedium, color = t.muted)
        Text(c.oldFingerprint ?: "—", fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono, style = MaterialTheme.typography.bodySmall, color = t.text)
        Text(tr("hostkey.changed.new") + (c.keyType?.let { " ($it)" } ?: ""), style = MaterialTheme.typography.labelMedium, color = t.muted)
        Text(c.newFingerprint ?: "—", fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = t.err)
    }
    Text(tr("hostkey.changed.warn"), style = MaterialTheme.typography.bodySmall, color = t.muted)
}


/** The terminal theme id (Settings → Terminal → Theme), live. */
@Composable
internal fun rememberTermTheme(): State<String> {
    val prefs = remember { com.lulabs.consolu.desktop.term.TerminalPrefs.get() }
    val st = remember { mutableStateOf(prefs.values.theme) }
    DisposableEffect(prefs) {
        val l: (com.lulabs.consolu.desktop.term.TerminalPrefs.Values) -> Unit = { v -> javax.swing.SwingUtilities.invokeLater { st.value = v.theme } }
        prefs.addListener(l)
        onDispose { prefs.removeListener(l) }
    }
    return st
}

/**
 * 1.23.0: how wide the chrome row's shrinkable parts may be in a row [row] dp wide (pure; unit-tested). The tab strip
 * keeps [TABS_MIN] (a tab at its narrowest and +), the three buttons on the right [BUTTONS]; the watch chip and the
 * server glance share what is left (the chip at most [CHIP_TEXT_MAX] of text, the glance at most [GLANCE_MAX]).
 */
internal object ChromeBudget {
    val TABS_MIN = 150.dp
    /**
     * Files, Forwards, the divider and Disconnect, with their gaps, plus the row's own end padding. They measure about
     * 121 dp; the rest of the slack covers the row's 4 dp start padding that [TABS_MIN] leaves out (112 + 2 + 34 = 148 dp
     * of tab and +), so don't tighten this to the measured width alone.
     */
    val BUTTONS = 132.dp
    /** The chip around its text: side paddings and the × button. */
    val CHIP_FRAME = 44.dp
    val CHIP_TEXT_MAX = 160.dp
    val GLANCE_MAX = 240.dp
    /** Below this a glance shows only "…", so it's given none of the room and the chip gets it. */
    val GLANCE_MIN = 56.dp

    /** [chip] = the chip is drawn at all (1.25.0, fix review NIT3: with less room than its frame and a few letters it hides, instead of overflowing the row). */
    class Room(val chipText: Dp, val glance: Dp, val chip: Boolean = true)

    /** The least chip text worth drawing (a few letters and …). */
    val CHIP_TEXT_MIN = 24.dp

    fun of(row: Dp, watching: Boolean): Room {
        // not laid out yet (first frame): the full sizes, as before
        if (row <= 0.dp) return Room(CHIP_TEXT_MAX, GLANCE_MAX)
        val free = (row - TABS_MIN - BUTTONS).coerceAtLeast(0.dp)
        if (!watching) return Room(CHIP_TEXT_MAX, minOf(GLANCE_MAX, free).let { if (it < GLANCE_MIN) 0.dp else it })
        val chipFull = CHIP_TEXT_MAX + CHIP_FRAME
        // half each when both don't fit (the chip never less than a few letters); a glance that would be too short to
        // read gives its share to the chip
        var chip = minOf(chipFull, maxOf(free / 2, minOf(free, CHIP_FRAME + CHIP_TEXT_MIN)))
        var glance = minOf(GLANCE_MAX, free - chip)
        if (glance < GLANCE_MIN) { glance = 0.dp; chip = minOf(chipFull, free) }
        // no room for the frame and a few letters: no chip (the tab menu still stops the wait)
        if (chip < CHIP_FRAME + CHIP_TEXT_MIN) return Room(0.dp, glance, chip = false)
        return Room(chip - CHIP_FRAME, glance)
    }

    /** The hover hint: its usual cap, but never into the tab strip's [TABS_MIN] next to [actions] (the right-hand part as laid out). */
    fun hint(row: Dp, actions: Dp, watching: Boolean): Dp {
        val cap = if (watching) 240.dp else 420.dp
        if (row <= 0.dp) return cap
        return minOf(cap, (row - TABS_MIN - actions - 12.dp).coerceAtLeast(0.dp))
    }
}
