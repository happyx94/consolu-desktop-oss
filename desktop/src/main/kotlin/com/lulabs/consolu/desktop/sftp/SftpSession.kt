package com.lulabs.consolu.desktop.sftp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lulabs.consolu.core.edit.Exec
import com.lulabs.consolu.core.edit.Execs
import com.lulabs.consolu.core.sftp.ConflictPolicy
import com.lulabs.consolu.core.sftp.EntryType
import com.lulabs.consolu.core.sftp.FsCancel
import com.lulabs.consolu.core.sftp.FsError
import com.lulabs.consolu.core.sftp.FsException
import com.lulabs.consolu.core.sftp.RemoteEntry
import com.lulabs.consolu.core.sftp.RemoteFs
import com.lulabs.consolu.core.sftp.SftpClient
import com.lulabs.consolu.core.sftp.SftpPaths
import com.lulabs.consolu.core.sftp.SftpRoot
import com.lulabs.consolu.core.ssh.RawChannelRequest
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.platform.TaskbarProgress
import com.lulabs.consolu.service.LeaseListener
import com.lulabs.consolu.service.SessionInfo
import com.lulabs.consolu.service.SessionLease
import com.lulabs.consolu.service.SessionRegistry
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/**
 * The SFTP side of one session (core/sftp over the registry's live connection): a "files" lease keeps the SSH
 * connection while the panel is open (even after the shell exits); the client is reopened after a reconnect.
 * Every remote call runs on [worker]; state changes are posted to [ui]. Also the editor's file system + exec.
 */
class SftpSession(
    private val registry: SessionRegistry,
    val sessionId: String,
    private val worker: Executor,
    private val ui: Notifier,
) {
    enum class Phase { OPENING, READY, LOST, FAILED, CLOSED }
    enum class Dir { UP, DOWN }
    /** 0.1.20: where a transfer is. KEPT = cancelled with its partial file kept for Resume; WAITING = connection lost, resumes after reconnect. */
    enum class Status { QUEUED, RUNNING, WAITING, KEPT, DONE, FAILED, CANCELLED }
    class Transfer(val id: Int, name: String, val dir: Dir, total: Long) {
        /** Planned name first; the name the server really used once known (Keep both → "name (1).ext"). */
        var name by mutableStateOf(name)
        var done by mutableStateOf(0L)
        var total by mutableStateOf(total)
        /** Not moving (done, failed, cancelled or kept): no progress bar, no Cancel. */
        var finished by mutableStateOf(false)
        var error by mutableStateOf<String?>(null)
        var status by mutableStateOf(Status.QUEUED)
        /** Bytes per second (smoothed) and seconds left while running; 0 / null otherwise. */
        var speed by mutableStateOf(0L)
        var etaSec by mutableStateOf<Long?>(null)
        /** Where this run continued from (> 0 = resumed from a partial file). */
        var resumedFrom by mutableStateOf(0L)
        /** A fresh one per run (Resume starts a new run). */
        @Volatile var cancel = FsCancel(); internal set
        @Volatile internal var keepPart = false
        /** Continue from the part on the next run: only Keep partial / waiting after a drop set it (never a new row). */
        @Volatile internal var resume = false
        /** The source's size + mtime when the current part was started from 0; a resume re-checks it (review B1). */
        @Volatile internal var fingerprint: com.lulabs.consolu.core.sftp.ResumePlan.Fingerprint? = null
        /** false = a drag-out: a lost connection fails it (Explorer already gave up) instead of resuming it later. */
        @Volatile internal var autoResume = true
        /** 1.14.0: an upload that refuses a symlink at its path instead of writing through it (Open in default app). */
        @Volatile internal var noFollow = false
        internal var local: File? = null
        internal var remote: String = ""
        internal var policy: ConflictPolicy = ConflictPolicy.KEEP_BOTH
        /** Runs once when the transfer settles (done / failed / cancelled / kept), not while it waits for the connection. */
        @Volatile internal var onSettled: (() -> Unit)? = null
        val canResume: Boolean get() = status == Status.KEPT || status == Status.FAILED && local != null
    }

    var phase by mutableStateOf(Phase.OPENING); private set
    var error by mutableStateOf<String?>(null); private set
    var cwd by mutableStateOf(""); private set
    var entries by mutableStateOf<List<RemoteEntry>>(emptyList()); private set
    var busy by mutableStateOf(false); private set
    var showHidden by mutableStateOf(false)
    val transfers = mutableStateListOf<Transfer>()
    init { TaskbarProgress.register(this) }

    @Volatile var fs: RemoteFs? = null; private set
    @Volatile var home: String = "/"; private set
    @Volatile private var rootFs: RemoteFs? = null
    @Volatile private var lease: SessionLease? = null
    @Volatile private var closed = false
    /** 1.14.0: the session ended (the lease said so); nothing more can be sent over it. */
    @Volatile private var ended = false
    /** 1.14.0: the saved host this session dials (opened files only carry over to a new session of the same host). */
    private val hostKey: String? = registry.session(sessionId)?.host?.id
    /** 1.16.0: the saved host's id (pinned folders are kept per host), or null. */
    val hostId: String? get() = hostKey
    /** 1.5.0: the tab is gone (its rows no longer count on the taskbar). */
    val isClosed: Boolean get() = closed
    private val transferNo = AtomicInteger()

    val loginUser: String get() = registry.session(sessionId)?.host?.username ?: ""

    /** The registry's exec on this session, blocking (for SaveEngine checks / sudo). */
    val exec: Exec = Execs.fromCallback { command, timeoutMs, done ->
        val t0 = System.currentTimeMillis()
        registry.exec(sessionId, command, timeoutMs, 64 * 1024) { out, fail ->
            if (out == null) done(null, fail ?: java.io.IOException("exec failed"))
            else done(Execs.outcome(out.stdout, out.stderr, if (out.timedOut) null else out.exitCode, out.timedOut, out.truncated, System.currentTimeMillis() - t0), null)
        }
    }

    /**
     * 1.16.0 (N7): where the first listing goes when the panel is opened for a clicked path (that path's folder), so the
     * panel doesn't show the home folder first and then jump. Read once by [open]; a path that can't be listed falls
     * back to the usual start.
     */
    @Volatile var startAt: String? = null

    fun open() {
        closed = false
        phase = Phase.OPENING
        worker.execute {
            try {
                val l = lease ?: registry.acquireLease(sessionId, "files")?.also { lease = it }
                    ?: throw FsException(FsError.CONNECTION_LOST, null, tr("sftp.err.noSession"))
                l.setListener(object : LeaseListener {
                    override fun onReconnected(sessionId: String, epoch: Int) { if (!closed) reopen() }
                    override fun onConnectionLost(sessionId: String) { post { phase = Phase.LOST } }
                    override fun onEnded(sessionId: String, info: SessionInfo?) {
                        ended = true // 1.14.0: Open in default app stops watching; saves not sent yet are named once
                        post { phase = Phase.CLOSED; warnUnsent() }
                    }
                })
                startClient()
                val first = startAt?.also { startAt = null }?.takeIf { cwd.isEmpty() }?.let { GoToFolder.resolve(it, "", home) }?.let { p ->
                    try {
                        val e = fs!!.stat(p)
                        val dir = if (e.isDirectoryLike) p else SftpPaths.parent(p)
                        dir to listSorted(dir)
                    } catch (_: Exception) { null }
                }
                val (start, list) = first ?: nearestListable(cwd.ifEmpty { home }) { listSorted(it) }
                post { cwd = start; entries = list; phase = Phase.READY; error = null }
            } catch (e: Exception) {
                post { phase = Phase.FAILED; error = message(e) }
            }
        }
    }

    private fun startClient() {
        try { fs?.close() } catch (_: Exception) { }
        val raw = registry.openRawNow(sessionId, RawChannelRequest.Subsystem("sftp"))
        val c = SftpClient.start(raw)
        home = try { c.home() } catch (_: Exception) { "/" } // before fs: probe() reads home as soon as fs is set
        fs = c
    }

    private fun reopen() = worker.execute {
        try {
            startClient()
            val (path, list) = nearestListable(cwd.ifEmpty { home }) { listSorted(it) }
            post { cwd = path; entries = list; phase = Phase.READY; error = null }
            resumeWaiting()
        } catch (e: Exception) { post { phase = Phase.FAILED; error = message(e) } }
    }

    /** The root client (`sudo -n sftp-server`), opened once on first use. Throws FsException(ROOT_UNAVAILABLE). */
    fun rootFs(): RemoteFs {
        rootFs?.takeIf { it.isOpen }?.let { return it }
        val raw = registry.openRawNow(sessionId, SftpRoot.request())
        return SftpRoot.start(raw).also { rootFs = it }
    }

    val currentRootFs: RemoteFs? get() = rootFs?.takeIf { it.isOpen }

    private fun listSorted(path: String): List<RemoteEntry> {
        val f = fs ?: throw FsException(FsError.CONNECTION_LOST, path, tr("sftp.err.noSession"))
        return f.list(path).filter { it.name != "." && it.name != ".." }
            .sortedWith(compareBy<RemoteEntry> { !it.isDirectoryLike }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    private fun op(work: () -> Unit) {
        if (busy) return
        busy = true
        worker.execute {
            try { work() } catch (e: Exception) { post { error = message(e) } } finally { post { busy = false } }
        }
    }

    fun cd(path: String) = op {
        val list = listSorted(path)
        post { cwd = path; entries = list; error = null }
    }

    fun up() { if (cwd != "/" && cwd.isNotEmpty()) cd(SftpPaths.parent(cwd)) }

    /**
     * 1.9.0: Go to folder: [typed] as a shell reads it ([GoToFolder.resolve]). A folder (or a link to one) is listed; a
     * file opens its folder and [onFile] gets the file's path so the panel can pick it; a path that isn't there leaves
     * the panel where it was and says which path. [onFound] runs (on the UI thread) once the panel is somewhere new, so
     * a mistyped path can stay in the field to fix. Returns false when nothing was typed (or an operation is running).
     */
    fun goTo(typed: String, onFile: (String) -> Unit = {}, onFound: () -> Unit = {}): Boolean {
        if (busy) return false
        val target = GoToFolder.resolve(typed, cwd, home) ?: return false
        op {
            val f = fs ?: throw FsException(FsError.CONNECTION_LOST, target, tr("sftp.err.noSession"))
            val e = try { f.stat(target) } catch (x: FsException) {
                if (x.error == FsError.NO_SUCH_FILE) { post { error = tr("ui.sftp.goto.missing", target) }; return@op }
                throw x
            }
            if (e.isDirectoryLike) {
                val list = listSorted(target)
                post { cwd = target; entries = list; error = null; onFound() }
            } else {
                val dir = SftpPaths.parent(target)
                val list = listSorted(dir)
                post { cwd = dir; entries = list; error = null; onFile(target); onFound() }
            }
        }
        return true
    }

    /**
     * 1.15.0: a path Ctrl+clicked in the terminal ([typed]: absolute or `~/…`). Off the UI thread, once the client is up:
     * [done] (UI thread) gets the absolute path and whether it's a folder; folder = null with no error = it isn't there.
     */
    fun probe(typed: String, done: (abs: String, folder: Boolean?, plainFile: Boolean, error: String?) -> Unit) {
        worker.execute {
            val t0 = System.currentTimeMillis()
            while (fs == null && phase == Phase.OPENING && System.currentTimeMillis() - t0 < 10_000) Thread.sleep(50)
            val abs = GoToFolder.resolve(typed, "", home) ?: typed
            try {
                val f = fs ?: throw FsException(FsError.CONNECTION_LOST, abs, error ?: tr("sftp.err.noSession"))
                val e = f.stat(abs)
                val plain = e.type == EntryType.FILE || (e.type == EntryType.SYMLINK && e.linkTargetType == EntryType.FILE)
                post { done(abs, e.isDirectoryLike, plain, null) }
            } catch (x: FsException) {
                post { if (x.error == FsError.NO_SUCH_FILE) done(abs, null, false, null) else done(abs, null, false, message(x)) }
            } catch (x: Exception) { post { done(abs, null, false, message(x)) } }
        }
    }

    /**
     * Lists the current folder again. When it's gone (deleted from the shell or another client) the panel moves up to the
     * nearest folder that still exists and says so, instead of keeping the deleted folder's rows under an error.
     */
    fun refresh() {
        val start = cwd.ifEmpty { home } // read on the UI thread, like cd(path)
        op { refreshFrom(start) }
    }

    private val quiet = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Background re-list of the current folder (0.1.13): window activation, a slow timer while focused, and shortly after
     * Enter in a terminal. No progress bar; skipped while an operation runs or another quiet refresh is queued; applied only
     * if the panel is still in the same folder; a deleted folder walks up like [refresh]. Errors are ignored (a manual
     * Refresh shows them).
     */
    fun refreshQuiet() {
        if (busy || closed || phase != Phase.READY) return
        val start = cwd.ifEmpty { return }
        if (!quiet.compareAndSet(false, true)) return
        try { worker.execute {
            try {
                val (path, list) = nearestListable(start) { listSorted(it) }
                post {
                    if (!busy && cwd == start && (path != start || list != entries)) {
                        cwd = path; entries = list
                        if (path != start) error = tr("sftp.movedUp", SftpPaths.name(start))
                    }
                }
            } catch (_: Exception) {
            } finally { quiet.set(false) }
        } } catch (_: java.util.concurrent.RejectedExecutionException) { quiet.set(false) }
    }

    private fun refreshFrom(start: String) {
        val (path, list) = nearestListable(start) { listSorted(it) }
        post { cwd = path; entries = list; error = if (path != start) tr("sftp.movedUp", SftpPaths.name(start)) else null }
    }

    fun mkdir(name: String) = op {
        fs!!.mkdir(SftpPaths.join(cwd, name))
        val list = listSorted(cwd); post { entries = list; error = null }
    }

    fun rename(e: RemoteEntry, newName: String) = op {
        fs!!.rename(e.path, SftpPaths.join(SftpPaths.parent(e.path), newName))
        val list = listSorted(cwd); post { entries = list; error = null }
    }

    fun delete(e: RemoteEntry) = op {
        val f = fs!!
        if (e.type == EntryType.DIRECTORY) f.removeTree(e.path) else f.remove(e.path)
        val list = listSorted(cwd); post { entries = list; error = null }
    }

    /** Top-level names already in [cwd]'s listing (for the Replace / Skip / Keep both prompt). */
    fun existingNames(): Set<String> = entries.mapTo(HashSet()) { it.name }

    /**
     * Upload local files / folders into [remoteDir]. [choice] = what to do with top-level names that already exist
     * ([UploadConflicts]); null = keep both (a file becomes "name (1).ext"). Every file is one transfer row with
     * progress and Cancel.
     */
    fun upload(files: List<File>, remoteDir: String = cwd, choice: UploadConflicts.Choice? = null, done: (() -> Unit)? = null) {
        val existing = if (remoteDir == cwd) existingNames() else emptySet()
        // index for index: two "notes.txt" from different folders are both uploaded (the second as "notes (1).txt")
        val plan = UploadConflicts.planBatch(files.map { it.name }, { files[it].isDirectory }, existing, choice)
        val items = plan.mapIndexedNotNull { i, item -> item?.let { Triple(files[i], it.remoteName, it.policy) } }
        worker.execute {
            val f = fs ?: return@execute
            // the folder walk runs here, not on the UI thread (a big tree froze the window); links and junctions are
            // skipped, not followed (a junction loop recursed until StackOverflowError); past UploadWalk.MAX_FILES nothing
            // starts and the panel says why
            val walked = UploadWalk.walk(items, remoteDir)
            if (walked.tooMany) { post { error = tr("uic.sftp.too_many", UploadWalk.MAX_FILES) }; done?.let { post(it) }; return@execute }
            val jobs = walked.jobs; val dirs = walked.dirs
            if (jobs.isEmpty() && dirs.isEmpty()) { done?.let { post(it) }; return@execute }
            // every file gets its row (queued, with Cancel) before the first byte goes, so a big drop shows its whole
            // size at once and a queued file can be cancelled before it starts
            val rows = jobs.map { (file, target, policy) ->
                Transfer(transferNo.incrementAndGet(), SftpPaths.name(target).ifEmpty { file.name }, Dir.UP, file.length())
                    .also { it.local = file; it.remote = target; it.policy = policy }
            }
            post { transfers.addAll(0, rows); TaskbarProgress.kick() }
            for (d in dirs) try { f.mkdir(d) } catch (e: FsException) { if (e.error != FsError.ALREADY_EXISTS) post { error = message(e) } }
            val left = java.util.concurrent.atomic.AtomicInteger(rows.size)
            for (t in rows) enqueue(t) { if (left.decrementAndGet() == 0) { try { val list = listSorted(cwd); post { entries = list } } catch (_: Exception) { }; done?.let { post(it) } } }
        }
    }

    // ---------------------------------------------------------------------------------------------------- 0.1.20 queue
    // One transfer at a time per session (in order, on the worker pool), so a big file doesn't starve the others of the
    // shared link and the list / editor calls keep running beside it.
    private val queue = java.util.concurrent.ConcurrentLinkedDeque<Transfer>()
    private val pumping = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun enqueue(t: Transfer, after: (() -> Unit)? = null) {
        post { TaskbarProgress.kick() }
        if (after != null) t.onSettled = after
        queue.add(t); pump()
    }

    private fun pump() {
        if (!pumping.compareAndSet(false, true)) return
        worker.execute {
            try {
                while (true) {
                    val t = queue.poll() ?: break
                    try { runTransfer(t) } catch (_: Throwable) { }
                }
            } finally {
                pumping.set(false)
                if (queue.isNotEmpty()) pump()
            }
        }
    }

    /** Runs [t] on the calling (worker) thread; true when it completed. */
    private fun runTransfer(t: Transfer): Boolean {
        if (t.cancel.isCancelled || closed) { finish(t, if (t.keepPart && !closed) Status.KEPT else Status.CANCELLED, null); return false }
        val f = fs
        if (f == null || !f.isOpen) { finish(t, Status.WAITING, null); return false }
        // 1.11.0: look at once, so even a transfer that ends before the next tick holds the PC awake while it runs
        post { t.status = Status.RUNNING; t.error = null; t.finished = false; TaskbarProgress.kick() }
        val meter = TransferMeter()
        val prog = com.lulabs.consolu.core.sftp.FsProgress { d, tot ->
            val now = System.nanoTime() / 1_000_000
            if (meter.sample(d, if (tot > 0) tot else t.total, now)) {
                val sp = meter.speed; val eta = meter.etaSec
                post { t.done = d; if (tot > 0) t.total = tot; t.speed = sp; t.etaSec = eta }
            }
        }
        val keep: (FsException) -> Boolean = { e -> (e.error == FsError.CONNECTION_LOST && t.autoResume) || (e.error == FsError.CANCELLED && t.keepPart && !closed) }
        return try {
            // review B1: resume only when asked AND the source is unchanged since the part was started; otherwise from 0
            val now = when (t.dir) {
                Dir.UP -> t.local?.let { com.lulabs.consolu.core.sftp.ResumePlan.Fingerprint(it.length(), it.lastModified()) }
                Dir.DOWN -> f.stat(t.remote).let { com.lulabs.consolu.core.sftp.ResumePlan.Fingerprint(it.size, it.mtimeSec) }
            }
            val resume = com.lulabs.consolu.core.sftp.ResumePlan.mayResume(t.resume, t.fingerprint, now)
            t.resume = resume
            t.fingerprint = now
            when (t.dir) {
                Dir.UP -> {
                    val local = t.local ?: throw FsException(FsError.FAILURE, t.remote, tr("sftp.err.generic"))
                    if (t.noFollow) {
                        // the same no-follow write as the editor's save (secfix03): a link that appeared there is refused
                        local.inputStream().buffered(256 * 1024).use { f.uploadNoFollow(it, local.length(), t.remote, t.policy) }
                        finish(t, Status.DONE, null)
                        return true
                    }
                    val r = if (f is SftpClient) f.uploadResumable(local, t.remote, t.policy, prog, t.cancel, resume, keep)
                    else com.lulabs.consolu.core.sftp.ResumeResult(local.inputStream().buffered(256 * 1024).use { f.upload(it, local.length(), t.remote, t.policy, prog, t.cancel) }, 0)
                    val real = r.write.finalPath?.let { SftpPaths.name(it) }?.takeIf { it.isNotEmpty() }
                    post { if (real != null) t.name = real; t.resumedFrom = r.resumedFrom }
                }
                Dir.DOWN -> {
                    val dest = t.local ?: throw FsException(FsError.FAILURE, t.remote, tr("sftp.err.generic"))
                    val from = PartDownload.run(f, t.remote, dest, prog, t.cancel, resume, keep)
                    post { t.resumedFrom = from }
                }
            }
            finish(t, Status.DONE, null)
            true
        } catch (e: FsException) {
            when {
                e.error == FsError.CONNECTION_LOST && !closed && !t.cancel.isCancelled && t.autoResume -> { t.resume = true; finish(t, Status.WAITING, null) }
                e.error == FsError.CANCELLED || t.cancel.isCancelled -> finish(t, if (t.keepPart && !closed) Status.KEPT else Status.CANCELLED, null)
                else -> finish(t, Status.FAILED, message(e))
            }
            false
        } catch (e: Exception) { finish(t, Status.FAILED, message(e)); false }
    }

    private fun finish(t: Transfer, st: Status, err: String?) {
        if (st == Status.KEPT || st == Status.WAITING) t.resume = true
        post {
            t.status = st; t.speed = 0; t.etaSec = null
            t.error = when (st) { Status.CANCELLED -> tr("sftp.err.cancelled"); Status.FAILED -> err ?: tr("sftp.err.generic"); else -> null }
            t.finished = st != Status.RUNNING && st != Status.QUEUED && st != Status.WAITING
            if (st == Status.DONE) t.done = t.total
        }
        // after the status post above, so a callback that posts reads the final status
        if (st != Status.WAITING) t.onSettled?.let { cb -> t.onSettled = null; try { cb() } catch (_: Throwable) { } }
    }

    /** Cancels every running transfer. */
    fun cancelAll() { for (t in transfers) if (!t.finished) cancel(t) }

    /**
     * Cancel [t]. [keepPart] = keep what's there as "<name>.consolu-part" so Resume continues from it later (0.1.20); otherwise
     * the partial file is removed.
     */
    fun cancel(t: Transfer, keepPart: Boolean = false) {
        t.keepPart = keepPart
        t.cancel.cancel()
        if (t.status == Status.WAITING) {
            // not running: settle it here (the part stays only when asked, and only while we can reach it)
            if (!keepPart) worker.execute { removePart(t) }
            finish(t, if (keepPart) Status.KEPT else Status.CANCELLED, null)
        }
    }

    /** Continue [t] from its partial file (source unchanged + size + last-MB check; else from 0). */
    fun resume(t: Transfer) {
        if (closed || t.status == Status.RUNNING || t.status == Status.QUEUED) return
        t.cancel = FsCancel(); t.keepPart = false; t.resume = true
        t.status = Status.QUEUED; t.finished = false; t.error = null
        enqueue(t)
    }

    /** Review should-fix 5: drop a kept partial (its part file is removed and the row goes away). */
    fun discard(t: Transfer) {
        if (t.status != Status.KEPT) return
        t.resume = false; t.fingerprint = null
        worker.execute { removePart(t) }
        transfers.remove(t)
    }

    private fun removePart(t: Transfer) {
        try {
            when (t.dir) {
                Dir.UP -> fs?.remove(com.lulabs.consolu.core.sftp.ResumePlan.partName(t.remote))
                Dir.DOWN -> t.local?.let { File(it.path + com.lulabs.consolu.core.sftp.ResumePlan.SUFFIX).delete() }
            }
        } catch (_: Exception) { }
    }

    /** After a reconnect: every transfer that was waiting for the connection continues from its partial file. */
    private fun resumeWaiting() {
        post { for (t in transfers.toList().asReversed()) if (t.status == Status.WAITING) resume(t) }
    }

    /** Download a remote file to [dest] (blocking variant for drag-out: returns false on failure). */
    fun downloadBlocking(e: RemoteEntry, dest: File): Boolean {
        if (fs == null) return false
        val t = Transfer(transferNo.incrementAndGet(), e.name, Dir.DOWN, e.size).also { it.local = dest; it.remote = e.path; it.autoResume = false }
        post { transfers.add(0, t); TaskbarProgress.kick() }
        dest.parentFile?.mkdirs()
        return runTransfer(t)
    }

    /** Download [e] to [dest] through the queue (progress, speed, Cancel / Keep partial / Resume; continues after a reconnect). */
    fun download(e: RemoteEntry, dest: File, done: ((Boolean) -> Unit)? = null): Transfer {
        val t = Transfer(transferNo.incrementAndGet(), e.name, Dir.DOWN, e.size).also { it.local = dest; it.remote = e.path }
        post { transfers.add(0, t); TaskbarProgress.kick() }
        dest.parentFile?.mkdirs()
        enqueue(t) { done?.let { cb -> post { cb(t.status == Status.DONE) } } }
        return t
    }

    // ---------------------------------------------------------------------------------------------------- 1.14.0
    // Open in default app: the file is downloaded to its own temp folder (marked as from the internet on Windows, so
    // Office opens it in Protected View) and opened in its Windows program; a save there (the file's size or time changed
    // and then stayed put for a tick) sends it back over the same path, as a normal upload row. The server's size + time
    // taken when the download started is the reference: if the file changed on the server since (or that can't be told),
    // nothing is overwritten and a notice offers "Upload anyway". Watching ends with the session; saves not sent by then
    // are named in a notice, and the files carry over to the tab's next session of the same host (Enter to reconnect).

    /** One remote file open in its program. */
    class OpenedFile internal constructor(val remote: String, val local: File, internal val link: Boolean, internal val hostKey: String?) {
        @Volatile internal var base: OpenInApp.Stamp? = OpenInApp.Stamp.of(local)   // as last fetched or sent
        @Volatile internal var seen: OpenInApp.Stamp? = base                         // the last tick's look
        @Volatile internal var remoteFp: com.lulabs.consolu.core.sftp.ResumePlan.Fingerprint? = null
        internal val sending = java.util.concurrent.atomic.AtomicBoolean(false)
        /** A save that didn't reach the server (refused for a server change, or the upload failed). */
        @Volatile internal var unsent = false
        /**
         * 1.16.0: SHA-256 of what our own uploads of this file sent (the last few, one in flight included). After a
         * dropped connection the server may hold one of them with a size + time we never got to read back: that's our
         * upload, not someone else's change.
         */
        internal val ours: MutableList<OpenInApp.Sent> = java.util.concurrent.CopyOnWriteArrayList()
        val name: String get() = SftpPaths.name(remote)

        /** Holds a change that isn't on the server. */
        internal fun pending(): Boolean = unsent || sending.get() || OpenInApp.Stamp.of(local, base).let { it != null && !it.same(base) }

        /** A copy for the next session: anything not sent yet goes on its first look. */
        internal fun carried(): OpenedFile = OpenedFile(remote, local, link, hostKey).also { c ->
            c.remoteFp = remoteFp
            c.ours.addAll(ours)
            c.unsent = pending()
            c.base = if (c.unsent) NOT_SENT else base
            c.seen = null
        }
    }

    /** Short notices (the app's snackbar); set by the engine. */
    var notice: (String) -> Unit = {}
    /** A notice with one action button; set by the engine. */
    var noticeAction: (message: String, label: String, action: () -> Unit) -> Unit = { m, _, _ -> notice(m) }
    private val opened = java.util.concurrent.CopyOnWriteArrayList<OpenedFile>()
    /** Paths being fetched or refreshed for opening (a double-click doesn't fetch twice). */
    private val opening = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var watch: java.util.concurrent.ScheduledFuture<*>? = null
    /** Opened files already named in an unsent-save notice (each is named once; a save made after the end is named too). */
    private val warnedFor = java.util.concurrent.ConcurrentHashMap.newKeySet<OpenedFile>()

    /** Files open in their programs right now. */
    fun openedFiles(): List<OpenedFile> = opened.toList()

    /** Opens [e] in its Windows program (fetching it first); a save there uploads it back. UI thread. */
    fun openInApp(e: RemoteEntry, confirmed: Boolean = false) {
        if (OpenInApp.runsWhenOpened(e.name)) { notice(tr("sftp.open_app.runs", e.name)); return }
        if (closed || !opening.add(e.path)) return
        // already open: show it again; a newer copy on the server is fetched first unless this one holds edits
        opened.firstOrNull { it.remote == e.path && it.local.isFile }?.let { o -> showAgain(o, e); return }
        if (!confirmed && e.size > OpenInApp.LARGE_BYTES) {
            opening.remove(e.path)
            noticeAction(tr("sftp.open_app.large", e.name, TransferMeter.size(e.size)), tr("sftp.open_app.open_anyway")) { openInApp(e, true) }
            return
        }
        val folder = OpenInApp.newFolder()
        if (!OpenInApp.fits(e.size, folder.usableSpace)) {
            folder.delete(); opening.remove(e.path)
            notice(tr("sftp.open_app.no_space", e.name)); return
        }
        worker.execute {
            // a link is written through as before (that's the file you meant); anything else never through a link that appears later
            val link = try { fs?.lstat(e.path)?.type == EntryType.SYMLINK } catch (_: Exception) { false }
            post {
                val dest = File(folder, OpenInApp.shortName(LocalNames.safe(e.name)))
                lateinit var t: Transfer
                t = download(e, dest) { ok ->
                    if (!ok || closed) { opening.remove(e.path); folder.deleteRecursively(); return@download }
                    OpenInApp.markFromInternet(dest)
                    val o = OpenedFile(e.path, dest, link, hostKey)
                    o.remoteFp = t.fingerprint // the server's size + time when this copy was read
                    opened.add(o)
                    opening.remove(e.path)
                    startWatch()
                    if (com.lulabs.consolu.desktop.platform.Platform.openFile(dest)) notice(tr("sftp.open_app.opened", o.name))
                    else notice(tr("sftp.open_app.no_app", o.name))
                }
            }
        }
    }

    /** [o] is open already: refresh it from the server when the server's copy moved on and this one has no edits, then show it. */
    private fun showAgain(o: OpenedFile, e: RemoteEntry) {
        fun show() {
            opening.remove(e.path)
            if (!com.lulabs.consolu.desktop.platform.Platform.openFile(o.local)) notice(tr("sftp.open_app.no_app", o.name))
        }
        if (!o.sending.compareAndSet(false, true)) { show(); return }
        worker.execute {
            val cur = try { fs?.stat(o.remote)?.let { com.lulabs.consolu.core.sftp.ResumePlan.Fingerprint(it.size, it.mtimeSec) } } catch (_: Exception) { null }
            val fresh = cur != null && cur != o.remoteFp && !o.unsent && OpenInApp.Stamp.of(o.local, o.base).let { it != null && it.same(o.base) }
            post {
                if (!fresh || closed) { o.sending.set(false); show(); return@post }
                lateinit var t: Transfer
                t = download(e, o.local) { ok ->
                    if (ok) {
                        OpenInApp.markFromInternet(o.local) // first: on NTFS writing the stream can move the file time
                        o.remoteFp = t.fingerprint
                        o.base = OpenInApp.Stamp.of(o.local); o.seen = o.base
                    }
                    o.sending.set(false)
                    show()
                }
            }
        }
    }

    @Synchronized private fun startWatch() {
        if (watch != null || closed) return
        watch = OpenInApp.ticker.scheduleWithFixedDelay({ try { tick() } catch (_: Throwable) { } },
            OpenInApp.TICK_MS, OpenInApp.TICK_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    @Synchronized private fun stopWatch() { watch?.cancel(false); watch = null }

    private fun tick() {
        if (closed) return
        if (ended) {
            // nothing can go now; a save made after the session ended is still named (once), not left silently on the PC
            if (opened.any { it !in warnedFor && it.pending() }) post { warnUnsent() }
            return
        }
        for (o in opened) {
            if (o.sending.get()) continue
            val seen = o.seen
            val now = OpenInApp.Stamp.of(o.local, seen)
            o.seen = now
            val base = o.base ?: continue
            if (now != null && OpenInApp.saveDone(base, seen, now)) sendBack(o, now, force = false)
        }
    }

    /** Sends [o] back to its path (an upload row), unless the server's copy isn't the one that was fetched. */
    private fun sendBack(o: OpenedFile, now: OpenInApp.Stamp, force: Boolean) {
        if (!o.sending.compareAndSet(false, true)) return
        worker.execute {
            val f = fs
            if (f == null || !f.isOpen || closed || ended) { o.sending.set(false); return@execute } // tried again on the next tick
            val cur = try {
                f.stat(o.remote).let { com.lulabs.consolu.core.sftp.ResumePlan.Fingerprint(it.size, it.mtimeSec) }
            } catch (x: FsException) {
                if (x.error == FsError.CONNECTION_LOST || x.error == FsError.CANCELLED) { o.sending.set(false); return@execute }
                null // gone or unreadable: can't vouch for it
            } catch (_: Exception) { null }
            // 1.16.0: before calling it a server change, read the server's copy: it may be this very save, or one of our
            // own uploads that landed as the connection dropped (its size + time were never read back)
            val localHash = if (force) null else OpenInApp.sent(o.local)
            val verdict = OpenInApp.decide(force, o.remoteFp, cur, localHash, o.ours) {
                try { if (cur == null || cur.size > OpenInApp.VERIFY_CAP) null else f.openRead(o.remote).use { OpenInApp.sha256(it) } } catch (_: Exception) { null }
            }
            if (verdict == OpenInApp.Send.ALREADY_THERE) {
                o.remoteFp = cur; o.base = now; o.unsent = false; o.sending.set(false)
                post { notice(tr("sftp.open_app.already", o.name)) }
                return@execute
            }
            if (verdict == OpenInApp.Send.CONFLICT) {
                o.base = now; o.unsent = true; o.sending.set(false) // asked once per save, not every second
                post {
                    noticeAction(tr("sftp.open_app.changed", o.name), tr("sftp.open_app.upload_anyway")) {
                        OpenInApp.Stamp.of(o.local)?.let { st -> if (!closed) sendBack(o, st, force = true) }
                    }
                }
                return@execute
            }
            o.base = now
            (localHash ?: OpenInApp.sent(o.local))?.let { h -> o.ours.remove(h); o.ours.add(h); while (o.ours.size > 4) o.ours.removeAt(0) }
            val t = Transfer(transferNo.incrementAndGet(), o.name, Dir.UP, o.local.length())
                .also { it.local = o.local; it.remote = o.remote; it.policy = ConflictPolicy.REPLACE; it.noFollow = !o.link }
            post { transfers.add(0, t); TaskbarProgress.kick() }
            enqueue(t) {
                post {   // the final status is posted before this runs
                    if (t.status != Status.DONE) {
                        o.unsent = true; o.sending.set(false)
                        if (!closed) notice(tr("sftp.open_app.failed", o.name, t.error ?: tr("sftp.err.generic")))
                        return@post
                    }
                    worker.execute {
                        o.remoteFp = try { f.stat(o.remote).let { com.lulabs.consolu.core.sftp.ResumePlan.Fingerprint(it.size, it.mtimeSec) } } catch (_: Exception) { null }
                        o.unsent = false
                        o.sending.set(false)
                        post { notice(tr("sftp.open_app.sent", o.name)) }
                        try { val list = listSorted(cwd); post { entries = list } } catch (_: Exception) { }
                    }
                }
            }
        }
    }

    /** Names the opened files whose last save isn't on the server (each file once), with Show in folder. UI thread. */
    private fun warnUnsent() {
        val left = opened.filter { it !in warnedFor && it.pending() }
        if (left.isEmpty()) return
        warnedFor.addAll(left)
        val first = left.first().local
        val msg = if (left.size == 1) tr("sftp.open_app.unsent_one", left.first().name) else tr("sftp.open_app.unsent_many", left.size)
        noticeAction(msg, tr("sftp.show_in_folder")) { com.lulabs.consolu.desktop.platform.Platform.showInFolder(first) }
    }

    /**
     * The session is being replaced (it ended, or the tab was disconnected): the opened files, for the tab's next
     * session. Saves not sent yet are named once here. UI thread.
     */
    fun handOff(): List<OpenedFile> {
        warnUnsent()
        stopWatch()
        val out = opened.map { it.carried() }
        opened.clear()
        return out
    }

    /** Opened files from the tab's previous session of the same host: watched from here (unsent saves go first). */
    fun adopt(files: List<OpenedFile>) {
        val mine = files.filter { it.hostKey == hostKey && it.local.isFile }
        if (mine.isEmpty()) return
        opened.addAll(mine)
        startWatch()
    }

    /** Clears done / failed / cancelled rows; a kept partial (Resume) and waiting transfers stay. */
    fun clearFinished() { transfers.removeAll { it.finished && it.status != Status.KEPT } }

    fun close() {
        closed = true
        stopWatch()
        // 1.14.0: the tab is gone: saves that didn't reach the server are named (their copies stay); the rest are removed
        warnUnsent()
        for (o in opened) if (!o.pending()) try { o.local.parentFile?.deleteRecursively() } catch (_: Exception) { }
        opened.clear()
        queue.clear()
        for (t in transfers) t.cancel.cancel()
        // downloads waiting for the connection won't resume once the tab is gone: don't leave their local part behind
        val parts = transfers.filter { it.dir == Dir.DOWN && it.status == Status.WAITING }.mapNotNull { it.local?.let { d -> PartDownload.part(d) } }
        val f = fs; val r = rootFs; val l = lease
        fs = null; rootFs = null; lease = null
        worker.execute {
            try { f?.close() } catch (_: Exception) { }
            try { r?.close() } catch (_: Exception) { }
            try { l?.release() } catch (_: Exception) { }
            for (p in parts) try { p.delete() } catch (_: Exception) { }
        }
        phase = Phase.CLOSED
        TaskbarProgress.kick()
    }

    private fun post(r: () -> Unit) = ui.post(Runnable(r))

    companion object {
        /** A base no file ever has: the next look at a carried file counts as a save to send. */
        internal val NOT_SENT = OpenInApp.Stamp(-1, -1)

        /**
         * 1.14.0: files a disconnected tab was holding for its next session, now that the tab goes away without one: saves
         * that never reached the server are named (their copies stay, with Show in folder); clean copies are removed.
         * Returns the files named. UI thread.
         */
        fun dropCarried(files: List<OpenedFile>, noticeAction: (message: String, label: String, action: () -> Unit) -> Unit): List<OpenedFile> {
            val left = files.filter { it.pending() }
            for (o in files) if (o !in left) try { o.local.parentFile?.deleteRecursively() } catch (_: Exception) { }
            if (left.isEmpty()) return left
            val first = left.first().local
            val msg = if (left.size == 1) tr("sftp.open_app.unsent_one", left.first().name) else tr("sftp.open_app.unsent_many", left.size)
            noticeAction(msg, tr("sftp.show_in_folder")) { com.lulabs.consolu.desktop.platform.Platform.showInFolder(first) }
            return left
        }

        /** [start] or, when it no longer exists, its nearest parent that lists (up to "/"). Other errors are thrown. */
        internal fun <T> nearestListable(start: String, list: (String) -> T): Pair<String, T> {
            var p = start
            while (true) {
                try { return p to list(p) } catch (e: FsException) {
                    val parent = SftpPaths.parent(p)
                    if (e.error != FsError.NO_SUCH_FILE || parent == p || parent == "." || p == "/") throw e
                    p = parent
                }
            }
        }

        fun message(e: Throwable): String = when (e) {
            is FsException -> when (e.error) {
                FsError.NO_SUCH_FILE -> tr("sftp.err.noSuchFile")
                FsError.PERMISSION_DENIED -> tr("sftp.err.denied")
                FsError.ALREADY_EXISTS -> tr("sftp.err.exists")
                FsError.NOT_EMPTY -> tr("sftp.err.notEmpty")
                FsError.CONNECTION_LOST -> tr("sftp.err.lost")
                FsError.NO_SPACE -> tr("sftp.err.noSpace")
                FsError.CANCELLED -> tr("sftp.err.cancelled")
                FsError.ROOT_UNAVAILABLE -> tr("sftp.err.root")
                else -> when {
                    e.message == com.lulabs.consolu.core.sftp.ResumePlan.ERR_CHANGED -> tr("sftp.err.changed")
                    else -> com.lulabs.consolu.core.sftp.ResumePlan.parseSize(e.message)?.let { (a, b) -> tr("sftp.err.size", a, b) }
                        ?: e.message ?: tr("sftp.err.generic")
                }
            }
            else -> e.message ?: tr("sftp.err.generic")
        }
    }
}
