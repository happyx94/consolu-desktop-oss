package com.lulabs.consolu.desktop.sftp

import com.lulabs.consolu.desktop.ui.common.probe
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import com.lulabs.consolu.desktop.session.AppDialog
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import com.lulabs.consolu.desktop.ui.common.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.lulabs.consolu.desktop.ui.common.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.lulabs.consolu.desktop.ui.common.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.DragAndDropTransferable
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lulabs.consolu.core.sftp.EntryType
import com.lulabs.consolu.core.sftp.RemoteEntry
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.ArrowDropUp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.desktop.i18n.trn
import com.lulabs.consolu.desktop.ui.common.IconAction
import com.lulabs.consolu.desktop.ui.common.AppMenu
import com.lulabs.consolu.desktop.ui.common.Tip
import com.lulabs.consolu.desktop.ui.common.focusRing
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import com.lulabs.consolu.desktop.ui.theme.UiFonts
import java.awt.Frame
import kotlinx.coroutines.launch
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date

/** Drag a remote file out to Explorer: the file is downloaded to a temp folder when the drop target asks for it. */
private class RemoteFileTransferable(private val s: SftpSession, private val e: RemoteEntry) : Transferable {
    @Volatile private var file: File? = null
    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.javaFileListFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
    override fun getTransferData(flavor: DataFlavor): Any {
        if (flavor != DataFlavor.javaFileListFlavor) throw UnsupportedFlavorException(flavor)
        val f = file ?: synchronized(this) {
            file ?: run {
                val dir = Files.createTempDirectory("consolu-drag-").toFile().apply { deleteOnExit() }
                val out = File(dir, LocalNames.safe(e.name))
                if (!s.downloadBlocking(e, out)) throw java.io.IOException("download failed")
                out.deleteOnExit(); file = out; out
            }
        }
        return listOf(f)
    }
}

private fun human(n: Long): String = if (n >= 1L shl 30) TransferMeter.size(n) else when {
    n < 1024 -> "$n B"
    n < 1024 * 1024 -> String.format("%.1f KB", n / 1024.0)
    n < 1024L * 1024 * 1024 -> String.format("%.1f MB", n / 1048576.0)
    else -> String.format("%.2f GB", n / 1073741824.0)
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun FilesPanel(engine: SessionEngine, tab: Tab) {
    val sid = tab.sessionId
    val cs = MaterialTheme.colorScheme
    val t = LocalTokens.current
    if (sid == null) { PanelMessage(tr("sftp.notConnected")); return }
    val s = engine.files(tab) ?: run { PanelMessage(tr("sftp.notConnected")); return }
    var dropHover by remember { mutableStateOf(false) }
    var askMkdir by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<RemoteEntry?>(null) }
    var deleting by remember { mutableStateOf<RemoteEntry?>(null) }
    // 0.1.17: the order lives in FilesPrefs, not in this composable: the panel is disposed whenever the Sessions view
    // or the tab is left (Hosts, another tab), and a remembered order went back to Name each time
    val prefs = remember { FilesPrefs.get() }
    val order = prefs.order
    if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) androidx.compose.runtime.SideEffect { com.lulabs.consolu.desktop.ui.common.UiProbe.texts["files-sort"] = "${order.key}:${order.ascending}" }
    /** Single-clicked row (path); a double-click opens it. Cleared when the folder changes. */
    var selected by remember(s, s.cwd) { mutableStateOf<String?>(null) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(s, s.cwd) { listState.scrollToItem(0) }
    // 1.9.0: Go to folder (the path becomes a field): from a click on the path, Ctrl+L in the panel or the palette
    var goTo by remember(s) { mutableStateOf(false) }
    LaunchedEffect(tab.goToFolder) { if (tab.goToFolder) { goTo = true; tab.goToFolder = false } }
    /** A file typed into Go to folder: picked (and scrolled to) once its folder is listed. */
    var pick by remember(s) { mutableStateOf<String?>(null) }
    // 1.9.0: the list takes the keyboard (FileListKeys) once a row is clicked or a folder is gone to
    val listFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    var listFocused by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var typedAt by remember { mutableStateOf(0L) }
    fun focusList() { try { listFocus.requestFocus() } catch (_: Throwable) { } }
    if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) LaunchedEffect(listState) {
        // harness: the rows fully inside the list's viewport, by name
        androidx.compose.runtime.snapshotFlow {
            val li = listState.layoutInfo
            li.visibleItemsInfo.filter { it.offset >= li.viewportStartOffset && it.offset + it.size <= li.viewportEndOffset }
                .mapNotNull { (it.key as? String)?.substringAfterLast('/') }.joinToString("\n")
        }.collect { com.lulabs.consolu.desktop.ui.common.UiProbe.texts["files-visible"] = it }
    }
    /** Files waiting for the Replace / Skip / Keep both answer. */
    var pending by remember { mutableStateOf<Pair<List<File>, String>?>(null) }   // files + the folder the question is about
    /** Path of the file whose Save dialog is being opened (row shows a spinner right away; the dialog can take a moment). */
    var preparing by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // quiet auto-refresh (0.1.13): when the window gets focus, every 15 s while it has it, and ~1 s after Enter in a terminal
    // (a folder deleted from this or another tab no longer stays listed until a manual Refresh)
    val focused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(s, focused) {
        if (!focused) return@LaunchedEffect
        s.refreshQuiet()
        while (true) { kotlinx.coroutines.delay(15_000); s.refreshQuiet() }
    }
    // 0.1.18: Follow terminal folder. Each new folder the shell reports is applied once (browsing by hand afterwards stays
    // put until the shell moves again); a report that lands while an operation runs is applied when it ends.
    val follow = prefs.followTerminal
    var followed by remember(s) { mutableStateOf<String?>(null) }
    LaunchedEffect(s, follow, tab.shellCwd, s.phase, s.busy) {
        if (!follow) { followed = null; return@LaunchedEffect }
        val sc = tab.shellCwd ?: return@LaunchedEffect
        // 1.16.0 (N7): a clicked path is on its way: it wins, without a stop at the shell's folder first
        if (tab.revealPath != null) { followed = sc; return@LaunchedEffect }
        if (sc == followed || s.phase != SftpSession.Phase.READY || s.busy) return@LaunchedEffect
        followed = sc
        FollowFolder.target(sc, s.home, s.cwd)?.let { s.cd(it) }
    }
    // 1.15.0: a path Ctrl+clicked in the terminal: go there once the panel is ready (a file: its folder, with it picked).
    // It counts as following the shell's current folder, so Follow doesn't move the panel straight back.
    LaunchedEffect(s, tab.revealPath, s.phase, s.busy) {
        val p = tab.revealPath ?: return@LaunchedEffect
        // a Files session that failed or closed drops the jump (it'd fire much later, after a reconnect)
        if (s.phase == SftpSession.Phase.FAILED || s.phase == SftpSession.Phase.CLOSED) { tab.revealPath = null; return@LaunchedEffect }
        if (s.phase != SftpSession.Phase.READY || s.busy) return@LaunchedEffect
        tab.revealPath = null
        followed = tab.shellCwd
        goTo = false
        s.goTo(p, onFile = { f -> pick = f })
    }
    if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) androidx.compose.runtime.SideEffect {
        com.lulabs.consolu.desktop.ui.common.UiProbe.texts["files-follow"] = "$follow:${tab.shellCwd ?: ""}"
        com.lulabs.consolu.desktop.ui.common.UiProbe.texts["files-cwd"] = s.cwd
        // 1.16.0 (harness): every folder the panel has listed, in order (N7: a reveal lists only its folder)
        val trail = com.lulabs.consolu.desktop.ui.common.UiProbe.texts["files-cwd-trail"].orEmpty()
        if (s.cwd.isNotEmpty() && trail.substringAfterLast('|') != s.cwd) com.lulabs.consolu.desktop.ui.common.UiProbe.texts["files-cwd-trail"] = (trail + "|" + s.cwd).takeLast(2_000)
    }
    LaunchedEffect(s, s.cwd, s.entries, pick, s.showHidden, order) {
        val p = pick ?: return@LaunchedEffect
        val rows = FileSort.sort(s.entries.filter { s.showHidden || !it.isHidden || it.path == p }, order)
        val i = rows.indexOfFirst { it.path == p }
        if (i < 0) { if (!s.busy && com.lulabs.consolu.core.sftp.SftpPaths.parent(p) == s.cwd) pick = null; return@LaunchedEffect }
        if (!s.showHidden && rows[i].isHidden) s.showHidden = true
        selected = p; pick = null
        listState.scrollToItem(maxOf(0, i - 2))
    }
    if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) {
        // read here, in composition, so a change recomposes and the harness sees it (reads inside SideEffect aren't tracked)
        val probe = listOf(selected ?: "", s.error ?: "", listFocused.toString(), (goTo && s.phase == SftpSession.Phase.READY).toString())
        androidx.compose.runtime.SideEffect {
            com.lulabs.consolu.desktop.ui.common.UiProbe.texts["files-selected"] = probe[0]
            com.lulabs.consolu.desktop.ui.common.UiProbe.texts["files-error"] = probe[1]
            com.lulabs.consolu.desktop.ui.common.UiProbe.texts["files-list-focus"] = probe[2]
            com.lulabs.consolu.desktop.ui.common.UiProbe.texts["files-goto-open"] = probe[3]
        }
    }
    val enters = com.lulabs.consolu.desktop.term.ShellActivity.enters
    LaunchedEffect(s, enters) { if (enters > 0) { kotlinx.coroutines.delay(1_000); s.refreshQuiet() } }
    fun download(e: RemoteEntry) {
        if (preparing != null) return
        preparing = e.path
        scope.launch {
            androidx.compose.runtime.withFrameNanos { }   // let the spinner paint first
            androidx.compose.runtime.withFrameNanos { }
            val f = try { pickSave(e.name) } finally { preparing = null }
            f?.let { s.download(e, it) }
        }
    }

    fun startUpload(files: List<File>) {
        if (files.isEmpty()) return
        if (UploadConflicts.clashes(files.map { it.name }, s.existingNames()).isEmpty()) s.upload(files) else pending = files to s.cwd
    }
    // 0.1.15: files dropped on the terminal wait here until the folder is listed, then take the same upload path
    // (queue rows, Replace-or-skip for clashes)
    val dropped = tab.pendingUpload
    LaunchedEffect(s, dropped, s.phase, s.cwd, s.busy) {
        if (dropped != null && s.phase == SftpSession.Phase.READY && s.cwd.isNotEmpty() && !s.busy) { tab.pendingUpload = null; startUpload(dropped) }
    }

    val target = remember(s) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { dropHover = true }
            override fun onExited(event: DragAndDropEvent) { dropHover = false }
            override fun onEnded(event: DragAndDropEvent) { dropHover = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                dropHover = false
                val files = DropFiles.extract(event.awtTransferable) ?: return false
                startUpload(files)
                return true
            }
        }
    }

    Column(Modifier.fillMaxSize()
        // 1.9.0: Ctrl+L anywhere in the panel types a path (the browser / Explorer key)
        .onPreviewKeyEvent { e ->
            if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && e.key == androidx.compose.ui.input.key.Key.L && e.isCtrlPressed && !e.isShiftPressed && !e.isAltPressed
                && s.phase == SftpSession.Phase.READY) { goTo = true; true } else false
        }
        .dragAndDropTarget(shouldStartDragAndDrop = { true }, target = target)
        .then(if (dropHover) Modifier.border(2.dp, t.accent, RoundedCornerShape(6.dp)) else Modifier)) {
        // header: title + actions (every icon has a tooltip and an accessible name)
        Row(Modifier.fillMaxWidth().height(44.dp).padding(start = 12.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("session.panel.files"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            IconAction(Icons.Outlined.ArrowUpward, tr("sftp.up"), enabled = s.cwd != "/") { s.up() }
            IconAction(Icons.Outlined.Home, tr("sftp.home")) { s.cd(s.home) }
            IconAction(Icons.Outlined.Refresh, tr("sftp.refresh")) { s.refresh() }
            IconAction(if (follow) Icons.Outlined.Link else Icons.Outlined.LinkOff, tr(if (follow) "ui.sftp.follow.off" else "ui.sftp.follow.on"),
                Modifier.probe("files-follow").then(if (follow) Modifier.background(t.accentSoft, RoundedCornerShape(8.dp)) else Modifier),
                tint = if (follow) t.accentText else null) { prefs.setFollow(!follow) }
            PinsMenu(s, prefs)
            IconAction(Icons.Outlined.CreateNewFolder, tr("sftp.mkdir")) { askMkdir = true }
            IconAction(Icons.Outlined.Upload, tr("ui.sftp.upload_files")) { pickUpload()?.let { startUpload(it) } }
            IconAction(if (s.showHidden) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff, tr(if (s.showHidden) "sftp.hideHidden" else "sftp.showHidden")) { s.showHidden = !s.showHidden }
        }
        if (goTo && s.phase == SftpSession.Phase.READY) PathField(s.cwd, onCancel = { goTo = false }) { typed ->
            s.goTo(typed, onFile = { f -> pick = f }) { goTo = false; focusList() }
        } else Breadcrumb(s.cwd, onEdit = if (s.phase == SftpSession.Phase.READY) ({ goTo = true }) else null) { s.cd(it) }
        if (follow && tab.shellCwd == null) Text(tr("ui.sftp.follow.waiting"), Modifier.padding(horizontal = 12.dp, vertical = 2.dp).probe("files-follow-wait"),
            color = t.muted, fontSize = 11.5.sp, maxLines = 2)
        if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp)) else Spacer(Modifier.height(2.dp))
        s.error?.let { Text(it, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = cs.error, style = MaterialTheme.typography.bodySmall) }
        HorizontalDivider(color = cs.outlineVariant)

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (s.phase) {
                SftpSession.Phase.OPENING -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
                SftpSession.Phase.FAILED, SftpSession.Phase.CLOSED -> Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.error ?: tr("sftp.closed"), color = cs.onSurfaceVariant)
                    TextButton(onClick = { s.open() }) { Text(tr("sftp.retry")) }
                }
                else -> {
                    val list = FileSort.sort(s.entries.filter { s.showHidden || !it.isHidden }, order)
                    Column(Modifier.fillMaxSize()) {
                        ColumnHeader(order) { prefs.choose(order.click(it)) }
                        // 0.1.17: an explicit list state with a scrollbar next to the list (the wheel isn't the only
                        // way to the last row, and the bar shows how far the folder goes)
                        fun open(e: RemoteEntry) { if (e.isDirectoryLike) s.cd(e.path) else engine.openEditor(tab, e.path) }
                        Row(Modifier.weight(1f).fillMaxWidth().probe("files-list")
                            .focusRequester(listFocus).onFocusChanged { listFocused = it.isFocused }
                            .onPreviewKeyEvent { ev -> listFocused && listKey(ev, list, selected, s, scope, listState,
                                typed = typed, typedAt = typedAt, onTyped = { p, at -> typed = p; typedAt = at },
                                onPick = { selected = it }, onPickAfterUp = { pick = it }, onOpen = ::open,
                                onRename = { renaming = it }, onDelete = { deleting = it }) }
                            .focusable()) {
                        LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = listState) {
                            items(list, key = { it.path }) { e ->
                                EntryRow(e, s, preparing = preparing == e.path, selected = selected == e.path,
                                    onSelect = { selected = e.path; focusList() },
                                    onOpen = { open(e) },
                                    onEdit = { engine.openEditor(tab, e.path) },
                                    onOpenInApp = { s.openInApp(e) },
                                    onDownload = { download(e) },
                                    onRename = { renaming = e }, onDelete = { deleting = e })
                            }
                            item("drop-hint") { DropHint(empty = list.isEmpty()) }
                        }
                        androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(listState),
                            Modifier.width(SCROLLBAR_W).fillMaxHeight().padding(vertical = 2.dp).probe("files-scrollbar"),
                            style = androidx.compose.foundation.LocalScrollbarStyle.current.copy(unhoverColor = t.muted.copy(alpha = 0.35f), hoverColor = t.muted.copy(alpha = 0.7f), thickness = 8.dp))
                        }
                    }
                }
            }
        }
        if (dropHover) Text(tr("sftp.dropHere", s.cwd), Modifier.fillMaxWidth().background(t.accentSoft).padding(10.dp),
            color = t.accentText, style = MaterialTheme.typography.bodyMedium)
        Transfers(s)
    }

    if (askMkdir) NameDialog(tr("sftp.mkdir"), "", onDismiss = { askMkdir = false }) { n -> askMkdir = false; s.mkdir(n) }
    renaming?.let { e -> NameDialog(tr("sftp.rename"), e.name, onDismiss = { renaming = null }) { n -> renaming = null; if (n != e.name) s.rename(e, n) } }
    deleting?.let { e ->
        AppDialog(tr("sftp.delete.title"), onDismiss = { deleting = null }, buttons = {
            TextButton(onClick = { deleting = null }) { Text(tr("common.cancel")) }
            Button(onClick = { deleting = null; s.delete(e) }, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = cs.error, contentColor = cs.onError)) { Text(tr("sftp.delete")) }
        }) { Text(tr(if (e.type == EntryType.DIRECTORY) "sftp.delete.dir" else "sftp.delete.file", e.name)) }
    }
    pending?.let { (files, dir) ->
        val clashes = UploadConflicts.clashes(files.map { it.name }, s.existingNames())
        // the answer only applies to [dir]: if the folder changed meanwhile, upload() sees no known names there and keeps both
        val go = { c: UploadConflicts.Choice? -> pending = null; s.upload(files, remoteDir = dir, choice = c) }
        AppDialog(tr("ui.sftp.conflict.title"), onDismiss = { pending = null }, width = 480, height = 250, buttons = {
            TextButton(onClick = { pending = null }) { Text(tr("common.cancel")) }
            TextButton(onClick = { go(UploadConflicts.Choice.SKIP) }) { Text(tr("ui.sftp.conflict.skip")) }
            TextButton(onClick = { go(UploadConflicts.Choice.KEEP_BOTH) }) { Text(tr("ui.sftp.conflict.keep")) }
            Button(onClick = { go(UploadConflicts.Choice.REPLACE) }) { Text(tr("ui.sftp.conflict.replace")) }
        }) { Text(conflictBody(clashes, dir)) }
    }
}

/** "“site.conf” already exists in /etc." / "3 items already exist in /etc." */
fun conflictBody(clashes: List<String>, dir: String): String =
    if (clashes.size == 1) tr("ui.sftp.conflict.single", clashes[0], dir) else trn("ui.sftp.conflict.many", clashes.size, dir)

/**
 * 1.9.0: a key in the Files list ([FileListKeys]). [list] = the rows as shown, [selected] = the picked row's path.
 * True = taken.
 */
private fun listKey(
    ev: androidx.compose.ui.input.key.KeyEvent, list: List<RemoteEntry>, selected: String?, s: SftpSession,
    scope: kotlinx.coroutines.CoroutineScope, listState: androidx.compose.foundation.lazy.LazyListState,
    typed: String, typedAt: Long, onTyped: (String, Long) -> Unit,
    onPick: (String) -> Unit, onPickAfterUp: (String) -> Unit, onOpen: (RemoteEntry) -> Unit,
    onRename: (RemoteEntry) -> Unit, onDelete: (RemoteEntry) -> Unit,
): Boolean {
    if (ev.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return false
    val K = androidx.compose.ui.input.key.Key
    val cur = list.indexOfFirst { it.path == selected }
    fun pickAt(i: Int?) {
        if (i == null) return
        onPick(list[i].path)
        // keep the pick in view (the list scrolls only when it's off screen)
        val vis = listState.layoutInfo.visibleItemsInfo
        val first = vis.firstOrNull()?.index ?: 0
        val last = vis.lastOrNull { it.offset + it.size <= listState.layoutInfo.viewportEndOffset }?.index ?: first
        if (i < first || i > last) scope.launch { if (i < first) listState.scrollToItem(i) else listState.scrollToItem(maxOf(0, i - (last - first))) }
    }
    val page = maxOf(1, listState.layoutInfo.visibleItemsInfo.size - 1)
    val mods = ev.isCtrlPressed || ev.isAltPressed || ev.isMetaPressed
    when {
        ev.key == K.DirectionUp && ev.isAltPressed -> { up(s, onPickAfterUp); return true }
        mods -> return false
        ev.key == K.DirectionDown -> { pickAt(FileListKeys.move(cur, list.size, 1)); return true }
        ev.key == K.DirectionUp -> { pickAt(FileListKeys.move(cur, list.size, -1)); return true }
        ev.key == K.PageDown -> { pickAt(FileListKeys.move(cur, list.size, page)); return true }
        ev.key == K.PageUp -> { pickAt(FileListKeys.move(cur, list.size, -page)); return true }
        ev.key == K.MoveHome -> { pickAt(FileListKeys.move(cur, list.size, Int.MIN_VALUE)); return true }
        ev.key == K.MoveEnd -> { pickAt(FileListKeys.move(cur, list.size, Int.MAX_VALUE)); return true }
        ev.key == K.Enter || ev.key == K.NumPadEnter -> { if (cur >= 0) onOpen(list[cur]); return true }
        ev.key == K.Backspace -> { up(s, onPickAfterUp); return true }
        ev.key == K.F2 -> { if (cur >= 0) onRename(list[cur]); return true }
        ev.key == K.Delete -> { if (cur >= 0) onDelete(list[cur]); return true }
    }
    // a space counts once a name is being typed ("my f…"); on its own it's left alone
    val now = System.nanoTime() / 1_000_000
    val lo = if (typed.isNotEmpty() && now - typedAt in 0 until FileListKeys.TYPE_AHEAD_MS) 0x20 else 0x21
    val c = ev.utf16CodePoint.takeIf { it in lo..0xFFFF }?.toChar() ?: return false
    if (c.isISOControl()) return false
    val p = FileListKeys.extend(typed, c, now - typedAt)
    onTyped(p, now)
    pickAt(FileListKeys.find(list.map { it.name }, p, cur))
    return true
}

/** The parent folder, with the folder that was left picked there. */
private fun up(s: SftpSession, onPickAfterUp: (String) -> Unit) {
    if (s.cwd == "/" || s.cwd.isEmpty() || s.busy) return
    val from = s.cwd
    s.up()
    // a hidden folder isn't picked while hidden files are off (picking it would turn them on)
    if (s.showHidden || !from.substringAfterLast('/').startsWith(".")) onPickAfterUp(from)
}

/**
 * Clickable path: each folder jumps there; scrolls to keep the current folder visible. 1.9.0: a click on the current
 * folder or the empty space after the path ([onEdit]) turns it into a field to type a path.
 */
@Composable
private fun Breadcrumb(path: String, onEdit: (() -> Unit)? = null, onGo: (String) -> Unit) {
    val t = LocalTokens.current
    val crumbs = FileSort.crumbs(path)
    val scroll = rememberScrollState()
    LaunchedEffect(path, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    val editTip = tr("ui.sftp.goto.tip")
    Box(Modifier.fillMaxWidth().height(28.dp).probe("files-path")
        .then(if (onEdit != null) Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = editTip) { onEdit() } else Modifier)) {
    Row(Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 8.dp).horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
        crumbs.forEachIndexed { i, (label, full) ->
            val last = i == crumbs.lastIndex
            if (i > 1) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = t.faint, modifier = Modifier.size(14.dp))
            val src = remember { MutableInteractionSource() }
            val hovered by src.collectIsHoveredAsState()
            Text(label, color = if (last) t.text else if (hovered) t.accentText else t.muted, fontSize = 12.5.sp, fontFamily = UiFonts.mono,
                fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1,
                modifier = Modifier.background(if (hovered && (!last || onEdit != null)) t.surface3 else Color.Transparent, RoundedCornerShape(4.dp)).focusRing(src, 4.dp)
                    .hoverable(src).clickable(interactionSource = src, indication = null, enabled = !last || onEdit != null) { if (last) onEdit?.invoke() else onGo(full) }
                    .semantics { contentDescription = if (last && onEdit != null) "$full · $editTip" else full }
                    .padding(horizontal = 4.dp, vertical = 2.dp))
        }
    }
    }
}

/**
 * 1.9.0: the path as a field (Go to folder). Starts with the current folder, all selected, so typing replaces it and
 * End adds to it. Enter goes there ([onGo]), Esc or clicking elsewhere puts the path back.
 */
@Composable
private fun PathField(cwd: String, onCancel: () -> Unit, onGo: (String) -> Unit) {
    val t = LocalTokens.current
    var v by remember(cwd) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(cwd, androidx.compose.ui.text.TextRange(0, cwd.length))) }
    val fr = remember { androidx.compose.ui.focus.FocusRequester() }
    var had by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { PathFieldClicks.install(); fr.requestFocus() }
    // 1.10.0: alt-tabbing away keeps the field and what's typed in it. Back by alt-tab, the cursor is in it again; back
    // by a click somewhere else in Consolu, that click wins and the path goes back, the same as any click elsewhere.
    val info = androidx.compose.ui.platform.LocalWindowInfo.current   // read live: no recomposition needed (minimised)
    val windowFocused = info.isWindowFocused
    var focusedNow by remember { mutableStateOf(false) }
    var lostAt by remember { mutableStateOf(0) }
    LaunchedEffect(windowFocused) {
        if (!windowFocused || !had) return@LaunchedEffect
        val back = System.currentTimeMillis()
        kotlinx.coroutines.delay(120)
        if (focusedNow || !info.isWindowFocused) return@LaunchedEffect
        // (AWT only sees presses on Consolu's own windows; the click that brought the window back can land a moment
        // before the focus does, hence the look back)
        if (PathFieldClicks.pressedSince(back - 400)) onCancel() else try { fr.requestFocus() } catch (_: Exception) { }
    }
    // the field's focus loss can arrive before the window's: look again a moment later
    LaunchedEffect(lostAt) {
        if (lostAt == 0) return@LaunchedEffect
        kotlinx.coroutines.delay(150)
        if (info.isWindowFocused && !focusedNow) onCancel()
    }
    if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) { val txt = v.text; androidx.compose.runtime.SideEffect { com.lulabs.consolu.desktop.ui.common.UiProbe.texts["files-goto"] = txt } }
    Box(Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 6.dp, vertical = 2.dp)
        .border(1.dp, t.accent, RoundedCornerShape(4.dp)).background(t.surface, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp),
        contentAlignment = Alignment.CenterStart) {
        androidx.compose.foundation.text.BasicTextField(v, { v = it }, singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(color = t.text, fontSize = 12.5.sp, fontFamily = UiFonts.mono),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(t.accent),
            modifier = Modifier.fillMaxWidth().probe("files-goto").focusRequester(fr)
                .semantics { contentDescription = tr("ui.sftp.goto.tip") }
                .onFocusChanged { f -> focusedNow = f.isFocused; if (f.isFocused) had = true else if (had) lostAt++ }
                .onPreviewKeyEvent { e ->
                    if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) false
                    else when (e.key) {
                        androidx.compose.ui.input.key.Key.Enter, androidx.compose.ui.input.key.Key.NumPadEnter -> { onGo(v.text); true }
                        androidx.compose.ui.input.key.Key.Escape -> { onCancel(); true }
                        else -> false
                    }
                })
        if (v.text.isEmpty()) Text(tr("ui.sftp.goto.hint"), color = t.faint, fontSize = 12.5.sp, fontFamily = UiFonts.mono, maxLines = 1)
    }
}

private val SIZE_W = 64.dp
private val DATE_W = 92.dp
private val MENU_W = 30.dp
private val SCROLLBAR_W = 10.dp

@Composable
private fun ColumnHeader(order: FileSort.Order, onClick: (FileSort.Key) -> Unit) {
    val t = LocalTokens.current
    Row(Modifier.fillMaxWidth().height(28.dp).padding(start = 12.dp, end = 2.dp + SCROLLBAR_W), verticalAlignment = Alignment.CenterVertically) {
        HeaderCell(tr("ui.sftp.col.name"), FileSort.Key.NAME, order, Modifier.weight(1f), TextAlign.Start, onClick)
        HeaderCell(tr("ui.sftp.col.size"), FileSort.Key.SIZE, order, Modifier.width(SIZE_W), TextAlign.End, onClick)
        HeaderCell(tr("ui.sftp.col.modified"), FileSort.Key.MODIFIED, order, Modifier.width(DATE_W).padding(start = 10.dp), TextAlign.Start, onClick)
        Spacer(Modifier.width(MENU_W))
    }
    HorizontalDivider(color = t.line)
}

@Composable
private fun HeaderCell(label: String, key: FileSort.Key, order: FileSort.Order, modifier: Modifier, align: TextAlign, onClick: (FileSort.Key) -> Unit) {
    val t = LocalTokens.current
    val on = order.key == key
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Tip(tr("ui.sftp.sort_by", label), modifier.probe("files-sort:" + key.name)) {
        Row(Modifier.fillMaxWidth().focusRing(src, 4.dp).hoverable(src).clickable(interactionSource = src, indication = null) { onClick(key) }
            .semantics { contentDescription = tr("ui.sftp.sort_by", label) },
            horizontalArrangement = if (align == TextAlign.End) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = if (on || hovered) t.text else t.muted, fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
            if (on) Icon(if (order.ascending) Icons.Outlined.ArrowDropUp else Icons.Outlined.ArrowDropDown, null, tint = t.muted, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun DropHint(empty: Boolean) {
    val t = LocalTokens.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (empty) 32.dp else 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (empty) Text(tr("sftp.empty"), color = t.muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
        Row(Modifier.border(1.dp, t.line, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Upload, null, tint = t.faint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(tr("ui.sftp.drop_hint"), color = t.faint, fontSize = 12.5.sp)
        }
    }
}

@Composable
private fun PanelMessage(text: String) {
    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm")
private val shortDate = SimpleDateFormat("MMM d HH:mm")
private val yearDate = SimpleDateFormat("yyyy-MM-dd")

/** Compact modified time for the column: "Dec 25 14:03" this year, "2025-03-01" before. */
private fun shortTime(sec: Long): String {
    val d = Date(sec * 1000)
    val now = java.util.Calendar.getInstance(); val c = java.util.Calendar.getInstance().apply { time = d }
    return if (c.get(java.util.Calendar.YEAR) == now.get(java.util.Calendar.YEAR)) shortDate.format(d) else yearDate.format(d)
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun EntryRow(e: RemoteEntry, s: SftpSession, preparing: Boolean = false, selected: Boolean = false, onSelect: () -> Unit = {}, onOpen: () -> Unit, onEdit: () -> Unit, onOpenInApp: () -> Unit = {}, onDownload: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    val t = LocalTokens.current
    val cs = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val dragMod = if (e.type == EntryType.FILE) Modifier.dragAndDropSource { _: Offset ->
        DragAndDropTransferData(DragAndDropTransferable(RemoteFileTransferable(s, e)), listOf(DragAndDropTransferAction.Copy))
    } else Modifier
    Row(Modifier.fillMaxWidth().height(32.dp).probe("file-row:" + e.name)
        .background(if (selected) t.accentSoft else if (hovered || menu) t.surface2 else Color.Transparent).hoverable(src).then(dragMod)
        .fileRowClicks(onSelect = onSelect, onOpen = onOpen)
        .padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (e.isDirectoryLike) Icons.Outlined.Folder else Icons.AutoMirrored.Outlined.InsertDriveFile, null,
            Modifier.size(16.dp), tint = if (e.isDirectoryLike) t.accentText else t.muted)
        Spacer(Modifier.width(8.dp))
        // each column's tooltip covers only that column: the full name (when cut off) over Name, the exact time over
        // Modified (0.1.5 showed the time over Name)
        var clipped by remember(e.name) { mutableStateOf(false) }
        val nameText = @Composable {
            Text(e.name, Modifier.fillMaxWidth(), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = t.text,
                onTextLayout = { clipped = it.hasVisualOverflow })
        }
        if (clipped) Tip(e.name, Modifier.weight(1f).probe("file-name:" + e.name)) { nameText() } else Box(Modifier.weight(1f).probe("file-name:" + e.name)) { nameText() }
        if (preparing) {
            Row(Modifier.width(SIZE_W + DATE_W), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = t.accentText)
                Spacer(Modifier.width(6.dp))
                Text(tr("ui.sftp.preparing"), fontSize = 12.sp, color = t.accentText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            if (e.isDirectoryLike) Spacer(Modifier.width(SIZE_W))
            else Tip(java.text.NumberFormat.getIntegerInstance().format(e.size) + " B", Modifier.width(SIZE_W)) {
                Text(human(e.size), Modifier.fillMaxWidth(), fontSize = 12.sp, color = t.muted, maxLines = 1, textAlign = TextAlign.End)
            }
            Tip(dateFmt.format(Date(e.mtimeSec * 1000)), Modifier.width(DATE_W).probe("file-date:" + e.name)) {
                Text(shortTime(e.mtimeSec), Modifier.fillMaxWidth().padding(start = 10.dp), fontSize = 12.sp, color = t.muted, maxLines = 1, overflow = TextOverflow.Clip)
            }
        }
        Box(Modifier.width(MENU_W).probe("file-menu:" + e.name)) {
            IconAction(Icons.Outlined.MoreVert, tr("sftp.more"), size = 28.dp) { menu = true }
            AppMenu(menu, { menu = false }) {
                if (!e.isDirectoryLike) {
                    DropdownMenuItem({ Text(tr("sftp.edit")) }, leadingIcon = { Icon(Icons.Outlined.Edit, null) }, onClick = { menu = false; onEdit() })
                    // 1.14.0: in the PC's own program for the type; saving it there sends it back
                    DropdownMenuItem({ Text(tr("sftp.open_app")) }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null) },
                        onClick = { menu = false; onOpenInApp() }, modifier = Modifier.probe("file-open-app:" + e.name))
                    DropdownMenuItem({ Text(tr("sftp.download")) }, leadingIcon = { Icon(Icons.Outlined.Download, null) }, onClick = { menu = false; onDownload() })
                }
                DropdownMenuItem({ Text(tr("sftp.rename")) }, leadingIcon = { Icon(Icons.Outlined.Description, null) }, onClick = { menu = false; onRename() })
                DropdownMenuItem({ Text(tr("sftp.delete"), color = cs.error) }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

/** 1.16.0: the pin button: pin / unpin the folder shown, and the host's pinned folders, one click each. */
@Composable
private fun PinsMenu(s: SftpSession, prefs: FilesPrefs) {
    val t = LocalTokens.current
    var open by remember { mutableStateOf(false) }
    val host = s.hostId ?: return // a host not saved: nowhere to keep pins
    val pins = prefs.pinsFor(host)
    val here = FolderPins.clean(s.cwd)
    val pinned = here != null && here in pins
    if (com.lulabs.consolu.desktop.ui.common.UiProbe.enabled) androidx.compose.runtime.SideEffect {
        com.lulabs.consolu.desktop.ui.common.UiProbe.texts["files-pins"] = pins.joinToString("|")
    }
    Box(Modifier.probe("files-pins")) {
        IconAction(Icons.Outlined.PushPin, tr("ui.sftp.pins"),
            Modifier.then(if (pinned) Modifier.background(t.accentSoft, RoundedCornerShape(8.dp)) else Modifier),
            tint = if (pinned) t.accentText else null) { open = true }
        AppMenu(open, { open = false }) {
            if (here != null && s.phase == SftpSession.Phase.READY) DropdownMenuItem(
                { Text(tr(if (pinned) "ui.sftp.unpin" else "ui.sftp.pin")) },
                leadingIcon = { Icon(Icons.Outlined.PushPin, null) },
                onClick = { open = false
                    // 1.16.0 review: the 21st pin drops the oldest; say so
                    prefs.togglePin(host, here)?.let { gone -> s.notice(tr("ui.sftp.pins.dropped", gone, FolderPins.CAP)) } },
                modifier = Modifier.probe("files-pin-toggle"))
            if (pins.isEmpty()) Text(tr("ui.sftp.pins.empty"), Modifier.padding(horizontal = 14.dp, vertical = 8.dp).widthIn(max = 280.dp),
                color = t.muted, fontSize = 12.sp)
            else {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                for (p in pins) {
                    val (name, where) = FolderPins.label(p)
                    DropdownMenuItem(
                        { Column {
                            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (where.isNotEmpty()) Text(where, color = t.muted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        } },
                        leadingIcon = { Icon(Icons.Outlined.Folder, null) },
                        enabled = s.phase == SftpSession.Phase.READY,
                        onClick = { open = false; s.goTo(p) },
                        modifier = Modifier.probe("files-pin:$p"))
                }
            }
        }
    }
}

@Composable
private fun Transfers(s: SftpSession) {
    if (s.transfers.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    HorizontalDivider(color = cs.outlineVariant)
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("sftp.transfers"), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            if (s.transfers.count { !it.finished } > 1) TextButton(onClick = { s.cancelAll() }) { Text(tr("ui.sftp.cancel_all")) }
            if (s.transfers.any { it.finished }) TextButton(onClick = { s.clearFinished() }) { Text(tr("sftp.clear")) }
        }
        val shown = s.transfers.take(4)
        for (t in shown) {
            // 0.1.20: name + actions on one line, then progress, then "1.2 GB / 2.00 GB · 48 MB/s · 0:17 left" (or the state)
            Column(Modifier.probe("xfer:" + t.id)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (t.dir == SftpSession.Dir.UP) Icons.Outlined.Upload else Icons.Outlined.Download, null, Modifier.size(14.dp), tint = cs.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Text(t.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    when {
                        !t.finished -> {
                            if (t.status == SftpSession.Status.RUNNING || t.status == SftpSession.Status.WAITING)
                                TextButton(onClick = { s.cancel(t, keepPart = true) }, Modifier.probe("xfer-keep:" + t.id)) { Text(tr("sftp.keep_partial")) }
                            TextButton(onClick = { s.cancel(t) }, Modifier.probe("xfer-cancel:" + t.id)) { Text(tr("common.cancel")) }
                        }
                        // 1.11.0: a finished download: open File Explorer with the file selected (not drag-outs: Explorer has those)
                        t.status == SftpSession.Status.DONE && t.dir == SftpSession.Dir.DOWN && t.autoResume && t.local != null ->
                            TextButton(onClick = { t.local?.let { com.lulabs.consolu.desktop.platform.Platform.showInFolder(it) } }, Modifier.probe("xfer-show:" + t.id)) { Text(tr("sftp.show_in_folder")) }
                        t.canResume -> Row {
                            TextButton(onClick = { s.resume(t) }, Modifier.probe("xfer-resume:" + t.id)) { Text(tr("sftp.resume")) }
                            if (t.status == SftpSession.Status.KEPT)
                                TextButton(onClick = { s.discard(t) }, Modifier.probe("xfer-discard:" + t.id)) { Text(tr("sftp.discard")) }
                        }
                    }
                }
                if (!t.finished) LinearProgressIndicator(progress = { if (t.total > 0) (t.done.toFloat() / t.total).coerceIn(0f, 1f) else 0f },
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)))
                Text(when {
                    t.error != null -> t.error!!
                    t.status == SftpSession.Status.KEPT -> tr("sftp.kept") + "  ·  " + "${human(t.done)} / ${human(t.total)}"
                    t.status == SftpSession.Status.WAITING -> tr("sftp.waiting") + "  ·  " + "${human(t.done)} / ${human(t.total)}"
                    t.finished -> tr("sftp.done") + (if (t.resumedFrom > 0) "  ·  " + tr("sftp.resumed", human(t.resumedFrom)) else "")
                    else -> TransferMeter.line(t.done, t.total, t.speed, t.etaSec)
                }, Modifier.padding(start = 20.dp, top = 2.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (t.error != null) cs.error else cs.onSurfaceVariant)
            }
        }
        // the rest of a big drop: one line ("+12 more · 3.1 MB / 40 MB") instead of a wall of rows
        val rest = s.transfers.drop(shown.size)
        if (rest.isNotEmpty()) {
            val open = rest.filter { !it.finished }
            Text(trn("uic.sftp.more", rest.size) + if (open.isNotEmpty()) "  ·  ${human(open.sumOf { it.done })} / ${human(open.sumOf { it.total })}" else "",
                style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
internal fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var v by remember { mutableStateOf(initial) }
    val ok = v.isNotBlank() && !v.contains('/') && v != "." && v != ".."
    AppDialog(title, onDismiss = onDismiss, buttons = {
        TextButton(onClick = onDismiss) { Text(tr("common.cancel")) }
        Button(onClick = { onOk(v.trim()) }, enabled = ok) { Text(tr("common.ok")) }
    }) { OutlinedTextField(v, { v = it }, singleLine = true, label = { Text(tr("sftp.name")) }, modifier = Modifier.fillMaxWidth()) }
}

/**
 * The app window that should own a native file dialog. With no owner, Windows gives the dialog a hidden shared owner:
 * it can open behind the app / off the taskbar (seen on the Windows test PC, 0.1.0). Owned, it sits on top of Consolu and is modal to it.
 */
internal fun ownerFrame(): Frame? {
    com.lulabs.consolu.desktop.platform.FilePicker.owner?.takeIf { it.isShowing }?.let { return it }
    val active = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
    var w: java.awt.Window? = active
    while (w != null && w !is Frame) w = w.owner
    return (w as? Frame) ?: Frame.getFrames().firstOrNull { it.isShowing && it.isFocused } ?: Frame.getFrames().firstOrNull { it.isShowing }
}

private fun pickUpload(): List<File>? {
    return com.lulabs.consolu.desktop.platform.NativeFileDialog.open(ownerFrame(), tr("sftp.upload"), multiple = true)
}

private fun pickSave(name: String): File? {
    return com.lulabs.consolu.desktop.platform.NativeFileDialog.save(ownerFrame(), tr("sftp.download"), name)
}

@Suppress("unused") private val unusedColor = Color.Unspecified

/**
 * 0.1.17: a press selects the row, the second press of an OS double-click opens it (file → editor, folder → enter).
 * combinedClickable's double-click waited only Compose's fixed 300 ms double-tap window, shorter than Windows' own
 * double-click time (500 ms by default), so an ordinary double-click on a file row did nothing; and a single click
 * entered a folder, so the second click of a double-click landed on a row of the new listing. The AWT click count
 * follows the user's Windows setting. Presses a child button consumed (the row's ⋮) are ignored; nothing is
 * consumed, so drag-out and hover keep working, and the keyboard stays where it was (in the terminal).
 */
internal fun Modifier.fileRowClicks(onSelect: () -> Unit, onOpen: () -> Unit): Modifier = this.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Main)
            if (ev.type != androidx.compose.ui.input.pointer.PointerEventType.Press) continue
            if (ev.changes.any { it.isConsumed }) continue
            val awt = ev.awtEventOrNull
            val primary = ev.buttons.isPrimaryPressed && (awt == null || awt.button == java.awt.event.MouseEvent.BUTTON1)
            when (com.lulabs.consolu.desktop.ui.common.RowClicks.action(primary, awt?.clickCount ?: 1)) {
                com.lulabs.consolu.desktop.ui.common.RowClicks.Action.SELECT -> onSelect()
                com.lulabs.consolu.desktop.ui.common.RowClicks.Action.OPEN -> { onSelect(); onOpen() }
                com.lulabs.consolu.desktop.ui.common.RowClicks.Action.NONE -> {}
            }
        }
    }
}

/** 1.10.0: when the mouse was last pressed anywhere in the app, so the path field can tell "back by a click" from alt-tab. */
internal object PathFieldClicks {
    @Volatile private var lastPress = 0L
    private val installed = java.util.concurrent.atomic.AtomicBoolean(false)
    fun install() {
        if (!installed.compareAndSet(false, true)) return
        try {
            java.awt.Toolkit.getDefaultToolkit().addAWTEventListener({ e ->
                if (e.id == java.awt.event.MouseEvent.MOUSE_PRESSED) lastPress = System.currentTimeMillis()
            }, java.awt.AWTEvent.MOUSE_EVENT_MASK)
        } catch (_: Exception) { }
    }
    fun pressedSince(t: Long): Boolean = lastPress >= t
}
