package com.lulabs.consolu.desktop.ui.keys

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.KeyEntry
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.Nav
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.ssh.KeyInstall
import com.lulabs.consolu.desktop.ui.common.DialogCard
import com.lulabs.consolu.desktop.ui.common.Field
import com.lulabs.consolu.desktop.ui.common.MutedText
import com.lulabs.consolu.desktop.ui.common.Pill
import com.lulabs.consolu.desktop.ui.common.PrimaryButton
import com.lulabs.consolu.desktop.ui.common.QuietButton
import com.lulabs.consolu.desktop.ui.common.focusRing
import com.lulabs.consolu.desktop.ui.common.probe
import com.lulabs.consolu.desktop.ui.hosts.CheckRow
import com.lulabs.consolu.desktop.ui.hosts.HostGlyph
import com.lulabs.consolu.desktop.ui.hosts.matches
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import com.lulabs.consolu.desktop.ui.theme.UiFonts

/**
 * Keys → "Install on host…": pick a saved host (search when there are many), optionally switch that host to this key,
 * then [KeyInstall] does the rest. Hosts with a connected tab are marked: the install runs there without a new login.
 */
fun openKeyInstall(app: AppState, k: KeyEntry) {
    app.push(tag = "key-install") { close ->
        val t = LocalTokens.current
        app.hostsRev
        val hosts = remember(app.hostsRev) { app.stores.hosts.sorted() }
        var query by remember { mutableStateOf("") }
        var picked by remember { mutableStateOf<String?>(if (hosts.size == 1) hosts[0].id else null) }
        var useKey by remember { mutableStateOf(true) }
        val host = hosts.firstOrNull { it.id == picked }
        val engine = app.sessions as? SessionEngine
        DialogCard(tr("ui.keys.install.title", k.name), width = 560.dp, buttons = {
            QuietButton(tr("common.cancel"), color = t.muted) { close() }
            Box(Modifier.probe("key-install-go")) {
                PrimaryButton(tr("ui.keys.install.go"), enabled = host != null && engine != null) {
                    val h = host ?: return@PrimaryButton
                    close()
                    startKeyInstall(app, h, k, switch = useKey && KeyInstall.offerSwitch(h, k))
                }
            }
        }) {
            MutedText(tr("ui.keys.install.body"))
            if (hosts.isEmpty()) {
                Text(tr("ui.keys.install.none"), color = t.muted, fontSize = 13.5.sp, modifier = Modifier.padding(vertical = 8.dp).probe("key-install-none"))
                return@DialogCard
            }
            if (hosts.size > 6) Field(query, { query = it }, tr("ui.keys.install.search"), placeholder = tr("ui.keys.install.search"))
            val shown = hosts.filter { matches(it, query) }
            Column(Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()).probe("key-install-hosts"),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (shown.isEmpty()) Text(tr("ui.keys.install.no_match"), color = t.muted, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
                for (h in shown) {
                    val open = engine?.let { KeyInstall.connectedTab(it, h.id) } != null
                    PickRow(h, k, selected = h.id == picked, open = open) { picked = h.id }
                }
            }
            if (host != null && KeyInstall.offerSwitch(host, k)) {
                Box(Modifier.probe("key-install-use")) { CheckRow(tr("ui.keys.install.use", host.displayName), useKey) { useKey = it } }
            }
        }
    }
}

@Composable
private fun PickRow(h: Host, k: KeyEntry, selected: Boolean, open: Boolean, onPick: () -> Unit) {
    val t = LocalTokens.current
    val src = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().probe("key-install-host:" + h.displayName)
            .background(if (selected) t.accentSoft else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(10.dp))
            .border(1.dp, if (selected) t.accent.copy(alpha = 0.55f) else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(10.dp))
            .focusRing(src, 10.dp, outside = false)
            .clickable(interactionSource = src, indication = null, onClick = onPick)
            .semantics(mergeDescendants = true) { role = Role.RadioButton; this.selected = selected; contentDescription = h.displayName + ", " + h.address }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HostGlyph(h, 28)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(h.displayName, color = t.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(h.address, color = t.muted, fontFamily = UiFonts.mono, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if ((h.auth as? HostAuth.Key)?.keyId == k.id) { Spacer(Modifier.width(6.dp)); Pill(tr("ui.keys.install.has"), t.muted, t.surface3) }
        if (open) {
            Spacer(Modifier.width(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(t.ok, CircleShape)); Spacer(Modifier.width(5.dp))
                Text(tr("ui.keys.install.open"), color = t.ok, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

/** Runs the install and reports in the snackbar; a host without an open tab gets one (its prompts show in Sessions). */
fun startKeyInstall(app: AppState, h: Host, k: KeyEntry, switch: Boolean) {
    val engine = app.sessions as? SessionEngine ?: run { app.toast(tr("engine.missing")); return }
    if (KeyInstall.connectedTab(engine, h.id) == null) app.nav = Nav.SESSIONS
    app.toast(tr("ui.keys.install.running", h.displayName))
    KeyInstall.install(engine, h, k) { o ->
        val name = h.displayName
        val good = o is KeyInstall.Outcome.Added || o is KeyInstall.Outcome.AlreadyThere
        // the host moves to the key (and its saved password goes) only after the key signed in once by itself
        if (good && switch) KeyInstall.verifyThenUse(engine, app.stores, h, k) { ok ->
            app.toast(if (ok) keyInstallMessage(o, name, switched = true) else tr("ui.keys.install.not_accepted", name))
        } else app.toast(keyInstallMessage(o, name, switched = false))
    }
}

/** The snackbar line for [o] (pure; KeyInstallTest). */
fun keyInstallMessage(o: KeyInstall.Outcome, host: String, switched: Boolean): String = when (o) {
    KeyInstall.Outcome.Added -> tr(if (switched) "ui.keys.install.added_used" else "ui.keys.install.added", host)
    KeyInstall.Outcome.AlreadyThere -> tr(if (switched) "ui.keys.install.present_used" else "ui.keys.install.present", host)
    is KeyInstall.Outcome.Failed -> when (o.reason) {
        KeyInstall.Reason.NOT_CONNECTED -> tr("ui.keys.install.fail.connect", host)
        KeyInstall.Reason.LOST -> tr("ui.keys.install.fail.lost", host)
        KeyInstall.Reason.NO_SHELL -> tr("ui.keys.install.fail.shell", host)
        KeyInstall.Reason.WRITE_FAILED -> tr("ui.keys.install.fail.write", host)
        KeyInstall.Reason.TIMEOUT -> tr("ui.keys.install.fail.timeout", host)
        KeyInstall.Reason.BAD_KEY -> tr("ui.keys.install.fail.key")
    }
}
