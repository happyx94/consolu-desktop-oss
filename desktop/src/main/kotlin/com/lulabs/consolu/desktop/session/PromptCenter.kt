package com.lulabs.consolu.desktop.session

import androidx.compose.runtime.mutableStateListOf
import com.lulabs.consolu.core.cf.AccessError
import com.lulabs.consolu.core.cf.AccessLogin
import com.lulabs.consolu.core.cf.LoginAttempt
import com.lulabs.consolu.core.model.KnownHost
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.service.FailureCause
import com.lulabs.consolu.service.Prompt
import java.util.concurrent.ConcurrentHashMap

/**
 * Prompts from the connect pipeline (host key, password, keyboard-interactive, Cloudflare Access sign-in), shown one at a
 * time as dialogs by [SessionArea]. Also the changed-host-key Replace (= Android ConnectScreens' changed-key screen).
 */
class PromptCenter internal constructor(private val engine: SessionEngine) {
    val pending = mutableStateListOf<Prompt>()
    /** session id → the fingerprint the user approved on the changed-key screen (auto-accepted on the retry). */
    private val approvedKeys = ConcurrentHashMap<String, String>()
    /** Tests: answer a prompt without UI (return true when answered). */
    @Volatile var auto: ((Prompt) -> Boolean)? = null
    private val book = PromptBook()

    internal fun offer(p: Prompt) {
        if (p.isDone) return
        val trustedNow = book.offered(p, System.currentTimeMillis())
        if (p is Prompt.HostKey) {
            val approved = approvedKeys.remove(p.session.id)
            if (approved != null && approved == p.fingerprint) { p.accept(); return }
            // 1.18.0: the same key was trusted a moment ago (another host behind the same new jump host)
            if (trustedNow) { p.accept(); return }
        }
        if (auto?.invoke(p) == true) return
        if (pending.none { it === p }) pending.add(p)
        // offer() and acceptHostKey() both run on the UI thread, so this can't catch a race today (1.19 review N1); it
        // only keeps the rule in one place should either ever move off that thread
        if (book.trustedNow(p, System.currentTimeMillis())) { (p as Prompt.HostKey).accept(); prune() }
    }

    fun current(): Prompt? = pending.firstOrNull { !it.isDone }

    /** 1.18.0: Trust on a new host key: every other open question about the same key is answered with it. */
    fun acceptHostKey(p: Prompt.HostKey) {
        if (p.isDone) return
        // trust is recorded first, then every open question about the same key is answered
        book.markTrusted(p, System.currentTimeMillis())
        p.accept()
        for (o in book.sameKey(p, pending.toList())) o.accept()
        prune()
    }

    /** 1.18.0: session [sid] asked for a password or answers and has none open now ([SignInQueue]). */
    fun answered(sid: String): Boolean = book.answered(sid, pending.toList())

    /** 1.19.0: session [sid] is gone (ended on its own, not through [cancelFor]). */
    fun forget(sid: String) { book.forget(sid) }

    fun prune() { if (pending.any { it.isDone }) pending.removeAll { it.isDone } }

    fun cancelFor(sessionId: String) {
        for (p in pending.toList()) if (p.session.id == sessionId) { access.remove(p)?.let { a -> try { a.cancel() } catch (_: Exception) { } }; p.cancel() }
        book.forget(sessionId)
        prune()
    }

    fun cancelAll() {
        for (p in pending.toList()) p.cancel()
        for (a in access.values) try { a.cancel() } catch (_: Exception) { }
        access.clear()
        pending.clear()
    }

    // --------------------------------------------------------------------------------------------- Access sign-in
    private val access = ConcurrentHashMap<Prompt, LoginAttempt>()

    sealed class AccessUi {
        object Starting : AccessUi()
        class Waiting(val url: String) : AccessUi()
        class Failed(val message: String) : AccessUi()
    }

    /**
     * Starts cloudflared's browser transfer flow for [p] (core/cf AccessLogin): opens the login URL in the system browser
     * and completes the prompt with the app token when the browser sign-in finishes. [ui] reports progress (EDT).
     */
    fun startAccess(p: Prompt.AccessSignIn, ui: (AccessUi) -> Unit) {
        if (access.containsKey(p)) return
        ui(AccessUi.Starting)
        engine.worker.execute {
            val attempt = try { AccessLogin.begin(p.accessHostname) } catch (e: Exception) {
                engine.notifier.post(Runnable { ui(AccessUi.Failed(accessError(e))) }); return@execute
            }
            if (p.isDone) { attempt.cancel(); return@execute }
            access[p] = attempt
            engine.notifier.post(Runnable { ui(AccessUi.Waiting(attempt.loginUrl)); engine.shell.openBrowser(attempt.loginUrl) })
            try {
                val t = attempt.awaitToken(LOGIN_TIMEOUT_MS)
                val jwt = t.appToken.toCharArray()
                p.complete(jwt)
                jwt.fill('\u0000')
            } catch (e: Exception) {
                if (!p.isDone) engine.notifier.post(Runnable { ui(AccessUi.Failed(accessError(e))) })
            } finally {
                access.remove(p)
            }
        }
    }

    fun cancelAccess(p: Prompt) {
        access.remove(p)?.let { try { it.cancel() } catch (_: Exception) { } }
        p.cancel()
        prune()
    }

    private fun accessError(e: Exception): String = when (e) {
        is AccessError.NotAccessApp -> tr("access.err.notAccess")
        is AccessError.LoginCancelled -> tr("access.err.cancelled")
        is AccessError.LoginFailed -> tr("access.err.failed")
        is AccessError.LoginTimedOut -> tr("access.err.timeout")
        is com.lulabs.consolu.core.net.ConnectError -> tr("access.err.network")
        else -> tr("access.err.failed")
    }

    // ------------------------------------------------------------------------------------------- changed host key
    class ChangedKey(val hostLabel: String, val hopLabel: String?, val keyType: String?, val oldFingerprint: String?, val newFingerprint: String?)

    fun changedKey(tab: Tab): ChangedKey? {
        val s = tab.info ?: return null
        if (s.failure != FailureCause.HOST_KEY_CHANGED) return null
        val subject = subjectOf(tab) ?: return null
        val knownId = s.serverInfo[SI_PRESENTED_ID] ?: KnownHost.idFor(s.host)
        val known = engine.stores.knownHosts.get(knownId) ?: engine.stores.knownHosts.pendingOld(subject, knownId)
        return ChangedKey(s.host.displayName, s.hop?.label, s.serverInfo[SI_PRESENTED_TYPE] ?: known?.keyType, known?.fingerprint, s.serverInfo[SI_PRESENTED_FP])
    }

    /** Trust the new key: forget the old one (pending Replace) and reconnect; the retry's key prompt is auto-accepted. */
    fun replaceKey(tab: Tab) {
        val s = tab.info ?: return
        val sid = tab.sessionId ?: return
        val subject = subjectOf(tab) ?: return
        val st = engine.stores
        val fp = s.serverInfo[SI_PRESENTED_FP]
        st.knownHosts.forgetForReplace(subject, s.serverInfo[SI_PRESENTED_ID] ?: KnownHost.idFor(s.host), fp, st.hosts.all())
        if (fp != null) approvedKeys[sid] = fp
        engine.registry.retry(sid)
    }

    private fun subjectOf(tab: Tab) = tab.info?.let { s -> val h = s.hop?.host ?: s.host; engine.stores.hosts.get(h.id) ?: h }

    companion object {
        const val SI_PRESENTED_FP = "hostkey.presented.fingerprint"
        const val SI_PRESENTED_TYPE = "hostkey.presented.type"
        const val SI_PRESENTED_ID = "hostkey.presented.id"
        const val LOGIN_TIMEOUT_MS = 10 * 60_000L
    }
}
