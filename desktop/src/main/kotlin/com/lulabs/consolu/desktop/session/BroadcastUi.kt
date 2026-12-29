package com.lulabs.consolu.desktop.session

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.i18n.trn
import com.lulabs.consolu.desktop.ui.hosts.CheckRow
import com.lulabs.consolu.desktop.ui.common.DialogCard
import com.lulabs.consolu.desktop.ui.common.QuietButton
import com.lulabs.consolu.desktop.ui.common.probe
import com.lulabs.consolu.desktop.ui.theme.LocalTokens

/**
 * 0.1.20: the strip under the tabs while Type into all tabs is on: how many sessions get the keys, Choose… (the
 * picker) and Stop. Accent-tinted so it can't be missed; Esc three times in the terminal also stops.
 */
@Composable
internal fun BroadcastBanner(engine: SessionEngine, active: Tab?) {
    if (!Broadcast.isOn(engine)) return
    val t = LocalTokens.current
    val n = Broadcast.members(engine).size
    val here = active != null && Broadcast.includes(engine, active)
    val text = when {
        !here -> tr("bcast.banner_not_here")
        Broadcast.chosen(engine) == null && Broadcast.leftOut(engine).isEmpty() -> trn("bcast.banner_all", n) // new sessions join
        else -> trn("bcast.banner", n)
    }
    com.lulabs.consolu.desktop.ui.common.ProbeShown("bcast-banner")
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).probe("bcast-banner").background(t.accentSoft)
        .padding(start = 12.dp, end = 6.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = text },
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Keyboard, null, Modifier.size(16.dp), tint = t.accentText)
        Spacer(Modifier.width(8.dp))
        Text(text, Modifier.weight(1f).probe("bcast-count"), color = t.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(tr("bcast.esc_hint"), color = t.muted, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp))
        Box(Modifier.probe("bcast-choose")) { QuietButton(tr("bcast.choose"), color = t.accentText) { openBroadcastPicker(engine) } }
        Box(Modifier.probe("bcast-stop")) { QuietButton(tr("bcast.stop"), color = t.text) { Broadcast.stop(); active?.terminal?.focus() } }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(t.line))
}

/** The small keyboard mark on a tab whose session gets the keys typed in the focused one. */
@Composable
internal fun BroadcastBadge(group: String) {
    val t = LocalTokens.current
    com.lulabs.consolu.desktop.ui.common.ProbeShown("tab-bcast:$group")
    Box(Modifier.probe("tab-bcast:$group").size(16.dp).background(t.accentSoft, RoundedCornerShape(4.dp))
        .semantics { contentDescription = tr("bcast.badge") }, contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Keyboard, null, Modifier.size(12.dp), tint = t.accentText)
    }
}

/** True when a pane of [group] (other than the focused pane) gets the typed keys. */
internal fun receivesBroadcast(engine: SessionEngine, group: String): Boolean =
    Broadcast.isOn(engine) && Broadcast.members(engine).any { it.group == group && it.id != engine.activeId }

/** Choose which sessions get the keys: every connected one (default), or some. Tabs that aren't connected are shown, off. */
internal fun openBroadcastPicker(engine: SessionEngine) {
    engine.shell.present { close ->
        val t = LocalTokens.current
        val tabs = engine.tabObjects.toList()
        val start = Broadcast.chosen(engine)
        val out = Broadcast.leftOut(engine)
        var all by remember { mutableStateOf(start == null && out.isEmpty()) }
        var picked by remember { mutableStateOf(start?.minus(out) ?: tabs.filter { Broadcast.isLive(it) && it.id !in out }.map { it.id }.toSet()) }
        fun done() {
            val live = tabs.filter { Broadcast.isLive(it) }.map { it.id }.toSet()
            Broadcast.start(engine, if (all) null else picked intersect live)
            close()
            engine.tabById(engine.activeId)?.terminal?.focus()
        }
        DialogCard(tr("bcast.pick.title"), width = 440.dp, subtitle = tr("bcast.pick.sub"), buttons = {
            Box(Modifier.probe("bcast-pick-cancel")) { QuietButton(tr("common.cancel"), color = t.muted) { close(); engine.tabById(engine.activeId)?.terminal?.focus() } }
            com.lulabs.consolu.desktop.ui.common.Button(onClick = { done() }, modifier = Modifier.probe("bcast-pick-ok")) { Text(tr("bcast.pick.ok")) }
        }) {
            Text(tr("bcast.pick.passwords"), Modifier.probe("bcast-pick-passwords").padding(bottom = 6.dp), color = t.muted, fontSize = 12.5.sp)
            Box(Modifier.probe("bcast-pick-all")) { CheckRow(tr("bcast.pick.all"), all) { all = it } }
            Box(Modifier.fillMaxWidth().height(1.dp).background(t.line))
            Column(Modifier.padding(top = 4.dp)) {
                for (tab in tabs) {
                    val live = Broadcast.isLive(tab)
                    val on = live && (all || tab.id in picked)
                    Row(Modifier.probe("bcast-pick:" + tab.id), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            if (live) CheckRow(engine.paneLabel(tab), on) { v -> val base = if (all) tabs.filter { Broadcast.isLive(it) }.map { it.id }.toSet() else picked; picked = if (v) base + tab.id else base - tab.id; all = false }
                            else Text(engine.paneLabel(tab), Modifier.padding(start = 48.dp, top = 14.dp, bottom = 14.dp), color = t.faint, fontSize = 13.5.sp)
                        }
                        if (!live) Text(tabStateLabel(tab.state), color = t.faint, fontSize = 12.sp, modifier = Modifier.padding(end = 8.dp))
                    }
                }
            }
        }
    }
}

private fun tabStateLabel(s: TabState): String = when (s) {
    TabState.CONNECTED -> tr("session.status.connected")
    TabState.CONNECTING -> tr("session.status.connecting")
    TabState.FAILED -> tr("session.status.failed")
    TabState.DISCONNECTED -> tr("session.status.disconnected")
}
