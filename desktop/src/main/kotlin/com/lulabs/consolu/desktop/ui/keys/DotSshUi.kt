package com.lulabs.consolu.desktop.ui.keys

import com.lulabs.consolu.desktop.ui.common.UiProbe
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.power.ImportPlan
import com.lulabs.consolu.core.power.ImportWarning
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.i18n.trn
import com.lulabs.consolu.desktop.ssh.DotSsh
import com.lulabs.consolu.desktop.ssh.QuickDefaults
import com.lulabs.consolu.desktop.ssh.SshConfigFiles
import com.lulabs.consolu.desktop.ui.common.DialogCard
import com.lulabs.consolu.desktop.ui.common.Field
import com.lulabs.consolu.desktop.ui.common.MutedText
import com.lulabs.consolu.desktop.ui.common.PrimaryButton
import com.lulabs.consolu.desktop.ui.common.QuietButton
import com.lulabs.consolu.desktop.ui.common.SecondaryButton
import com.lulabs.consolu.desktop.ui.common.SmallAction
import com.lulabs.consolu.desktop.ui.common.probe
import com.lulabs.consolu.desktop.ui.hosts.CheckRow
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

/**
 * The .ssh folder in the UI: the automatic key import (start + an empty Keys screen), Keys → "Import from .ssh" with its
 * report, passphrase-protected keys waiting for their passphrase, the first-run "Found N keys and M hosts in .ssh" line and
 * "Import from SSH config" on the Hosts welcome, and Hosts ⋯ → "Import from SSH config".
 */
object DotSshUi {
    /**
     * The automatic scan runs only in the real app (Main turns it on): test and screenshot harnesses build the UI
     * without Main and must never read the machine's own .ssh folder.
     */
    @Volatile var enabled = false
    /** Passphrase-protected keys in .ssh that aren't in Consolu yet (Keys screen shows one line for them). */
    val locked = mutableStateListOf<DotSsh.Candidate>()
    /**
     * 0.1.16 first-run line on the Hosts welcome: what the .ssh folder holds ([keys] usable key files, [locked] of them
     * waiting for a passphrase, [configHosts] hosts in .ssh/config not saved yet). Null = not scanned (or scan off).
     */
    data class WelcomeInfo(val keys: Int, val locked: Int, val configHosts: Int)
    var welcome by mutableStateOf<WelcomeInfo?>(null)
    private val welcomeRunning = AtomicBoolean(false)
    private val running = AtomicBoolean(false)
    /** 0.1.18: "Import from .ssh" pressed while another scan runs: it runs (with its report) once that scan ends. */
    private val importQueued = AtomicBoolean(false)
    /** 0.1.18: a .ssh scan / import is running (the Keys button says "Reading .ssh…"). */
    var scanning by mutableStateOf(false)
        private set
    /** Test hook: the AppState the queued import runs for. */
    @Volatile private var queuedFor: AppState? = null

    private fun bg(name: String, r: () -> Unit) {
        ui { scanning = true }
        Thread({
            try { r() } catch (_: Throwable) { } finally {
                running.set(false)
                val next = queuedFor
                if (importQueued.getAndSet(false) && next != null) importNow(next) else ui { if (!running.get()) scanning = false }
            }
        }, name).apply { isDaemon = true }.start()
    }
    private fun ui(r: () -> Unit) = SwingUtilities.invokeLater(r)

    /** Encrypted .ssh keys still to import (by fingerprint, or by name when the file can't tell without the passphrase). */
    internal fun pending(app: AppState, cands: List<DotSsh.Candidate>): List<DotSsh.Candidate> {
        val keys = app.stores.keys
        return cands.filter { c ->
            c.kind == DotSsh.Kind.ENCRYPTED &&
                (c.publicFingerprint?.let { keys.byFingerprint(it) == null } ?: keys.all().none { it.name == c.name })
        }
    }

    /**
     * At start and on an empty Keys screen: with no keys saved, the keys in .ssh are copied in (one notice). Also
     * prepares the Hosts welcome line ([withOffer]). Off the UI thread; never prompts.
     */
    fun autoImport(app: AppState, withOffer: Boolean = true) {
        if (!enabled || !running.compareAndSet(false, true)) return
        bg("consolu-dotssh") {
            val cands = DotSsh.scan()
            val keys = app.stores.keys
            val report = if (keys.all().isEmpty() && cands.isNotEmpty()) DotSsh.importInto(keys, cands) else null
            val waiting = pending(app, cands)
            val info = if (withOffer) welcomeInfo(app, cands) else null
            ui {
                locked.clear(); locked.addAll(waiting)
                if (info != null) welcome = info
                val n = report?.added?.size ?: 0
                if (n > 0) app.toast(trn("ssh.notice.imported", n))
            }
        }
    }

    /** What the welcome line says for [cands] (any thread). */
    internal fun welcomeInfo(app: AppState, cands: List<DotSsh.Candidate>): WelcomeInfo {
        val plan = try { SshConfigFiles.plan(app.stores.hosts.all(), app.stores.keys.all()) } catch (_: Exception) { null }
        return WelcomeInfo(keys = cands.count { it.kind != DotSsh.Kind.SKIPPED }, locked = pending(app, cands).size,
            configHosts = plan?.let { SshConfigFiles.newHostCount(it) } ?: 0)
    }

    /** The Hosts welcome came up (first run, or every host deleted / erased): read .ssh again for its line. */
    fun refreshWelcome(app: AppState) {
        if (!enabled || !welcomeRunning.compareAndSet(false, true)) return
        Thread({
            try { val info = welcomeInfo(app, DotSsh.scan()); ui { welcome = info } } catch (_: Throwable) { } finally { welcomeRunning.set(false) }
        }, "consolu-dotssh-welcome").apply { isDaemon = true }.start()
    }

    /** Keys → "Import from .ssh": scan again, import what's new, show what was added / skipped. */
    fun importNow(app: AppState) {
        if (!running.compareAndSet(false, true)) {
            // 0.1.18 (review 4c): the startup scan is still running: queue this one instead of dropping the click
            queuedFor = app
            importQueued.set(true)
            return
        }
        bg("consolu-dotssh") {
            val cands = DotSsh.scan()
            val report = DotSsh.importInto(app.stores.keys, cands)
            ui {
                locked.clear(); locked.addAll(report.locked)
                showReport(app, report)
            }
        }
    }

    private fun skipText(s: DotSsh.Skip): String = when (s) {
        DotSsh.Skip.DSA -> tr("ssh.skip.dsa")
        DotSsh.Skip.DUPLICATE -> tr("ssh.skip.duplicate")
        DotSsh.Skip.ALREADY_SAVED -> tr("ssh.skip.saved")
        DotSsh.Skip.WRONG_FORMAT, DotSsh.Skip.UNSUPPORTED -> tr("ssh.skip.unsupported")
    }

    private fun showReport(app: AppState, r: DotSsh.Report) {
        app.push(tag = "dotssh-report") { close ->
            val t = LocalTokens.current
            DialogCard(tr("ssh.report.title"), width = 520.dp, subtitle = DotSsh.dir().path, buttons = {
                PrimaryButton(tr("common.done")) { close() }
            }) {
                Column(Modifier.probe("dotssh-report"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!r.foundAny) MutedText(tr("ssh.report.none"))
                    if (r.added.isNotEmpty()) {
                        Text(trn("ssh.report.added", r.added.size), color = t.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        r.added.forEach { Text(it, color = t.text, fontSize = 13.5.sp, fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono) }
                    }
                    if (r.locked.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(trn("ssh.report.locked", r.locked.size), color = t.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        r.locked.forEach { c ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(c.name, Modifier.weight(1f), color = t.text, fontSize = 13.5.sp, fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono)
                                SmallAction(tr("ssh.unlock")) { close(); askPassphrase(app, c, wrong = false) }
                            }
                        }
                    }
                    if (r.skipped.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(trn("ssh.report.skipped", r.skipped.size), color = t.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        r.skipped.forEach { (n, why) -> Text("$n · ${skipText(why)}", color = t.muted, fontSize = 13.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
    }

    /** The Keys screen's passphrase prompt (same card as Import key); the passphrase is used once and never kept. */
    fun askPassphrase(app: AppState, c: DotSsh.Candidate, wrong: Boolean, then: (() -> Unit)? = null) {
        app.push(dismissOnEsc = false) { close ->
            val t = LocalTokens.current
            var pass by remember { mutableStateOf("") }
            var bad by remember { mutableStateOf(wrong) }
            var busy by remember { mutableStateOf(false) }
            DialogCard(tr("keys.pass.title"), width = 480.dp, subtitle = tr("keys.pass.sub", c.name), buttons = {
                QuietButton(tr("common.cancel"), color = t.muted, enabled = !busy) { pass = ""; close(); then?.invoke() }
                Box(Modifier.probe("dotssh-pass-go")) { PrimaryButton(if (busy) tr("ssh.unlocking") else tr("keys.import.go"), enabled = pass.isNotEmpty() && !busy) {
                    // 0.1.18 (review 4b): the key derivation (bcrypt rounds, up to seconds) runs off the UI thread; the
                    // card stays up, busy, and a wrong passphrase is shown in place.
                    val p = pass.toCharArray(); pass = ""; busy = true
                    unlockOffUi(app, c, p) { r ->
                        busy = false
                        when (r) {
                            is DotSsh.One.Added -> {
                                close()
                                locked.removeAll { it.file == c.file }
                                welcome = welcome?.let { it.copy(locked = (it.locked - 1).coerceAtLeast(0)) }
                                app.toast(if (r.existed) tr("keys.import.exists", r.name) else tr("keys.import.done", r.name))
                                then?.invoke()
                            }
                            DotSsh.One.WrongPassphrase, DotSsh.One.NeedsPassphrase -> bad = true
                            is DotSsh.One.Duplicate -> { close(); locked.removeAll { it.file == c.file }; then?.invoke() }
                            is DotSsh.One.Failed -> { close(); app.toast(r.error?.let { e -> if (app.zh) e.zhTW else e.en } ?: tr("ssh.skip.unsupported")); then?.invoke() }
                        }
                    }
                } }
            }) {
                Field(pass, { pass = it; if (it.isNotEmpty()) bad = false }, tr("keys.pass.field"), Modifier.probe("dotssh-pass-field"), secret = true,
                    error = if (bad) tr("keys.pass.wrong") else null, helper = tr("keys.pass.helper"))
            }
        }
    }

    /** Test hook: the thread an unlock ran on (never the UI thread). */
    @Volatile internal var lastUnlockThread: String? = null

    /** [DotSsh.importOne] on a worker thread; [done] on the UI thread. [p] is zeroed by importOne. */
    internal fun unlockOffUi(app: AppState, c: DotSsh.Candidate, p: CharArray, done: (DotSsh.One) -> Unit) {
        Thread({
            lastUnlockThread = Thread.currentThread().name
            val r = try { DotSsh.importOne(app.stores.keys, c, p) } catch (e: Throwable) { p.fill('\u0000'); DotSsh.One.Failed(DotSsh.Skip.UNSUPPORTED, null) }
            ui { done(r) }
        }, "consolu-dotssh-unlock").apply { isDaemon = true }.start()
    }

    /** Asks for each waiting key's passphrase in turn, then runs [done]. */
    fun unlockAll(app: AppState, list: List<DotSsh.Candidate> = locked.toList(), done: () -> Unit = {}) {
        val first = list.firstOrNull() ?: return done()
        askPassphrase(app, first, wrong = false) { unlockAll(app, list.drop(1), done) }
    }

    // ------------------------------------------------------------------------------------------- ssh config

    /** Hosts ⋯ → Import from SSH config (and the first-run card). */
    fun openConfigImport(app: AppState) {
        Thread({
            val plan = try { SshConfigFiles.plan(app.stores.hosts.all(), app.stores.keys.all()) } catch (_: Exception) { null }
            // 0.1.17: where this PC finds each address (shown on the card before anything is saved)
            val looks = try { plan?.let { SshConfigFiles.lookups(it) } } catch (_: Exception) { null }.orEmpty()
            ui {
                when {
                    plan == null -> app.toast(tr("ssh.config.none", SshConfigFiles.configFile().path))
                    plan.items.isEmpty() -> app.toast(tr("ssh.config.empty"))
                    else -> showConfigPlan(app, plan, looks)
                }
            }
        }, "consolu-sshconfig").apply { isDaemon = true }.start()
    }

    private fun showConfigPlan(app: AppState, plan: ImportPlan, looks: Map<String, SshConfigFiles.Lookup> = emptyMap()) {
        val osUser = QuickDefaults.osUser()
        app.push(tag = "ssh-config-import") { close ->
            val t = LocalTokens.current
            val checked = remember {
                mutableStateMapOf<String, Boolean>().apply {
                    plan.items.forEach { put(it.alias, it.duplicateOf == null && !it.downgraded && !it.fromProxyJump && it.valid && (!it.needsUser || osUser.isNotEmpty())) }
                }
            }
            val count = checked.count { it.value }
            DialogCard(tr("ssh.config.title"), width = 600.dp, subtitle = SshConfigFiles.configFile().path, buttons = {
                QuietButton(tr("common.cancel"), color = t.muted) { close() }
                androidx.compose.foundation.layout.Box(Modifier.probe("ssh-config-import-go")) { PrimaryButton(trn("ssh.config.import", count), enabled = count > 0) {
                    val users = plan.items.filter { it.needsUser }.associate { it.alias to osUser }
                    val sel = plan.resolve(checked.filter { it.value }.keys, users)
                    val saved = app.stores.hosts.saveAll(sel.hosts.filter { it.username.isNotBlank() })
                    close()
                    welcome = welcome?.copy(configHosts = 0)
                    app.toast(trn("ssh.config.done", saved.size))
                } }
            }) {
                Column(Modifier.probe("ssh-config-import"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    // 0.1.17: file-level notes (Match blocks skipped, an Include that couldn't be read): a HostName that
                    // lives there isn't imported, so say so instead of silently using the alias as the address
                    val fileNotes = plan.warnings.map { it.message(app.zh) }.distinct()
                    if (fileNotes.isNotEmpty()) Text(fileNotes.joinToString(" · "), color = t.muted, fontSize = 12.5.sp, maxLines = 3,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 4.dp).probe("cfg-file-notes"))
                    plan.items.forEach { item ->
                        val address = if (item.host.username.isBlank() && osUser.isNotEmpty()) "$osUser@" + item.host.address else item.host.address
                        Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            CheckRow("${item.alias}  ·  $address", checked[item.alias] == true) { checked[item.alias] = it }
                            val notes = buildList {
                                if (item.duplicateOf != null) add(tr("ssh.config.dup"))
                                if (item.fromProxyJump) add(tr("ssh.config.jump_only"))
                                // 0.1.21: the whole chain as dialled (saved hops and a hop's own hops included)
                                val via = item.chain.ifEmpty { item.viaAliases }
                                if (via.isNotEmpty()) add(tr("ssh.config.via", via.joinToString(" → ")))
                                if (UiProbe.enabled) UiProbe.texts["cfg-via-" + item.alias] = via.joinToString(" → ")
                                if (item.needsUser && osUser.isNotEmpty()) add(tr("ssh.config.user_default", osUser))
                                // a key file the .ssh import matched is signed in with that key: the "key file" note doesn't apply
                                item.warnings.firstOrNull { !(it.code == ImportWarning.KEY_FILE && item.host.auth is HostAuth.Key) }?.let { add(it.message(app.zh)) }
                            }
                            if (notes.isNotEmpty()) Text(notes.joinToString(" · "), color = t.muted, fontSize = 12.5.sp, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 40.dp).probe("cfg-notes-" + item.alias))
                            looks[item.alias]?.let { lk ->
                                val a = lk.addresses
                                if (a == null) Text(tr("ssh.config.not_found", lk.hostname), color = t.err, fontSize = 12.5.sp, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 40.dp).probe("cfg-lookup-missing-" + item.alias))
                                else Text(tr("ssh.config.found_at", a.take(2).joinToString(", ")), color = t.muted, fontSize = 12.5.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 40.dp).probe("cfg-lookup-" + item.alias))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Keys header button: re-run the .ssh import. */
@Composable
fun DotSshImportButton(app: AppState) {
    // 0.1.18: says so while a scan runs; a click then is queued (its report shows when the scan ends)
    Box(Modifier.probe(if (DotSshUi.scanning) "dotssh-import-busy" else "dotssh-import")) {
        SecondaryButton(if (DotSshUi.scanning) tr("ssh.keys.reading") else tr("ssh.keys.import"), icon = Icons.Outlined.FolderOpen) { DotSshUi.importNow(app) }
    }
}

/** Keys screen: kicks the automatic import when the screen is empty, and one line for passphrase-protected keys. */
@Composable
fun DotSshKeysLine(app: AppState, empty: Boolean) {
    LaunchedEffect(empty) { if (empty) DotSshUi.autoImport(app, withOffer = false) }
    val waiting = DotSshUi.locked
    if (waiting.isEmpty()) return
    val t = LocalTokens.current
    Row(Modifier.padding(horizontal = 24.dp, vertical = 4.dp).fillMaxWidth().background(t.surface2, RoundedCornerShape(10.dp))
        .border(1.dp, t.line, RoundedCornerShape(10.dp)).padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp).probe("dotssh-locked"),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Lock, null, Modifier.size(16.dp), tint = t.muted)
        Spacer(Modifier.width(8.dp))
        Text(trn("ssh.locked.line", waiting.size, waiting.joinToString(", ") { it.name }), Modifier.weight(1f), color = t.text, fontSize = 13.5.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        SmallAction(tr("ssh.unlock"), primary = true) { DotSshUi.unlockAll(app) }
    }
}

/** Hosts ⋯ menu row. */
@Composable
fun SshConfigMenuItem(app: AppState, closeMenu: () -> Unit) {
    DropdownMenuItem({ Text(tr("ssh.config.menu")) }, leadingIcon = { Icon(Icons.Outlined.Description, null, Modifier.size(18.dp)) },
        onClick = { closeMenu(); DotSshUi.openConfigImport(app) })
}

/** Hosts welcome "Import from SSH config": unlocks waiting .ssh keys first so config hosts can use them, then lists the hosts. */
fun importConfigFromWelcome(app: AppState) = DotSshUi.unlockAll(app) { DotSshUi.openConfigImport(app) }

/**
 * Hosts welcome (no hosts yet), under the import buttons: what the automatic .ssh import found, e.g.
 * "Found 2 keys and 3 hosts in .ssh · Keys" (the link opens the Keys screen). Nothing when .ssh has neither.
 */
@Composable
fun DotSshWelcomeLine(app: AppState) {
    LaunchedEffect(Unit) { DotSshUi.refreshWelcome(app) }
    val w = DotSshUi.welcome ?: return
    if (w.keys == 0 && w.configHosts == 0) return
    val t = LocalTokens.current
    Spacer(Modifier.height(6.dp))
    Row(Modifier.probe("welcome-dotssh"), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Key, null, Modifier.size(15.dp), tint = t.muted)
        Spacer(Modifier.width(6.dp))
        Text(welcomeText(w), color = t.muted, fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (w.keys > 0) {
            Spacer(Modifier.width(2.dp))
            com.lulabs.consolu.desktop.ui.common.TextButton(onClick = { app.nav = com.lulabs.consolu.desktop.app.Nav.KEYS },
                modifier = Modifier.height(30.dp).probe("welcome-keys-link"), shape = RoundedCornerShape(6.dp), ringRadius = 6.dp,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                Text(tr("ux.welcome.keys_link"), color = t.accentText, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
            }
        }
    }
}

/** "Found 2 keys and 3 hosts in .ssh" / "Found 1 key in .ssh · 1 needs its passphrase" (pure; WelcomeLineTest). */
fun welcomeText(w: DotSshUi.WelcomeInfo): String {
    val parts = listOfNotNull(if (w.keys > 0) trn("ux.welcome.n_keys", w.keys) else null, if (w.configHosts > 0) trn("ux.welcome.n_hosts", w.configHosts) else null)
    val found = tr("ux.welcome.found", parts.joinToString(tr("ux.welcome.and")))
    return if (w.locked > 0) found + " · " + trn("ux.welcome.locked", w.locked) else found
}
