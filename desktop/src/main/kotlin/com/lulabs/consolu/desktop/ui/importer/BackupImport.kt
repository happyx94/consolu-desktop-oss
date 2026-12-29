package com.lulabs.consolu.desktop.ui.importer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.core.power.BackupCodec
import com.lulabs.consolu.data.BackupApplied
import com.lulabs.consolu.data.BackupConflictReason
import com.lulabs.consolu.data.BackupPreview
import com.lulabs.consolu.data.BackupRecordKind
import com.lulabs.consolu.data.SecretFallback
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.app.BackupImporter
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.i18n.trn
import com.lulabs.consolu.desktop.platform.FilePicker
import com.lulabs.consolu.desktop.ui.common.DialogCard
import com.lulabs.consolu.desktop.ui.common.Field
import com.lulabs.consolu.desktop.ui.common.KeyValue
import com.lulabs.consolu.desktop.ui.common.MutedText
import com.lulabs.consolu.desktop.ui.common.PrimaryButton
import com.lulabs.consolu.desktop.ui.common.QuietButton
import com.lulabs.consolu.desktop.ui.common.SecondaryButton
import com.lulabs.consolu.desktop.ui.common.SectionLabel
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Opens the import flow; [file] = dropped on the window (else the dialog offers a picker). */
fun openBackupImport(app: AppState, file: File? = null, devPass: String? = null) {
    app.push(dismissOnEsc = true) { close -> ImportDialog(app, file, devPass, close) }
}

private sealed class Step {
    object Pick : Step()
    class Pass(val picked: BackupImporter.Picked) : Step()
    class Preview(val opened: BackupImporter.Opened, val preview: BackupPreview, val picked: BackupImporter.Picked) : Step()
    class Done(val result: BackupApplied) : Step()
}

@Composable
private fun ImportDialog(app: AppState, file: File?, devPass: String?, close: () -> Unit) {
    val t = LocalTokens.current
    val importer = remember { BackupImporter(app.stores) }
    var step by remember { mutableStateOf<Step>(Step.Pick) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pass by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun wipe() {
        pass = ""
        when (val s = step) { is Step.Pass -> s.picked.bytes.fill(0); is Step.Preview -> { s.opened.close(); s.picked.bytes.fill(0) }; else -> {} }
    }
    DisposableEffect(Unit) { onDispose { wipe() } }
    fun closeAll() { wipe(); close() }

    fun load(f: File) {
        error = null
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { importer.pick(f) } }
            busy = false
            r.onSuccess { step = Step.Pass(it) }.onFailure { e -> error = tr((e as? BackupImporter.ImportException)?.problem?.key ?: "imp.err.unreadable") }
        }
    }
    fun decrypt(picked: BackupImporter.Picked) {
        busy = true; error = null
        val chars = pass.toCharArray()
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val o = importer.open(picked, chars)
                    try { o to importer.preview(o) } catch (e: Exception) { o.close(); throw e }
                }
            }
            busy = false
            r.onSuccess { (o, p) -> pass = ""; step = Step.Preview(o, p, picked) }
                .onFailure { e -> error = tr((e as? BackupImporter.ImportException)?.problem?.key ?: "imp.err.failed") }
        }
    }
    remember(file) { if (file != null) load(file); 0 }
    // Dev screenshots only (-Dconsolu.dev.shots): type the passphrase and decrypt without a person.
    val cur = step
    androidx.compose.runtime.LaunchedEffect(cur) { if (devPass != null && cur is Step.Pass) { pass = devPass; decrypt(cur.picked) } }

    when (val s = step) {
        Step.Pick -> DialogCard(tr("imp.title"), width = 560.dp, subtitle = tr("imp.sub"), buttons = {
            QuietButton(tr("common.cancel"), color = t.muted) { closeAll() }
            PrimaryButton(tr("imp.pick"), enabled = !busy, icon = Icons.Outlined.FileOpen) {
                FilePicker.open(tr("imp.pick"), BackupCodec.FILE_EXTENSION)?.let { load(it) }
            }
        }) {
            MutedText(tr("imp.where"))
            MutedText(tr("imp.drop"))
            error?.let { Text(it, color = t.err, fontSize = 13.sp) }
        }

        is Step.Pass -> DialogCard(tr("imp.title"), width = 560.dp, subtitle = tr("imp.sub"), buttons = {
            QuietButton(tr("common.cancel"), color = t.muted, enabled = !busy) { closeAll() }
            PrimaryButton(if (busy) tr("imp.decrypting") else tr("imp.decrypt"), enabled = !busy && pass.isNotEmpty()) { decrypt(s.picked) }
        }) {
            FileInfo(s.picked.name, s.picked.header.created, s.picked.header.app)
            Field(pass, { pass = it; error = null }, tr("imp.passphrase"), secret = true, error = error, enabled = !busy)
        }

        is Step.Preview -> DialogCard(tr("imp.title"), width = 600.dp, buttons = {
            QuietButton(tr("common.cancel"), color = t.muted, enabled = !busy) { closeAll() }
            PrimaryButton(if (busy) tr("imp.importing") else tr("imp.import"), enabled = !busy) {
                busy = true; error = null
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { importer.apply(s.opened, replace) } }
                    busy = false
                    s.opened.close(); s.picked.bytes.fill(0)
                    r.onSuccess { step = Step.Done(it) }.onFailure { e -> error = tr((e as? BackupImporter.ImportException)?.problem?.key ?: "imp.err.failed") }
                }
            }
        }) {
            FileInfo(s.picked.name, s.preview.created, s.preview.app)
            Summary(s.preview)
            if (s.preview.conflicts.isNotEmpty()) {
                SectionLabel(tr("imp.conflicts", s.preview.conflicts.size))
                Column(Modifier.fillMaxWidth().background(t.surface2, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (c in s.preview.conflicts.take(5)) {
                        val why = when (c.reason) {
                            BackupConflictReason.SAME_ID -> tr("imp.conflict.same_id")
                            BackupConflictReason.SAME_FINGERPRINT -> tr("imp.conflict.same_key")
                            BackupConflictReason.DIFFERENT_HOST_KEY -> tr("imp.conflict.host_key")
                        }
                        Text("${kindName(c.kind)} · ${c.label} — $why", color = t.text, fontSize = 13.sp, maxLines = 1)
                    }
                    if (s.preview.conflicts.size > 5) MutedText(tr("imp.conflict.more", s.preview.conflicts.size - 5))
                }
                Row(Modifier.fillMaxWidth().background(t.surface2, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("imp.replace"), color = t.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        MutedText(if (replace) tr("imp.replace.on") else tr("imp.replace.off"))
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(replace, { replace = it }, colors = SwitchDefaults.colors(checkedTrackColor = t.accent, checkedThumbColor = t.onAccent, uncheckedThumbColor = t.muted, uncheckedBorderColor = t.muted))
                }
            }
            if (!s.preview.summary.includesSecrets) MutedText(tr("imp.no_secrets"))
            error?.let { Text(it, color = t.err, fontSize = 13.sp) }
        }

        is Step.Done -> DialogCard(tr("imp.done.title"), width = 560.dp, buttons = {
            PrimaryButton(tr("common.done")) { close() }
        }) { Result(app, s.result) }
    }
}

@Composable
private fun FileInfo(name: String, created: Long, appVersion: String) {
    val t = LocalTokens.current
    val loc = if (com.lulabs.consolu.desktop.i18n.I18n.lang == com.lulabs.consolu.desktop.i18n.I18n.Lang.ZH_TW) Locale.TAIWAN else Locale.US
    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, loc).format(Date(created * 1000))
    Column(Modifier.fillMaxWidth().background(t.surface2, RoundedCornerShape(12.dp)).padding(12.dp)) {
        Text(name, color = t.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
        MutedText(tr("imp.file_info", date, appVersion))
    }
}

@Composable
private fun Summary(p: BackupPreview) {
    val s = p.summary
    SectionLabel(tr("imp.contents"))
    val cells = listOf(tr("imp.k.hosts") to s.hosts.toString(), tr("imp.k.keys") to s.keys.toString(), tr("imp.k.passwords") to s.passwords.toString(),
        tr("imp.k.tokens") to s.serviceTokens.toString(), tr("imp.k.known") to s.knownHosts.toString(), tr("imp.k.snippets") to s.snippets.toString(),
        tr("imp.k.settings") to (if (s.hasSettings) tr("common.yes") else tr("common.no")))
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (pair in cells.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            for ((k, v) in pair) Row(Modifier.weight(1f)) { KeyValue(k, v) }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

fun kindName(k: BackupRecordKind): String = when (k) {
    BackupRecordKind.HOST -> tr("imp.k.hosts")
    BackupRecordKind.KEY -> tr("imp.k.keys")
    BackupRecordKind.PASSWORD -> tr("imp.k.passwords")
    BackupRecordKind.SERVICE_TOKEN -> tr("imp.k.tokens")
    BackupRecordKind.KNOWN_HOST -> tr("imp.k.known")
    BackupRecordKind.SNIPPET -> tr("imp.k.snippets")
    BackupRecordKind.SETTINGS -> tr("imp.k.settings")
}

@Composable
private fun Result(app: AppState, r: BackupApplied) {
    val t = LocalTokens.current
    val added = r.added.values.sum()
    val replaced = r.replaced.values.sum()
    if (added == 0 && replaced == 0 && !r.settingsApplied) MutedText(tr("imp.done.nothing"))
    else {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (k in BackupRecordKind.values()) {
                if (k == BackupRecordKind.SETTINGS) continue
                val a = r.added[k] ?: 0; val rp = r.replaced[k] ?: 0; val sk = r.skipped[k] ?: 0
                if (a + rp + sk == 0) continue
                KeyValue(kindName(k), tr("imp.done.row", a, rp, sk))
            }
            if (r.settingsApplied) KeyValue(tr("imp.k.settings"), tr("imp.done.settings"))
        }
    }
    if (r.hostFallbacks.isNotEmpty()) {
        Spacer(Modifier.size(4.dp))
        SectionLabel(tr("imp.fix.title"))
        for ((id, why) in r.hostFallbacks) {
            val name = app.stores.hosts.get(id)?.displayName ?: id
            val fix = when (why) { SecretFallback.KEY_MISSING -> tr("imp.fix.key"); SecretFallback.PASSWORD_MISSING -> tr("imp.fix.password"); SecretFallback.SERVICE_TOKEN_MISSING -> tr("imp.fix.token") }
            Text("$name — $fix", color = t.text, fontSize = 13.sp)
        }
    }
    if (r.serverKeysKept > 0) MutedText(trn("imp.done.keys_kept", r.serverKeysKept))
    if (r.invalidTotal > 0) MutedText(trn("imp.done.invalid", r.invalidTotal))
}
