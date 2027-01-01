package com.lulabs.consolu.desktop.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.term.AppShortcut
import com.lulabs.consolu.desktop.term.KeyChord
import com.lulabs.consolu.desktop.term.KeyGroup
import com.lulabs.consolu.desktop.term.Keymap
import com.lulabs.consolu.desktop.ui.common.DialogCard
import com.lulabs.consolu.desktop.ui.common.IconAction
import com.lulabs.consolu.desktop.ui.common.MutedText
import com.lulabs.consolu.desktop.ui.common.PrimaryButton
import com.lulabs.consolu.desktop.ui.common.QuietButton
import com.lulabs.consolu.desktop.ui.common.Segmented
import com.lulabs.consolu.desktop.ui.common.Tip
import com.lulabs.consolu.desktop.ui.common.confirm
import com.lulabs.consolu.desktop.ui.common.focusRing
import com.lulabs.consolu.desktop.ui.common.probe
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import com.lulabs.consolu.desktop.ui.theme.UiFonts

/**
 * 0.1.19 Settings → Keyboard: every app shortcut with its keys. Click a key to change it, × to remove it, + to add
 * another; keys two actions share are marked (the most recently set action wins). "Reset to defaults" undoes it all.
 * Stored in keybindings.properties next to the other prefs ([Keymap]).
 */
@Composable
internal fun KeyboardSettings(app: AppState) {
    val t = LocalTokens.current
    val custom = Keymap.overrides.isNotEmpty()
    val conflicts = Keymap.conflicts()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MutedText(tr("kbd.sub"), Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Box(Modifier.probe("keys-reset-all")) {
            QuietButton(tr("kbd.reset_all"), enabled = custom) {
                app.confirm(tr("kbd.reset_all.title"), tr("kbd.reset_all.body"), tr("kbd.reset_all"), destructive = false) { Keymap.resetAll() }
            }
        }
    }
    if (conflicts.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().probe("keys-conflicts").background(t.accessSoft, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.WarningAmber, null, Modifier.size(16.dp), tint = t.access)
            Spacer(Modifier.width(8.dp))
            Text(tr("kbd.conflicts", conflicts.size), color = t.text, fontSize = 13.sp)
        }
    }
    // 1.2.0: on a keyboard without the default split keys (AZERTY, Japanese), say which key stands in for them
    androidx.compose.runtime.LaunchedEffect(Unit) { com.lulabs.consolu.desktop.term.LayoutKeys.refresh(0) }
    val layoutNotes = listOf(AppShortcut.SPLIT_RIGHT to "=", AppShortcut.SPLIT_DOWN to "-").mapNotNull { (a, ch) ->
        val extra = com.lulabs.consolu.desktop.term.LayoutKeys.extras(a).firstOrNull()
        if (extra == null || Keymap.isCustom(a)) null else tr("kbd.layout", ch, extra.label, tr(Keymap.META[a]!!.labelKey))
    }
    if (layoutNotes.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().probe("keys-layout-note")) { for (n in layoutNotes) MutedText(n) }
    }
    // 1.3.0: a key that shows / hides Consolu from any app (Windows; off by default)
    if (com.lulabs.consolu.desktop.platform.Platform.isWindows || System.getProperty("consolu.uiprobe") == "1") {
        val gk = com.lulabs.consolu.desktop.platform.GlobalHotkey
        val cur = gk.normalize(app.desktopPrefs.summonKey)
        if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) com.lulabs.consolu.desktop.ui.common.UiProbe.texts["keys-summon-sel"] = cur
        Spacer(Modifier.height(2.dp))
        Text(tr("kbd.summon.sec"), color = t.muted, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
        Row(Modifier.fillMaxWidth().probe("keys-summon-row"), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("kbd.summon"), color = t.text, fontSize = 14.sp)
                val st = gk.status
                val busy = cur != gk.OFF && (st == com.lulabs.consolu.desktop.platform.GlobalHotkey.Status.IN_USE || st == com.lulabs.consolu.desktop.platform.GlobalHotkey.Status.ALTGR)
                Text(tr(when { !busy -> "kbd.summon.d"; st == com.lulabs.consolu.desktop.platform.GlobalHotkey.Status.ALTGR -> "kbd.summon.altgr"; else -> "kbd.summon.in_use" }), color = if (busy) t.access else t.muted, fontSize = 12.5.sp,
                    modifier = if (busy) Modifier.probe("keys-summon-busy") else Modifier)
            }
            Spacer(Modifier.width(12.dp))
            Segmented(gk.CHOICES.map { it to (if (it == gk.OFF) tr("common.off") else gk.label(it)) }, cur,
                { v -> app.updatePrefs { it.copy(summonKey = v) } }, Modifier.probe("keys-summon"))
        }
    }
    for (g in KeyGroup.values()) {
        val rows = Keymap.META.filter { it.value.group == g }
        if (rows.isEmpty()) continue
        Spacer(Modifier.height(2.dp))
        Text(tr(g.titleKey), color = t.muted, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
        for ((a, m) in rows) ActionRow(app, a, tr(m.labelKey), conflicts[a].orEmpty())
    }
}

@Composable
private fun ActionRow(app: AppState, a: AppShortcut, label: String, clash: Set<AppShortcut>) {
    val t = LocalTokens.current
    val keys = Keymap.bindings(a)
    Row(Modifier.fillMaxWidth().heightIn(min = 34.dp).probe("keys-row:" + a.name), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = t.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.widthIn(max = 460.dp)) {
            if (keys.isEmpty()) Text(tr("kbd.none"), color = t.faint, fontSize = 13.sp, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 2.dp))
            for (k in keys) {
                val others = Keymap.usersOf(k, a).filter { it in clash }
                KeyChip(a, k, others) { openKeyCapture(app, a, replace = k) }
            }
        }
        Spacer(Modifier.width(4.dp))
        Box(Modifier.probe("keys-add:" + a.name)) {
            IconAction(Icons.Outlined.Add, tr("kbd.add", label), size = 28.dp) { openKeyCapture(app, a, replace = null) }
        }
        // reset sits in a fixed slot so rows stay aligned
        Box(Modifier.size(28.dp).probe("keys-reset:" + a.name)) {
            if (Keymap.isCustom(a)) IconAction(Icons.Outlined.Restore, tr("kbd.reset", label), size = 28.dp) { Keymap.reset(a) }
        }
    }
}

/** One key: click = change it; × (on hover) = remove it. Keys another action also uses show in the warning colour. */
@Composable
private fun KeyChip(a: AppShortcut, k: KeyChord, others: List<AppShortcut>, onEdit: () -> Unit) {
    val t = LocalTokens.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val warn = others.isNotEmpty()
    val tip = if (warn) tr("kbd.also", others.joinToString(", ") { tr(Keymap.META[it]!!.labelKey) }) else tr("kbd.change")
    Tip(tip) {
        Row(Modifier.probe("keys-chip:" + a.name + ":" + k.encode()).height(28.dp)
            .background(if (warn) t.accessSoft else if (hovered) t.surface3 else t.surface2, RoundedCornerShape(6.dp))
            .border(1.dp, if (warn) t.access else t.line, RoundedCornerShape(6.dp))
            .focusRing(src, 6.dp).hoverable(src)
            .clickable(interactionSource = src, indication = null, onClick = onEdit)
            .semantics { role = Role.Button; contentDescription = k.label + (if (warn) ", " + tip else "") }
            .padding(start = 8.dp, end = if (hovered) 2.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (warn) { Icon(Icons.Outlined.WarningAmber, null, Modifier.size(13.dp), tint = t.access); Spacer(Modifier.width(4.dp)) }
            Text(k.label, color = t.text, fontSize = 12.5.sp, fontFamily = UiFonts.mono, maxLines = 1)
            if (hovered) {
                Spacer(Modifier.width(2.dp))
                Box(Modifier.size(20.dp).clickable { Keymap.set(a, Keymap.bindings(a) - k) }
                    .semantics { role = Role.Button; contentDescription = tr("kbd.remove", k.label) }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Close, null, Modifier.size(12.dp), tint = t.muted)
                }
            }
        }
    }
}

/** What a captured key would do (pure, for the dialog and KeymapTest). */
internal data class CaptureState(val chord: KeyChord?, val check: Keymap.Check?, val users: List<AppShortcut>, val already: Boolean) {
    val blocked: Boolean get() = chord == null || already || check?.verdict == Keymap.Verdict.RESERVED || check?.verdict == Keymap.Verdict.TYPING
    companion object {
        fun of(a: AppShortcut, chord: KeyChord?, replace: KeyChord?): CaptureState {
            if (chord == null) return CaptureState(null, null, emptyList(), false)
            return CaptureState(chord, Keymap.check(chord), Keymap.usersOf(chord, a), chord in Keymap.bindings(a) && chord != replace)
        }
    }
}

/** Saves [chord] for [a] (in place of [replace] if given); [move] takes it off the actions that also had it. */
internal fun applyCapture(a: AppShortcut, chord: KeyChord, replace: KeyChord?, move: Boolean) {
    if (move) for (u in Keymap.usersOf(chord, a)) Keymap.take(chord, u)
    val cur = Keymap.bindings(a)
    val next = if (replace != null && replace in cur) cur.map { if (it == replace) chord else it }.distinct() else (cur + chord).distinct()
    Keymap.set(a, next)
}

/** The "press new keys" dialog. While it is open no shortcut fires ([Keymap.capturing]); Esc alone cancels. */
fun openKeyCapture(app: AppState, a: AppShortcut, replace: KeyChord?) {
    if (app.modals.any { it.tag == "keycapture" }) return
    app.push(dismissOnEsc = false, tag = "keycapture") { close ->
        val t = LocalTokens.current
        var chord by remember { mutableStateOf<KeyChord?>(null) }
        var shellOk by remember { mutableStateOf(false) }
        var move by remember { mutableStateOf(true) }
        val st = CaptureState.of(a, chord, replace)
        val shell = st.check?.verdict == Keymap.Verdict.SHELL_KEY
        val canSave = !st.blocked && (!shell || shellOk)
        // reads the live state (also from the key dispatcher below, which outlives this composition's values)
        fun save() {
            val c = chord ?: return
            val now = CaptureState.of(a, c, replace)
            if (now.blocked || (now.check?.verdict == Keymap.Verdict.SHELL_KEY && !shellOk)) return
            applyCapture(a, c, replace, move && now.users.isNotEmpty()); close()
        }
        // every key goes to the capture while it is open, whatever has the focus (a terminal, a card, nothing): an AWT
        // dispatcher ahead of Compose and JediTerm. Plain Tab / Space still move around the dialog and tick the box.
        DisposableEffect(Unit) {
            Keymap.capturing = true
            val kfm = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
            val d = java.awt.KeyEventDispatcher { e ->
                val plain = !e.isControlDown && !e.isAltDown && !e.isShiftDown && !e.isMetaDown
                val nav = e.keyCode == java.awt.event.KeyEvent.VK_TAB && !e.isControlDown && !e.isAltDown ||
                    plain && e.keyCode == java.awt.event.KeyEvent.VK_SPACE || e.id == java.awt.event.KeyEvent.KEY_TYPED && e.keyChar == ' '
                if (nav) return@KeyEventDispatcher false
                if (e.id == java.awt.event.KeyEvent.KEY_PRESSED) {
                    when {
                        plain && e.keyCode == java.awt.event.KeyEvent.VK_ESCAPE -> close()
                        plain && e.keyCode == java.awt.event.KeyEvent.VK_ENTER -> save()
                        else -> KeyChord.of(e)?.let { c -> if (c != chord) { chord = c; shellOk = false } }
                    }
                }
                true
            }
            kfm.addKeyEventDispatcher(d)
            onDispose { kfm.removeKeyEventDispatcher(d); Keymap.capturing = false }
        }
        DialogCard(tr(if (replace == null) "kbd.cap.title_add" else "kbd.cap.title_change", tr(Keymap.META[a]!!.labelKey)), width = 500.dp, buttons = {
            QuietButton(tr("common.cancel"), color = t.muted) { close() }
            Box(Modifier.probe("keys-cap-save")) { PrimaryButton(tr("common.save"), enabled = canSave) { save() } }
        }) {
            Box(Modifier.fillMaxWidth().height(76.dp).probe("keys-cap-box")
                .semantics { contentDescription = tr("kbd.cap.press") }
                .background(t.surface2, RoundedCornerShape(12.dp))
                .border(1.5.dp, if (st.blocked && chord != null) t.err else t.accent, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center) {
                val c = chord
                if (c == null) Text(tr("kbd.cap.press"), color = t.muted, fontSize = 15.sp)
                else Text(c.label, color = t.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, fontFamily = UiFonts.mono,
                    modifier = Modifier.probe("keys-cap-chord").semantics { contentDescription = c.label })
            }
            val c = chord
            when {
                c == null -> MutedText(tr(if (replace == null) "kbd.cap.hint" else "kbd.cap.hint_change", replace?.label ?: ""))
                st.already -> Note(tr("kbd.cap.already"), t.muted, "keys-cap-note:already")
                st.check?.verdict == Keymap.Verdict.RESERVED -> Note(tr("kbd.cap.reserved", tr(st.check.reservedKey ?: "ux.keys.title")), t.err, "keys-cap-note:reserved")
                st.check?.verdict == Keymap.Verdict.TYPING -> Note(tr("kbd.cap.typing"), t.err, "keys-cap-note:typing")
                else -> {
                    if (shell) {
                        Note(tr("kbd.cap.shell", c.label), t.access, "keys-cap-note:shell")
                        com.lulabs.consolu.desktop.ui.hosts.CheckRow(tr("kbd.cap.shell_ok"), shellOk) { shellOk = it }
                    }
                    if (st.users.isNotEmpty()) {
                        Note(tr("kbd.cap.conflict", c.label, st.users.joinToString(", ") { tr(Keymap.META[it]!!.labelKey) }), t.access, "keys-cap-note:conflict")
                        Segmented(listOf(true to tr("kbd.cap.move"), false to tr("kbd.cap.both")), move, { move = it }, Modifier.probe("keys-cap-move"))
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String, color: Color, probeName: String) {
    Row(Modifier.fillMaxWidth().probe(probeName), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 3.dp).size(8.dp).background(color, RoundedCornerShape(4.dp)))
        Spacer(Modifier.width(8.dp))
        Text(text, color = LocalTokens.current.text, fontSize = 13.5.sp)
    }
}
