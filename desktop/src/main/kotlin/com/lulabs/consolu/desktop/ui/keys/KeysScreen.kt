package com.lulabs.consolu.desktop.ui.keys

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.Icon
import com.lulabs.consolu.desktop.ui.common.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.KeyEntry
import com.lulabs.consolu.core.model.KeyType
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.platform.FilePicker
import com.lulabs.consolu.desktop.platform.Platform
import com.lulabs.consolu.desktop.ui.common.DangerButton
import com.lulabs.consolu.desktop.ui.common.DialogCard
import com.lulabs.consolu.desktop.ui.common.EmptyState
import com.lulabs.consolu.desktop.ui.common.Field
import com.lulabs.consolu.desktop.ui.common.MutedText
import com.lulabs.consolu.desktop.ui.common.Pill
import com.lulabs.consolu.desktop.ui.common.PrimaryButton
import com.lulabs.consolu.desktop.ui.common.QuietButton
import com.lulabs.consolu.desktop.ui.common.ScreenHeader
import com.lulabs.consolu.desktop.ui.common.SecondaryButton
import com.lulabs.consolu.desktop.ui.common.Segmented
import com.lulabs.consolu.desktop.ui.common.relativeTime
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import kotlinx.coroutines.Dispatchers
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dns
import com.lulabs.consolu.desktop.ui.common.probe
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.lulabs.consolu.desktop.ui.common.HoverBox
import com.lulabs.consolu.desktop.ui.common.IconAction
import com.lulabs.consolu.desktop.ui.common.Ui
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun KeysScreen(app: AppState) {
    app.keysRev; app.hostsRev
    val keys = app.stores.keys.newest()
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(tr("keys.title"), if (keys.isEmpty()) null else com.lulabs.consolu.desktop.i18n.trn("ui.keys.count", keys.size)) {
            DotSshImportButton(app)
            SecondaryButton(tr("keys.import"), icon = Icons.Outlined.FileOpen) { importKey(app) }
            PrimaryButton(tr("keys.generate"), icon = Icons.Outlined.Add) { openGenerate(app) }
        }
        DotSshKeysLine(app, keys.isEmpty())
        if (keys.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState(Icons.Outlined.Key, tr("keys.empty.title"), tr("keys.empty.body")) {
                    SecondaryButton(tr("keys.import"), icon = Icons.Outlined.FileOpen) { importKey(app) }
                    PrimaryButton(tr("keys.generate"), icon = Icons.Outlined.Add) { openGenerate(app) }
                }
            }
            return
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
            items(keys, key = { it.id }) { k -> KeyRow(app, k) }
        }
    }
}

@Composable
private fun KeyRow(app: AppState, k: KeyEntry) {
    val t = LocalTokens.current
    val users = app.stores.hosts.usingKey(k.id)
    ContextMenuArea(items = {
        listOf(
            ContextMenuItem(tr("ui.keys.install")) { openKeyInstall(app, k) },
            ContextMenuItem(tr("ui.keys.copy_auth")) { copyPublic(app, k) },
            ContextMenuItem(tr("ui.keys.export")) { exportPublic(app, k) },
            ContextMenuItem(tr("keys.rename")) { openRename(app, k) },
            ContextMenuItem(tr("common.delete")) { confirmDelete(app, k) },
        )
    }) {
        HoverBox(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { active ->
            Row(
                Modifier.fillMaxWidth().probe("key-row:" + k.name).background(t.surface, RoundedCornerShape(12.dp))
                    .border(1.dp, if (active) t.accent.copy(alpha = 0.35f) else t.line, RoundedCornerShape(12.dp))
                    .semantics(mergeDescendants = true) { contentDescription = k.name + ", " + typeName(k) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(36.dp).background(t.accentSoft, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Key, null, tint = t.accentText, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(k.name, color = t.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Pill(typeName(k), t.info, t.infoSoft)
                        if (k.origin == "imported") Pill(tr("keys.imported"), t.muted, t.surface3)
                        if (k.hasPassphrase) Pill(tr("keys.had_passphrase"), t.muted, t.surface3)
                        Text(relativeTime(k.createdAt), color = t.faint, fontSize = 12.sp, maxLines = 1)
                    }
                    Text(k.fingerprint, color = t.muted, fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (users.isEmpty()) Text(tr("ui.keys.unused"), color = t.faint, fontSize = 12.sp)
                        else {
                            Text(tr("ui.keys.used_by"), color = t.faint, fontSize = 12.sp, modifier = Modifier.padding(end = 2.dp))
                            for (h in users.take(4)) Pill(h.displayName, t.text, t.surface3)
                            if (users.size > 4) Pill("+" + (users.size - 4), t.muted, t.surface3)
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.animation.AnimatedVisibility(active, enter = fadeIn(Ui.anim()), exit = fadeOut(Ui.anim())) {
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            Box(Modifier.probe("key-install:" + k.name)) { IconAction(Icons.Outlined.Dns, tr("ui.keys.install")) { openKeyInstall(app, k) } }
                            IconAction(Icons.Outlined.Edit, tr("keys.rename")) { openRename(app, k) }
                            IconAction(Icons.Outlined.Download, tr("ui.keys.export")) { exportPublic(app, k) }
                            IconAction(Icons.Outlined.Delete, tr("common.delete"), tint = t.err) { confirmDelete(app, k) }
                        }
                    }
                    SecondaryButton(tr("ui.keys.copy_auth"), icon = Icons.Outlined.ContentCopy) { copyPublic(app, k) }
                    // always visible: every action (Delete too) without hovering or right-clicking
                    Box {
                        var menu by remember { mutableStateOf(false) }
                        IconAction(Icons.Outlined.MoreHoriz, tr("ui.more"), Modifier.probe("key-more:" + k.name)) { menu = true }
                        com.lulabs.consolu.desktop.ui.common.AppMenu(menu, onDismissRequest = { menu = false }) {
                            androidx.compose.material3.DropdownMenuItem({ Text(tr("ui.keys.install")) }, onClick = { menu = false; openKeyInstall(app, k) })
                            androidx.compose.material3.DropdownMenuItem({ Text(tr("ui.keys.copy_auth")) }, onClick = { menu = false; copyPublic(app, k) })
                            androidx.compose.material3.DropdownMenuItem({ Text(tr("ui.keys.export")) }, onClick = { menu = false; exportPublic(app, k) })
                            androidx.compose.material3.DropdownMenuItem({ Text(tr("keys.rename")) }, onClick = { menu = false; openRename(app, k) })
                            androidx.compose.material3.DropdownMenuItem({ Text(tr("common.delete"), color = t.err) }, onClick = { menu = false; confirmDelete(app, k) })
                        }
                    }
                }
            }
        }
    }
}

/** Saves the public key as "<name>.pub" (one OpenSSH line), owned by the main window. */
private fun exportPublic(app: AppState, k: KeyEntry) {
    val safe = k.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "id_" + k.type.sshName.substringAfter('-') }
    val f = com.lulabs.consolu.desktop.platform.NativeFileDialog.save(com.lulabs.consolu.desktop.sftp.ownerFrame(), tr("ui.keys.export"), "$safe.pub") ?: return
    try { f.writeText(k.publicKeyOpenSsh.trimEnd() + "\n"); app.toast(tr("ui.keys.exported", f.name)) } catch (_: Exception) { app.toast(tr("ui.keys.export_failed")) }
}

fun typeName(k: KeyEntry): String = when (k.type) {
    KeyType.ED25519 -> "Ed25519"
    KeyType.RSA -> "RSA ${k.bits}"
    else -> "ECDSA ${k.bits}"
}

private fun copyPublic(app: AppState, k: KeyEntry) {
    Platform.copyToClipboard(k.publicKeyOpenSsh.trim())
    app.toast(tr("ui.keys.copied_auth"))
}

private enum class GenType(val type: KeyType, val bits: Int?) { ED25519(KeyType.ED25519, null), RSA4096(KeyType.RSA, 4096), ECDSA(KeyType.ECDSA_P256, null) }

fun openGenerate(app: AppState) {
    app.push { close ->
        val t = LocalTokens.current
        var name by remember { mutableStateOf(tr("keys.default_name", Platform.computerName() ?: "PC")) }
        var type by remember { mutableStateOf(GenType.ED25519) }
        var busy by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        DialogCard(tr("keys.gen.title"), width = 520.dp, subtitle = tr("keys.gen.sub"), buttons = {
            QuietButton(tr("common.cancel"), color = t.muted, enabled = !busy) { close() }
            PrimaryButton(if (busy) tr("keys.gen.busy") else tr("keys.generate"), enabled = !busy && name.isNotBlank()) {
                busy = true
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            val m = SshKeys.generate(type.type, SshKeys.defaultComment(Platform.computerName()), type.bits)
                            app.stores.keys.add(m, name.trim(), "generated", hadPassphrase = false)
                        }
                    }
                    busy = false
                    res.onSuccess { close(); app.toast(tr("keys.generated", it.name)) }.onFailure { app.toast(tr("keys.gen.failed")) }
                }
            }
        }) {
            Field(name, { name = it }, tr("keys.name"))
            Segmented(listOf(GenType.ED25519 to tr("keys.type.ed25519"), GenType.RSA4096 to "RSA 4096", GenType.ECDSA to "ECDSA P-256"), type, { type = it })
            MutedText(when (type) { GenType.ED25519 -> tr("keys.type.ed25519_desc"); GenType.RSA4096 -> tr("keys.type.rsa_desc"); GenType.ECDSA -> tr("keys.type.ecdsa_desc") })
        }
    }
}

fun importKey(app: AppState) {
    val f = FilePicker.open(tr("keys.import.pick")) ?: return
    importKeyFile(app, f)
}

fun importKeyFile(app: AppState, f: File) {
    val bytes = try { f.readBytes() } catch (_: Exception) { app.toast(tr("keys.import.unreadable")); return }
    if (bytes.size > 64 * 1024) { app.toast(tr("keys.import.too_big")); return }
    finishImport(app, f.name, bytes, null)
}

private fun finishImport(app: AppState, fileName: String, bytes: ByteArray, pass: CharArray?) {
    val r = try { SshKeys.import(bytes, pass) } finally { pass?.fill('\u0000') }
    when (r) {
        is KeyImportResult.Ok -> {
            val name = fileName.substringBeforeLast('.').ifBlank { fileName }.ifBlank { r.material.type.sshName }
            val before = app.stores.keys.byFingerprint(r.material.fingerprint)
            val e = app.stores.keys.add(r.material, name, "imported", r.hadPassphrase)
            bytes.fill(0)
            app.toast(if (before != null) tr("keys.import.exists", e.name) else tr("keys.import.done", e.name))
        }
        is KeyImportResult.NeedsPassphrase -> askPassphrase(app, fileName, bytes, wrong = false)
        KeyImportResult.WrongPassphrase -> askPassphrase(app, fileName, bytes, wrong = true)
        is KeyImportResult.Unsupported -> { bytes.fill(0); app.toast(if (app.zh) r.error.zhTW else r.error.en) }
    }
}

private fun askPassphrase(app: AppState, fileName: String, bytes: ByteArray, wrong: Boolean) {
    app.push(dismissOnEsc = false) { close ->
        val t = LocalTokens.current
        var pass by remember { mutableStateOf("") }
        DialogCard(tr("keys.pass.title"), width = 480.dp, subtitle = tr("keys.pass.sub", fileName), buttons = {
            QuietButton(tr("common.cancel"), color = t.muted) { bytes.fill(0); close() }
            PrimaryButton(tr("keys.import.go"), enabled = pass.isNotEmpty()) { val p = pass.toCharArray(); pass = ""; close(); finishImport(app, fileName, bytes, p) }
        }) {
            Field(pass, { pass = it }, tr("keys.pass.field"), secret = true, error = if (wrong) tr("keys.pass.wrong") else null, helper = tr("keys.pass.helper"))
        }
    }
}

fun openRename(app: AppState, k: KeyEntry) {
    app.push { close ->
        var name by remember { mutableStateOf(k.name) }
        DialogCard(tr("keys.rename"), width = 460.dp, buttons = {
            QuietButton(tr("common.cancel"), color = LocalTokens.current.muted) { close() }
            PrimaryButton(tr("common.save"), enabled = name.isNotBlank()) { app.stores.keys.rename(k.id, name); close() }
        }) { Field(name, { name = it }, tr("keys.name")) }
    }
}

fun confirmDelete(app: AppState, k: KeyEntry) {
    val users = app.stores.hosts.usingKey(k.id)
    app.push { close ->
        DialogCard(tr("keys.delete.title"), width = 480.dp, buttons = {
            QuietButton(tr("common.cancel"), color = LocalTokens.current.muted) { close() }
            DangerButton(tr("common.delete")) { app.stores.keys.delete(k.id); close(); app.toast(tr("keys.deleted", k.name)) }
        }) {
            MutedText(tr("keys.delete.body", k.name))
            if (users.isNotEmpty()) Text(tr("keys.delete.users", users.joinToString(", ") { it.displayName }), color = LocalTokens.current.err, fontSize = 13.sp)
        }
    }
}
