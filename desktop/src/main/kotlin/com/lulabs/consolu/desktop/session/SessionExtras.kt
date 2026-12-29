package com.lulabs.consolu.desktop.session

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.ViewQuilt
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.core.model.cleanTmuxName
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.ssh.Tmux
import com.lulabs.consolu.desktop.ui.common.AppMenu
import com.lulabs.consolu.desktop.ui.common.Field
import com.lulabs.consolu.desktop.ui.common.IconAction
import com.lulabs.consolu.desktop.ui.common.SmallAction
import com.lulabs.consolu.desktop.ui.common.probe
import com.lulabs.consolu.desktop.ui.theme.LocalTokens

/**
 * Per-session extras over the terminal, one slim line that only shows when there is something to offer:
 *  - tmux: the server has tmux sessions (probed once per connection on a separate exec channel, 2 s, quietly) →
 *    "tmux: attach <name> ▾"; one click types `tmux attach -t <name>` into the shell. Not shown when the host already
 *    attaches tmux on connect.
 *  - quick connect: once connected, "Save host" keeps the address as a saved host.
 * × hides the line for this connection.
 */
object SessionExtras {
    /** sessionId → tmux sessions found (absent = not probed yet). */
    internal val tmux = mutableStateMapOf<String, List<Tmux.Session>>()
    /** sessionIds whose line was closed or used. */
    internal val hidden = mutableStateMapOf<String, Boolean>()

    /** 0.1.18: per-host probe answers (no tmux there / probed a moment ago). */
    internal val probeCache = Tmux.ProbeCache()
    /** Test hook: exec channels the probe opened this run. */
    @Volatile internal var probesRun = 0

    /**
     * Runs the probe for [sessionId] once; [done] gets the sessions (empty on any problem). [hostKey] given: a host
     * known to have no tmux, or probed in the last minute, is answered from [probeCache] without an exec.
     */
    fun probeTmux(engine: SessionEngine, sessionId: String, hostKey: String? = null, done: (List<Tmux.Session>) -> Unit = {}) {
        if (tmux.containsKey(sessionId)) return
        hostKey?.let { k -> probeCache.cached(k)?.let { hit -> tmux[sessionId] = Tmux.order(hit); done(hit); return } }
        tmux[sessionId] = emptyList()
        try {
            probesRun++
            engine.registry.exec(sessionId, Tmux.LIST_COMMAND, Tmux.TIMEOUT_MS, 16 * 1024) { out, _ ->
                val text = if (out == null || out.timedOut) null else String(out.stdout, Charsets.UTF_8)
                val list = text?.let { Tmux.parse(it) }.orEmpty()
                hostKey?.let { probeCache.record(it, text, list) }
                tmux[sessionId] = Tmux.order(list)
                done(list)
            }
        } catch (_: Exception) { done(emptyList()) }
    }

    /** Types the attach command into [tab]'s shell. */
    fun attach(engine: SessionEngine, tab: Tab, name: String) {
        engine.activate(tab.id)
        engine.sendToActive(Tmux.attachCommand(name), enter = true)
        tab.sessionId?.let { hidden[it] = true }
    }

    /** Saves a quick-connect tab's host (one click): the same address, user and sign-in, as a normal host. */
    fun saveQuick(engine: SessionEngine, tab: Tab): Boolean {
        if (tab.quickSpec == null) return false
        val h = tab.host
        val existing = engine.stores.hosts.findSame(h.username, h.hostname, h.port)
        val target = existing ?: engine.stores.hosts.save(h.copy(id = newId(), createdAt = 0L))
        // 0.1.18 (review 4d): the key the user trusted on the quick tab stays trusted for the saved host
        try { carryTrust(engine.stores.knownHosts, h, target) } catch (_: Exception) { }
        tab.quickSpec = null
        tab.sessionId?.let { hidden[it] = true }
        engine.shell.notify(tr("ssh.quick.saved", h.username + "@" + h.hostname))
        return existing == null
    }
}

/**
 * 0.1.18: [from]'s trusted host key also trusted for [to] (when [to] has none yet), labelled with [to]'s name. Returns
 * true when [to] ends up with [from]'s key. A different key already stored for [to] is never overwritten.
 */
internal fun carryTrust(known: com.lulabs.consolu.data.KnownHostsStore, from: com.lulabs.consolu.core.model.Host,
                        to: com.lulabs.consolu.core.model.Host): Boolean {
    val src = known.get(com.lulabs.consolu.core.model.KnownHost.idFor(from)) ?: return false
    val dstId = com.lulabs.consolu.core.model.KnownHost.idFor(to)
    val have = known.get(dstId)
    if (have != null) return have.publicKeyBase64 == src.publicKeyBase64
    known.trust(dstId, src.keyType, java.util.Base64.getDecoder().decode(src.publicKeyBase64), to.displayName, to.id)
    return true
}

@Composable
internal fun SessionExtrasLine(engine: SessionEngine, tab: Tab) {
    val sid = tab.sessionId ?: return
    val connected = tab.state == TabState.CONNECTED && tab.shellAttached
    val autoTmux = tab.host.effectiveTmux(engine.stores.settings.get())
    LaunchedEffect(sid, connected) {
        if (connected && !autoTmux) {
            kotlinx.coroutines.delay(Tmux.DELAY_MS)
            SessionExtras.probeTmux(engine, sid, Tmux.hostKey(tab.host.username, tab.host.hostname, tab.host.port))
        }
    }
    if (!connected || SessionExtras.hidden[sid] == true) return
    val sessions = if (autoTmux) emptyList() else SessionExtras.tmux[sid].orEmpty()
    val canSave = tab.quickSpec != null
    if (sessions.isEmpty() && !canSave) return
    val t = LocalTokens.current
    Row(Modifier.fillMaxWidth().heightIn(min = 34.dp).background(t.surface2).padding(start = 12.dp, end = 4.dp).probe("session-extras"),
        verticalAlignment = Alignment.CenterVertically) {
        if (sessions.isNotEmpty()) {
            Icon(Icons.Outlined.ViewQuilt, null, Modifier.size(16.dp), tint = t.muted)
            Spacer(Modifier.width(6.dp))
            Text("tmux:", color = t.muted, fontSize = 13.sp)
            Spacer(Modifier.width(6.dp))
            val first = sessions.first()
            SmallAction(tr("ssh.tmux.attach", first.name), primary = true) { SessionExtras.attach(engine, tab, first.name) }
            if (sessions.size > 1) {
                var open by remember { mutableStateOf(false) }
                Box {
                    IconAction(Icons.Outlined.ExpandMore, tr("ssh.tmux.more"), size = 28.dp) { open = true }
                    AppMenu(open, onDismissRequest = { open = false }) {
                        sessions.forEach { s ->
                            DropdownMenuItem({
                                Text(s.name + (if (s.attached > 0) "  · " + tr("ssh.tmux.attached") else ""), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }, onClick = { open = false; SessionExtras.attach(engine, tab, s.name) })
                        }
                    }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (canSave) SmallAction(tr("ssh.quick.save"), icon = Icons.Outlined.BookmarkAdd) { SessionExtras.saveQuick(engine, tab) }
        IconAction(Icons.Outlined.Close, tr("ssh.hide"), size = 28.dp) { SessionExtras.hidden[sid] = true }
    }
}

/** Host editor (Connection options): the tmux session name, shown while "Attach to tmux" isn't Off. */
@Composable
fun TmuxSessionField(tmux: Boolean?, value: String, onChange: (String) -> Unit) {
    if (tmux != true) return
    Field(value, { v -> onChange(v.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '_' || it == '-' }.take(32)) },
        tr("ssh.tmux.name"), placeholder = "consolu", mono = true, helper = tr("ssh.tmux.name_help", cleanTmuxName(value) ?: "consolu"))
}
