package com.lulabs.consolu.desktop.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AssistChip
import com.lulabs.consolu.desktop.ui.common.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.lulabs.consolu.desktop.ui.common.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.lulabs.consolu.desktop.ui.common.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.lulabs.consolu.desktop.ui.common.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.lulabs.consolu.core.edit.DiffKind
import kotlinx.coroutines.launch
import com.lulabs.consolu.core.edit.DiffResult
import com.lulabs.consolu.core.edit.StepStatus
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.i18n.trn
import com.lulabs.consolu.desktop.ui.common.IconAction
import com.lulabs.consolu.desktop.ui.common.Pill
import com.lulabs.consolu.desktop.ui.common.Tip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab

/** Open editor windows (one per remote file). */
class EditorWindows(private val engine: SessionEngine) {
    class Entry(val tab: Tab, val doc: EditorDoc, val hostLabel: String) {
        /** Bumped to bring the window to the front. */
        var raise by mutableStateOf(0)
    }
    val open = mutableStateListOf<Entry>()

    fun open(tab: Tab, path: String) {
        // already open: bring that window forward (with the keyboard in its text) instead of a second copy
        open.firstOrNull { it.tab === tab && it.doc.path == path }?.let { it.raise++; return }
        val s = engine.files(tab) ?: run { engine.shell.notify(tr("sftp.notConnected")); return }
        val doc = EditorDoc(s, path, engine.worker, engine.notifier)
        doc.resolve = { onUiThread { engine.files(tab) } }
        open.add(Entry(tab, doc, tab.title))
        doc.load()
    }

    /** Editors of [tab] (all tabs when null) with unsaved changes. */
    fun dirty(tab: Tab? = null): List<Entry> = open.filter { (tab == null || it.tab === tab) && it.doc.dirty }

    fun raise(entries: List<Entry>) { entries.forEach { it.raise++ } }

    private fun <T> onUiThread(f: () -> T): T {
        if (javax.swing.SwingUtilities.isEventDispatchThread()) return f()
        var r: Result<T>? = null
        javax.swing.SwingUtilities.invokeAndWait { r = runCatching(f) }
        return r!!.getOrThrow()
    }

    fun close(e: Entry) { open.remove(e) }
    fun closeFor(tab: Tab) { open.removeAll { it.tab === tab } }
    fun closeAll() { open.clear() }
}

@Composable
fun EditorWindowsHost(w: EditorWindows) {
    for (e in w.open.toList()) androidx.compose.runtime.key(e) { EditorWindow(e) { w.close(e) } }
}

private val mono get() = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono

@Composable
private fun EditorWindow(e: EditorWindows.Entry, onClose: () -> Unit) {
    val doc = e.doc
    val state = rememberWindowState(size = DpSize(1000.dp, 720.dp), position = WindowPosition(Alignment.Center))
    var askClose by remember { mutableStateOf(false) }
    val trap = remember { UnsavedTrap() }
    var review by remember { mutableStateOf<DiffResult?>(null) }
    var findOpen by remember { mutableStateOf(false) }
    var caret by remember { mutableStateOf(TextRange.Zero) }
    val title = (if (doc.saving) tr("edit.title.saving") + " " else if (doc.dirty) "• " else "") + doc.name + " — " + e.hostLabel
    val startSave = {
        if (doc.phase == EditorDoc.Phase.READY && !doc.busy) {
            val d = doc.diff()
            if (d.identical) doc.save() else review = d
        }
    }
    Window(onCloseRequest = { if (doc.dirty) askClose = true else onClose() }, state = state, title = title,
        onPreviewKeyEvent = { k ->
            // while the Unsaved card is up it owns the keyboard: Esc = Cancel, Tab cycles its buttons, Enter / Space press
            // the focused one, and no key ever reaches the editor text behind it
            if (askClose) trap.handle(k) { askClose = false }
            else if (k.type != KeyEventType.KeyDown || !k.isCtrlPressed) false
            else when (k.key) {
                Key.S -> { startSave(); true }
                Key.F -> { findOpen = true; true }
                Key.W -> { if (doc.dirty) askClose = true else onClose(); true }
                else -> false
            }
        }) {
        // only a deliberate bump raises the window (Ctrl+Shift+E, Close others, the unsaved notice); entering the
        // composition with an old raise count must not pull it over the main window
        val raisedAt = remember { e.raise }
        // 0.1.15: a raised editor also gets the keyboard in its text (Ctrl+W / Ctrl+S work at once, no click first)
        var focusTick by remember { mutableStateOf(0) }
        androidx.compose.runtime.LaunchedEffect(e.raise) { if (e.raise != raisedAt) { if (state.isMinimized) state.isMinimized = false; focusEditorWindow(window); focusTick++ } }
        Box(Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                EditorBar(doc, onReview = startSave, onFind = { findOpen = !findOpen })
                if (doc.busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp)) else Spacer(Modifier.height(2.dp))
                Banners(doc)
                val r = review
                when {
                    doc.phase == EditorDoc.Phase.LOADING -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    doc.phase == EditorDoc.Phase.FAILED -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(doc.error ?: tr("edit.err.open"), color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { doc.load() }) { Text(tr("sftp.retry")) }
                        }
                    }
                    r != null -> DiffView(r, onBack = { review = null }, onSave = { review = null; doc.save() })
                    else -> Box(Modifier.weight(1f)) { TextEditor(doc, findOpen, onCloseFind = { findOpen = false }, onCaret = { caret = it }, focusTick = focusTick) }
                }
                if (doc.phase == EditorDoc.Phase.READY && r == null) StatusBar(doc, caret)
            }
        }
        // 0.1.12: the Unsaved-changes prompt is a card inside the editor window, not a separate modal dialog window.
        // On a real Win11 PC, Cancel on the old modal dialog left the main window frozen with a black terminal and the
        // editor sent behind it (dialog dispose + owner re-activation). The editor is pure Compose (no heavyweight
        // terminal), so an in-window card draws on top, needs no modality and keeps the editor where it is.
        if (askClose) UnsavedCard(doc.name,
            onCancel = { askClose = false },
            onDiscard = { askClose = false; onClose() },
            onSave = { askClose = false; doc.save { ok -> if (ok) onClose() } }, trap = trap)
        }
        // after Cancel the editor keeps the keyboard and stays in front
        var wasAsking by remember { mutableStateOf(false) }
        LaunchedEffect(askClose) {
            if (wasAsking && !askClose) { focusEditorWindow(window); focusTick++ }
            wasAsking = askClose
        }
    }
}

/** Keeps the keyboard inside the Unsaved card (window-level, so focus can never be in the editor text meanwhile). */
internal class UnsavedTrap {
    val buttons = List(3) { FocusRequester() }
    /** Index of the card button that has focus, -1 when focus is anywhere else. */
    @Volatile var focused = -1

    fun focus(i: Int) { try { buttons[(i + buttons.size) % buttons.size].requestFocus() } catch (_: Throwable) { } }

    /** Handles one key while the card is up; true = consumed. */
    fun handle(k: androidx.compose.ui.input.key.KeyEvent, onCancel: () -> Unit): Boolean {
        if (k.type != KeyEventType.KeyDown) return focused < 0
        return when {
            k.key == Key.Escape -> { onCancel(); true }
            k.key == Key.Tab -> { focus(if (focused < 0) 0 else if (k.isShiftPressed) focused - 1 else focused + 1); true }
            focused < 0 -> { focus(0); true }
            else -> false // Enter / Space press the focused button
        }
    }
}

/** The editor's "Unsaved changes" prompt: a scrim over the editor with a centred card. Esc = Cancel. */
@Composable
internal fun UnsavedCard(name: String, onCancel: () -> Unit, onDiscard: () -> Unit, onSave: () -> Unit,
                         cancelModifier: Modifier = Modifier, trap: UnsavedTrap = remember { UnsavedTrap() }) {
    fun Modifier.slot(i: Int) = focusRequester(trap.buttons[i]).onFocusChanged { f ->
        if (f.isFocused) trap.focused = i else if (trap.focused == i) trap.focused = -1
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))
        .pointerInput(Unit) { awaitPointerEventScope { while (true) { awaitPointerEvent().changes.forEach { it.consume() } } } }
        .onPreviewKeyEvent { k -> trap.handle(k, onCancel) },
        contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 16.dp,
            modifier = Modifier.padding(24.dp).widthIn(min = 360.dp, max = 480.dp)) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(tr("edit.unsaved.title"), style = MaterialTheme.typography.titleLarge)
                Text(tr("edit.unsaved.body", name), style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = onCancel, modifier = cancelModifier.slot(0)) { Text(tr("common.cancel")) }
                    OutlinedButton(onClick = onDiscard, modifier = Modifier.slot(1)) { Text(tr("edit.unsaved.discard")) }
                    Button(onClick = onSave, modifier = Modifier.slot(2)) { Text(tr("edit.save")) }
                }
            }
        }
    }
    LaunchedEffect(Unit) { withFrameNanosSafe(); trap.focus(0) }
}

private suspend fun withFrameNanosSafe() { try { androidx.compose.runtime.withFrameNanos { } } catch (_: Throwable) { } }

@Composable
private fun EditorBar(doc: EditorDoc, onReview: () -> Unit, onFind: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val t = com.lulabs.consolu.desktop.ui.theme.LocalTokens.current
    Row(Modifier.fillMaxWidth().height(52.dp).background(cs.surfaceContainerLow).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (doc.dirty || doc.saving) Text("•", color = t.accentText, fontSize = 18.sp, modifier = Modifier.padding(end = 6.dp).semantics { contentDescription = tr("ui.edit.modified") })
                Text(doc.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (doc.saving) Pill(tr("edit.title.saving"), t.muted, t.surface3, Modifier.padding(start = 8.dp))
                else if (doc.dirty) Pill(tr("ui.edit.modified"), t.accentText, t.accentSoft, Modifier.padding(start = 8.dp))
            }
            Text(doc.path, style = MaterialTheme.typography.bodySmall, fontFamily = mono, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.StartEllipsis)
        }
        if (doc.viaRoot) AssistChip(onClick = {}, label = { Text(tr("edit.sudo")) }, leadingIcon = { Icon(Icons.Outlined.Lock, null, Modifier.size(16.dp)) })
        else if (doc.phase == EditorDoc.Phase.READY && !doc.canWrite) {
            Text(tr("edit.readOnly"), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            TextButton(onClick = { doc.reopenAsRoot() }) { Text(tr("edit.useSudo")) }
        }
        Spacer(Modifier.width(8.dp))
        IconAction(Icons.Outlined.Search, tr("edit.find"), shortcut = "Ctrl+F", size = 36.dp, onClick = onFind)
        Spacer(Modifier.width(8.dp))
        Tip(tr("ui.edit.save_tip")) {
            Button(onClick = onReview, enabled = doc.phase == EditorDoc.Phase.READY && !doc.busy && doc.dirty) {
                Text(tr("edit.reviewSave"))
                Spacer(Modifier.width(8.dp))
                Text("Ctrl+S", fontSize = 11.5.sp, modifier = Modifier.background(Color.Black.copy(alpha = 0.10f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
            }
        }
    }
    HorizontalDivider(color = cs.outlineVariant)
}

/** Line:col (+ selection), encoding and line endings, VS Code style. */
@Composable
private fun StatusBar(doc: EditorDoc, sel: TextRange) {
    val t = com.lulabs.consolu.desktop.ui.theme.LocalTokens.current
    val (line, col) = EditorStatus.lineCol(doc.text, sel.end)
    val meta = EditorStatus.metaOf(doc)
    HorizontalDivider(color = t.line)
    Row(Modifier.fillMaxWidth().height(26.dp).background(t.surface).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Spacer(Modifier.weight(1f))
        Text(tr("ui.edit.pos", line, col) + if (sel.collapsed) "" else "  (" + trn("ui.edit.selected", sel.length) + ")", color = t.muted, fontSize = 12.sp)
        Text(EditorStatus.encoding(meta), color = t.muted, fontSize = 12.sp)
        Text(EditorStatus.eol(meta, tr("ui.edit.mixed")), color = t.muted, fontSize = 12.sp)
    }
}

@Composable
private fun Banners(doc: EditorDoc) {
    val cs = MaterialTheme.colorScheme
    doc.blocked?.let { b ->
        Surface(color = cs.errorContainer) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(doc.blockMessage(b), color = cs.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                b.steps.firstOrNull { it.status == StepStatus.FAILED && !it.output.isNullOrBlank() }?.let { s ->
                    Text(s.output!!.take(2000), fontFamily = mono, fontSize = 12.sp, color = cs.onErrorContainer,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 140.dp).verticalScroll(rememberScrollState()))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (b.reason) {
                        com.lulabs.consolu.core.edit.Block.CONFLICT -> {
                            TextButton(onClick = { doc.reloadFromServer() }) { Text(tr("edit.block.reload")) }
                            TextButton(onClick = { doc.save(force = true) }) { Text(tr("edit.block.overwrite")) }
                        }
                        com.lulabs.consolu.core.edit.Block.PERMISSION_DENIED -> TextButton(onClick = { doc.reopenAsRoot() }) { Text(tr("edit.useSudo")) }
                        else -> {}
                    }
                    TextButton(onClick = { doc.dismissBlock() }) { Text(tr("common.dismiss")) }
                }
            }
        }
    }
    doc.notice?.let { n ->
        Surface(color = cs.secondaryContainer) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(n, Modifier.weight(1f), color = cs.onSecondaryContainer, style = MaterialTheme.typography.bodyMedium)
                IconButton(onClick = { doc.dismissNotice() }) { Icon(Icons.Outlined.Close, tr("common.dismiss"), Modifier.size(18.dp)) }
            }
        }
    }
    if (doc.phase == EditorDoc.Phase.READY) doc.error?.let { Text(it, Modifier.padding(horizontal = 14.dp, vertical = 4.dp), color = cs.error) }
}

@Composable
private fun TextEditor(doc: EditorDoc, findOpen: Boolean, onCloseFind: () -> Unit, onCaret: (TextRange) -> Unit = {}, focusTick: Int = 0) {
    val cs = MaterialTheme.colorScheme
    var tfv by remember { mutableStateOf(TextFieldValue(doc.text)) }
    if (tfv.text != doc.text) tfv = tfv.copy(text = doc.text, selection = TextRange(tfv.selection.start.coerceAtMost(doc.text.length)))
    LaunchedEffect(tfv.selection) { onCaret(tfv.selection) }
    val style = TextStyle(fontFamily = mono, fontSize = 14.sp, lineHeight = 20.sp, color = cs.onSurface)
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    val focus = remember { FocusRequester() }
    var query by remember { mutableStateOf("") }
    var matchCase by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    fun findFrom(start: Int, back: Boolean) {
        if (query.isEmpty()) return
        val t = tfv.text
        val idx = if (back) t.lastIndexOf(query, (start - 1).coerceAtLeast(0), ignoreCase = !matchCase).let { if (it < 0) t.lastIndexOf(query, ignoreCase = !matchCase) else it }
        else t.indexOf(query, start, ignoreCase = !matchCase).let { if (it < 0) t.indexOf(query, ignoreCase = !matchCase) else it }
        if (idx >= 0) {
            tfv = tfv.copy(selection = TextRange(idx, idx + query.length))
            val line = t.substring(0, idx).count { it == '\n' }
            // keep the match on screen (20 sp line height ≈ 20 px per line at density 1; scroll in px of this density)
            val target = (line * vScroll.maxValue.toFloat() / maxOf(1, t.count { it == '\n' })).toInt()
            scope.launch { vScroll.scrollTo(target.coerceIn(0, vScroll.maxValue)) }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (findOpen) {
            val count = if (query.isEmpty()) 0 else Regex(Regex.escape(query), if (matchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)).findAll(tfv.text).count()
            val fr = remember { FocusRequester() }
            Row(Modifier.fillMaxWidth().background(cs.surfaceContainer).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Search, null, Modifier.size(18.dp), tint = cs.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                BasicTextField(query, { query = it }, singleLine = true, textStyle = style, cursorBrush = SolidColor(cs.primary),
                    modifier = Modifier.weight(1f).focusRequester(fr).onPreviewKeyEvent { k ->
                        if (k.type == KeyEventType.KeyDown && k.key == Key.Enter) { findFrom(if (k.isShiftPressed) tfv.selection.min else tfv.selection.max, k.isShiftPressed); true }
                        else if (k.type == KeyEventType.KeyDown && k.key == Key.Escape) { onCloseFind(); true } else false
                    },
                    decorationBox = { inner -> Box { if (query.isEmpty()) Text(tr("edit.find.hint"), style = style.copy(color = cs.onSurfaceVariant)); inner() } })
                Text(tr("edit.find.count", count), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                TextButton(onClick = { matchCase = !matchCase }) { Text(if (matchCase) "Aa ✓" else "Aa") }
                IconButton(onClick = { findFrom(tfv.selection.min, true) }) { Icon(Icons.Outlined.KeyboardArrowUp, tr("edit.find.prev")) }
                IconButton(onClick = { findFrom(tfv.selection.max, false) }) { Icon(Icons.Outlined.KeyboardArrowDown, tr("edit.find.next")) }
                IconButton(onClick = onCloseFind) { Icon(Icons.Outlined.Close, tr("common.close")) }
            }
            LaunchedEffect(Unit) { try { fr.requestFocus() } catch (_: Exception) { } }
            HorizontalDivider(color = cs.outlineVariant)
        }
        val lines = tfv.text.count { it == '\n' } + 1
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val viewW = maxWidth
            val viewH = maxHeight
            // the gutter colour runs the full height, also below short files
            var gutterPx by remember { mutableStateOf(0) }
            val gutterBg = cs.surfaceContainerLow
            Box(Modifier.fillMaxHeight().width(with(androidx.compose.ui.platform.LocalDensity.current) { gutterPx.toDp() }).background(gutterBg))
            Row(Modifier.fillMaxSize().verticalScroll(vScroll)) {
                Text((1..lines).joinToString("\n"), style = style.copy(color = cs.onSurfaceVariant, textAlign = TextAlign.End),
                    modifier = Modifier.onSizeChanged { gutterPx = it.width }.background(gutterBg).padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)
                        .widthIn(min = (lines.toString().length * 9 + 8).dp))
                Box(Modifier.weight(1f).horizontalScroll(hScroll)) {
                    BasicTextField(
                        value = tfv,
                        onValueChange = { v -> tfv = v; if (v.text != doc.text) doc.text = v.text },
                        textStyle = style, cursorBrush = SolidColor(cs.primary),
                        readOnly = doc.busy,
                        modifier = Modifier.widthIn(min = viewW - 60.dp).heightIn(min = viewH - 16.dp).padding(horizontal = 10.dp, vertical = 8.dp).focusRequester(focus)
                            .onPreviewKeyEvent { k ->
                                // Tab inserts 4 spaces would change files; keep a real tab character
                                if (k.type == KeyEventType.KeyDown && k.key == Key.Tab && !k.isCtrlPressed) {
                                    val s = tfv.selection
                                    val nt = tfv.text.replaceRange(s.min, s.max, "\t")
                                    tfv = TextFieldValue(nt, TextRange(s.min + 1)); doc.text = nt; true
                                } else false
                            },
                    )
                }
            }
        }
    }
    // first show, and again each time the window is raised / the Unsaved card is cancelled (the card's buttons had it)
    LaunchedEffect(focusTick) {
        for (i in 0 until 3) {
            if (i > 0 || focusTick > 0) kotlinx.coroutines.delay(60)
            try { focus.requestFocus() } catch (_: Exception) { }
        }
    }
}

/**
 * Brings an editor window to the front with the AWT keyboard focus on its Compose surface (a bare Frame.requestFocus
 * can leave no focus owner inside it, so window-level keys such as Ctrl+W did nothing until a click).
 */
internal fun focusEditorWindow(w: java.awt.Window) {
    w.toFront()
    w.requestFocus()
    try { w.focusTraversalPolicy?.getDefaultComponent(w)?.requestFocusInWindow() } catch (_: Throwable) { }
}

@Composable
private fun DiffView(d: DiffResult, onBack: () -> Unit, onSave: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val dark = com.lulabs.consolu.desktop.ui.theme.LocalTokens.current.dark
    val addBg = if (dark) Color(0xFF173A26) else Color(0xFFE3F6E9)
    val delBg = if (dark) Color(0xFF45191B) else Color(0xFFFBE4E4)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("edit.review.summary", d.stats.changed, d.stats.added, d.stats.removed), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = onBack) { Text(tr("edit.review.back")) }
            Spacer(Modifier.width(6.dp))
            Button(onClick = onSave) { Text(tr("edit.save")) }
        }
        if (d.finalNewlineChanged) Text(tr("edit.review.finalNewline"), Modifier.padding(horizontal = 14.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        HorizontalDivider(color = cs.outlineVariant)
        LazyColumn(Modifier.fillMaxSize()) {
            for (h in d.hunks) {
                item { Text(h.header, Modifier.fillMaxWidth().background(cs.surfaceContainerHigh).padding(horizontal = 12.dp, vertical = 4.dp),
                    fontFamily = mono, fontSize = 12.sp, color = cs.onSurfaceVariant) }
                items(h.lines) { l ->
                    val bg = when (l.kind) { DiffKind.ADD -> addBg; DiffKind.DEL -> delBg; DiffKind.SAME -> Color.Transparent }
                    Row(Modifier.fillMaxWidth().background(bg).padding(horizontal = 8.dp)) {
                        Text(if (l.oldNo > 0) l.oldNo.toString() else "", Modifier.width(44.dp), fontFamily = mono, fontSize = 12.sp, color = cs.onSurfaceVariant, textAlign = TextAlign.End)
                        Text(if (l.newNo > 0) l.newNo.toString() else "", Modifier.width(44.dp), fontFamily = mono, fontSize = 12.sp, color = cs.onSurfaceVariant, textAlign = TextAlign.End)
                        Text(when (l.kind) { DiffKind.ADD -> " + "; DiffKind.DEL -> " - "; DiffKind.SAME -> "   " }, fontFamily = mono, fontSize = 13.sp)
                        Text(l.text, fontFamily = mono, fontSize = 13.sp, softWrap = false)
                    }
                }
            }
        }
    }
}

@Suppress("unused") private val unusedShape = RoundedCornerShape(0.dp)
