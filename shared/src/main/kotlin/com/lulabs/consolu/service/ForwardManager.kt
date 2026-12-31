package com.lulabs.consolu.service

import com.lulabs.consolu.core.fwd.ChannelOpener
import com.lulabs.consolu.core.fwd.ConnectionBudget
import com.lulabs.consolu.core.fwd.ForwardAddress
import com.lulabs.consolu.core.fwd.ForwardErrors
import com.lulabs.consolu.core.fwd.ForwardLimits
import com.lulabs.consolu.core.fwd.ForwardState
import com.lulabs.consolu.core.fwd.ForwardStatus
import com.lulabs.consolu.core.fwd.Forwarder
import com.lulabs.consolu.core.fwd.OpenFailed
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.ssh.RawChannelRequest
import com.lulabs.consolu.data.Notifier
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/**
 * Lu Labs (Consolu 0.4 "Power", lane net04): [ForwardControl] over [SessionRegistry] (pure Kotlin, no android.*; the JVM
 * tests drive it with a fake connector). Listens to the registry:
 *  - a session becomes CONNECTED (first connect or after an automatic reconnect): its host's autoStart specs that aren't on
 *    start (unless switched off by hand in this session);
 *  - while a session RECONNECTS its listeners stay bound (D9: the port is never lost to another app); new connections in that
 *    window are closed at once (SOCKS: reply 0x01) and the next ones ride the new connection — open connections ended with
 *    the old one;
 *  - a session ends (closed, FAILED, DISCONNECTED, removed): every forward stops, its lease is released.
 * Several sessions of one saved host (split panes, duplicated tabs) share its autoStart forwards (1.13.0): the first
 * one to connect starts them, the others leave them be (the port is taken anyway), and when that session ends a sibling
 * that is still connected picks them up, unless they were switched off by hand there.
 * A one-off forward (not saved on the host) that failed stays listed as FAILED until it's started again or dismissed
 * with [stop] (1.13.0; before, it vanished and only a notice said why).
 * Channels are opened with [SessionRegistry.openRawNow] (direct-tcpip on the session's current connection; with jump hosts,
 * on the final hop's session). While a forward is on the session holds a [SessionLease] ("forwards").
 */
class ForwardManager(
    private val registry: SessionRegistry,
    /** The saved host (fresh specs); null = use the session's copy. */
    private val hostById: (String) -> Host?,
    private val worker: Executor,
    private val notifier: Notifier,
    /** One line per start / stop / failure: ports, kinds, states and codes only — never a destination name. */
    private val log: (String) -> Unit = {},
    private val bindAddress: InetAddress = ForwardAddress.LOOPBACK_V4,
    private val limits: ForwardLimits = ForwardLimits(),
    openerFor: ((String) -> ChannelOpener)? = null,
    /** One app-wide ceiling shared by every forward this manager starts (review sec-0.4 F-3: 128 live connections). */
    val budget: ConnectionBudget = ConnectionBudget(),
    /** TESTS ONLY: allow bindPort 0 (ephemeral). Production never sets it (review sec-0.4 F-2). */
    private val allowEphemeralPort: Boolean = false,
    /**
     * 1.13.0: the saved host a session's host id belongs to. A split pane or duplicated tab runs on a copy of the host
     * with its own id; the desktop maps that copy back to the host it came from, so its sessions share forwards.
     */
    private val ownerId: (String) -> String = { it },
) : ForwardControl, SessionListener {

    private val openerFor: (String) -> ChannelOpener = openerFor ?: { sid -> registryOpener(sid) }

    private class Entry(var spec: ForwardSpec) {
        var fw: Forwarder? = null
        /** Switched off by hand in this session: autoStart doesn't bring it back on a reconnect. */
        var userStopped = false
        /** Started from the panel while not saved on the host: a failure stays listed (1.13.0). */
        var oneOff = false
        var last: ForwardStatus = ForwardStatus.stopped(spec)
        fun status(): ForwardStatus = fw?.status() ?: last
    }

    private class Sess(val id: String) {
        val entries = LinkedHashMap<String, Entry>()
        /** The saved host this session belongs to (a split pane's copy maps to it through [ownerId]). Under [lock]. */
        var savedHostId: String? = null
        var lease: SessionLease? = null
        var state: SessionState? = null
    }

    private val lock = Any()
    private val sessions = HashMap<String, Sess>()
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()

    private val applyLock = Any()
    private var applying = false
    private var again = false

    // ------------------------------------------------------------------------------------------------ ForwardControl

    override fun list(sessionId: String): List<ForwardStatus> {
        val info = registry.session(sessionId)
        val host = info?.host?.let { hostById(it.id) ?: it }
        synchronized(lock) {
            val s = sessions[sessionId]
            if (info == null && s == null) return emptyList()
            val out = ArrayList<ForwardStatus>()
            val ids = HashSet<String>()
            for (spec in host?.forwards.orEmpty()) {
                if (!ids.add(spec.id)) continue
                out.add(s?.entries?.get(spec.id)?.status() ?: ForwardStatus.stopped(spec))
            }
            s?.entries?.values?.forEach { e ->
                if (e.spec.id in ids) return@forEach
                if (e.fw != null || (e.oneOff && e.last.state == ForwardState.FAILED && !e.userStopped)) out.add(e.status())
            }
            return out
        }
    }

    override fun start(sessionId: String, spec: ForwardSpec, done: (ForwardStatus) -> Unit) {
        val info = registry.session(sessionId)
        if (info == null || info.state != SessionState.CONNECTED) {
            post { done(ForwardStatus.failed(spec, ForwardErrors.SESSION_ENDED, "not connected")) }
            return
        }
        if (spec.validate().isNotEmpty()) {
            post { done(ForwardStatus.failed(spec, ForwardErrors.BAD_SPEC, "invalid forward")) }
            return
        }
        val savedHost = hostById(info.host.id) ?: info.host
        val oneOff = savedHost.forwards.none { it.id == spec.id }
        val s = synchronized(lock) { sessions.getOrPut(sessionId) { Sess(sessionId).also { it.state = SessionState.CONNECTED } } }
        val owner = ownerId(info.host.id)
        synchronized(lock) { if (s.savedHostId == null) s.savedHostId = owner }
        val running = synchronized(lock) {
            val e = s.entries[spec.id]
            val fw = e?.fw
            if (e != null && fw != null && e.spec == spec && (fw.state == ForwardState.LISTENING || fw.state == ForwardState.STARTING)) fw.status()
            else null
        }
        if (running != null) { post { done(running) }; return }
        launch(s, spec, done, oneOff)
    }

    override fun stop(sessionId: String, forwardId: String) {
        val s = synchronized(lock) { sessions[sessionId] } ?: return
        val fw = synchronized(lock) {
            val e = s.entries[forwardId] ?: return
            val wasShown = e.fw == null && !e.userStopped && e.oneOff && e.last.state == ForwardState.FAILED
            e.userStopped = true
            val f = e.fw
            if (f == null) {
                if (wasShown) { s.entries.remove(forwardId); notifyListeners(s.id) } // a dismissed one-off is forgotten
                return
            }
            e.fw = null
            e.last = stoppedFrom(f.status(), null, null)
            f
        }
        log("fwd stop ${tag(s.id, fw.spec)} by=user ${counts(fw)}")
        async { fw.stop() }
        releaseIfIdle(s)
        notifyListeners(s.id)
    }

    override fun addListener(l: (sessionId: String) -> Unit) { listeners.addIfAbsent(l) }
    override fun removeListener(l: (sessionId: String) -> Unit) { listeners.remove(l) }

    /** Forwards LISTENING across all sessions (the ongoing notification's count). */
    fun listeningCount(): Int = synchronized(lock) {
        sessions.values.sumOf { s -> s.entries.values.count { it.fw?.state == ForwardState.LISTENING } }
    }

    /** Forwards LISTENING on [sessionId]. */
    fun listeningCount(sessionId: String): Int = synchronized(lock) {
        sessions[sessionId]?.entries?.values?.count { it.fw?.state == ForwardState.LISTENING } ?: 0
    }

    /**
     * 1.13.0: the other live session of [sessionId]'s saved host that has forward [forwardId] on (a split pane or a second
     * tab of the same host), or null. The panel says the forward is on there instead of showing it as off.
     */
    fun holder(sessionId: String, forwardId: String): String? = synchronized(lock) {
        val s = sessions[sessionId] ?: return null
        holderOf(s, forwardId)?.id
    }

    /** Stops everything (process teardown / tests). */
    fun stopAll() {
        val all = synchronized(lock) { sessions.values.toList() }
        for (s in all) end(s)
    }

    // ------------------------------------------------------------------------------------------------ registry events

    /** Reads the registry NOW (a late snapshot can't undo a newer state); re-entrant calls fold into one more pass. */
    override fun onSessionsChanged(sessions: List<SessionInfo>) {
        synchronized(applyLock) {
            if (applying) { again = true; return }
            applying = true
            try {
                do {
                    again = false
                    apply(registry.sessions())
                } while (again)
            } finally {
                applying = false
            }
        }
    }

    private fun apply(now: List<SessionInfo>) {
        val seen = HashSet<String>()
        for (info in now) {
            seen.add(info.id)
            val s = synchronized(lock) { sessions[info.id] }
            if (!info.isLive) {
                if (s != null) end(s)
                continue
            }
            if (info.state == SessionState.CONNECTED) {
                val prev = s?.state
                val ss = s ?: synchronized(lock) { sessions.getOrPut(info.id) { Sess(info.id) } }
                ss.state = SessionState.CONNECTED
                if (prev != SessionState.CONNECTED) onConnected(ss, info)
            } else if (s != null) {
                s.state = info.state // CONNECTING / RECONNECTING: listeners stay (D9)
            }
        }
        val gone = synchronized(lock) { sessions.values.filter { it.id !in seen } }
        for (s in gone) end(s)
    }

    /** First connect / back after a reconnect: the host's autoStart specs that aren't on (running ones simply stay on, D9). */
    private fun onConnected(s: Sess, info: SessionInfo) {
        val host = hostById(info.host.id) ?: info.host
        val owner = ownerId(info.host.id)
        synchronized(lock) { s.savedHostId = owner }
        autoStart(s, host)
    }

    /**
     * [host]'s autoStart specs that aren't on in [s] nor in another live session of the same saved host (1.13.0: a split
     * pane no longer tries to bind the port its sibling already holds), minus ones switched off by hand in [s].
     */
    private fun autoStart(s: Sess, host: Host) {
        val toStart = ArrayList<ForwardSpec>()
        var shared = 0
        synchronized(lock) {
            for (spec in host.forwards) {
                if (!spec.autoStart) continue
                val e = s.entries[spec.id]
                if (e?.fw.isOn() || e?.userStopped == true) continue
                if (holderOf(s, spec.id) != null) { shared++; continue }
                toStart.add(spec)
            }
        }
        if (toStart.isNotEmpty() || shared > 0) log("fwd autostart sid=${s.id} n=${toStart.size} shared=$shared")
        for (spec in toStart) launch(s, spec, null)
    }

    /** A forwarder still held in an entry is on or starting (a failed or stopped one is taken out of its entry). */
    private fun Forwarder?.isOn() = this != null && state != ForwardState.FAILED

    /** Under [lock]: another live session of [s]'s saved host that has forward [forwardId] on (or starting). */
    private fun holderOf(s: Sess, forwardId: String): Sess? {
        val owner = s.savedHostId ?: return null
        return sessions.values.firstOrNull { o -> o !== s && o.savedHostId == owner && o.entries[forwardId]?.fw.isOn() }
    }

    /**
     * [ended] (a session of a saved host) is gone: for each autoStart forward it held, the first connected sibling that
     * didn't switch that forward off by hand picks it up.
     */
    private fun handOver(ended: Sess, held: Set<String>) {
        val owner = ended.savedHostId ?: return
        if (held.isEmpty()) return
        val host = hostById(owner) ?: return
        val byHeir = LinkedHashMap<Sess, MutableList<ForwardSpec>>()
        synchronized(lock) {
            for (spec in host.forwards) {
                if (spec.id !in held || !spec.autoStart) continue
                val sibs = sessions.values.filter { it.savedHostId == owner && it.state == SessionState.CONNECTED }
                if (sibs.any { it.entries[spec.id]?.fw.isOn() }) continue
                val heir = sibs.firstOrNull { it.entries[spec.id]?.userStopped != true } ?: continue
                byHeir.getOrPut(heir) { ArrayList() }.add(spec)
            }
        }
        for ((heir, specs) in byHeir) {
            log("fwd handover sid=${ended.id} to=${heir.id} n=${specs.size}")
            for (spec in specs) takeOver(heir, spec, HANDOVER_TRIES)
        }
        // the other tabs of the host stop saying "on in another tab" straight away
        val sibs = synchronized(lock) { sessions.values.filter { it.savedHostId == owner }.map { it.id } }
        for (id in sibs) notifyListeners(id)
    }

    /**
     * [heir] starts [spec] after its holder ended. The old listener was just closed; should the port still read as taken
     * (the system hasn't let go of it yet), try again shortly, as long as nobody else took it and [heir] still wants it.
     */
    private fun takeOver(heir: Sess, spec: ForwardSpec, triesLeft: Int) {
        launch(heir, spec, { st ->
            if (st.state == ForwardState.FAILED && st.errorCode == ForwardErrors.PORT_IN_USE && triesLeft > 0) {
                val want = synchronized(lock) {
                    sessions[heir.id] === heir && heir.state == SessionState.CONNECTED && holderOf(heir, spec.id) == null &&
                        heir.entries[spec.id]?.let { it.fw == null && !it.userStopped } != false
                }
                if (want) async { Thread.sleep(HANDOVER_RETRY_MS); post { takeOver(heir, spec, triesLeft - 1) } }
            }
        })
    }

    /** The session ended for good: stop all, release the lease, forget it. */
    private fun end(s: Sess) {
        var held: Set<String> = emptySet()
        val fws = synchronized(lock) {
            if (sessions[s.id] !== s) return
            sessions.remove(s.id)
            held = s.entries.filter { (_, e) -> e.spec.autoStart && e.fw.isOn() }.keys.toSet()
            s.entries.values.mapNotNull { e -> e.fw?.also { f -> e.fw = null; e.last = stoppedFrom(f.status(), ForwardErrors.SESSION_ENDED, "session ended") } }
        }
        for (f in fws) log("fwd stop ${tag(s.id, f.spec)} by=session_end ${counts(f)}")
        // one worker job stops them all, then (the ports free again) a sibling session picks up the shared ones
        val ok = async {
            for (f in fws) f.stop(ForwardErrors.SESSION_ENDED, "session ended")
            if (held.isNotEmpty()) post { handOver(s, held) }
        }
        if (!ok) for (f in fws) try { f.stop(ForwardErrors.SESSION_ENDED, "session ended") } catch (_: RuntimeException) {}
        val lease = synchronized(lock) { s.lease.also { s.lease = null } }
        lease?.release()
        if (fws.isNotEmpty()) notifyListeners(s.id)
    }

    // ------------------------------------------------------------------------------------------------ internals

    private fun launch(s: Sess, spec: ForwardSpec, done: ((ForwardStatus) -> Unit)?, oneOff: Boolean = false) {
        if (!ensureLease(s)) {
            val st = ForwardStatus.failed(spec, ForwardErrors.SESSION_ENDED, "not connected")
            synchronized(lock) { s.entries.getOrPut(spec.id) { Entry(spec) }.also { it.spec = spec; it.last = st; it.oneOff = oneOff } }
            notifyListeners(s.id)
            if (done != null) post { done(st) }
            return
        }
        val fw = Forwarder(spec, openerFor(s.id), limits, bindAddress, budget, allowEphemeralPort) { f -> onForwarderChange(s, f) }
        var gone = false
        val old = synchronized(lock) {
            // the session ended meanwhile (a hand-over racing its heir's end): never leave a listener on a forgotten session
            if (sessions[s.id] !== s) { gone = true; return@synchronized null }
            val e = s.entries.getOrPut(spec.id) { Entry(spec) }
            val o = e.fw
            e.spec = spec
            e.userStopped = false
            e.oneOff = oneOff
            e.fw = fw
            o
        }
        if (gone) {
            releaseIfIdle(s)
            if (done != null) post { done(ForwardStatus.failed(spec, ForwardErrors.SESSION_ENDED, "not connected")) }
            return
        }
        notifyListeners(s.id)
        val ok = async {
            old?.stop() // closes its listener now, so a restart on the same port can bind
            val st = fw.start()
            log("fwd start ${tag(s.id, spec)} -> ${st.state}${st.errorCode?.let { " $it" } ?: ""}")
            post {
                if (st.state == ForwardState.FAILED) {
                    synchronized(lock) {
                        val e = s.entries[spec.id]
                        if (e != null && e.fw === fw) { e.fw = null; e.last = st }
                    }
                    releaseIfIdle(s)
                }
                done?.invoke(st)
                notifyListeners(s.id)
            }
        }
        if (!ok) {
            val st = ForwardStatus.failed(spec, ForwardErrors.FAILED, "shutting down")
            synchronized(lock) { s.entries[spec.id]?.let { if (it.fw === fw) { it.fw = null; it.last = st } } }
            releaseIfIdle(s)
            if (done != null) post { done(st) }
        }
    }

    /** A forwarder's own change (LISTENING, a failed open, the listener dying): any thread → main. */
    private fun onForwarderChange(s: Sess, f: Forwarder) {
        post {
            if (f.state == ForwardState.FAILED) {
                val dropped = synchronized(lock) {
                    val e = s.entries[f.spec.id]
                    if (e != null && e.fw === f) { e.fw = null; e.last = f.status(); true } else false
                }
                if (dropped) { log("fwd failed ${tag(s.id, f.spec)} ${f.status().errorCode}"); releaseIfIdle(s) }
            }
            notifyListeners(s.id)
        }
    }

    private fun ensureLease(s: Sess): Boolean {
        val have = synchronized(lock) { s.lease?.takeIf { it.isActive } }
        if (have != null) return true
        val l = registry.acquireLease(s.id, "forwards") ?: return false
        val extra = synchronized(lock) {
            if (s.lease?.isActive == true) l else { s.lease = l; null }
        }
        extra?.release() // a concurrent start got one first
        return true
    }

    private fun releaseIfIdle(s: Sess) {
        val l = synchronized(lock) {
            if (s.entries.values.any { it.fw != null }) null else s.lease.also { s.lease = null }
        }
        l?.release()
    }

    private fun stoppedFrom(st: ForwardStatus, code: String?, err: String?) =
        ForwardStatus(st.spec, ForwardState.STOPPED, 0, st.totalConnections, st.bytesUp, st.bytesDown, code, err)

    private fun notifyListeners(sessionId: String) {
        post { for (l in listeners) try { l(sessionId) } catch (_: RuntimeException) {} }
    }

    private fun post(r: () -> Unit) = notifier.post(Runnable { r() })

    /** false = the worker refused (shutting down). */
    private companion object {
        /** A hand-over retries a port that still reads as taken this many times, this far apart (about 2 s in all). */
        const val HANDOVER_TRIES = 10
        const val HANDOVER_RETRY_MS = 200L
    }

    private fun async(r: () -> Unit): Boolean = try {
        worker.execute { r() }
        true
    } catch (_: RejectedExecutionException) {
        false
    }

    private fun tag(sid: String, spec: ForwardSpec) = "sid=$sid kind=${spec.kind.key} port=${spec.bindPort}"

    /** Counts for a stop line: connections served and refused over a limit (per forward 64 / app-wide [budget]). */
    private fun counts(f: Forwarder) = "total=${f.status().totalConnections} rejected=${f.rejectedConnections}"

    private fun registryOpener(sessionId: String) = ChannelOpener { host, port, originPort ->
        try {
            registry.openRawNow(sessionId, RawChannelRequest.DirectTcpip(host, port, "127.0.0.1", originPort))
        } catch (e: ConnectFailure) {
            throw if (e.reason == FailureCause.CONNECTION_DROPPED) OpenFailed(true, null, "not connected", e) else OpenFailed.of(e)
        }
    }
}
