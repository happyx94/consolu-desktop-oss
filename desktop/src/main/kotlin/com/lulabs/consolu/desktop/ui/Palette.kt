package com.lulabs.consolu.desktop.ui

import com.lulabs.consolu.desktop.ui.common.probe
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.VerticalSplit
import androidx.compose.material.icons.outlined.HorizontalSplit
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.QuickConnect
import com.lulabs.consolu.core.model.Snippet
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.desktop.api.SessionTab
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.session.StatusDot
import com.lulabs.consolu.desktop.ui.hosts.HostGlyph
import com.lulabs.consolu.desktop.ui.hosts.openHostEditor
import com.lulabs.consolu.desktop.ui.hosts.routeName
import com.lulabs.consolu.desktop.ui.importer.openBackupImport
import com.lulabs.consolu.desktop.ui.keys.openGenerate
import com.lulabs.consolu.desktop.ui.snippets.runSnippet
import com.lulabs.consolu.desktop.ui.theme.LocalTokens

/**
 * Ctrl+Shift+P / Ctrl+K / Ctrl+T: one search box over Hosts · Open tabs · Snippets · Actions. `>` = actions only,
 * `#` = snippets only; text that parses as user@host[:port] offers quick connect.
 */
fun openPalette(app: AppState, initial: String = "") {
    if (app.modals.any { it.tag == "palette" }) return
    app.push(dismissOnEsc = true, tag = "palette") { close -> Palette(app, initial, close) }
}

/** Every entry the palette can show right now (unfiltered). */
internal fun paletteEntries(app: AppState, dark: Boolean, setQuery: (String) -> Unit): List<PaletteEntry> {
    val out = ArrayList<PaletteEntry>()
    val sessions = app.sessions
    for (h in app.stores.hosts.sorted()) {
        out += PaletteEntry(PaletteSection.HOSTS, "host:" + h.id, h.displayName, h.address,
            keywords = listOfNotNull(h.group) + h.tags + h.routes.flatMap { listOf(it.hostname, it.label) }, payload = h) { app.connect(h) }
    }
    sessions?.tabs?.forEach { tab ->
        out += PaletteEntry(PaletteSection.TABS, "tab:" + tab.id, tab.title, tabStateText(tab.state), payload = tab) {
            sessions.activate(tab.id); app.nav = Nav.SESSIONS
        }
    }
    val activeTab = sessions?.tabs?.firstOrNull { it.id == sessions.activeId }
    val activeHostId = activeTab?.hostId
    app.stores.snippets.all().sortedWith(com.lulabs.consolu.data.SnippetStore.BY_RECENT)
        .filter { it.hostIds.isEmpty() || activeHostId == null || activeHostId in it.hostIds }
        .forEach { s ->
            out += PaletteEntry(PaletteSection.SNIPPETS, "snip:" + s.id, s.name, s.body.lineSequence().firstOrNull().orEmpty().take(80),
                keywords = listOf(s.body), payload = s) { runSnippet(app, s, s.sendEnter) }
        }
    fun act(id: String, shortcut: String? = null, icon: ImageVector, run: () -> Unit) {
        out += PaletteEntry(PaletteSection.ACTIONS, "act:$id", tr("palette.act.$id"), keywords = listOf(tr("palette.act.$id.kw")), shortcut = shortcut?.ifEmpty { null }, payload = icon, run = run)
    }
    // 0.1.19: chips show the user's keys (Settings → Keyboard)
    fun keys(a: com.lulabs.consolu.desktop.term.AppShortcut): String = com.lulabs.consolu.desktop.term.Keymap.label(a)
    act("new_host", icon = Icons.Outlined.Add) { openHostEditor(app, null) }
    act("generate_key", icon = Icons.Outlined.Key) { app.nav = Nav.KEYS; openGenerate(app) }
    act("settings", keys(com.lulabs.consolu.desktop.term.AppShortcut.SETTINGS), Icons.Outlined.Settings) { app.nav = Nav.SETTINGS }
    act("shortcuts", "Ctrl+/", Icons.Outlined.Keyboard) { openShortcuts(app) }
    act(if (dark) "theme_light" else "theme_dark", icon = Icons.Outlined.Contrast) { app.setTheme(if (dark) Theme.LIGHT else Theme.DARK) }
    if (sessions != null && activeTab?.state == TabState.CONNECTED) {
        act("files", keys(com.lulabs.consolu.desktop.term.AppShortcut.FILES), Icons.Outlined.Folder) { app.nav = Nav.SESSIONS; sessions.toggleFiles() }
        // 1.9.0: type a folder (or file) path into the Files panel
        (sessions as? com.lulabs.consolu.desktop.session.SessionEngine)?.let { e -> act("goto_folder", icon = Icons.Outlined.Folder) { app.nav = Nav.SESSIONS; e.goToFolder(activeTab.id) } }
        act("forwards", keys(com.lulabs.consolu.desktop.term.AppShortcut.FORWARDS), Icons.Outlined.SettingsEthernet) { app.nav = Nav.SESSIONS; sessions.toggleForwards() }
        act("find", keys(com.lulabs.consolu.desktop.term.AppShortcut.FIND), Icons.Outlined.Search) { app.nav = Nav.SESSIONS; sessions.showFind() }
    }
    if (sessions != null && activeTab != null && (activeTab.state == TabState.CONNECTED || activeTab.state == TabState.CONNECTING)) {
        act("disconnect", keys(com.lulabs.consolu.desktop.term.AppShortcut.DISCONNECT), Icons.Outlined.LinkOff) { (sessions as? com.lulabs.consolu.desktop.session.SessionEngine)?.requestDisconnect(activeTab.id) ?: sessions.disconnect(activeTab.id) }
    }
    // 0.1.16: a second tab on the same host (the tab menu has it too; Windows Terminal's Ctrl+Shift+D is Disconnect here)
    val engine = sessions as? com.lulabs.consolu.desktop.session.SessionEngine
    if (engine != null && activeTab != null) act("duplicate", keys(com.lulabs.consolu.desktop.term.AppShortcut.DUPLICATE), Icons.Outlined.ContentCopy) { app.nav = Nav.SESSIONS; engine.duplicate(activeTab.id) }
    // 0.1.19: split panes (a new session to the same host, next to / below the focused pane)
    if (engine != null && activeTab != null) {
        act("split_right", keys(com.lulabs.consolu.desktop.term.AppShortcut.SPLIT_RIGHT), Icons.Outlined.VerticalSplit) { app.nav = Nav.SESSIONS; engine.split(activeTab.id, com.lulabs.consolu.desktop.session.SplitDir.RIGHT) }
        act("split_down", keys(com.lulabs.consolu.desktop.term.AppShortcut.SPLIT_DOWN), Icons.Outlined.HorizontalSplit) { app.nav = Nav.SESSIONS; engine.split(activeTab.id, com.lulabs.consolu.desktop.session.SplitDir.DOWN) }
        val t = engine.tabById(activeTab.id)
        if (t != null && engine.isSplit(t)) act(if (engine.zoomedPane(t.group) != null) "unzoom_pane" else "zoom_pane", keys(com.lulabs.consolu.desktop.term.AppShortcut.ZOOM_PANE), Icons.Outlined.Fullscreen) { app.nav = Nav.SESSIONS; engine.toggleZoom() }
        // 1.12.0: the focused pane becomes a tab of its own (its session stays as it is)
        if (t != null && engine.isSplit(t)) act("pane_to_tab", icon = Icons.Outlined.OpenInNew) { app.nav = Nav.SESSIONS; engine.movePaneToNewTab(t.id) }
    }
    // 0.1.20: Type into all tabs (on with every connected session / off; Choose… picks some)
    if (engine != null && engine.tabObjects.count { com.lulabs.consolu.desktop.session.Broadcast.isLive(it) } > 1 || engine != null && com.lulabs.consolu.desktop.session.Broadcast.isOn(engine)) {
        val on = com.lulabs.consolu.desktop.session.Broadcast.isOn(engine)
        act(if (on) "bcast_stop" else "bcast", keys(com.lulabs.consolu.desktop.term.AppShortcut.BROADCAST), Icons.Outlined.Keyboard) {
            app.nav = Nav.SESSIONS; com.lulabs.consolu.desktop.session.Broadcast.toggle(engine); engine.tabById(engine.activeId)?.terminal?.focus()
        }
        act("bcast_choose", icon = Icons.Outlined.Keyboard) { app.nav = Nav.SESSIONS; com.lulabs.consolu.desktop.session.openBroadcastPicker(engine) }
    }
    if (sessions != null && activeTab != null && (activeTab.state == TabState.FAILED || activeTab.state == TabState.DISCONNECTED)) {
        act("reconnect", icon = Icons.Outlined.Refresh) { app.nav = Nav.SESSIONS; sessions.reconnect(activeTab.id) }
    }
    // 1.2.0: every dropped session at once, the tab closed last, and the pane's output as a file
    if (engine != null && engine.droppedTabCount() >= 2) act("reconnect_all", icon = Icons.Outlined.Refresh) { app.nav = Nav.SESSIONS; engine.reconnectAll() }
    if (engine != null && engine.closedTabs.isNotEmpty()) act("reopen_closed", keys(com.lulabs.consolu.desktop.term.AppShortcut.REOPEN_CLOSED), Icons.Outlined.Restore) { app.nav = Nav.SESSIONS; engine.reopenClosed() }
    if (engine != null && activeTab != null && engine.tabById(activeTab.id)?.terminal != null) act("save_output", icon = Icons.Outlined.Save) { app.nav = Nav.SESSIONS; engine.saveOutput(activeTab.id) }
    // 1.6.0: the last command's output (shells that mark commands)
    if (engine != null && activeTab != null && engine.tabById(activeTab.id)?.terminal?.marks?.hasOutput() == true) act("copy_last_output", icon = Icons.Outlined.ContentCopy) { app.nav = Nav.SESSIONS; engine.copyLastOutput(activeTab.id) }
    // 1.13.0: the active tab's host as an OpenSSH command line
    if (engine != null && activeTab != null) engine.tabById(activeTab.id)?.let { t -> (t.hostId ?: t.originHostId)?.let { id -> app.stores.hosts.get(id) }?.let { h -> t to h } }?.let { (t, h) ->
        // the route this tab dialled (Connect via route 2 copies route 2)
        act("copy_ssh", icon = Icons.Outlined.ContentCopy) { com.lulabs.consolu.desktop.ui.hosts.copySshCommand(app, h, t.info?.routeId) }
    }
    act("run_snippet", icon = Icons.Outlined.PlayArrow) { setQuery("#") }
    act("import_backup", icon = Icons.Outlined.FileDownload) { openBackupImport(app) }
    return out
}

/** Hosts show user@host and snippets their command under the title: those subtitles use the UI mono face. */
internal fun paletteMonoSubtitle(s: PaletteSection): Boolean = s == PaletteSection.HOSTS || s == PaletteSection.SNIPPETS

internal fun tabStateText(s: TabState): String = when (s) {
    TabState.CONNECTED -> tr("session.status.connected")
    TabState.CONNECTING -> tr("session.status.connecting")
    TabState.FAILED -> tr("session.status.failed")
    TabState.DISCONNECTED -> tr("session.status.disconnected")
}

private fun sectionTitle(s: PaletteSection) = tr("palette.sec." + s.name.lowercase())

@Composable
private fun Palette(app: AppState, initial: String, close: () -> Unit) {
    val t = LocalTokens.current
    var field by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    var sel by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    val list = rememberLazyListState()
    app.hostsRev; app.snippetsRev; app.settingsRev
    val q = field.text
    // an action that keeps the palette open (Run snippet → "#") sets the query instead of closing
    var keepOpen = false
    val entries = paletteEntries(app, t.dark) { s -> keepOpen = true; field = TextFieldValue(s, TextRange(s.length)); sel = 0 }
    val mode = PaletteModel.parse(q)
    val quick = q.trim().takeIf { mode.mode == PaletteModel.Mode.ALL && it.isNotEmpty() && QuickConnect.parse(it) is QuickConnect.Result.Ok }
    val items: List<PaletteEntry> = PaletteModel.filter(entries, q).let { l ->
        if (quick == null) l else {
            val label = com.lulabs.consolu.desktop.ssh.QuickDefaults.parse(quick)?.let { com.lulabs.consolu.desktop.ssh.QuickDefaults.label(it) } ?: quick
            val qe = PaletteEntry(PaletteSection.HOSTS, "quick", tr("hosts.quick", label), payload = Icons.Outlined.Bolt) { app.connectQuick(quick) }
            // an address (user@host…) is the top item; a bare word goes after everything it matched (PaletteModel.quickIndex)
            val at = PaletteModel.quickIndex(l, quick)
            l.toMutableList().also { it.add(at, qe) }
        }
    }
    if (sel >= items.size) sel = (items.size - 1).coerceAtLeast(0)
    // checks: what Enter would run now (the query as the palette really has it, not as a check typed it)
    if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) SideEffect { com.lulabs.consolu.desktop.ui.common.UiProbe.texts["palette-sel"] = items.getOrNull(sel)?.id ?: "" }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(sel, items.size) { if (items.isNotEmpty()) list.animateScrollToItem(sel) }

    fun go(e: PaletteEntry) {
        keepOpen = false
        e.run()
        if (!keepOpen) close()
    }

    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.width(640.dp).probe("palette-card").background(t.surface, RoundedCornerShape(12.dp)).border(1.dp, t.line, RoundedCornerShape(12.dp)).padding(8.dp)) {
            TextField(
                field, { field = it; sel = 0 },
                modifier = Modifier.fillMaxWidth().probe("palette-field").focusRequester(focus).onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.DirectionDown -> { if (items.isNotEmpty()) sel = (sel + 1) % items.size; true }
                        Key.DirectionUp -> { if (items.isNotEmpty()) sel = (sel - 1 + items.size) % items.size; true }
                        Key.Enter, Key.NumPadEnter -> { items.getOrNull(sel)?.let { go(it) }; true }
                        else -> false
                    }
                },
                placeholder = { Text(tr("palette.hint2"), color = t.faint) },
                leadingIcon = { Icon(Icons.Outlined.Search, null, tint = t.muted) },
                singleLine = true,
                colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, cursorColor = t.accent,
                    focusedTextColor = t.text, unfocusedTextColor = t.text),
            )
            Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(1.dp).background(t.line))
            if (items.isEmpty()) Text(tr("palette.nothing"), color = t.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp))
            LazyColumn(Modifier.heightIn(max = 420.dp).padding(top = 4.dp), state = list) {
                itemsIndexed(items, key = { _, e -> e.id }) { i, e ->
                    Column {
                        if (i == 0 || items[i - 1].section != e.section) {
                            Text(sectionTitle(e.section), color = t.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 12.dp, top = if (i == 0) 4.dp else 12.dp, bottom = 4.dp))
                        }
                        PaletteRow(e, i == sel) { go(e) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(tr("palette.keys2"), color = t.faint, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun PaletteRow(e: PaletteEntry, on: Boolean, onClick: () -> Unit) {
    val t = LocalTokens.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp).background(if (on) t.accentSoft else Color.Transparent, RoundedCornerShape(6.dp)).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            when (val p = e.payload) {
                is Host -> HostGlyph(p, 28)
                is SessionTab -> StatusDot(p.state, 10)
                is Snippet -> Icon(Icons.Outlined.Code, null, tint = t.muted, modifier = Modifier.size(18.dp))
                is ImageVector -> Icon(p, null, tint = if (on) t.accentText else t.muted, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(e.title, color = t.text, fontWeight = if (e.section == PaletteSection.ACTIONS) FontWeight.Normal else FontWeight.SemiBold, fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            // addresses and commands in the UI mono face, like the host list and snippet cards
            if (e.subtitle.isNotBlank()) Text(e.subtitle, color = t.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontFamily = if (paletteMonoSubtitle(e.section)) com.lulabs.consolu.desktop.ui.theme.UiFonts.mono else null)
        }
        val h = e.payload as? Host
        if (h != null && h.routes.size > 1) Text(h.routes.joinToString(" · ") { routeName(it) }, color = t.faint, fontSize = 12.sp, maxLines = 1,
            modifier = Modifier.padding(start = 8.dp))
        e.shortcut?.let { sc ->
            Spacer(Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (k in sc.split('+')) {
                    Box(Modifier.background(t.surface2, RoundedCornerShape(4.dp)).border(1.dp, t.line, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp)) {
                        Text(k, color = t.muted, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}
