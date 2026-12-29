package com.lulabs.consolu.desktop.edit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lulabs.consolu.core.edit.Block
import com.lulabs.consolu.core.edit.CheckMode
import com.lulabs.consolu.core.edit.DiffResult
import com.lulabs.consolu.core.edit.LineDiff
import com.lulabs.consolu.core.edit.LocalFormat
import com.lulabs.consolu.core.edit.Opened
import com.lulabs.consolu.core.edit.SaveEngine
import com.lulabs.consolu.core.edit.SaveOptions
import com.lulabs.consolu.core.edit.SaveResult
import com.lulabs.consolu.core.edit.Step
import com.lulabs.consolu.core.edit.StepId
import com.lulabs.consolu.core.edit.StepStatus
import com.lulabs.consolu.core.edit.Validators
import com.lulabs.consolu.core.model.Json
import com.lulabs.consolu.core.sftp.FsError
import com.lulabs.consolu.core.sftp.FsException
import com.lulabs.consolu.core.sftp.SftpPaths
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.sftp.SftpSession
import java.util.concurrent.Executor

/**
 * One remote file in the editor: open / save through core/edit SaveEngine (conflict check against the hash read at open,
 * the file type's checks (sshd -t, nginx -t, caddy validate…), a backup copy, atomic write, verify), with sudo via the
 * root SFTP channel when the login user can't write. All remote work runs on [worker]; state is Compose state.
 *
 * Headless use (tests): [openBlocking] / [saveBlocking].
 */
class EditorDoc(
    sftp: SftpSession,
    val path: String,
    private val worker: Executor,
    private val ui: Notifier,
) {
    enum class Phase { LOADING, READY, FAILED }

    /** The tab's SFTP session; swapped for the tab's new one when it was closed (Disconnect → Reconnect). */
    @Volatile var sftp: SftpSession = sftp
        private set
    /** Finds the tab's current SFTP session (opening one if needed); null when the tab isn't connected. */
    @Volatile var resolve: (() -> SftpSession?)? = null

    var phase by mutableStateOf(Phase.LOADING); private set
    var opened by mutableStateOf<Opened?>(null); private set
    /** The text as loaded / last saved (the "server" side of the diff). */
    var baseText by mutableStateOf(""); private set
    var text by mutableStateOf("")
    var error by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set
    /** A save is on its way (the title says so: over Cloudflare the checks + backup + verify take a few seconds). */
    var saving by mutableStateOf(false); private set
    var canWrite by mutableStateOf(true); private set
    /** The last save that didn't go through (conflict, check failed, permission…). */
    var blocked by mutableStateOf<SaveResult.Blocked?>(null); private set
    var lastSteps = mutableStateListOf<Step>()
    var notice by mutableStateOf<String?>(null); private set

    val dirty: Boolean get() = phase == Phase.READY && text != baseText
    val viaRoot: Boolean get() = opened?.viaRoot == true
    val name: String get() = path.substringAfterLast('/')

    /**
     * The session to use now. After a manual Disconnect the old one is closed for good: without this the editor could
     * never save again, even once the tab reconnected. A just-opened session gets a few seconds to start its client.
     */
    private fun liveSftp(): SftpSession {
        var s = sftp
        if (s.phase == SftpSession.Phase.CLOSED) resolve?.let { r -> r()?.let { n -> s = n; sftp = n } }
        val t0 = System.currentTimeMillis()
        while (s.fs == null && s.phase == SftpSession.Phase.OPENING && System.currentTimeMillis() - t0 < 10_000) Thread.sleep(50)
        return s
    }

    private fun engine(viaRoot: Boolean): SaveEngine {
        val sftp = liveSftp()
        val fs = sftp.fs ?: throw FsException(FsError.CONNECTION_LOST, path, tr("sftp.err.lost"))
        val root = if (viaRoot) sftp.rootFs() else sftp.currentRootFs
        return SaveEngine(fs, sftp.exec, sftp.home, sftp.loginUser, rootFs = root)
    }

    fun load(viaRoot: Boolean = false, keepText: String? = null) {
        phase = if (opened == null) Phase.LOADING else phase
        busy = true
        worker.execute {
            try {
                val (o, w) = openBlocking(viaRoot)
                post {
                    opened = o; baseText = o.text ?: ""; text = keepText ?: baseText; canWrite = w
                    phase = if (o.editable) Phase.READY else Phase.FAILED
                    error = if (o.editable) null else tr("edit.err.binary")
                    blocked = null
                }
            } catch (e: Exception) {
                post { if (opened == null) phase = Phase.FAILED; error = SftpSession.message(e) }
            } finally { post { busy = false } }
        }
    }

    /** Opens the file (blocking). Returns it and whether the login user may write it. */
    fun openBlocking(viaRoot: Boolean): Pair<Opened, Boolean> {
        val e = engine(viaRoot)
        val o = e.open(path, viaRoot)
        val w = if (o.editable && !o.viaRoot) try { e.userCanWrite(o.realPath) } catch (_: Exception) { true } else true
        return o to w
    }

    /** Line diff of the unsaved changes (what the Review step shows). */
    fun diff(): DiffResult = LineDiff.diff(baseText, text)

    fun save(force: Boolean = false, done: (Boolean) -> Unit = {}) {
        val o = opened ?: return
        val newText = text
        busy = true; saving = true
        worker.execute {
            val r = try { saveBlocking(o, newText, force) } catch (e: Exception) {
                post { error = SftpSession.message(e); busy = false; saving = false; done(false) }; return@execute
            }
            post {
              try {
                lastSteps.clear(); lastSteps.addAll(r.steps)
                when (r) {
                    is SaveResult.Saved -> {
                        opened = r.reopened; baseText = r.reopened.text ?: newText; blocked = null; error = null
                        notice = when {
                            r.unchanged -> tr("edit.saved.unchanged")
                            r.postCheckFailed -> tr("edit.saved.postCheckFailed")
                            r.backupPath != null -> tr("edit.saved.backup", r.backupPath)
                            else -> tr("edit.saved")
                        }
                        try { refreshListing(r.reopened) } catch (_: Exception) { }
                    }
                    is SaveResult.Blocked -> { blocked = r; notice = null }
                }
              } finally { busy = false; saving = false }
                done(r is SaveResult.Saved)
            }
        }
    }

    /** The Files panel shows the saved file's new size / time when it is listing the file's folder. */
    private fun refreshListing(o: Opened) {
        val s = sftp
        if (s.phase != SftpSession.Phase.READY) return
        val dirs = setOf(SftpPaths.parent(path), SftpPaths.parent(o.realPath))
        if (s.cwd in dirs) s.refresh()
    }

    /** One save through SaveEngine (blocking): checks picked for the file, backup on, sudo checks when opened as root. */
    fun saveBlocking(o: Opened, newText: String, force: Boolean = false): SaveResult {
        val e = engine(o.viaRoot)
        val checks = Validators.pickFor(o)
        return e.save(o, newText, SaveOptions(backup = true, checks = checks, localCheck = localCheck(checks, newText),
            sudoForChecks = o.viaRoot, force = force))
    }

    /** The desktop's in-app check: JSON parses (YAML / TOML have no parser here: the server-side checks still run). */
    private fun localCheck(checks: List<com.lulabs.consolu.core.edit.ValidatorSpec>, text: String): Step? {
        val spec = checks.firstOrNull { it.mode == CheckMode.LOCAL && it.local == LocalFormat.JSON } ?: return null
        val t0 = System.nanoTime()
        return try {
            if (text.isNotBlank()) Json.parse(text)
            Step(StepId.LOCAL_CHECK, StepStatus.OK, (System.nanoTime() - t0) / 1_000_000, null, null, null, spec.id)
        } catch (ex: Exception) {
            Step(StepId.LOCAL_CHECK, StepStatus.FAILED, (System.nanoTime() - t0) / 1_000_000, null, ex.message, tr("edit.check.json", ex.message ?: ""), spec.id)
        }
    }

    /** Reopen as root (sudo) keeping the unsaved text: for a file the login user can't write. */
    fun reopenAsRoot() = load(viaRoot = true, keepText = text)

    /** Drop my changes and load the server's current text. */
    fun reloadFromServer() = load(viaRoot = viaRoot)

    fun dismissBlock() { blocked = null }
    fun dismissNotice() { notice = null }

    fun blockMessage(b: SaveResult.Blocked): String = when (b.reason) {
        Block.CONFLICT -> tr("edit.block.conflict")
        Block.PRE_CHECK_FAILED -> tr("edit.block.check", b.message)
        Block.BACKUP_FAILED -> tr("edit.block.backup")
        Block.WRITE_FAILED -> tr("edit.block.write", b.message)
        Block.PERMISSION_DENIED -> tr("edit.block.denied")
        Block.CONNECTION_LOST -> tr("edit.block.lost")
    }

    private fun post(r: () -> Unit) = ui.post(Runnable(r))
}
