package com.lulabs.consolu.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.ui.common.DialogCard
import com.lulabs.consolu.desktop.ui.common.PrimaryButton
import com.lulabs.consolu.desktop.ui.common.probe
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import com.lulabs.consolu.desktop.term.KeyGroup
import com.lulabs.consolu.desktop.term.Keymap
import com.lulabs.consolu.desktop.app.Nav

/**
 * 0.1.16: the keyboard shortcut cheat-sheet (Ctrl+/ outside the terminal, palette → "Keyboard shortcuts", Settings →
 * About). One list, grouped Tabs / Terminal / App; each row is an action and the keys that do it. The keys listed here
 * are checked against the real key handlers in KeyboardShortcutsTest, so the sheet can't drift from what the app does.
 */
object KeyboardShortcuts {
    data class Entry(val labelKey: String, val keys: List<String>)
    data class Group(val titleKey: String, val entries: List<Entry>, val noteKey: String? = null)

    /**
     * 0.1.19: built from the user's keys ([Keymap], Settings → Keyboard) plus the terminal's fixed keys; actions with no
     * key are left out. Read it in composition (it follows [Keymap.overrides]).
     */
    val groups: List<Group> get() {
        fun bound(g: KeyGroup) = Keymap.META.filter { it.value.group == g }.mapNotNull { (a, m) ->
            Keymap.labels(a).takeIf { it.isNotEmpty() }?.let { Entry(m.labelKey, it) }
        }
        val tabs = bound(KeyGroup.TABS).toMutableList()
        // Ctrl+1…9 sits after previous tab, as before
        tabs.add((tabs.indexOfFirst { it.labelKey == "ux.keys.prev_tab" } + 1).coerceIn(0, tabs.size), Entry("ux.keys.jump_tab", listOf("Ctrl+1…9")))
        val terminal = listOf(
            Entry("ux.keys.copy", listOf("Ctrl+C", "Ctrl+Shift+C")),
            Entry("ux.keys.paste", listOf("Ctrl+V", "Ctrl+Shift+V", "Shift+Insert")),
        ) + bound(KeyGroup.TERMINAL) + listOf(
            Entry("ux.keys.select_all", listOf("Ctrl+Shift+A")),
            Entry("ux.keys.clear", listOf("Ctrl+Shift+K")),
            Entry("ux.keys.zoom", listOf("Ctrl+=", "Ctrl+-", "Ctrl+0")),
            Entry("ux.keys.scroll", listOf("Shift+PgUp", "Shift+PgDn")),
            Entry("ux.keys.link", listOf("Ctrl+Click")),
            // 1.9.0
            Entry("ux.keys.reconnect", listOf("Enter")),
        )
        val app = bound(KeyGroup.APP).let { a ->
            // 1.9.0: Go to folder sits right after Files
            val i = a.indexOfFirst { it.labelKey == "ux.keys.files" }
            if (i < 0) a + Entry("ux.keys.goto", listOf("Ctrl+L")) else a.take(i + 1) + Entry("ux.keys.goto", listOf("Ctrl+L")) + a.drop(i + 1)
        } + listOf(Entry("ux.keys.sheet", listOf("Ctrl+/")), Entry("ux.keys.quit", listOf("Alt+F4")))
        return listOfNotNull(
            Group("ux.keys.sec.tabs", tabs),
            bound(KeyGroup.PANES).takeIf { it.isNotEmpty() }?.let { panes ->
                // Alt+Shift+- is bash's Alt+_ (yank last word): one line says so while it splits
                val altShiftMinus = com.lulabs.consolu.desktop.term.KeyChord(java.awt.event.KeyEvent.VK_MINUS, alt = true, shift = true)
                val note = "pane.keys.split_note".takeIf { Keymap.lookup(altShiftMinus) == com.lulabs.consolu.desktop.term.AppShortcut.SPLIT_DOWN }
                Group("pane.keys.sec", panes, note)
            },
            Group("ux.keys.sec.terminal", terminal),
            Group("ux.keys.sec.app", app),
        )
    }
}

fun openShortcuts(app: AppState) {
    if (app.modals.any { it.tag == "shortcuts" }) return
    com.lulabs.consolu.desktop.term.LayoutKeys.refresh(0)
    app.push(tag = "shortcuts") { close ->
        val t = LocalTokens.current
        DialogCard(tr("ux.keys.title"), width = 600.dp, subtitle = tr("ux.keys.sub"), buttons = {
            // 0.1.19: change them in Settings → Keyboard
            com.lulabs.consolu.desktop.ui.common.QuietButton(tr("kbd.customize")) {
                close(); app.nav = Nav.SETTINGS; app.settingsJump = com.lulabs.consolu.desktop.ui.settings.SettingsSection.KEYBOARD
            }
            PrimaryButton(tr("common.done")) { close() }
        }) {
            Column(Modifier.fillMaxWidth().probe("shortcuts-card"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((gi, g) in KeyboardShortcuts.groups.withIndex()) {
                    if (gi > 0) Spacer(Modifier.height(8.dp))
                    Text(tr(g.titleKey), color = t.muted, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                    for (e in g.entries) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(tr(e.labelKey), color = t.text, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(12.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (k in e.keys) KeyChip(k)
                            }
                        }
                    }
                    g.noteKey?.let { Text(tr(it), color = t.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp).probe("shortcuts-note")) }
                }
            }
        }
    }
}

@Composable
private fun KeyChip(text: String) {
    val t = LocalTokens.current
    Text(text, color = t.text, fontSize = 12.sp, fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono,
        modifier = Modifier.background(t.surface2, RoundedCornerShape(6.dp)).border(1.dp, t.line, RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp))
}
