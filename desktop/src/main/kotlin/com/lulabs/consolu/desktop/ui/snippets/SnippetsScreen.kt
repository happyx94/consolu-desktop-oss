package com.lulabs.consolu.desktop.ui.snippets

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.core.model.Snippet
import com.lulabs.consolu.core.power.SnippetTemplate
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.i18n.trn
import com.lulabs.consolu.desktop.ui.common.DialogCard
import com.lulabs.consolu.desktop.ui.common.EmptyState
import com.lulabs.consolu.desktop.ui.common.Field
import com.lulabs.consolu.desktop.ui.common.MutedText
import com.lulabs.consolu.desktop.ui.common.Pill
import com.lulabs.consolu.desktop.ui.common.PrimaryButton
import com.lulabs.consolu.desktop.ui.common.QuietButton
import com.lulabs.consolu.desktop.ui.common.ScreenHeader
import com.lulabs.consolu.desktop.ui.common.SecondaryButton
import com.lulabs.consolu.desktop.ui.common.SectionLabel
import com.lulabs.consolu.desktop.ui.common.confirm
import com.lulabs.consolu.desktop.ui.hosts.CheckRow
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.outlined.Close
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.lulabs.consolu.desktop.ui.common.Segmented
import com.lulabs.consolu.desktop.ui.common.Tip
import com.lulabs.consolu.desktop.ui.common.focusRing

@Composable
fun SnippetsScreen(app: AppState) {
    val t = LocalTokens.current
    app.snippetsRev; app.hostsRev
    val all = app.stores.snippets.all().sortedWith(com.lulabs.consolu.data.SnippetStore.BY_RECENT)
    val groups = SnippetGroups.group(all)
    val active = app.sessions?.activeId != null
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(tr("snip.title"), if (all.isEmpty()) null else com.lulabs.consolu.desktop.i18n.trn("ui.snip.count", all.size)) {
            PrimaryButton(tr("snip.add"), icon = Icons.Outlined.Add) { openSnippetEditor(app, null) }
        }
        if (all.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState(Icons.Outlined.Code, tr("snip.empty.title"), tr("snip.empty.body")) {
                    PrimaryButton(tr("snip.add"), icon = Icons.Outlined.Add) { openSnippetEditor(app, null) }
                }
            }
            return
        }
        if (!active) MutedText(tr("snip.no_session"), Modifier.padding(start = 28.dp, bottom = 6.dp))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
            if (groups.global.isNotEmpty()) {
                item("h:global") { SectionLabel(tr("ui.snip.scope.all"), Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp)) }
                items(groups.global, key = { "g:" + it.id }) { SnippetRow(app, it, active) }
            }
            if (groups.limited.isNotEmpty()) {
                item("h:limited") { SectionLabel(tr("ui.snip.section.some"), Modifier.padding(start = 4.dp, top = 16.dp, bottom = 4.dp)) }
                items(groups.limited, key = { "l:" + it.id }) { SnippetRow(app, it, active) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SnippetRow(app: AppState, s: Snippet, active: Boolean) {
    val t = LocalTokens.current
    ContextMenuArea(items = {
        listOf(
            ContextMenuItem(tr("snip.run")) { runSnippet(app, s, true) },
            ContextMenuItem(tr("snip.insert")) { runSnippet(app, s, false) },
            ContextMenuItem(tr("common.edit")) { openSnippetEditor(app, s.id) },
            ContextMenuItem(tr("snip.duplicate")) { app.stores.snippets.duplicate(s.id, tr("snip.copy_suffix")) },
            ContextMenuItem(tr("common.delete")) { app.confirm(tr("snip.delete.title"), tr("snip.delete.body", s.name), tr("common.delete")) { app.stores.snippets.delete(s.id) } },
        )
    }) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp).background(t.surface, RoundedCornerShape(14.dp)).border(1.dp, t.line, RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.name, color = t.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (SnippetTemplate.variables(s.body).any { it.name !in SnippetTemplate.BUILTINS }) Pill(tr("snip.has_vars"), t.info, t.infoSoft)
                    if (s.sendEnter) Tip(tr("ui.snip.runs_tip")) { Pill(tr("ui.snip.runs"), t.accentText, t.accentSoft) }
                }
                Spacer(Modifier.size(4.dp))
                Box(Modifier.fillMaxWidth().background(t.tileTerm, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(s.body, color = androidx.compose.ui.graphics.Color(0xFFE9EDF2), fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono, fontSize = 12.5.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                if (s.hostIds.isNotEmpty()) {
                    Spacer(Modifier.size(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(tr("ui.snip.for_hosts"), color = t.faint, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 2.dp))
                        for (n in SnippetGroups.hostNames(s) { app.stores.hosts.get(it)?.displayName }) Pill(n, t.muted, t.surface3)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            // Insert + Run side by side (Windows order: secondary, then primary) keeps every card one height
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (active) {
                    QuietButton(tr("snip.insert")) { runSnippet(app, s, false) }
                    PrimaryButton(tr("snip.run"), icon = Icons.Outlined.PlayArrow) { runSnippet(app, s, true) }
                } else {
                    // disabled buttons swallow hover on Compose Desktop: the tooltip sits on a wrapper
                    Tip(tr("ui.snip.open_first")) { Box { QuietButton(tr("snip.insert"), enabled = false) { } } }
                    Tip(tr("ui.snip.open_first")) { Box { PrimaryButton(tr("snip.run"), enabled = false, icon = Icons.Outlined.PlayArrow) { } } }
                }
            }
        }
    }
}

/** Sends [s] to the active terminal (asks for {{variables}} first). [enter] = Run, else Insert. */
fun runSnippet(app: AppState, s: Snippet, enter: Boolean) {
    val sessions = app.sessions
    val activeId = sessions?.activeId
    if (sessions == null || activeId == null) { app.toast(tr("snip.no_session")); return }
    val tab = sessions.tabs.firstOrNull { it.id == activeId }
    val host = tab?.hostId?.let { app.stores.hosts.get(it) }
    val builtins = SnippetTemplate.builtinsFor(host?.displayName ?: tab?.title ?: "", host?.hostname ?: "", host?.username ?: "", host?.port ?: 22)
    val vars = SnippetTemplate.variables(s.body).filter { it.name !in SnippetTemplate.BUILTINS }.distinctBy { it.name }
    fun send(values: Map<String, String>) {
        val text = SnippetTemplate.render(s.body, values, builtins)
        sessions.sendToActive(text, enter)
        app.nav = com.lulabs.consolu.desktop.app.Nav.SESSIONS   // show the terminal the text went to
        app.stores.snippets.markUsed(s.id)
        app.toast(tr(if (enter) "snip.sent_run" else "snip.sent_insert", s.name))
    }
    if (vars.isEmpty()) { send(emptyMap()); return }
    app.push { close ->
        val values = remember { mutableStateMapOf<String, String>().apply { vars.forEach { put(it.name, it.default ?: "") } } }
        DialogCard(s.name, width = 560.dp, subtitle = tr("snip.vars.sub"), buttons = {
            QuietButton(tr("common.cancel"), color = LocalTokens.current.muted) { close() }
            PrimaryButton(if (enter) tr("snip.run") else tr("snip.insert")) { close(); send(values.toMap()) }
        }) {
            for (v in vars) Field(values[v.name] ?: "", { values[v.name] = it }, v.name, mono = true)
            val preview = SnippetTemplate.render(s.body, values.toMap(), builtins)
            Box(Modifier.fillMaxWidth().background(LocalTokens.current.tileTerm, RoundedCornerShape(8.dp)).padding(10.dp)) {
                Text(preview, color = androidx.compose.ui.graphics.Color(0xFFE9EDF2), fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono, fontSize = 12.5.sp)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
fun openSnippetEditor(app: AppState, id: String?) {
    app.push { close ->
        val t = LocalTokens.current
        val orig = remember { id?.let { app.stores.snippets.get(it) } }
        var name by remember { mutableStateOf(orig?.name ?: "") }
        var body by remember { mutableStateOf(orig?.body ?: "") }
        var sendEnter by remember { mutableStateOf(orig?.sendEnter ?: false) }
        val hostIds = remember { mutableStateListOf<String>().apply { addAll(orig?.hostIds.orEmpty()) } }
        var some by remember { mutableStateOf(orig?.hostIds?.isNotEmpty() == true) }
        var hostQuery by remember { mutableStateOf("") }
        var needHost by remember { mutableStateOf(false) }
        var errors by remember { mutableStateOf<List<com.lulabs.consolu.core.model.SnippetProblem>>(emptyList()) }
        fun problem(vararg p: com.lulabs.consolu.core.model.SnippetProblem) = errors.firstOrNull { it in p }?.let { if (app.zh) it.zhTW else it.en }
        DialogCard(if (orig == null) tr("snip.new") else tr("snip.edit"), width = 640.dp, buttons = {
            QuietButton(tr("common.cancel"), color = t.muted) { close() }
            PrimaryButton(tr("common.save")) {
                val s = (orig ?: Snippet(id = newId(), name = "", body = "")).copy(name = name, body = body, sendEnter = sendEnter, hostIds = if (some) hostIds.toList() else emptyList())
                errors = s.copy(name = s.name.trim()).validate()
                needHost = some && hostIds.isEmpty()
                if (errors.isEmpty() && !needHost) { app.stores.snippets.save(s); close() }
            }
        }) {
            Field(name, { name = it }, tr("snip.name"), placeholder = tr("snip.name_hint"),
                error = problem(com.lulabs.consolu.core.model.SnippetProblem.NAME_EMPTY, com.lulabs.consolu.core.model.SnippetProblem.NAME_TOO_LONG))
            Field(body, { body = it }, tr("snip.body"), singleLine = false, minLines = 4, mono = true, helper = tr("snip.body_helper"),
                error = problem(com.lulabs.consolu.core.model.SnippetProblem.BODY_EMPTY, com.lulabs.consolu.core.model.SnippetProblem.BODY_TOO_LONG))
            CheckRow(tr("snip.send_enter"), sendEnter) { sendEnter = it }
            SectionLabel(tr("snip.hosts"))
            Segmented(listOf(false to tr("ui.snip.scope.all"), true to tr("ui.snip.scope.some")), some, { some = it; needHost = false })
            if (some) HostPicker(app, hostIds, hostQuery, { hostQuery = it }, error = needHost) { needHost = false }
            else MutedText(tr("snip.hosts_all"))
        }
    }
}

/** "Only these hosts": selected hosts as removable chips, then a search box over the rest (click a chip to add). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HostPicker(app: AppState, hostIds: MutableList<String>, query: String, onQuery: (String) -> Unit, error: Boolean, onPicked: () -> Unit) {
    val t = LocalTokens.current
    val all = app.stores.hosts.sorted()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (hostIds.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (id in hostIds.toList()) {
                val name = app.stores.hosts.get(id)?.displayName ?: continue
                HostChip(name, selected = true) { hostIds.remove(id) }
            }
        }
        Field(query, onQuery, tr("ui.snip.search_hosts"), placeholder = tr("ui.snip.search_hosts"))
        val rest = SnippetGroups.filterHosts(all, query, hostIds.toSet(), { it.id }, { it.displayName })
        if (rest.isEmpty()) MutedText(tr("ui.snip.no_match"))
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (h in rest.take(40)) HostChip(h.displayName, selected = false) { hostIds.add(h.id); onPicked() }
        }
        if (error) Text(tr("ui.snip.pick_one"), color = t.err, fontSize = 12.5.sp)
    }
}

@Composable
private fun HostChip(name: String, selected: Boolean, onClick: () -> Unit) {
    val t = LocalTokens.current
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        Modifier.background(if (selected) t.accentSoft else t.surface2, RoundedCornerShape(999.dp))
            .border(1.dp, if (selected) t.accent.copy(alpha = 0.5f) else t.line, RoundedCornerShape(999.dp))
            .focusRing(src, 999.dp)
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .semantics { contentDescription = name; role = Role.Checkbox; this.selected = selected }
            .padding(start = 10.dp, end = if (selected) 6.dp else 10.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!selected) { Icon(Icons.Outlined.Add, null, tint = t.muted, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
        Text(name, color = if (selected) t.accentText else t.text, fontSize = 12.5.sp, maxLines = 1)
        if (selected) { Spacer(Modifier.width(4.dp)); Icon(Icons.Outlined.Close, null, tint = t.accentText, modifier = Modifier.size(14.dp)) }
    }
}
