package com.lulabs.consolu.desktop.ssh

import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.KeyEntry
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.service.ConnectFailure
import com.lulabs.consolu.service.ExecOutput
import com.lulabs.consolu.service.FailureCause
import com.lulabs.consolu.service.KeyProbe

/**
 * Keys → "Install on host…" (what ssh-copy-id does): the key's public line is appended to ~/.ssh/authorized_keys on a
 * saved host, over the host's open session or a new one (opened as a normal tab, so trust / password / sign-in prompts
 * work as on any connect). ~/.ssh is created 700 and the file 600; a key that's already there (same type + base64,
 * any comment) is left alone. The shell script itself is [SshKeys.installCommand] (shared, unit-tested).
 */
object KeyInstall {
    /** What came of one install. */
    sealed class Outcome {
        object Added : Outcome() { override fun toString() = "Added" }
        object AlreadyThere : Outcome() { override fun toString() = "AlreadyThere" }
        data class Failed(val reason: Reason, val detail: String = "") : Outcome()
    }

    enum class Reason {
        /** The host never got to a connected session (sign-in failed, cancelled, unreachable…). */
        NOT_CONNECTED,
        /** The connection dropped while the command ran. */
        LOST,
        /** No POSIX shell on the server (e.g. a Windows OpenSSH server's cmd.exe). */
        NO_SHELL,
        /** ~/.ssh or authorized_keys couldn't be written (permissions, read-only home, full disk). */
        WRITE_FAILED,
        TIMEOUT,
        /** The key's public line isn't usable. */
        BAD_KEY,
    }

    const val INSTALLED_MARK = "consolu: key installed"
    const val PRESENT_MARK = "consolu: key already installed"

    /** How long a new tab may take to connect (a password prompt waits for the user). */
    const val CONNECT_WAIT_MS = 180_000L
    const val EXEC_TIMEOUT_MS = 20_000L

    /** The command for [k], or null when its public line can't be parsed. */
    fun command(k: KeyEntry): String? = try { SshKeys.installCommand(k.publicKeyOpenSsh.trim()) } catch (_: Exception) { null }

    /** Reads the outcome of the install command (pure; KeyInstallTest). */
    fun parse(out: ExecOutput?, fail: ConnectFailure?): Outcome {
        if (out == null) return Outcome.Failed(Reason.LOST, fail?.message.orEmpty())
        val so = out.stdoutText()
        val se = out.stderrText().trim()
        return when {
            so.contains(PRESENT_MARK) -> Outcome.AlreadyThere
            so.contains(INSTALLED_MARK) && out.exitCode == 0 -> Outcome.Added
            out.timedOut -> Outcome.Failed(Reason.TIMEOUT)
            out.exitCode == 127 || NO_SHELL.containsMatchIn(se) -> Outcome.Failed(Reason.NO_SHELL, firstLine(se))
            else -> Outcome.Failed(Reason.WRITE_FAILED, firstLine(se))
        }
    }

    private val NO_SHELL = Regex("is not recognized as an internal or external command|sh: (command )?not found|No such file or directory.*\\bsh\\b", RegexOption.IGNORE_CASE)

    private fun firstLine(s: String) = s.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().take(200)

    /**
     * The host's connected tab, if any. A duplicated tab (private copy of the host) counts too: it's the same server and
     * the same sign-in.
     */
    fun connectedTab(engine: SessionEngine, hostId: String): Tab? =
        engine.tabObjects.firstOrNull { it.hostId == hostId && it.state == TabState.CONNECTED && it.sessionId != null }

    /**
     * Installs [key] on [host]. Uses its connected tab, else opens one (the user sees the usual connect card and
     * prompts). [done] runs once, on the notifier (UI) thread.
     */
    fun install(engine: SessionEngine, host: Host, key: KeyEntry, done: (Outcome) -> Unit) {
        val cmd = command(key) ?: run { engine.notifier.post(Runnable { done(Outcome.Failed(Reason.BAD_KEY)) }); return }
        val open = connectedTab(engine, host.id)
        if (open != null) { run(engine, open, cmd, done); return }
        val tab = engine.openTab(host)
        // wait for the tab to connect (or give up), off the UI thread; the run itself goes back through the registry
        engine.worker.execute {
            val until = System.currentTimeMillis() + CONNECT_WAIT_MS
            var seenConnecting = false
            while (true) {
                val st = tab.state
                if (st == TabState.CONNECTED && tab.sessionId != null) { engine.notifier.post(Runnable { run(engine, tab, cmd, done) }); return@execute }
                if (st == TabState.CONNECTING) seenConnecting = true
                // FAILED at once (or after connecting) = the sign-in / connect failed; DISCONNECTED only counts once the
                // tab was dialling (a reused tab reads DISCONNECTED for a moment before its reconnect starts)
                val gaveUp = st == TabState.FAILED || (st == TabState.DISCONNECTED && seenConnecting) || System.currentTimeMillis() > until
                if (gaveUp) {
                    val why = tab.info?.failure
                    engine.notifier.post(Runnable { done(Outcome.Failed(Reason.NOT_CONNECTED, why?.name.orEmpty())) })
                    return@execute
                }
                try { Thread.sleep(150) } catch (_: InterruptedException) { return@execute }
            }
        }
    }

    private fun run(engine: SessionEngine, tab: Tab, cmd: String, done: (Outcome) -> Unit) {
        val sid = tab.sessionId ?: run { done(Outcome.Failed(Reason.LOST)); return }
        engine.registry.exec(sid, cmd, EXEC_TIMEOUT_MS) { out, fail ->
            done(if (fail?.reason == FailureCause.CONNECTION_DROPPED && out == null) Outcome.Failed(Reason.LOST, fail.message.orEmpty()) else parse(out, fail))
        }
    }

    /**
     * Once [verifyThenUse] saw [key] sign in: sign in to [host] with it from now on. A saved password the host no longer uses is
     * removed from the vault (as the host editor does when the sign-in method changes). Returns the saved host.
     */
    fun useKeyFor(stores: AppStores, host: Host, key: KeyEntry): Host {
        val cur = stores.hosts.get(host.id) ?: host
        if ((cur.auth as? HostAuth.Key)?.keyId == key.id) return cur
        val saved = stores.hosts.save(cur.copy(auth = HostAuth.Key(key.id)))
        (cur.auth as? HostAuth.Password)?.let { try { stores.vault.delete(it.secretRef) } catch (_: Exception) { } }
        return saved
    }

    /**
     * After a good install with "sign in with this key from now on" ticked: one key-only test login on a throwaway copy
     * of [host] (SessionRegistry.probeKeyLogin: public key only, the password is never sent, nothing is asked, closed at
     * once). A line in authorized_keys doesn't prove the server accepts the key (AuthorizedKeysFile, StrictModes, a key
     * type it refuses…), so only when that login gets in is the host switched ([useKeyFor], which drops the saved
     * password); otherwise nothing changes and the password keeps working. [done] (true = switched) runs once on the
     * notifier thread.
     */
    fun verifyThenUse(engine: SessionEngine, stores: AppStores, host: Host, key: KeyEntry, done: (Boolean) -> Unit) {
        engine.registry.probeKeyLogin(host.id, key.id) { r ->
            val switched = r.verdict == KeyProbe.ACCEPTED && try { useKeyFor(stores, host, key); true } catch (_: Exception) { false }
            done(switched)
        }
    }

    /** Whether the "sign in with this key from now on" box starts ticked: yes unless the host already uses this key. */
    fun offerSwitch(host: Host, key: KeyEntry): Boolean = (host.auth as? HostAuth.Key)?.keyId != key.id
}
