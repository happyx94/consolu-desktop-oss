package com.lulabs.consolu.desktop.ui.settings

import com.lulabs.consolu.desktop.ui.common.probe
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.core.model.CfIdentityKind
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.desktop.app.APP_VERSION
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.platform.DesktopPrefs
import com.lulabs.consolu.desktop.platform.Platform
import com.lulabs.consolu.desktop.term.TerminalPrefs
import com.lulabs.consolu.desktop.ui.common.DangerButton
import com.lulabs.consolu.desktop.ui.common.DialogCard
import com.lulabs.consolu.desktop.ui.common.Field
import com.lulabs.consolu.desktop.ui.common.MutedText
import com.lulabs.consolu.desktop.ui.common.QuietButton
import com.lulabs.consolu.desktop.ui.common.ScreenHeader
import com.lulabs.consolu.desktop.ui.common.SecondaryButton
import com.lulabs.consolu.desktop.ui.common.Segmented
import com.lulabs.consolu.desktop.ui.common.confirm
import com.lulabs.consolu.desktop.ui.common.relativeTime
import com.lulabs.consolu.desktop.ui.hosts.Dropdown
import com.lulabs.consolu.desktop.ui.importer.openBackupImport
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import androidx.compose.runtime.getValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.lulabs.consolu.desktop.ui.common.IconAction
import com.lulabs.consolu.desktop.ui.common.Ui
import com.lulabs.consolu.desktop.ui.common.focusRing
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/** Settings sections, in page order (left index). */
enum class SettingsSection(val key: String) { APPEARANCE("ui.set.nav.appearance"), TERMINAL("ui.set.nav.terminal"), KEYBOARD("kbd.nav"), CONNECTIONS("ui.set.nav.connections"), BACKUP("ui.set.nav.backup"), ABOUT("ui.set.nav.about") }

@Composable
fun SettingsScreen(app: AppState) {
    app.settingsRev; app.prefsRev; app.cfRev; app.knownRev; app.hostsRev
    val settings = app.stores.settings.get()
    val prefs = app.desktopPrefs
    val t = LocalTokens.current
    val scroll = rememberScrollState()
    val tops = remember { mutableStateMapOf<SettingsSection, Int>() }
    val scope = rememberCoroutineScope()
    // the section whose top is at or above the viewport top (+ a little), the first one at the very top
    val current = SettingsSection.values().lastOrNull { (tops[it] ?: Int.MAX_VALUE) <= scroll.value + 24 } ?: SettingsSection.APPEARANCE
    val atEnd = scroll.maxValue > 0 && scroll.value >= scroll.maxValue - 2
    val shown = if (atEnd) SettingsSection.ABOUT else current
    fun mark(sec: SettingsSection) = Modifier.onGloballyPositioned { tops[sec] = it.positionInParent().y.toInt() }
    // a jump asked for from elsewhere (shortcut sheet → Customize): once the section has been laid out
    val jump = app.settingsJump
    androidx.compose.runtime.LaunchedEffect(jump, tops[jump ?: SettingsSection.APPEARANCE]) {
        val y = jump?.let { tops[it] } ?: return@LaunchedEffect
        scroll.scrollTo(y.coerceAtMost(scroll.maxValue)); app.settingsJump = null
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(tr("set.title"), null)
        Row(Modifier.fillMaxSize()) {
            // left section index
            Column(Modifier.width(184.dp).padding(start = 16.dp, end = 8.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                for (sec in SettingsSection.values()) {
                    val on = sec == shown
                    val src = remember { MutableInteractionSource() }
                    val hovered by src.collectIsHoveredAsState()
                    Row(
                        Modifier.fillMaxWidth().height(34.dp).probe("settings-sec:" + sec.name)
                            .background(if (on) t.surface2 else if (hovered) t.surface2.copy(alpha = 0.5f) else Color.Transparent, RoundedCornerShape(8.dp))
                            .focusRing(src).hoverable(src)
                            .clickable(interactionSource = src, indication = null) { scope.launch { scroll.animateScrollTo((tops[sec] ?: 0).coerceAtMost(scroll.maxValue), Ui.anim()) } }
                            .semantics { role = Role.Tab; selected = on; contentDescription = tr(sec.key) }
                            .padding(start = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(3.dp).height(16.dp).background(if (on) t.accent else Color.Transparent, RoundedCornerShape(2.dp)))
                        Spacer(Modifier.width(9.dp))
                        Text(tr(sec.key), color = if (on) t.text else t.muted, fontSize = 13.5.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight().probe("settings-scroll")) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 8.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Card(tr("set.sec.look"), mark(SettingsSection.APPEARANCE)) {
                    Line(tr("set.theme")) {
                        Segmented(listOf(Theme.SYSTEM to tr("set.theme.system"), Theme.LIGHT to tr("set.theme.light"), Theme.DARK to tr("set.theme.dark")), settings.theme, { app.setTheme(it) })
                    }
                    Line(tr("set.accent")) {
                        Segmented(listOf("consolu" to tr("set.accent.consolu"), "windows" to tr("set.accent.windows")), prefs.accent, { v -> app.updatePrefs { it.copy(accent = v) } })
                    }
                    Line(tr("set.language")) {
                        Segmented(listOf("system" to tr("set.lang.system"), "en" to "English", "zh_TW" to "繁體中文"), prefs.language, { app.setLanguage(it) })
                    }
                }
                TerminalCard(mark(SettingsSection.TERMINAL)) { msg -> app.toast(msg) }
                Card(tr("kbd.title"), mark(SettingsSection.KEYBOARD).probe("settings-keyboard")) { KeyboardSettings(app) }
                Card(tr("set.sec.connection"), mark(SettingsSection.CONNECTIONS)) {
                    Line(tr("set.keepalive")) {
                        Segmented(listOf(0 to tr("common.off"), 15 to "15 s", 30 to "30 s", 60 to "60 s"), settings.keepAliveSecDefault, { v -> app.stores.settings.update { it.copy(keepAliveSecDefault = v) } })
                    }
                    Line(tr("set.tmux")) {
                        Segmented(listOf(true to tr("common.on"), false to tr("common.off")), settings.tmuxDefault, { v -> app.stores.settings.update { it.copy(tmuxDefault = v) } })
                    }
                    Line(tr("ui.set.confirm_disconnect")) {
                        Segmented(listOf(true to tr("common.on"), false to tr("common.off")), com.lulabs.consolu.desktop.session.DisconnectConfirm.enabled, { v -> com.lulabs.consolu.desktop.session.DisconnectConfirm.set(v) })
                    }
                    Line(tr("disc.setting")) {
                        Segmented(listOf(true to tr("common.on"), false to tr("common.off")), prefs.findOnNetwork, { v -> app.updatePrefs { it.copy(findOnNetwork = v) } })
                    }
                    Line(tr("set.confirm_exit")) {
                        Segmented(listOf(true to tr("common.on"), false to tr("common.off")), settings.confirmOnExit, { v -> app.stores.settings.update { it.copy(confirmOnExit = v) } })
                    }
                    Line(tr("ssh.set.reopen")) {
                        var reopen by remember { mutableStateOf(com.lulabs.consolu.desktop.session.TabRestoreHook.enabled(app)) }
                        Segmented(listOf(true to tr("common.on"), false to tr("common.off")), reopen, { v -> reopen = v; com.lulabs.consolu.desktop.session.TabRestore.setEnabled(app.dir, v) })
                    }
                }
                CfCard(app)
                KnownCard(app)
                Card(tr("ui.set.sec.backup"), mark(SettingsSection.BACKUP)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("set.import"), color = t.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            MutedText(tr("set.import_desc"))
                        }
                        SecondaryButton(tr("set.import_btn")) { openBackupImport(app) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("set.folder"), color = t.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            MutedText(app.dir.absolutePath, maxLines = 1)
                        }
                        SecondaryButton(tr("set.folder_open")) { Platform.openFolder(app.dir) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("set.erase"), color = t.err, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            MutedText(tr("set.erase_desc"))
                        }
                        DangerButton(tr("set.erase_btn")) { confirmErase(app) }
                    }
                }
                AboutCard(app, mark(SettingsSection.ABOUT).probe("settings-about"))
            }
            androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(scroll),
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 4.dp, top = 4.dp, bottom = 4.dp),
                style = androidx.compose.foundation.LocalScrollbarStyle.current.copy(unhoverColor = t.muted.copy(alpha = 0.35f), hoverColor = t.muted.copy(alpha = 0.7f), thickness = 8.dp))
            }
        }
    }
}

/** "− 13 +" stepper with the value always visible (replaces the Material split slider). */
@Composable
fun SizeStepper(value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    val t = LocalTokens.current
    Row(Modifier.height(36.dp).background(t.surface2, RoundedCornerShape(8.dp)).border(1.dp, t.line, RoundedCornerShape(8.dp)).padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconAction(Icons.Outlined.Remove, tr("ui.set.size_dec"), enabled = value > min) { onChange(value - 1) }
        Text("$value", color = t.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            modifier = Modifier.width(36.dp).semantics { contentDescription = tr("ui.set.font_size") + " $value" })
        IconAction(Icons.Outlined.Add, tr("ui.set.size_inc"), enabled = value < max) { onChange(value + 1) }
    }
}

/** Terminal settings = [TerminalPrefs] (desktop only; open terminals apply every change but scrollback at once). */
@Composable
private fun TerminalCard(modifier: Modifier = Modifier, toast: (String) -> Unit = {}) {
    val t = LocalTokens.current
    val tp = remember { TerminalPrefs.get() }
    val v = tp.values
    Card(tr("set.sec.terminal"), modifier) {
        Line(tr("uic.set.theme")) {
            val ids = com.lulabs.consolu.desktop.term.TermThemes.PICKER
            val labels = ids.map { tr(it.second) }
            val cur = ids.indexOfFirst { it.first == v.theme }.coerceAtLeast(0)
            Dropdown(labels[cur], labels, Modifier.width(240.dp)) { i -> tp.update { it.copy(theme = ids[i].first) } }
        }
        Line(tr("set.font")) {
            // installed monospace families only, measured off the UI thread (cached after the first scan)
            val fonts by androidx.compose.runtime.produceState<List<String>?>(null) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { TerminalPrefs.monospaceFamilies() }
            }
            val list = fonts ?: listOf(v.fontFamily)
            val shown = if (v.fontFamily in list) list else listOf(v.fontFamily) + list
            Dropdown(v.fontFamily, shown, Modifier.width(240.dp)) { i -> tp.update { it.copy(fontFamily = shown[i]) } }
        }
        Line(tr("ui.set.font_size")) {
            SizeStepper(v.fontSize, TerminalPrefs.MIN_SIZE, TerminalPrefs.MAX_SIZE) { n -> tp.update { it.copy(fontSize = n) } }
        }
        // 0.1.19: the cursor; a program's own cursor (vim's bar in insert mode) still wins until it resets it
        Line(tr("cursor.set")) {
            Segmented(listOf(TerminalPrefs.CURSOR_BLOCK to tr("cursor.block"), TerminalPrefs.CURSOR_BAR to tr("cursor.bar"), TerminalPrefs.CURSOR_UNDERLINE to tr("cursor.underline")),
                v.cursorStyle, { m -> tp.update { it.copy(cursorStyle = m) } }, Modifier.probe("set-cursor"))
        }
        Line(tr("cursor.blink")) {
            Segmented(listOf(true to tr("common.on"), false to tr("common.off")), v.cursorBlink, { on -> tp.update { it.copy(cursorBlink = on) } }, Modifier.probe("set-cursor-blink"))
        }
        Line(tr("uic.set.ligatures")) {
            Segmented(listOf(true to tr("common.on"), false to tr("common.off")), v.ligatures, { on -> tp.update { it.copy(ligatures = on) } })
        }
        Line(tr("set.scrollback")) {
            val choices = DesktopPrefs.SCROLLBACK_CHOICES
            val labels = choices.map { tr("set.scrollback.lines", "%,d".format(it)) }
            val cur = choices.indexOf(v.scrollback)
            Dropdown(if (cur >= 0) labels[cur] else tr("set.scrollback.lines", "%,d".format(v.scrollback)), labels, Modifier.width(240.dp)) { i -> tp.update { it.copy(scrollback = choices[i]) } }
        }
        // 1.18.0
        Line(tr("set.highlight_words")) {
            Segmented(listOf(true to tr("common.on"), false to tr("common.off")), v.highlightWords, { on -> tp.update { it.copy(highlightWords = on) } }, Modifier.probe("set-highlight-words"))
        }
        // 1.23.0: words of your own to colour too (comma-separated), red or yellow
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field(v.redWords, { s -> tp.update { it.copy(redWords = s) } }, tr("set.own_red"), Modifier.weight(1f), placeholder = tr("set.own_red.ph"),
                enabled = v.highlightWords, inputModifier = Modifier.probe("set-red-words"))
            Field(v.yellowWords, { s -> tp.update { it.copy(yellowWords = s) } }, tr("set.own_yellow"), Modifier.weight(1f), placeholder = tr("set.own_yellow.ph"),
                enabled = v.highlightWords, inputModifier = Modifier.probe("set-yellow-words"))
        }
        MutedText(tr("set.own_words.d"))
        // 1.20.0
        Line(tr("set.server_glance")) {
            Segmented(listOf(true to tr("common.on"), false to tr("common.off")), v.serverGlance, { on -> tp.update { it.copy(serverGlance = on) } }, Modifier.probe("set-server-glance"))
        }
        // 1.24.0: for logs started after it changes
        Line(tr("set.log_times")) {
            Segmented(listOf(true to tr("common.on"), false to tr("common.off")), v.logTimes, { on -> tp.update { it.copy(logTimes = on) } }, Modifier.probe("set-log-times"))
        }
        Line(tr("set.copy_select")) {
            Segmented(listOf(true to tr("common.on"), false to tr("common.off")), v.copyOnSelect, { on -> tp.update { it.copy(copyOnSelect = on) } })
        }
        Line(tr("set.remote_clip")) {
            Segmented(listOf(true to tr("common.on"), false to tr("common.off")), v.remoteClipboard, { on -> tp.update { it.copy(remoteClipboard = on) } }, Modifier.probe("set-remote-clip"))
        }
        Line(tr("set.same_folder")) {
            Segmented(listOf(true to tr("common.on"), false to tr("common.off")), v.sameFolder, { on -> tp.update { it.copy(sameFolder = on) } }, Modifier.probe("set-same-folder"))
        }
        // 1.5.0: the lines a server's shell needs for Same folder, Follow terminal folder and finished-command notices;
        // copied only (Consolu never edits files on the server)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("shset.label"), color = t.text, fontSize = 14.sp)
                MutedText(tr("shset.d"))
            }
            Spacer(Modifier.width(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (sh in listOf(com.lulabs.consolu.desktop.term.ShellSetup.BASH, com.lulabs.consolu.desktop.term.ShellSetup.ZSH)) {
                    Box(Modifier.probe("set-shell-$sh")) {
                        com.lulabs.consolu.desktop.ui.common.SecondaryButton(tr("shset.copy_$sh")) {
                            Platform.copyToClipboard(com.lulabs.consolu.desktop.term.ShellSetup.snippet(sh))
                            toast(tr("shset.copied", com.lulabs.consolu.desktop.term.ShellSetup.rcFile(sh)))
                        }
                    }
                }
            }
        }
        Line(tr("uic.set.right_click")) {
            Segmented(listOf(TerminalPrefs.RIGHT_MENU to tr("uic.set.right_click.menu"), TerminalPrefs.RIGHT_PASTE to tr("uic.set.right_click.paste")), v.rightClick,
                { m -> tp.update { it.copy(rightClick = m) } })
        }
        Line(tr("uic.set.paste_warn")) {
            Segmented(listOf(true to tr("common.on"), false to tr("common.off")), v.warnMultiLinePaste, { on -> tp.update { it.copy(warnMultiLinePaste = on) } })
        }
        // 1.8.0: one pasted line waits for Enter (1.7.0); this brings back running it at once
        Line(tr("set.paste_run")) {
            Segmented(listOf(true to tr("common.on"), false to tr("common.off")), v.pasteRunsLine, { on -> tp.update { it.copy(pasteRunsLine = on) } }, Modifier.probe("set-paste-run"))
        }
        Line(tr("termx.set.ctrlv")) {
            Segmented(listOf(true to tr("common.on"), false to tr("common.off")), v.ctrlVSendsLiteral, { on -> tp.update { it.copy(ctrlVSendsLiteral = on) } })
        }
        Line(tr("uic.set.bell")) {
            Segmented(listOf(TerminalPrefs.BELL_FLASH to tr("uic.set.bell.flash"), TerminalPrefs.BELL_SOUND to tr("uic.set.bell.sound"), TerminalPrefs.BELL_OFF to tr("common.off")), v.bell,
                { m -> tp.update { it.copy(bell = m) } })
        }
        Line(tr("termx.set.notify")) {
            Segmented(listOf(true to tr("common.on"), false to tr("common.off")), v.notifyBell, { on -> tp.update { it.copy(notifyBell = on) } })
        }
        Line(tr("uic.set.ctrl_digits")) {
            Segmented(listOf(true to tr("common.on"), false to tr("common.off")), v.ctrlDigitTabs, { on -> tp.update { it.copy(ctrlDigitTabs = on) } })
        }
        MutedText(tr("termx.set.note"))
        val family = remember(v.fontFamily) {
            val tf = try { org.jetbrains.skia.FontMgr.default.matchFamilyStyle(TerminalPrefs.resolveFamily(v.fontFamily), org.jetbrains.skia.FontStyle.NORMAL) } catch (_: Throwable) { null }
            if (tf != null) FontFamily(androidx.compose.ui.text.platform.Typeface(tf)) else FontFamily.Monospace
        }
        // preview in the chosen terminal theme (auto = the app theme): prompt, a path and a few ANSI colours
        val tc = com.lulabs.consolu.desktop.term.TermThemes.resolve(v.theme, t.dark)
        fun c(rgb: Int) = androidx.compose.ui.graphics.Color(0xFF000000 or rgb.toLong())
        val sample = androidx.compose.ui.text.buildAnnotatedString {
            fun seg(text: String, rgb: Int) { pushStyle(androidx.compose.ui.text.SpanStyle(color = c(rgb))); append(text); pop() }
            seg("deploy@web-1", tc.ansi[2]); seg(":", tc.fg); seg("~/projects", tc.ansi[4]); seg("$ ", tc.fg)
            seg("ls ", tc.fg); seg("README.md ", tc.fg); seg("build/ ", tc.ansi[12]); seg("run.sh ", tc.ansi[10]); seg("error.log", tc.ansi[1])
            if (v.ligatures) seg("  -> != =>", tc.ansi[5])
        }
        val fontFeatures = if (v.ligatures) "liga, calt" else "liga 0, calt 0"
        Box(Modifier.fillMaxWidth().background(c(tc.bg), RoundedCornerShape(10.dp))
            .border(1.dp, t.line, RoundedCornerShape(10.dp)).padding(12.dp)) {
            Text(sample, fontFamily = family, fontSize = v.fontSize.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = fontFeatures))
        }
    }
}

@Composable
private fun Card(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val t = LocalTokens.current
    Column(modifier.fillMaxWidth().widthIn(max = 980.dp).background(t.surface, RoundedCornerShape(16.dp)).border(1.dp, t.line, RoundedCornerShape(16.dp)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, color = t.text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        content()
    }
}

@Composable
private fun Line(label: String, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = LocalTokens.current.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        control()
    }
}

@Composable
private fun CfCard(app: AppState) {
    val t = LocalTokens.current
    val ids = app.stores.cfIdentities.all().sortedBy { it.accessHostname }
    Card(tr("set.sec.cf")) {
        if (ids.isEmpty()) MutedText(tr("set.cf.none"))
        for (c in ids) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val browser = c.kind == CfIdentityKind.BROWSER
                    Text(if (browser) c.accessHostname else c.label.ifBlank { c.accessHostname }, color = t.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    val sub = if (browser) {
                        listOfNotNull(tr("set.cf.browser"), c.email, c.expiresAt?.let { if (c.isExpired(System.currentTimeMillis())) tr("set.cf.expired") else null }).joinToString(" · ")
                    } else {
                        val users = app.stores.hosts.usingServiceToken(c.id).map { it.displayName }
                        listOfNotNull(tr("set.cf.token"), c.clientIdHint, if (users.isEmpty()) tr("set.cf.unused") else users.joinToString(", ")).joinToString(" · ")
                    }
                    MutedText(sub, maxLines = 1)
                }
                QuietButton(if (c.kind == CfIdentityKind.BROWSER) tr("set.cf.sign_out") else tr("common.delete"), color = t.err) {
                    val users = app.stores.hosts.usingServiceToken(c.id)
                    if (c.kind == CfIdentityKind.BROWSER) { app.stores.cfIdentities.delete(c.id); app.toast(tr("set.cf.signed_out", c.accessHostname)) }
                    else app.confirm(tr("set.cf.delete.title"), if (users.isEmpty()) tr("set.cf.delete.body", c.label) else tr("set.cf.delete.used", c.label, users.joinToString(", ") { it.displayName }),
                        tr("common.delete")) { app.stores.cfIdentities.delete(c.id) }
                }
            }
        }
    }
}

@Composable
private fun KnownCard(app: AppState) {
    val t = LocalTokens.current
    val list = app.stores.knownHosts.all().sortedByDescending { it.lastSeen }
    val hosts = app.stores.hosts.all()
    var filter by remember { mutableStateOf("") }
    Card(tr("set.sec.known")) {
        if (list.isEmpty()) { MutedText(tr("set.known.none")); return@Card }
        MutedText(tr("set.known.desc"))
        if (list.size > 6) Field(filter, { filter = it }, tr("set.known.filter"))
        val shown = list.filter { filter.isBlank() || it.id.contains(filter, true) || it.label.contains(filter, true) }
        for (k in shown) {
            val users = com.lulabs.consolu.core.model.KnownHost.usersOf(k.id, hosts).map { it.displayName }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(users.joinToString(", ").ifBlank { k.label.ifBlank { k.id } }, color = t.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${k.keyType} ${k.fingerprint}", color = t.muted, fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    MutedText(tr("set.known.seen", relativeTime(k.lastSeen)))
                }
                QuietButton(tr("set.known.remove"), color = t.err) {
                    app.confirm(tr("known.forget.title"), tr("known.forget.body", users.firstOrNull() ?: k.id), tr("known.forget")) { app.stores.knownHosts.forget(k.id) }
                }
            }
        }
    }
}

private fun confirmErase(app: AppState) {
    app.push { close ->
        var typed by remember { mutableStateOf("") }
        val word = tr("set.erase.word")
        val engine = app.sessions as? com.lulabs.consolu.desktop.session.SessionEngine
        val unsaved = engine?.editors?.dirty()?.size ?: 0
        DialogCard(tr("set.erase.title"), width = 500.dp, buttons = {
            QuietButton(tr("common.cancel"), color = LocalTokens.current.muted) { close() }
            DangerButton(tr("set.erase_btn"), enabled = typed.trim().equals(word, ignoreCase = true)) {
                // every session closes, as the card says; unsaved editor changes go too (the card counted them)
                app.sessions?.let { s -> engine?.let { it.closeTabs(s.tabs.map { t -> t.id }, discardUnsaved = true); it.editors.closeAll(); it.closedTabs.clear() } ?: s.tabs.map { it.id }.forEach { s.close(it) } }
                app.stores.eraseAll()
                app.updatePrefs { it.copy(lastResults = emptyMap()) }
                close()
                app.toast(tr("set.erased"))
            }
        }) {
            MutedText(tr("set.erase.body"))
            if (unsaved > 0) Text(com.lulabs.consolu.desktop.i18n.trn("set.erase.unsaved", unsaved), color = LocalTokens.current.err, fontSize = 13.sp)
            Field(typed, { typed = it }, tr("set.erase.type", word))
        }
    }
}

private val LICENCES = listOf(
    "Kotlin, kotlinx.coroutines" to "Apache-2.0",
    "Compose Multiplatform, Material 3" to "Apache-2.0",
    "JSch (mwiede fork)" to "BSD-3-Clause",
    "Bouncy Castle" to "MIT",
    "JediTerm" to "LGPL-3.0 / Apache-2.0",
    "JNA" to "Apache-2.0 / LGPL-2.1",
)

@Composable
private fun AboutCard(app: AppState, modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    Card(tr("set.sec.about"), modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            com.lulabs.consolu.desktop.ui.AppMark(40)
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Consolu for Windows", color = t.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(tr("set.about.version", APP_VERSION) + " · " + tr("set.about.by"), color = t.muted, fontSize = 13.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("set.about.logs"), color = t.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                MutedText(tr("set.about.logs_desc"))
            }
            // 0.1.18: version, OS, scale, Java and the last log lines (hosts / users / IPs masked) for a bug report
            Box(Modifier.probe("settings-copy-diag")) { SecondaryButton(tr("diag.copy")) { com.lulabs.consolu.desktop.platform.copyDiagnostics(app) } }
            SecondaryButton(tr("set.about.logs_open")) { com.lulabs.consolu.desktop.platform.CrashReporter.openLogsFolder() }
        }
        // 0.1.16: the shortcut cheat-sheet (also Ctrl+/ and the palette)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("ux.keys.title"), color = t.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                MutedText(tr("ux.set.keys_desc"))
            }
            Box(Modifier.probe("settings-shortcuts")) { SecondaryButton(tr("ux.set.keys_show")) { com.lulabs.consolu.desktop.ui.openShortcuts(app) } }
        }
        // 1.0.0: reopen "What's new"
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("wn.about"), color = t.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                MutedText(tr("wn.about_desc"))
            }
            Box(Modifier.probe("settings-whats-new")) { SecondaryButton(tr("wn.about_show")) { com.lulabs.consolu.desktop.ui.WhatsNew.open(app) } }
        }
        Spacer(Modifier.size(2.dp))
        Text(tr("set.about.licences"), color = t.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
        for ((n, l) in LICENCES) Row { Text(n, color = t.text, fontSize = 13.sp, modifier = Modifier.weight(1f)); Text(l, color = t.muted, fontSize = 13.sp) }
    }
}
