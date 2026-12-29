package com.lulabs.consolu.desktop.ui.hosts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.discovery.DiscoveryState
import com.lulabs.consolu.desktop.discovery.Found
import com.lulabs.consolu.desktop.discovery.FoundDedupe
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.ui.common.HoverBox
import com.lulabs.consolu.desktop.ui.common.IconAction
import com.lulabs.consolu.desktop.ui.common.Pill
import com.lulabs.consolu.desktop.ui.common.SectionLabel
import com.lulabs.consolu.desktop.ui.common.SmallAction
import com.lulabs.consolu.desktop.ui.common.Ui
import com.lulabs.consolu.desktop.ui.common.probe
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import com.lulabs.consolu.desktop.ui.theme.UiFonts

/**
 * "Found on your network" under the saved hosts: SSH servers on this PC's LAN(s) and tailnet peers that aren't saved
 * yet. Folded by default (header: count, spinner while scanning, refresh); each row has one "Add" that opens the
 * new-host form filled in. Scans on its own when Hosts opens and the last scan is over a minute old. Hidden when
 * Settings → "Find hosts on my network" is off. 0.1.18: while scanning the header shows how far it got (a ring + "42%")
 * and Refresh turns into Stop; the empty state says how many addresses were checked.
 */
@Composable
fun FoundOnNetwork(app: AppState, saved: List<Host>, modifier: Modifier = Modifier) {
    if (!app.desktopPrefs.findOnNetwork) return
    val t = LocalTokens.current
    LaunchedEffect(Unit) { DiscoveryState.scanIfStale() }
    val rows = FoundDedupe.filter(DiscoveryState.found, saved)
    val open = DiscoveryState.expanded
    val scanning = DiscoveryState.scanning
    val rot by androidx.compose.animation.core.animateFloatAsState(if (open) 90f else 0f, androidx.compose.animation.core.tween(Ui.ANIM_MS))
    val title = tr("disc.title")
    Column(modifier.fillMaxWidth().padding(top = 14.dp).probe("found-section")) {
        Row(Modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(8.dp)).probe("found-header")
            .clickable(onClickLabel = tr(if (open) "uic.hosts.group.collapse" else "uic.hosts.group.expand", title), role = Role.Button) { DiscoveryState.expanded = !open }
            .semantics { stateDescription = if (open) tr("ui.a11y.expanded") else tr("ui.a11y.collapsed") }
            .padding(start = 6.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp).graphicsLayer { rotationZ = rot }, tint = t.faint)
            Spacer(Modifier.width(4.dp))
            SectionLabel(title)
            if (rows.isNotEmpty()) { Spacer(Modifier.width(8.dp)); Text(rows.size.toString(), color = t.faint, fontSize = 12.sp, modifier = Modifier.probe("found-count")) }
            Spacer(Modifier.weight(1f))
            if (scanning) {
                val p = DiscoveryState.progress
                if (DiscoveryState.total > 0) {
                    val shown by androidx.compose.animation.core.animateFloatAsState(p, androidx.compose.animation.core.tween(Ui.ANIM_MS))
                    CircularProgressIndicator(progress = { shown }, modifier = Modifier.size(14.dp).probe("found-spinner"), color = t.accent, strokeWidth = 2.dp, trackColor = t.line)
                    Spacer(Modifier.width(6.dp))
                    Text(tr("disc.percent", (p * 100).toInt()), color = t.faint, fontSize = 12.sp, maxLines = 1, modifier = Modifier.probe("found-progress"))
                } else CircularProgressIndicator(Modifier.size(14.dp).probe("found-spinner"), color = t.muted, strokeWidth = 2.dp, trackColor = Color.Transparent)
            }
            Spacer(Modifier.width(4.dp))
            if (scanning) Box(Modifier.probe("found-stop")) {
                IconAction(Icons.Outlined.Close, tr("disc.stop"), size = 30.dp) { DiscoveryState.cancel() }
            } else Box(Modifier.probe("found-refresh")) {
                IconAction(Icons.Outlined.Refresh, tr("disc.refresh"), size = 30.dp) { DiscoveryState.expanded = true; DiscoveryState.scan() }
            }
        }
        if (open) {
            when {
                rows.isEmpty() && (scanning || !DiscoveryState.scanned) -> {
                    val line = if (scanning && DiscoveryState.total > 0) tr("disc.scanning") + "  ·  " + tr("disc.checked", DiscoveryState.checked, DiscoveryState.total) else tr("disc.scanning")
                    Text(line, color = t.faint, fontSize = 12.5.sp, modifier = Modifier.padding(start = 26.dp, top = 6.dp, bottom = 4.dp).probe("found-looking"))
                }
                rows.isEmpty() -> Text(tr("disc.none"), color = t.faint, fontSize = 12.5.sp, modifier = Modifier.padding(start = 26.dp, top = 6.dp, bottom = 4.dp).probe("found-empty"))
                else -> for (f in rows) FoundRow(app, f)
            }
        }
    }
}

@Composable
private fun FoundRow(app: AppState, f: Found) {
    val t = LocalTokens.current
    HoverBox(Modifier.fillMaxWidth().padding(vertical = 1.dp)) { hovered ->
        Row(Modifier.fillMaxWidth().height(48.dp).probe("found:" + f.name)
            .background(if (hovered) t.accent.copy(alpha = 0.06f) else Color.Transparent, RoundedCornerShape(10.dp))
            .semantics(mergeDescendants = true) { contentDescription = f.name + ", " + f.address }
            .padding(start = 26.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(f.name, color = t.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = listOfNotNull(f.address + (if (f.port != 22) ":" + f.port else ""), f.hint).joinToString("  ·  ")
                Text(sub, color = t.muted, fontFamily = UiFonts.mono, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (f.tailnet) Pill(tr("route.lbl.tailnet"), t.info, t.infoSoft)
                if (f.tailnet && f.address == f.tailnetAddress && f.sshOpen) Pill(tr("disc.ssh"), t.ok, t.okSoft)
                Box(Modifier.probe("found-add:" + f.name).semantics { contentDescription = tr("disc.add_desc", f.name) }) {
                    SmallAction(tr("disc.add"), icon = Icons.Outlined.Add) { addFoundHost(app, f) }
                }
            }
        }
    }
}

/**
 * Opens the new-host form filled from [f]: name, address, port, user (mDNS `u=`), the key (id_ed25519 when saved, else
 * the newest, the same first pick as a blank new host); plus a Tailnet route.
 */
fun addFoundHost(app: AppState, f: Found) {
    val keyId = com.lulabs.consolu.desktop.ssh.DotSsh.preferredKeyId(app.stores.keys)
    openHostEditor(app, null, prefill = { d -> FoundPrefill.apply(d, f, keyId) })
}

/** The prefill itself (FoundPrefillTest). */
object FoundPrefill {
    fun apply(d: HostDraft, f: Found, keyId: String?) {
        d.setAddress(f.address)
        d.typeName(f.name)
        if (f.port != 22) d.typePort(f.port.toString())
        f.user?.let { d.typeUser(it) }
        if (keyId != null) { d.authKind = AuthKind.KEY; d.keyId = keyId }
        val ts = f.tailnetAddress
        if (f.tailnet && ts != null && !ts.equals(f.address, ignoreCase = true)) d.routes.add(RouteDraft(null).also { it.hostname = ts; it.port = "22" })
    }
}
