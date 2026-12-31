package com.lulabs.consolu.desktop.fwd

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import com.lulabs.consolu.desktop.ui.common.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.lulabs.consolu.desktop.ui.common.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import com.lulabs.consolu.desktop.ui.common.probe
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import com.lulabs.consolu.desktop.ui.common.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lulabs.consolu.core.fwd.ForwardErrors
import com.lulabs.consolu.core.fwd.ForwardState
import com.lulabs.consolu.core.fwd.ForwardStatus
import com.lulabs.consolu.core.model.ForwardField
import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.session.AppDialog
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import kotlinx.coroutines.delay
import java.util.UUID

/** Status text for one forward (shared with tests). */
fun forwardStateText(st: ForwardStatus): String = when (st.state) {
    ForwardState.LISTENING -> tr("fwd.state.listening", st.openConnections)
    ForwardState.STARTING -> tr("fwd.state.starting")
    ForwardState.STOPPED -> tr("fwd.state.stopped")
    ForwardState.FAILED -> when (st.errorCode) {
        ForwardErrors.PORT_IN_USE -> tr("fwd.err.portInUse", st.spec.bindPort)
        ForwardErrors.BIND_DENIED -> tr("fwd.err.bindDenied")
        ForwardErrors.SESSION_ENDED -> tr("fwd.err.sessionEnded")
        ForwardErrors.OPEN_FAILED -> tr("fwd.err.openFailed")
        else -> tr("fwd.err.other")
    }
}

fun forwardLabel(spec: ForwardSpec): String = when (spec.kind) {
    ForwardKind.LOCAL -> "127.0.0.1:${spec.bindPort} → ${if (spec.destHost.contains(':')) "[${spec.destHost}]" else spec.destHost}:${spec.destPort}"
    ForwardKind.DYNAMIC -> "127.0.0.1:${spec.bindPort} · ${tr("fwd.kind.socks")}"
}

private fun human(n: Long): String = when {
    n < 1024 -> "$n B"; n < 1048576 -> String.format("%.1f KB", n / 1024.0); else -> String.format("%.1f MB", n / 1048576.0)
}

@Composable
fun ForwardsPanel(engine: SessionEngine, tab: Tab) {
    val cs = MaterialTheme.colorScheme
    val sid = tab.sessionId
    var tick by remember { mutableIntStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    // 0.1.20: a split tab lists the forwards of ALL its panes (each pane is its own session), each row naming its pane,
    // so a forward started on another pane never looks gone
    val split = engine.isSplit(tab)
    val panes = if (split) engine.panesOf(tab.group) else listOf(tab)
    val sids = panes.mapNotNull { it.sessionId }.toSet()
    DisposableEffect(sids) {
        val l: (String) -> Unit = { s -> if (s in sids) engine.notifier.post(Runnable { tick++ }) }
        engine.forwards.addListener(l)
        onDispose { engine.forwards.removeListener(l) }
    }
    // byte counters move without listener calls: refresh while visible
    LaunchedEffect(sid) { while (true) { delay(1000); tick++ } }
    val rows = remember(sids, tick, tab.host) {
        ForwardGlance.shown(panes.flatMap { p -> p.sessionId?.let { s -> engine.forwards.list(s).map { p to it } }.orEmpty() }) { p, st ->
            st.state == ForwardState.FAILED && p.sessionId?.let { s -> engine.forwards.failedIn(s, st.spec.id) } != null
        }
    }
    val list = rows.filter { it.first === tab }.map { it.second }
    if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) androidx.compose.runtime.SideEffect {
        com.lulabs.consolu.desktop.ui.common.UiProbe.texts["fwd-rows"] = rows.joinToString("|") { it.second.spec.id + "=" + it.second.state }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("session.panel.forwards"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 6.dp).weight(1f))
            TextButton(onClick = { adding = true }, enabled = sid != null && tab.state == com.lulabs.consolu.desktop.api.TabState.CONNECTED) {
                Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(tr("fwd.add"))
            }
        }
        HorizontalDivider(color = cs.outlineVariant)
        if (sid == null) { Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) { Text(tr("sftp.notConnected"), color = cs.onSurfaceVariant) }; return@Column }
        if (rows.isEmpty()) Box(Modifier.fillMaxWidth().padding(16.dp)) { Text(tr("fwd.empty"), color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
        LazyColumn(Modifier.fillMaxSize()) {
            items(rows, key = { it.first.id + "/" + it.second.spec.id }) { (p, st) ->
                val ps = p.sessionId ?: return@items
                ForwardRow(engine, p, ps, st, paneLabel = if (split) engine.paneLabel(p) else null) { tick++ }
            }
        }
    }
    if (adding && sid != null) AddForwardDialog(engine, tab, sid, existing = list, onDone = { adding = false; tick++ })
}

@Composable
private fun ForwardRow(engine: SessionEngine, tab: Tab, sid: String, st: ForwardStatus, paneLabel: String? = null, changed: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    // the saved host as it is now (a duplicated tab's own copy misses forwards saved from another tab since)
    val fresh = listOfNotNull(tab.hostId, tab.originHostId).firstNotNullOfOrNull { id -> try { engine.stores.hosts.get(id) } catch (_: Exception) { null } }
    val saved = tab.hostId != null && (fresh ?: tab.host).forwards.any { it.id == st.spec.id }
    // 1.13.0: a saved forward that starts on connect and is already on in another tab of this host says so
    val holder = if (st.state == ForwardState.STOPPED && saved) engine.forwards.holder(sid, st.spec.id) else null
    val elsewhere = holder != null
    // 1.14.0: another tab of this host tried to start it and couldn't: say why here too; the switch tries again from here
    val failedThere = st.state == ForwardState.FAILED && saved && engine.forwards.failedIn(sid, st.spec.id) != null
    val on = st.state == ForwardState.LISTENING || st.state == ForwardState.STARTING
    val dot = when (st.state) { ForwardState.LISTENING -> Color(0xFF2E9E5B); ForwardState.STARTING -> Color(0xFFE0A100); ForwardState.FAILED -> cs.error; else -> cs.outline }
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            if (st.spec.label.isNotBlank()) Text(st.spec.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (paneLabel != null) Text(tr("fwd.on_pane", paneLabel), style = MaterialTheme.typography.labelSmall, color = cs.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(forwardLabel(st.spec), style = MaterialTheme.typography.bodySmall, fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val extra = buildString {
                append(if (elsewhere) tr("fwd.state.elsewhere") else if (failedThere) tr("fwd.state.failedElsewhere", forwardStateText(st)) else forwardStateText(st))
                if (st.totalConnections > 0) append(" · ↑ ${human(st.bytesUp)} ↓ ${human(st.bytesDown)}")
                if (saved) append(" · ").append(tr(if (st.spec.autoStart) "fwd.savedAuto" else "fwd.saved"))
            }
            if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) androidx.compose.runtime.SideEffect {
                com.lulabs.consolu.desktop.ui.common.UiProbe.texts["fwd-extra:" + st.spec.id] = extra
                com.lulabs.consolu.desktop.ui.common.UiProbe.texts["fwd-switch-enabled:" + st.spec.id] = (!elsewhere).toString()
                com.lulabs.consolu.desktop.ui.common.UiProbe.texts["fwd-switch-on:" + st.spec.id] = on.toString()
            }
            Text(extra, style = MaterialTheme.typography.labelSmall, color = if (st.state == ForwardState.FAILED) cs.error else cs.onSurfaceVariant, maxLines = if (failedThere) 6 else 2)
        }
        Spacer(Modifier.width(8.dp)) // a long address never runs into the switch
        val tk = com.lulabs.consolu.desktop.ui.theme.LocalTokens.current
        Switch(checked = on, enabled = !elsewhere, onCheckedChange = { want ->
            if (want) engine.forwards.start(sid, st.spec) { r -> changed(); if (r.state == ForwardState.FAILED) engine.shell.notify(forwardStateText(r)) }
            else engine.forwards.stop(sid, st.spec.id)
            changed()
        }, modifier = Modifier.probe("fwd-switch:" + st.spec.id), colors = SwitchDefaults.colors(checkedTrackColor = tk.accent, checkedThumbColor = tk.onAccent, uncheckedThumbColor = tk.muted, uncheckedBorderColor = tk.muted)) // the app's switch colours (off: a visible thumb on dark)
        // 1.13.0: a one-off forward that failed stays listed (with why) until it's dismissed here or switched on again
        // 1.14.0: a failure borrowed from another tab of this host can be dismissed here too: it clears in every tab
        val failedSid = if (failedThere) engine.forwards.failedIn(sid, st.spec.id) else null
        if (failedSid != null) IconButton(onClick = { engine.forwards.stop(failedSid, st.spec.id); changed() },
            modifier = Modifier.probe("fwd-dismiss:" + st.spec.id)) { Icon(Icons.Outlined.Close, tr("fwd.dismiss"), tint = cs.onSurfaceVariant) }
        if (!saved && st.state == ForwardState.FAILED) IconButton(onClick = { engine.forwards.stop(sid, st.spec.id); changed() },
            modifier = Modifier.probe("fwd-dismiss:" + st.spec.id)) { Icon(Icons.Outlined.Close, tr("fwd.dismiss"), tint = cs.onSurfaceVariant) }
        if (saved) IconButton(onClick = {
            engine.forwards.stop(sid, st.spec.id)
            if (holder != null) engine.forwards.stop(holder, st.spec.id) // removed from the host: the tab holding it lets go too
            engine.saveHostChange(tab) { h -> h.copy(forwards = h.forwards.filterNot { it.id == st.spec.id }) }
            changed()
        }) { Icon(Icons.Outlined.Delete, tr("fwd.remove"), tint = cs.onSurfaceVariant) }
    }
}

@Composable
private fun AddForwardDialog(engine: SessionEngine, tab: Tab, sid: String, existing: List<ForwardStatus>, onDone: () -> Unit) {
    val zh = I18n.lang == I18n.Lang.ZH_TW
    var kind by remember { mutableStateOf(ForwardKind.LOCAL) }
    var bind by remember { mutableStateOf("") }
    var dHost by remember { mutableStateOf("localhost") }
    var dPort by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var save by remember { mutableStateOf(false) }
    var auto by remember { mutableStateOf(true) }
    var tried by remember { mutableStateOf(false) }
    val canSave = tab.hostId != null
    val spec = ForwardSpec(id = "fwd-" + UUID.randomUUID().toString().take(8), kind = kind, bindPort = bind.trim().toIntOrNull() ?: -1,
        destHost = if (kind == ForwardKind.LOCAL) dHost.trim() else "", destPort = if (kind == ForwardKind.LOCAL) dPort.trim().toIntOrNull() ?: -1 else 0,
        label = label.trim(), autoStart = save && auto)
    val errs = spec.validate()
    val dup = existing.any { it.spec.bindPort == spec.bindPort && (it.state == ForwardState.LISTENING || it.state == ForwardState.STARTING) }
    fun err(f: ForwardField) = if (!tried) null else errs.firstOrNull { it.field == f }?.error?.message(zh)
    AppDialog(tr("fwd.add.title"), onDismiss = onDone, width = 480, height = if (kind == ForwardKind.LOCAL) 560 else 440, buttons = {
        TextButton(onClick = onDone) { Text(tr("common.cancel")) }
        Button(onClick = {
            tried = true
            if (errs.isNotEmpty() || dup) return@Button
            if (save && canSave) {
                val h = engine.stores.hosts.get(tab.hostId ?: tab.host.id) ?: tab.host
                if (h.forwards.size >= ForwardSpec.MAX_PER_HOST) { engine.shell.notify(tr("fwd.err.tooMany", ForwardSpec.MAX_PER_HOST)); return@Button }
                engine.saveHostChange(tab) { cur -> cur.copy(forwards = cur.forwards + spec) }
            }
            engine.forwards.start(sid, spec) { r -> if (r.state == ForwardState.FAILED) engine.shell.notify(forwardStateText(r)) }
            onDone()
        }) { Text(tr("fwd.start")) }
    }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(kind == ForwardKind.LOCAL, { kind = ForwardKind.LOCAL }, label = { Text(tr("fwd.kind.local")) })
            FilterChip(kind == ForwardKind.DYNAMIC, { kind = ForwardKind.DYNAMIC }, label = { Text(tr("fwd.kind.dynamic")) })
        }
        Text(tr(if (kind == ForwardKind.LOCAL) "fwd.kind.local.hint" else "fwd.kind.dynamic.hint"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(bind, { bind = it.filter(Char::isDigit).take(5) }, singleLine = true, label = { Text(tr("fwd.bindPort")) },
            isError = err(ForwardField.BIND_PORT) != null || (tried && dup),
            supportingText = (err(ForwardField.BIND_PORT) ?: if (tried && dup) tr("fwd.err.dup") else null)?.let { m -> { Text(m) } },
            modifier = Modifier.fillMaxWidth())
        if (kind == ForwardKind.LOCAL) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(dHost, { dHost = it }, singleLine = true, label = { Text(tr("fwd.destHost")) }, isError = err(ForwardField.DEST_HOST) != null,
                supportingText = err(ForwardField.DEST_HOST)?.let { m -> { Text(m) } }, modifier = Modifier.weight(2f))
            OutlinedTextField(dPort, { dPort = it.filter(Char::isDigit).take(5) }, singleLine = true, label = { Text(tr("fwd.destPort")) }, isError = err(ForwardField.DEST_PORT) != null,
                supportingText = err(ForwardField.DEST_PORT)?.let { m -> { Text(m) } }, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(label, { label = it.take(60) }, singleLine = true, label = { Text(tr("fwd.label")) }, modifier = Modifier.fillMaxWidth())
        if (canSave) {
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(save, { save = it }); Text(tr("fwd.saveToHost")) }
            if (save) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(auto, { auto = it }); Text(tr("fwd.autoStart")) }
        }
    }
}
