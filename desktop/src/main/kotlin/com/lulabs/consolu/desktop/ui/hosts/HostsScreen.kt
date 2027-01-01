package com.lulabs.consolu.desktop.ui.hosts

import com.lulabs.consolu.desktop.ui.common.probe
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.QuickConnect
import com.lulabs.consolu.core.model.RouteOption
import com.lulabs.consolu.core.route.RouteRules
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.ui.common.EmptyState
import com.lulabs.consolu.desktop.ui.common.Pill
import com.lulabs.consolu.desktop.ui.common.PrimaryButton
import com.lulabs.consolu.desktop.ui.common.ScreenHeader
import com.lulabs.consolu.desktop.ui.common.SecondaryButton
import com.lulabs.consolu.desktop.ui.common.SectionLabel
import com.lulabs.consolu.desktop.ui.common.confirm
import com.lulabs.consolu.desktop.ui.common.relativeTime
import com.lulabs.consolu.desktop.ui.importer.openBackupImport
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import com.lulabs.consolu.desktop.ui.theme.Tokens
import androidx.compose.animation.Crossfade
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.lulabs.consolu.desktop.i18n.trn
import com.lulabs.consolu.desktop.ui.common.HoverBox
import com.lulabs.consolu.desktop.ui.common.rowClicks
import com.lulabs.consolu.desktop.ui.common.IconAction
import com.lulabs.consolu.desktop.ui.common.AppMenu
import com.lulabs.consolu.desktop.ui.common.SmallAction
import com.lulabs.consolu.desktop.ui.common.Ui
import com.lulabs.consolu.desktop.ui.common.focusRingIf
import com.lulabs.consolu.desktop.ui.theme.UiFonts

/** Short route name: the user's label, else the kind ("Home LAN", "Tailnet", "Cloudflare", "Jump host", "Direct"). */
fun routeName(opt: RouteOption): String = opt.label.ifBlank { routeKindName(opt) }

fun routeKindName(opt: RouteOption): String = when (RouteRules.labelKind(opt)) {
    RouteRules.LabelKind.HOME_LAN -> tr("route.lbl.lan")
    RouteRules.LabelKind.TAILNET -> tr("route.lbl.tailnet")
    RouteRules.LabelKind.CLOUDFLARE -> tr("route.lbl.cf")
    RouteRules.LabelKind.JUMP -> tr("route.lbl.jump")
    RouteRules.LabelKind.DIRECT -> tr("route.lbl.direct")
}

fun routeColors(opt: RouteOption, t: Tokens): Pair<Color, Color> = when (RouteRules.labelKind(opt)) {
    RouteRules.LabelKind.CLOUDFLARE -> t.access to t.accessSoft
    RouteRules.LabelKind.TAILNET -> t.info to t.infoSoft
    RouteRules.LabelKind.HOME_LAN -> t.ok to t.okSoft
    RouteRules.LabelKind.JUMP -> t.muted to t.surface3
    RouteRules.LabelKind.DIRECT -> t.info to t.infoSoft
}

/** The host's icon tile, shared by the host list and the command palette: cloud = Access only, house = home LAN, else server. */
@Composable
fun HostGlyph(h: Host, size: Int) {
    val t = LocalTokens.current
    val cf = h.routes.any { RouteRules.labelKind(it) == RouteRules.LabelKind.CLOUDFLARE } && h.routes.size == 1
    val home = h.routes.any { RouteRules.labelKind(it) == RouteRules.LabelKind.HOME_LAN }
    // 0.1.20: a host colour tints the tile (same glyph, so the route kind still reads)
    val own = com.lulabs.consolu.desktop.ui.theme.hostTint(h.color, t.dark)
    Box(Modifier.size(size.dp).probe("host-glyph:" + h.id)
        .background(own?.copy(alpha = if (t.dark) 0.18f else 0.14f) ?: if (cf) t.accessSoft else t.infoSoft, RoundedCornerShape((size * 0.28f).dp)),
        contentAlignment = Alignment.Center) {
        Icon(if (cf) Icons.Outlined.Cloud else if (home) Icons.Outlined.Home else Icons.Outlined.Dns, null, tint = own ?: if (cf) t.access else t.info,
            modifier = Modifier.size((size * 0.52f).dp))
    }
}

/**
 * Search: every word of [q] has to appear somewhere on the host (name, user@address, group, tags, route names), in any
 * order, so "prod db" finds "db-1" in the group "prod" (1.13.0; before, the whole text had to appear in one field).
 */
/** Spaces between search words, the full-width one a Chinese input method types (U+3000) too. */
private val WORD_GAP = Regex("[\\s\\u3000]+")

fun matches(h: Host, q: String): Boolean {
    if (q.isBlank()) return true
    val words = q.lowercase().split(WORD_GAP).filter { it.isNotEmpty() }
    val fields = buildList {
        add(h.displayName); add(h.address); h.group?.let(::add); addAll(h.tags)
        for (r in h.routes) { add(r.hostname); add(r.label) }
    }.map { it.lowercase() }
    return words.all { w -> fields.any { it.contains(w) } }
}

/** How often a host card's "N min ago" is recomputed while Hosts is open. */
internal const val LAST_USED_TICK_MS = 30_000L

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HostsScreen(app: AppState) {
    val t = LocalTokens.current
    app.hostsRev; app.prefsRev
    // 0.1.17: "5 min ago" ages while the screen is open (it used to change only on a navigation); re-read at once on a
    // host change (a session that just ended says "just now")
    val now by androidx.compose.runtime.produceState(System.currentTimeMillis(), app.hostsRev) {
        value = System.currentTimeMillis()
        while (true) { kotlinx.coroutines.delay(LAST_USED_TICK_MS); value = System.currentTimeMillis() }
    }
    val prefs = app.desktopPrefs
    // 1.13.0: sorted and searched once per change, not on every redraw (typing stays instant with hundreds of hosts)
    val all = remember(app.hostsRev, prefs.hostSort) { HostOrder.sort(app.stores.hosts.sorted(), prefs.hostSort) }
    val collapsed = prefs.collapsedGroups
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableIntStateOf(0) }
    val groupOrder = compareBy<String> { it.isEmpty() }.thenBy { it.lowercase() }
    val filtered = remember(all, query) { all.filter { matches(it, query) } }
    // Display order (grouped sections flattened), so arrow keys and the highlight follow what's on screen.
    // folded groups drop out of the keyboard order too (a search shows every match, folded or not)
    val list = if (filtered.any { it.group != null }) filtered.groupBy { it.group ?: "" }.toSortedMap(groupOrder)
        .flatMap { (g, hs) -> if (g in collapsed && query.isBlank()) emptyList() else hs } else filtered
    val quick = query.trim().takeIf { it.isNotEmpty() && QuickConnect.parse(it) is QuickConnect.Result.Ok }
    val openCount = app.sessions?.tabs?.size ?: 0
    val searchFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    LaunchedEffect(query) { selected = 0 }
    if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) androidx.compose.runtime.SideEffect {
        com.lulabs.consolu.desktop.ui.common.UiProbe.texts["hosts-shown"] = list.joinToString("|") { it.displayName }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(tr("hosts.title"), subtitle = if (all.isEmpty()) null else hostsSubtitle(all.size, openCount)) {
            if (all.isNotEmpty()) SortToggle(app, prefs.hostSort)
            if (all.isNotEmpty()) HostsMoreMenu(app)
            // first run: the welcome below carries the one primary "Add host" (no second copy up here)
            if (all.isNotEmpty()) PrimaryButton(tr("hosts.add"), icon = Icons.Outlined.Add) { openHostEditor(app, null) }
        }
        if (all.isEmpty()) {
            // 0.1.15: the welcome can carry the .ssh offer card and an open "Found on your network" list too, so it scrolls
            // when taller than the window (centred when it fits) instead of clipping the top and bottom.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 16.dp, bottom = 48.dp).probe("hosts-welcome-scroll"),
                    horizontalAlignment = Alignment.CenterHorizontally) { Welcome(app); FoundOnNetwork(app, all, Modifier.width(560.dp).padding(top = 12.dp)) }
            }
            return
        }
        // Search that doubles as quick connect.
        Row(
            Modifier.padding(horizontal = 24.dp).fillMaxWidth().height(40.dp).background(t.surface2, RoundedCornerShape(10.dp)).border(1.dp, t.line, RoundedCornerShape(10.dp))
                .padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = t.muted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text(tr("hosts.search"), color = t.faint, fontSize = 13.5.sp)
                BasicTextField(
                    value = query, onValueChange = { query = it }, singleLine = true, cursorBrush = SolidColor(t.accent),
                    textStyle = TextStyle(color = t.text, fontSize = 13.5.sp),
                    modifier = Modifier.fillMaxWidth().probe("hosts-search").focusRequester(searchFocus).semantics { contentDescription = tr("hosts.search") }.onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionDown -> { if (list.isNotEmpty()) selected = (selected + 1).coerceAtMost(list.size - 1); true }
                            Key.DirectionUp -> { selected = (selected - 1).coerceAtLeast(0); true }
                            Key.Enter, Key.NumPadEnter -> {
                                val h = list.getOrNull(selected)
                                if (h != null) app.connect(h) else if (quick != null) app.connectQuick(quick)
                                true
                            }
                            Key.Escape -> if (query.isNotEmpty()) { query = ""; true } else false
                            else -> false
                        }
                    },
                )
            }
            if (quick != null) SmallAction(tr("hosts.quick", com.lulabs.consolu.desktop.ssh.QuickDefaults.parse(quick)?.let { com.lulabs.consolu.desktop.ssh.QuickDefaults.label(it) } ?: quick), primary = true, icon = Icons.Outlined.Bolt) { app.connectQuick(quick) }
        }
        Spacer(Modifier.height(8.dp))
        if (list.isEmpty()) {
            Text(if (quick != null) tr("hosts.no_match_quick") else tr("hosts.no_match"), color = t.muted, fontSize = 13.5.sp, modifier = Modifier.padding(horizontal = 32.dp, vertical = 16.dp).probe("hosts-no-match"))
        }
        val grouped = filtered.any { it.group != null }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            if (grouped) {
                val byGroup = filtered.groupBy { it.group ?: "" }.toSortedMap(groupOrder)
                for ((g, hs) in byGroup) {
                    val open = g !in collapsed || query.isNotBlank()
                    item(key = "g:$g") {
                        GroupHeader(g.ifEmpty { tr("hosts.ungrouped") }, hs.size, open, enabled = query.isBlank(),
                            onConnectAll = { connectGroup(app, g.ifEmpty { tr("hosts.ungrouped") }, hs) }) {
                            app.updatePrefs { p -> p.copy(collapsedGroups = if (g in p.collapsedGroups) p.collapsedGroups - g else p.collapsedGroups + g) }
                        }
                    }
                    if (open) items(hs, key = { it.id }) { h -> HostRow(app, h, list.indexOf(h) == selected, now) { selected = list.indexOf(h) } }
                }
            } else {
                items(list, key = { it.id }) { h -> HostRow(app, h, list.indexOf(h) == selected, now) { selected = list.indexOf(h) } }
            }
            if (query.isBlank()) item(key = "found-on-network") { FoundOnNetwork(app, all) }
        }
    }
    LaunchedEffect(Unit) { try { searchFocus.requestFocus() } catch (_: Exception) { } }
}

/** "12 hosts · 1 open" (plural-aware). */
fun hostsSubtitle(hosts: Int, open: Int): String = trn("ui.hosts.count", hosts) + " · " + tr("ui.hosts.open", open)

/** Hosts header overflow: the phone import lives here once hosts exist (and in Settings → Backup). */
@Composable
private fun HostsMoreMenu(app: AppState) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(Icons.Outlined.MoreHoriz, tr("ui.more"), size = 36.dp) { open = true }
        AppMenu(open, onDismissRequest = { open = false }) {
            DropdownMenuItem({ Text(tr("ui.hosts.import_menu")) }, leadingIcon = { Icon(Icons.Outlined.PhoneAndroid, null, Modifier.size(18.dp)) },
                onClick = { open = false; openBackupImport(app) })
            com.lulabs.consolu.desktop.ui.keys.SshConfigMenuItem(app) { open = false }
        }
    }
}

/**
 * First run: the app mark, a welcome line and one short hint, then the ways in, most common first: Add host
 * (the one primary button), Quick connect (type user@host, Enter), then the quiet imports side by side (from your phone;
 * from SSH config when .ssh/config lists hosts) and what the automatic .ssh import found, with a link to Keys.
 */
@Composable
private fun Welcome(app: AppState) {
    val t = LocalTokens.current
    Column(Modifier.width(400.dp).probe("hosts-welcome"), horizontalAlignment = Alignment.CenterHorizontally) {
        com.lulabs.consolu.desktop.ui.AppMark(64)
        Spacer(Modifier.height(20.dp))
        Text(tr("hosts.empty.title"), style = androidx.compose.material3.MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold), color = t.text,
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(tr("hosts.empty.body"), color = t.muted, fontSize = 14.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Box(Modifier.fillMaxWidth().height(44.dp).probe("hosts-welcome-add")) {
            com.lulabs.consolu.desktop.ui.common.Button(onClick = { openHostEditor(app, null) }, modifier = Modifier.fillMaxSize(), shape = RoundedCornerShape(10.dp), ringRadius = 10.dp,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = t.accent, contentColor = t.onAccent)) {
                Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(tr("hosts.add"), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(1.dp).background(t.line))
            Text(tr("ui.hosts.or_quick"), color = t.faint, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp))
            Box(Modifier.weight(1f).height(1.dp).background(t.line))
        }
        Spacer(Modifier.height(12.dp))
        QuickConnectField(app)
        Spacer(Modifier.height(16.dp))
        // the quiet ways in, side by side: from the phone app's backup, and (0.1.16) from .ssh/config when it lists hosts
        val dot = com.lulabs.consolu.desktop.ui.keys.DotSshUi.welcome
        // one row, centred under the column; it may be a little wider than the column (long labels, zh-TW) rather than wrap
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Row(Modifier.wrapContentWidth(unbounded = true),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            com.lulabs.consolu.desktop.ui.common.TextButton(onClick = { openBackupImport(app) }, modifier = Modifier.probe("welcome-import-phone"),
                shape = RoundedCornerShape(8.dp), ringRadius = 8.dp) {
                Icon(Icons.Outlined.PhoneAndroid, null, Modifier.size(16.dp), tint = t.accentText); Spacer(Modifier.width(6.dp))
                Text(tr("hosts.import_phone"), color = t.accentText, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, maxLines = 1)
            }
            if (dot != null && dot.configHosts > 0) {
                com.lulabs.consolu.desktop.ui.common.TextButton(onClick = { com.lulabs.consolu.desktop.ui.keys.importConfigFromWelcome(app) },
                    modifier = Modifier.probe("welcome-import-config"), shape = RoundedCornerShape(8.dp), ringRadius = 8.dp) {
                    Icon(Icons.Outlined.Description, null, Modifier.size(16.dp), tint = t.accentText); Spacer(Modifier.width(6.dp))
                    Text(tr("ssh.config.menu"), color = t.accentText, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, maxLines = 1)
                }
            }
        } }
        com.lulabs.consolu.desktop.ui.keys.DotSshWelcomeLine(app)
    }
}

/** First-run third path: type user@host and connect without saving a host. */
@Composable
private fun QuickConnectField(app: AppState) {
    val t = LocalTokens.current
    var v by remember { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    val ok = v.trim().isNotEmpty() && QuickConnect.parse(v.trim()) is QuickConnect.Result.Ok
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
        Row(
            Modifier.fillMaxWidth().height(44.dp).background(t.surface2, RoundedCornerShape(10.dp))
                .border(if (focused) 2.dp else 1.dp, if (focused) t.accent else t.line, RoundedCornerShape(10.dp))
                .onFocusChanged { focused = it.hasFocus }.padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Bolt, null, tint = t.muted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (v.isEmpty()) Text(tr("ui.hosts.quick_hint"), color = t.faint, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicTextField(v, { v = it }, singleLine = true, cursorBrush = SolidColor(t.accent), textStyle = TextStyle(color = t.text, fontSize = 13.5.sp, fontFamily = UiFonts.mono),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = tr("ui.hosts.quick_label") }.onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter) && ok) { app.connectQuick(v.trim()); true } else false
                    })
            }
            if (ok) SmallAction(tr("ui.hosts.quick_go"), primary = true) { app.connectQuick(v.trim()) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HostRow(app: AppState, h: Host, selected: Boolean, now: Long, onSelect: () -> Unit) {
    val t = LocalTokens.current
    // a connected tab wins over an older disconnected / failed one of the same host
    val live = app.sessions?.tabs?.filter { it.hostId == h.id }?.let { l -> l.lastOrNull { it.state == TabState.CONNECTED } ?: l.lastOrNull() }
    val last = app.desktopPrefs.lastResults[h.id]
    var menu by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val items = {
        buildList {
            add(ContextMenuItem(tr("hosts.menu.connect")) { app.connect(h) })
            if (h.isMultiRoute) for (r in h.routes) add(ContextMenuItem(tr("hosts.menu.connect_via", routeName(r))) { app.connect(h, r.id) })
            add(ContextMenuItem(tr("hosts.menu.edit")) { openHostEditor(app, h.id) })
            add(ContextMenuItem(tr("hosts.menu.duplicate")) { duplicateHost(app, h) })
            add(ContextMenuItem(tr("hosts.menu.copy_ssh")) { copySshCommand(app, h) })
            add(ContextMenuItem(if (h.pinned) tr("hosts.menu.unpin") else tr("hosts.menu.pin")) { app.stores.hosts.setPinned(h.id, !h.pinned) })
            add(ContextMenuItem(tr("hosts.menu.delete")) { deleteHost(app, h) })
        }
    }
    ContextMenuArea(items = items) {
        HoverBox(Modifier.fillMaxWidth().padding(vertical = 1.dp)) { hovered ->
            // three distinct looks: selected = raised surface + gold outline; hover = accent tint over whatever is
            // underneath (so hovering the selected card still changes); pressed = a stronger tint. Hover actions show on
            // hover, an open menu, or keyboard focus anywhere in the card (hasFocus: Tab from the card onto its own
            // Connect / Edit / ⋯ must not hide them, or the focus falls out of the card).
            var pressed by remember { mutableStateOf(false) }
            var focused by remember { mutableStateOf(false) }
            var cardFocused by remember { mutableStateOf(false) }
            val active = hovered || menu || focused
            val base = if (selected) t.surface2 else Color.Transparent
            val tint by androidx.compose.animation.animateColorAsState(
                when { pressed -> t.accent.copy(alpha = 0.18f); hovered || focused -> t.accent.copy(alpha = 0.08f); else -> Color.Transparent },
                Ui.anim(), label = "host-tint")
            Row(
                Modifier.fillMaxWidth().height(56.dp).probe("host:" + h.displayName)
                    .background(base, RoundedCornerShape(10.dp))
                    .background(tint, RoundedCornerShape(10.dp))
                    .border(1.dp, if (selected) t.accent.copy(alpha = 0.55f) else Color.Transparent, RoundedCornerShape(10.dp))
                    .onFocusChanged { focused = it.hasFocus; cardFocused = it.isFocused }
                    .focusRingIf(cardFocused, 10.dp, outside = false)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                // Main pass = after the card's own buttons: a press their clickable consumed (Connect /
                                // Edit / ⋯) must not tint the whole card.
                                val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Main)
                                when (ev.type) {
                                    androidx.compose.ui.input.pointer.PointerEventType.Press -> pressed = ev.buttons.isPrimaryPressed && ev.changes.none { it.isConsumed }
                                    androidx.compose.ui.input.pointer.PointerEventType.Release,
                                    androidx.compose.ui.input.pointer.PointerEventType.Exit -> pressed = false
                                }
                            }
                        }
                    }
                    .rowClicks(focus, onSelect = onSelect, onOpen = { app.connect(h) })
                    .semantics(mergeDescendants = true) { contentDescription = h.displayName + ", " + h.address }
                    .padding(start = 12.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HostGlyph(h, 32)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(h.displayName, color = t.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (live != null) {
                            Spacer(Modifier.width(6.dp))
                            val c = when (live.state) { TabState.CONNECTED -> t.ok; TabState.CONNECTING -> t.accent; TabState.FAILED -> t.err; TabState.DISCONNECTED -> t.faint }
                            Box(Modifier.size(7.dp).background(c, CircleShape))
                        }
                        if (h.pinned) { Spacer(Modifier.width(6.dp)); Icon(Icons.Outlined.Star, tr("hosts.menu.unpin"), tint = t.accentText, modifier = Modifier.size(14.dp)) }
                    }
                    Text(h.address, color = t.muted, fontFamily = UiFonts.mono, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (r in h.routes.take(3)) { val (fg, bg2) = routeColors(r, t); Pill(routeName(r), fg, bg2) }
                    if (h.routes.size > 3) Pill("+" + (h.routes.size - 3), t.muted, t.surface3)
                    if (h.forwards.isNotEmpty()) Pill(trn("ui.hosts.forwards", h.forwards.size), t.muted, t.surface3)
                    for (tag in h.tags.take(2)) Pill(tag, t.muted, t.surface3)
                }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.width(176.dp), contentAlignment = Alignment.CenterEnd) {
                    Crossfade(active, animationSpec = Ui.anim(), label = "row-actions") { showActions ->
                        if (showActions) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Box(Modifier.probe("host-connect:" + h.displayName)) { SmallAction(tr("hosts.menu.connect"), primary = true, icon = Icons.Outlined.PlayArrow) { app.connect(h) } }
                                IconAction(Icons.Outlined.Edit, tr("ui.edit")) { openHostEditor(app, h.id) }
                                Box(Modifier.probe("host-more:" + h.id)) {
                                    IconAction(Icons.Outlined.MoreHoriz, tr("ui.more")) { menu = true }
                                    AppMenu(menu, onDismissRequest = { menu = false }) {
                                        if (h.isMultiRoute) for (r in h.routes) DropdownMenuItem({ Text(tr("hosts.menu.connect_via", routeName(r))) }, onClick = { menu = false; app.connect(h, r.id) })
                                        DropdownMenuItem({ Text(tr("hosts.menu.duplicate")) }, onClick = { menu = false; duplicateHost(app, h) })
                                        DropdownMenuItem({ Text(tr("hosts.menu.copy_ssh")) }, onClick = { menu = false; copySshCommand(app, h) }, modifier = Modifier.probe("host-copy-ssh:" + h.id))
                                        DropdownMenuItem({ Text(if (h.pinned) tr("hosts.menu.unpin") else tr("hosts.menu.pin")) }, onClick = { menu = false; app.stores.hosts.setPinned(h.id, !h.pinned) })
                                        DropdownMenuItem({ Text(tr("hosts.menu.delete"), color = t.err) }, onClick = { menu = false; deleteHost(app, h) })
                                    }
                                }
                            }
                        } else {
                            val status = when {
                                live != null -> when (live.state) {
                                    TabState.CONNECTED -> tr("hosts.status.connected") to t.ok
                                    TabState.CONNECTING -> tr("hosts.status.connecting") to t.accentText
                                    TabState.FAILED -> tr("hosts.status.failed") to t.err
                                    TabState.DISCONNECTED -> tr("hosts.status.disconnected") to t.muted
                                }
                                last != null && !last.ok -> tr("hosts.status.last_failed", relativeTime(last.atMs, now)) to t.err
                                h.lastConnectedAt != null -> relativeTime(h.lastConnectedAt, now) to t.faint
                                else -> "" to t.faint
                            }
                            if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) androidx.compose.runtime.SideEffect { com.lulabs.consolu.desktop.ui.common.UiProbe.texts["host-status:" + h.displayName] = status.first }
                            Text(status.first, color = status.second, fontSize = 12.sp, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

/** 1.13.0: the host's OpenSSH command line ([com.lulabs.consolu.desktop.ssh.SshCommand]) on the clipboard. */
fun copySshCommand(app: AppState, h: Host, routeId: String? = null) {
    val cmd = com.lulabs.consolu.desktop.ssh.SshCommand.of(h, { id -> try { app.stores.hosts.get(id) } catch (_: Exception) { null } }, routeId)
        ?: run { app.toast(tr("hosts.copy_ssh_none")); return }
    com.lulabs.consolu.desktop.platform.Platform.copyToClipboard(cmd)
    app.toast(tr("hosts.copied_ssh", cmd))
}

fun duplicateHost(app: AppState, h: Host) {
    // A saved password belongs to one host (deleting either would delete it): the copy asks instead (as on Android).
    val auth = if (h.auth is HostAuth.Password) HostAuth.AskEveryTime else h.auth
    val copy = app.stores.hosts.save(h.copy(id = newId(), name = tr("hosts.copy_name", h.displayName), pinned = false, lastConnectedAt = null,
        auth = auth, createdAt = 0L, updatedAt = 0L, legacyKeyId = ""))
    app.toast(tr("hosts.duplicated", copy.displayName))
}

/** The delete-host confirmation text: [direct] = hosts that jump through it, [nested] = hosts that reach it through another hop. */
internal fun deleteHostBody(name: String, direct: List<String>, nested: List<String>): String {
    val sep = if (com.lulabs.consolu.desktop.i18n.I18n.lang == com.lulabs.consolu.desktop.i18n.I18n.Lang.ZH_TW) "、" else ", "
    return when {
        direct.isEmpty() && nested.isEmpty() -> tr("hosts.delete.body", name)
        nested.isEmpty() -> tr("hosts.delete.body_hop", name, direct.joinToString(sep))
        direct.isEmpty() -> tr("hosts.delete.body_nested", name, nested.joinToString(sep))
        else -> tr("hosts.delete.body_hop_nested", name, direct.joinToString(sep), nested.joinToString(sep))
    }
}

fun deleteHost(app: AppState, h: Host, after: () -> Unit = {}) {
    val users = app.stores.hosts.usingAsHop(h.id)
    // 1.0.0: also the hosts that reach it through another jump host's own chain, by name
    val nested = app.stores.hosts.reachingThroughHop(h.id)
    val body = deleteHostBody(h.displayName, users.map { it.displayName }, nested.map { it.displayName })
    if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) com.lulabs.consolu.desktop.ui.common.UiProbe.texts["host-delete-body"] = body
    app.confirm(tr("hosts.delete.title"), body, tr("common.delete")) {
        val stores = app.stores
        stores.hosts.remove(h.id)
        (h.auth as? HostAuth.Password)?.let { try { stores.vault.delete(it.secretRef) } catch (_: Exception) { } }
        try { stores.knownHosts.forgetHost(h.id) } catch (_: Exception) { }
        try { stores.snippets.dropHost(h.id) } catch (_: Exception) { }
        try { com.lulabs.consolu.desktop.sftp.FilesPrefs.get().forgetHost(h.id) } catch (_: Exception) { }
        app.updatePrefs { it.copy(lastResults = it.lastResults - h.id) }
        app.toast(tr("hosts.deleted", h.displayName))
        after()
    }
}


/** Host list order (pure; HostOrderTest). The store's order is pinned → last used → name. */
object HostOrder {
    fun sort(hosts: List<Host>, mode: String): List<com.lulabs.consolu.core.model.Host> =
        if (mode == com.lulabs.consolu.desktop.platform.DesktopPrefs.SORT_NAME)
            hosts.sortedWith(compareByDescending<com.lulabs.consolu.core.model.Host> { it.pinned }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.displayName })
        else hosts
}

/** "Last used | Name" in the header: how the list is ordered (pinned hosts stay on top either way). */
@Composable
private fun SortToggle(app: AppState, mode: String) {
    com.lulabs.consolu.desktop.ui.common.Segmented(
        listOf(com.lulabs.consolu.desktop.platform.DesktopPrefs.SORT_RECENT to tr("uic.hosts.sort.recent"), com.lulabs.consolu.desktop.platform.DesktopPrefs.SORT_NAME to tr("uic.hosts.sort.name")),
        mode, { m -> app.updatePrefs { it.copy(hostSort = m) } })
}

/** A group's header: chevron + name + count; click (or Enter / Space) folds it. Remembered across restarts. */
@Composable
private fun GroupHeader(name: String, count: Int, open: Boolean, enabled: Boolean, onConnectAll: () -> Unit, onToggle: () -> Unit) {
    val t = LocalTokens.current
    val rot by androidx.compose.animation.core.animateFloatAsState(if (open) 90f else 0f, androidx.compose.animation.core.tween(com.lulabs.consolu.desktop.ui.common.Ui.ANIM_MS))
    val label = tr(if (open) "uic.hosts.group.collapse" else "uic.hosts.group.expand", name)
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).probe("group:" + name).clip(RoundedCornerShape(8.dp))
        .clickable(enabled = enabled, onClickLabel = label, role = androidx.compose.ui.semantics.Role.Button) { onToggle() }
        .semantics { stateDescription = if (open) tr("ui.a11y.expanded") else tr("ui.a11y.collapsed") }
        .padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp).graphicsLayer { rotationZ = rot }, tint = t.faint)
        Spacer(Modifier.width(4.dp))
        SectionLabel(name, Modifier.weight(1f))
        // 1.17.0: every host of the group (the ones shown, when a search narrows it) in its own tab, one click
        if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) com.lulabs.consolu.desktop.ui.common.UiProbe.texts["group-count:$name"] = count.toString()
        if (count >= 2) {
            val connectLabel = tr("hosts.group.connect_all", count, name)
            if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) com.lulabs.consolu.desktop.ui.common.UiProbe.texts["group-connect-label:$name"] = connectLabel
            IconAction(Icons.Outlined.PlayArrow, connectLabel, Modifier.probe("group-connect:" + name), size = 26.dp) { onConnectAll() }
            Spacer(Modifier.width(6.dp))
        }
        Text(count.toString(), color = t.faint, fontSize = 12.sp)
    }
}

/**
 * 1.17.0: Connect all: opens a tab for each host of [group] in list order (a host that already has a tab gets that tab
 * back, reconnected when it dropped), then shows the first. More than [GroupConnect.ASK_OVER] new tabs asks first.
 * 1.18.0: counts what really opened, shows the first host's own tab, opens the hosts as saved when the question is
 * answered, and hosts that ask for a password take turns ([SessionEngine.openAll]).
 */
fun connectGroup(app: AppState, group: String, hosts: List<Host>) {
    if (hosts.isEmpty()) return
    val s0 = app.sessions
    val fresh = GroupConnect.newTabs(hosts.map { it.id }) { id -> s0?.primaryTab(id) != null }
    val go = go@{
        val s = app.sessions ?: run { app.toast(tr("engine.missing")); return@go }
        // a host edited or deleted while the question was open: as saved now
        val now = hosts.mapNotNull { h -> try { app.stores.hosts.get(h.id) } catch (_: Exception) { null } }
        if (now.isEmpty()) return@go
        val before = s.tabs.map { it.id }.toSet()
        (s as? com.lulabs.consolu.desktop.session.SessionEngine)?.openAll(now) ?: now.forEach { s.open(it) }
        val opened = s.tabs.count { it.id !in before }
        s.primaryTab(now.first().id)?.let { s.activate(it) }
        app.nav = Nav.SESSIONS
        app.toast(GroupConnect.message(group, now.size, opened))
    }
    if (fresh > GroupConnect.ASK_OVER) {
        val body = tr("hosts.group.ask.body", fresh, group)
        if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) com.lulabs.consolu.desktop.ui.common.UiProbe.texts["group-connect-ask"] = body
        app.confirm(tr("hosts.group.ask.title"), body, tr("hosts.group.ask.ok", fresh), destructive = false) { go() }
    } else go()
}

/** 1.17.0: Connect all's rules (pure; GroupConnectTest). */
object GroupConnect {
    /** More hosts than this in one click asks first. */
    const val ASK_OVER = 8

    /** 1.18.0: how many new tabs Connect all opens: the hosts in [hostIds] without a tab of their own ([hasTab]). */
    fun newTabs(hostIds: List<String>, hasTab: (String) -> Boolean): Int = hostIds.distinct().count { !hasTab(it) }

    /** The notice after Connect all of [hosts] hosts: [opened] = the tabs that really opened, the rest had one already. */
    fun message(group: String, hosts: Int, opened: Int): String {
        val already = (hosts - opened).coerceAtLeast(0)
        return when {
            already == 0 -> trn("hosts.group.opened", opened, group)
            opened == 0 -> tr("hosts.group.all_open", group)
            else -> trn("hosts.group.opened_some", opened, group, already)
        }
    }
}
