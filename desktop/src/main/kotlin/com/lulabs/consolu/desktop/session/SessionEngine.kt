package com.lulabs.consolu.desktop.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.lulabs.consolu.core.fwd.ConnectionBudget
import com.lulabs.consolu.core.fwd.ForwardAddress
import com.lulabs.consolu.core.fwd.ForwardState
import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.QuickConnect
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.desktop.api.SessionTab
import com.lulabs.consolu.desktop.api.Sessions
import com.lulabs.consolu.desktop.api.SessionsFactory
import com.lulabs.consolu.desktop.api.ShellCallbacks
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.edit.EditorWindows
import com.lulabs.consolu.desktop.net.DesktopRoutes
import com.lulabs.consolu.desktop.sftp.SftpSession
import com.lulabs.consolu.desktop.platform.DesktopNotify
import com.lulabs.consolu.desktop.net.NetReader
import com.lulabs.consolu.desktop.term.AppShortcut
import com.lulabs.consolu.desktop.term.SshTtyConnector
import com.lulabs.consolu.desktop.term.TerminalPrefs
import com.lulabs.consolu.desktop.term.TerminalShortcuts
import com.lulabs.consolu.desktop.term.TerminalView
import com.lulabs.consolu.service.Cancellable
import com.lulabs.consolu.service.ForwardManager
import com.lulabs.consolu.service.HostGoneGuard
import com.lulabs.consolu.service.NetSshConnector
import com.lulabs.consolu.service.NetworkMonitor
import com.lulabs.consolu.service.Prompt
import com.lulabs.consolu.service.PromptHandler
import com.lulabs.consolu.service.Scheduler
import com.lulabs.consolu.service.SessionInfo
import com.lulabs.consolu.service.SessionListener
import com.lulabs.consolu.service.SessionRegistry
import com.lulabs.consolu.service.SessionState
import com.lulabs.consolu.term.TerminalExit
import com.lulabs.consolu.term.TerminalTransport
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities

/**
 * Registers the desktop session engine with the shell. Call once at startup, before `SessionsFactory.create(...)`.
 * Also sets up [TerminalPrefs] (persisted next to the other stores when the shell passes its data dir to
 * [SessionEngine]'s stores).
 */
fun installSessionEngine() {
    SessionsFactory.create = { stores, shell -> SessionEngine(stores, shell) }
}

/** Which side panel a tab shows next to its terminal. */
enum class SidePanel { NONE, FILES, FORWARDS }

/**
 * One tab: a saved (or quick-connect) host and, while connected, its registry session. Disconnect keeps the tab
 * (sessionId = null) so Reconnect can open a fresh session for the same host.
 */
class Tab internal constructor(override val id: String, host: Host, routeId: String?) : SessionTab {
    var host by mutableStateOf(host); internal set
    var routeId by mutableStateOf(routeId); internal set
    var sessionId by mutableStateOf<String?>(null); internal set
    var info by mutableStateOf<SessionInfo?>(null); internal set
    /** Set when the user pressed Disconnect (or the session ended for good and was dropped from the registry). */
    var lastExit by mutableStateOf<TerminalExit?>(null); internal set
    var shellAttached by mutableStateOf(false); internal set
    var panel by mutableStateOf(SidePanel.NONE)
    /**
     * Compose state: the session pane swaps its connect card for the terminal when this is set. A plain field here left
     * the pane on an empty card when the shell opened after the tab already read CONNECTED (a 4K PC, 0.1.5): nothing the
     * pane read changed until something else (opening Files) recomposed it.
     */
    internal var terminal by mutableStateOf<TerminalView?>(null)
    /** SFTP for the current session (opened on first use of the Files panel / editor). */
    internal var sftp: SftpSession? = null
    /** 1.14.0: files open in their Windows programs from a session that ended, watched again by the next one. */
    internal var openCarry: List<SftpSession.OpenedFile> = emptyList()
    @Volatile var connector: SshTtyConnector? = null; internal set
    /** 0.1.15: a bell / notify sequence arrived while you weren't looking at this tab (dot on the tab until viewed). */
    var bellBadge by mutableStateOf(false)
    /** 1.22.0: the text this pane's output is watched for (Tell me when text shows), or null. */
    var watching by mutableStateOf<String?>(null); internal set
    /** 1.23.0: which watch of the pane's [com.lulabs.consolu.desktop.term.TextWatch] [watching] is (review N1). */
    internal var watchId = 0L
    /** 1.25.0: this pane waits for its output to go quiet (Tell me when it goes quiet). */
    var quieting by mutableStateOf(false); internal set
    /** 1.25.0: which wait of the pane's [com.lulabs.consolu.desktop.term.QuietWatch] [quieting] is. */
    internal var quietId = 0L
    /** 0.1.15: files dropped on the terminal, waiting for the Files panel to upload them into its folder. */
    var pendingUpload by mutableStateOf<List<java.io.File>?>(null)
    /** 0.1.18: the folder the shell last reported (OSC 7 / title; may start with ~), for "Follow terminal folder". */
    var shellCwd by mutableStateOf<String?>(null); internal set

    /** An exact report (OSC 7 …) was seen: title guesses are ignored from then on (a nested ssh's title must not move Files). */
    internal var exactCwd = false
    /**
     * The host the tab's first OSC 7 report named (the login shell's own machine); reports naming another are ignored.
     * Not Compose state: the glance reads it when it next redraws (at most one glance later), which is soon enough.
     */
    internal var cwdHost: String? = null
    /** 1.4.0: the folder the first shell of this tab goes to (Duplicate / Split of a pane, a reopened tab); see [StartIn]. */
    internal var startDir: String? = null
    /** 1.4.0: what this tab's new shell still waits to type ([StartIn.Pending]) and the connector it is for. */
    internal var typing: StartIn.Pending? = null
    internal var typingFor: SshTtyConnector? = null
    /** 1.4.0: the folder to go back to, when the shell reported one exactly (null otherwise). */
    internal val exactFolder: String? get() = shellCwd?.takeIf { exactCwd }

    /** The user's own tab name (Rename); null = the host's name. */
    var customTitle by mutableStateOf<String?>(null); internal set
    /** A duplicated tab dials a private copy of the host; this is the saved host it came from (edit / last result). */
    var originHostId: String? = null; internal set
    /** "(2)" etc. for a duplicate that wasn't renamed. */
    internal var dupNo = 0
    /** Reopened at start (TabRestore) and not dialled yet: connects when the tab is first shown. */
    var pending by mutableStateOf(false); internal set
    /** 1.18.0: opened by Connect all and waiting for the sign-in before it ([SignInQueue]); shown as connecting. */
    internal var waitingTurn by mutableStateOf(false)
    /** A quick-connect tab's address ("user@host:port") — its strip offers "Save host" once connected. */
    var quickSpec: String? = null; internal set
    /**
     * 0.1.19: the tab (one chip in the strip) this pane belongs to. A tab that was never split is a group of one whose
     * id is its own; a split adds panes (each its own session) to the group ([SessionEngine.layoutOf]).
     */
    var group: String = id; internal set
    /** 0.1.20: the session dropped and is reconnecting / back on its own: the next shell gets the "reconnected" divider. */
    internal var dropped = false
    /** 1.9.0: the palette asked the Files panel for Go to folder (the panel takes it and clears it). */
    var goToFolder by mutableStateOf(false)
    /** 1.15.0: a path Ctrl+clicked in the terminal, for the Files panel to go to once it's ready (it clears it). */
    var revealPath by mutableStateOf<String?>(null); internal set
    /** 1.9.0: monotonic ms of the last plain Enter this pane's live shell got ([SessionEngine.enterOnPane]). */
    internal var lastEnterAt = Long.MIN_VALUE / 2

    override val title: String get() = customTitle ?: if (dupNo > 0) "${host.displayName} ($dupNo)" else host.displayName
    override val hostId: String? get() = originHostId ?: host.id.takeUnless { it.startsWith(HostGoneGuard.QUICK_PREFIX) }
    override val state: TabState get() {
        if (pending && waitingTurn) return TabState.CONNECTING
        val i = info ?: return if (sessionId == null) TabState.DISCONNECTED else TabState.CONNECTING
        return when (i.state) {
            SessionState.CONNECTING, SessionState.RECONNECTING -> TabState.CONNECTING
            SessionState.CONNECTED -> if (i.shellEnded) TabState.DISCONNECTED else TabState.CONNECTED
            SessionState.DISCONNECTED -> TabState.DISCONNECTED
            SessionState.FAILED -> TabState.FAILED
        }
    }
}

/** A command that ran this long (OSC 133 marks) notifies when it ends while you're elsewhere. */
internal const val LONG_COMMAND_MS = 10_000L

class SessionEngine(
    val stores: AppStores,
    val shell: ShellCallbacks,
    /** false = headless (tests): no JediTerm views; [onShell] gets each new shell connector instead. */
    private val withUi: Boolean = true,
) : Sessions {
    private val threadNo = AtomicInteger()
    private val threads = ThreadFactory { r -> Thread(r, "consolu-session-" + threadNo.incrementAndGet()).apply { isDaemon = true } }
    val worker = Executors.newCachedThreadPool(threads)
    private val timers: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(threads)
    /** The adapter watch has its own thread: a slow netsh / adapter read must never delay the registry's timers. */
    private val netWatch: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "consolu-netwatch").apply { isDaemon = true } }
    val notifier = Notifier { r -> if (SwingUtilities.isEventDispatchThread()) r.run() else SwingUtilities.invokeLater(r) }

    /** Connection event lines (ids, reasons, numbers only: never a hostname / user / secret). Tests may hook it. */
    @Volatile var eventLog: (String) -> Unit = {}
    private val routes = DesktopRoutes(stores) { eventLog(it) }

    val registry: SessionRegistry = SessionRegistry(
        connector = { NetSshConnector },
        hosts = stores.hosts, keys = stores.keys, knownHosts = stores.knownHosts, settings = stores.settings,
        cf = stores.cfIdentities, vault = stores.vault, notifier = notifier, worker = worker,
        scheduler = object : Scheduler {
            override fun schedule(delayMs: Long, r: Runnable): Cancellable {
                val f = timers.schedule(r, delayMs, TimeUnit.MILLISECONDS)
                return Cancellable { f.cancel(false) }
            }
        },
        network = object : NetworkMonitor {
            override fun isOnline() = NetReader.isOnline()
            override fun describe(): String? = NetReader.describe()
        },
        eventLog = { eventLog(it) },
        // 0.1.20: the reconnect window, drop ages and quiet windows run on the monotonic clock (an NTP step or a long
        // sleep can't stretch or shrink them)
        elapsed = { System.nanoTime() / 1_000_000 },
    ).also {
        it.routeResolver = routes.resolver; it.reconnectWindowMs = Reconnect.WINDOW_MS
        it.reconnectJitter = Reconnect.JITTER; it.wakeStaggerMs = Reconnect.WAKE_STAGGER_MS
    }

    /** 0.1.20: sleep / resume seen as a wall-clock jump ([SleepDetector], ticked on the adapter-watch thread). */
    private val sleepDetector = SleepDetector()

    val forwards = ForwardManager(
        registry = registry,
        hostById = { id -> try { stores.hosts.get(id) ?: savedHostOfCopy(id) } catch (_: Exception) { null } },
        // 1.13.0: a split pane or duplicated tab (a copy of the host) shares the saved host's forwards
        ownerId = { id -> tabList.toList().firstOrNull { it.host.id == id }?.originHostId ?: id },
        worker = worker, notifier = notifier, log = { eventLog(it) },
        bindAddress = ForwardAddress.LOOPBACK_V4,
        budget = ConnectionBudget(ConnectionBudget.DEFAULT_MAX),
    )

    val prompts = PromptCenter(this)
    /** Headless hook: a new shell for a tab (first connect + every reconnect). */
    @Volatile var onShell: ((Tab, SshTtyConnector) -> Unit)? = null

    private val tabList = mutableStateListOf<Tab>()

    /**
     * 1.12.0: a split / duplicated pane runs on a copy of its host (own id). The forwards it lists are the saved host's,
     * so one saved after the split (or one that failed to start) shows there too, as it does in the first pane.
     */
    private fun savedHostOfCopy(copyId: String): Host? {
        val origin = tabList.toList().firstOrNull { it.host.id == copyId }?.originHostId ?: return null
        return stores.hosts.get(origin)?.copy(id = copyId)
    }
    override val tabs: List<SessionTab> get() = tabList
    val tabObjects: List<Tab> get() = tabList
    override var activeId by mutableStateOf<String?>(null); private set
    /** Theme of the shell (Area sets it from the shell's ConsoluTheme tokens). */
    internal var dark by mutableStateOf(true)
    val editors = EditorWindows(this)
    private val tabNo = AtomicInteger()
    private var netKey: String? = null

    init {
        TerminalPrefs.init(stores.dir)
        com.lulabs.consolu.desktop.term.Keymap.init(stores.dir)
        com.lulabs.consolu.desktop.sftp.FilesPrefs.init(stores.dir)
        DisconnectConfirm.init(stores.dir)
        // 1.14.0: Open in default app's temp copies left by earlier runs (old enough, and not held open by a program)
        Thread({ try { com.lulabs.consolu.desktop.sftp.OpenInApp.sweep() } catch (_: Exception) { } }, "consolu-open-sweep").apply { isDaemon = true }.start()
        registry.promptHandler = PromptHandler { p -> prompts.offer(p) }
        registry.addListener(object : SessionListener {
            override fun onSessionsChanged(sessions: List<SessionInfo>) = sync(sessions)
            override fun onShellReady(sessionId: String, transport: TerminalTransport) = shellReady(sessionId, transport)
            override fun onShellReopenFailed(sessionId: String) { shell.notify(tr("session.reopenFailed")) }
        })
        registry.addListener(forwards)
        TerminalShortcuts.fallback = { s ->
            when (s) {
                AppShortcut.NEXT_TAB -> next()
                AppShortcut.PREV_TAB -> previous()
                AppShortcut.CLOSE_TAB -> activeId?.let { requestClose(listOf(it)) }
                AppShortcut.FILES -> toggleFiles()
                AppShortcut.FORWARDS -> toggleForwards()
                AppShortcut.DISCONNECT -> activeId?.let { requestDisconnect(it) }
                AppShortcut.FIND -> showFind()
                AppShortcut.DUPLICATE -> activeId?.let { duplicate(it) }
                AppShortcut.REOPEN_CLOSED -> reopenClosed()
                else -> paneAction(s)
            }
        }
        // Windows has no network callback here: watch the adapters every 4 s (cheap: NetworkInterface only; netsh is
        // read only when a Wi-Fi adapter is up and at most every 15 s).
        netWatch.scheduleWithFixedDelay({ watchNetwork() }, 4, 4, TimeUnit.SECONDS)
        netWatch.scheduleWithFixedDelay({ watchSleep() }, sleepDetector.tickMs, sleepDetector.tickMs, TimeUnit.MILLISECONDS)
    }

    private fun watchSleep() {
        try { sleepDetector.tick()?.let { away -> onSystemResumed(away) } } catch (_: Throwable) { }
    }

    /**
     * 0.1.20: the PC was asleep (or the app frozen) for [awayMs]: every connected session gets one keepalive probe now
     * (a dead link is found in one round trip, not after the keepalive timeout), reconnecting ones try at once.
     */
    fun onSystemResumed(awayMs: Long) {
        eventLog("- resume away=${awayMs}ms")
        registry.onResumed("sleep", awayMs)
    }

    private fun watchNetwork() {
        try {
            val s = NetReader.read()
            val key = s.networkHandle.toString() + s.transports + s.ipv4 + s.wifi.keyWord
            val old = netKey
            netKey = key
            if (old == null || old == key) return
            routes.onNetworkChanged()
            if (s.transports.isEmpty()) registry.onNetworkLost() else registry.onNetworkAvailable()
        } catch (_: Throwable) { }
    }

    // ---------------------------------------------------------------------------------------------- registry → tabs
    private fun sync(sessions: List<SessionInfo>) {
        val byId = sessions.associateBy { it.id }
        for (t in tabList) {
            val sid = t.sessionId ?: continue
            val i = byId[sid]
            // a snapshot posted before this session opened is stale, not a close: ask the registry
            if (i == null && registry.session(sid) != null) continue
            if (i == null) { // closed by the registry (shell ended with no lease, host deleted…)
                t.sessionId = null
                t.info = t.info?.copy(state = SessionState.DISCONNECTED)
                prompts.forget(sid) // 1.19.0: a session that ended on its own leaves nothing behind in the prompt book
                ServerGlance.forget(sid)
                dropFiles(t, carry = true)
            } else {
                if (i.state == SessionState.RECONNECTING) { t.dropped = true; ServerGlance.reconnecting(sid) }
                t.info = i
                // 1.14.0: files opened in apps from the tab's last session: watched (and unsent saves sent) once it's back
                if (i.state == SessionState.CONNECTED && (t.openCarry.isNotEmpty() ||
                        t.sftp?.let { it.phase == SftpSession.Phase.CLOSED && it.openedFiles().isNotEmpty() } == true)) files(t)
            }
        }
    }

    private val delayedShells = HashSet<String>()
    private fun shellReady(sessionId: String, transport: TerminalTransport) {
        // test hook (first-draw harness): open the shell late, after the tab already shows CONNECTED, the order a slow
        // PC / Access route produces
        val delay = Integer.getInteger("consolu.test.shellDelayMs", 0)
        if (delay > 0 && !delayedShells.remove(sessionId)) {
            delayedShells.add(sessionId)
            javax.swing.Timer(delay) { shellReady(sessionId, transport) }.apply { isRepeats = false; start() }
            return
        }
        delayedShells.remove(sessionId)
        val tab = tabList.firstOrNull { it.sessionId == sessionId } ?: run { transport.close(); return }
        val c = SshTtyConnector(transport, tab.title, onRemoteCopy = { text -> remoteCopy(tab, text) }) { exit -> notifier.post(Runnable {
            if (tab.connector?.exit !== exit) return@Runnable
            tab.lastExit = exit
            // 0.1.19: the shell of one pane of a split tab ended (exit, Ctrl+D): the pane closes, the others stay
            if (exit.kind == TerminalExit.Kind.EXITED && isSplit(tab)) closeTabs(listOf(tab.id))
        }) }
        tab.connector = c
        tab.lastExit = null
        tab.shellAttached = true
        // 1.4.0: back to the folder (Duplicate / Split / reopened / reconnected), then the host's Run on connect line
        tab.typing = StartIn.pending(tab.startDir ?: tab.exactFolder, tab.host.startupCommand,
            tmux = tab.host.effectiveTmux(stores.settings.get()), sameFolder = TerminalPrefs.get().values.sameFolder,
            now = System.currentTimeMillis())
        tab.typingFor = c
        tab.startDir = null
        // 0.1.20 (c20b review B1/B2): a session back on its own leaves Type into all tabs; a new one joins "all", said aloud
        if (tab.dropped) Broadcast.leaveOutReconnected(this, tab) else Broadcast.announceJoined(this, tab)
        if (withUi) {
            val view = tab.terminal ?: TerminalView { shell.openBrowser(it) }.also { v ->
                // 1.19.0: a printed web address on the server itself opens through a port forward ([openWebLink])
                v.openPrinted = { url, away -> openWebLink(tab, url, away) }
                tab.terminal = v; v.setDark(dark)
                // right-click paste of several lines with no bracketed paste: ask first (each line would run as it lands)
                v.confirmPaste = { req, go -> shell.present { close -> PasteCard(req, go, close) { v.focus() } } }
                v.onBell = { attention(tab, null) }
                // 0.1.20: Type into all tabs
                v.onUserInput = { text -> Broadcast.onInput(this, tab, text) }
                v.onPasteText = { text -> Broadcast.onPaste(this, tab, text) }
                v.pasteAlsoElsewhere = { Broadcast.pasteAlsoElsewhere(this, tab) }
                v.onShellEvent = { ev -> notifier.post(Runnable { shellEvent(tab, ev) }) }
                // 1.22.0: the text this pane was told to watch for showed up
                v.onWatchHit = { text, id -> notifier.post(Runnable { watchHit(tab, text, id) }) }
                v.onDropFiles = { files -> dropUpload(tab, files) }
                v.confirmFileUpload = { files, go -> shell.present { close -> UploadAskCard(files, { go(); close() }, close) { v.focus() } } }
                v.onLogFailed = { f -> shell.notify(tr("log.write_failed", f.name)) }
                v.dropFolder = { tab.sftp?.cwd?.takeIf { it.isNotEmpty() } ?: "~" }
                // 1.15.0: paths printed in this tab are Ctrl+click links to the Files panel / editor
                v.paths = com.lulabs.consolu.desktop.term.TerminalView.PathTarget(
                    cwd = { tab.shellCwd },
                    hostOk = { h -> com.lulabs.consolu.desktop.term.OscScanner.cwdHostOk(h, tab.cwdHost, tab.host.hostname, v.nested.away() != null) },
                    open = { p, reveal -> openPath(tab, p, reveal) },
                    // 1.16.0: printed inside a nested ssh: say where it is, and offer this machine only on request
                    away = { v.nested.away() },
                    elsewhere = { p, reveal, other -> pathElsewhere(tab, p, reveal, other) })
                // a click into another pane's terminal of the same tab makes that pane the focused one
                v.onFocus = {
                    if (activeId != tab.id && tabById(activeId)?.group == tab.group && tabList.any { it === tab } &&
                        !PaneFocus.keepForNewPane(splitPending(), tab.id, v.pressedWithin(PaneFocus.CLICK_MS))) focusPane(tab.id)
                }
                // a click into a pane that already had the keyboard (the menu handed it back) while a split pane connects:
                // the click wins, and the new pane doesn't take the keyboard when it is up
                v.onPress = { val p = splitPending(); if (p != null && p != tab.id && tabList.any { it === tab }) focusPane(tab.id) }
                v.paneZoom = layouts[tab.group] != null
            }
            if (tab.dropped) view.reconnectNote = Reconnect.divider(java.time.LocalTime.now())
            tab.dropped = false
            view.attach(c)
            if (tab.id == activeId) view.focus()
        }
        if (tab.typing != null && !typingClock.isRunning) typingClock.start()
        onShell?.invoke(tab, c)
    }

    /** 1.4.0: types what a new shell waited for ([StartIn]) into [tab], when it's still that shell. */
    private fun typeNow(tab: Tab, step: StartIn.Step) {
        val c = tab.typingFor
        tab.typing = step.next
        if (step.next == null) tab.typingFor = null
        if (step.type.isNotEmpty() && c != null && tab.connector === c) {
            // 1.6.0: once the shell reports that folder, its old prompt and the cd line leave the screen (PromptMarks)
            step.cdDir?.let { d -> StartIn.cdLine(d)?.let { line -> tab.terminal?.marks?.armTidy(d, line) } }
            // 1.23.0 (review N5): through the view when it's on this shell, so the text watch knows it was typed
            val v = tab.terminal
            if (v != null && v.connector === c) v.type(step.type) else try { c.write(step.type) } catch (_: Exception) { }
        }
    }

    private val typingClock: javax.swing.Timer = javax.swing.Timer(100) {
        val now = System.currentTimeMillis()
        for (t in tabList.toList()) {
            val p = t.typing ?: continue
            val c = t.typingFor
            if (c == null || t.connector !== c) { t.typing = null; t.typingFor = null; continue }
            typeNow(t, StartIn.onTick(p, now, c.lastOutputAt))
        }
        if (tabList.none { it.typing != null }) (it.source as javax.swing.Timer).stop()
    }

    // --------------------------------------------------------------------------------------------------- Sessions
    override fun open(host: Host, routeId: String?) {
        val existing = tabList.firstOrNull { it.host.id == host.id && it.originHostId == null }
        if (existing != null) {
            // another machine now: the folder the old one reported means nothing there
            if (existing.host.hostname != host.hostname) { existing.exactCwd = false; existing.cwdHost = null }
            existing.host = host
            existing.routeId = routeId
            // 1.18.0: one waiting out a long pause before its next try dials now too
            if (dialsOnOpen(existing)) reconnect(existing.id)
            activate(existing.id)
            return
        }
        val tab = newTab(host, routeId)
        connect(tab)
        activate(tab.id)
    }

    /** 1.19.0: one place that makes a new tab for [host], for [open] and for a tab Connect all holds back. */
    private fun newTab(host: Host, routeId: String?): Tab = Tab("tab-" + tabNo.incrementAndGet(), host, routeId).also { tabList.add(it) }

    /** Opening [t]'s host again dials it: no session yet, failed, ended, or waiting out a long pause before its next try. */
    private fun dialsOnOpen(t: Tab): Boolean {
        val waiting = t.info?.let { it.state == SessionState.RECONNECTING && it.nextRetryAtMs != null } == true
        return t.sessionId == null || t.state == TabState.FAILED || t.state == TabState.DISCONNECTED || waiting
    }

    override fun primaryTab(hostId: String): String? = tabList.firstOrNull { it.host.id == hostId && it.originHostId == null }?.id

    // ------------------------------------------------------------------------------------ 1.18.0: Connect all
    private val signIns = SignInQueue()

    /**
     * Opens [hosts] like [open], one after another, except that a host that will ask for a password (or other answers)
     * while an earlier one is still asking gets its tab now but dials only once the one before it got its answers,
     * connected or failed ([SignInQueue]). Servers end a login nobody answers (OpenSSH after 2 minutes by default), so
     * hosts queued behind a question no longer time out while it is open. A waiting tab dials at once when shown.
     */
    fun openAll(hosts: List<Host>) {
        for (h in hosts) {
            // 1.19.0: a jump host on the way that asks counts too
            val asks = SignInQueue.asks(h, { id -> try { stores.hosts.get(id) } catch (_: Exception) { null } }) { ref -> try { stores.vault.contains(ref) } catch (_: Exception) { false } }
            val existing = primaryTab(h.id)?.let { tabById(it) }
            // already waiting its turn from an earlier Connect all: it keeps its place
            if (existing != null && existing.pending && existing.waitingTurn) continue
            // only a host that really dials now asks now: a tab that is signed in (or still connecting) doesn't
            val dials = existing == null || dialsOnOpen(existing)
            if (asks && dials && signIns.busy { id -> pastSignIn(id) }) {
                val tab = existing ?: newTab(h, null)
                if (existing != null) {
                    if (existing.host.hostname != h.hostname) { existing.exactCwd = false; existing.cwdHost = null }
                    existing.host = h
                    existing.routeId = null
                }
                tab.pending = true
                tab.waitingTurn = true
                signIns.hold(tab.id)
                continue
            }
            open(h)
            if (asks && dials) primaryTab(h.id)?.let { signIns.start(it, System.currentTimeMillis()) }
        }
        if (!signIns.idle()) signInClock.start()
    }

    /** The tab [id] is done with its sign-in: connected, ended, gone, or its questions were answered. */
    private fun pastSignIn(id: String): Boolean {
        val t = tabById(id) ?: return true
        if (t.pending) return false
        if (t.state != TabState.CONNECTING) return true
        val sid = t.sessionId ?: return false
        return prompts.answered(sid)
    }

    private val signInClock: javax.swing.Timer = javax.swing.Timer(250) {
        val next = signIns.next(System.currentTimeMillis(), { id -> pastSignIn(id) }, { id -> tabById(id)?.let { it.pending && it.waitingTurn } == true })
        // a tab that had a session before (Connect all again after a failure) retries it; a new one dials
        if (next != null) tabById(next)?.let { t -> t.pending = false; t.waitingTurn = false; if (t.sessionId != null) reconnect(t.id) else connect(t) }
        if (signIns.idle()) (it.source as javax.swing.Timer).stop()
    }

    /** 1.19.0: what the last web link opened through a forward went to (checks): the address on this PC. */
    @Volatile internal var lastWebLink: String? = null
    /** 1.19.0: server ports with a forward being started for a link right now (a second quick Ctrl+click waits for it). */
    private val webStarting = HashMap<String, MutableList<String>>()

    /**
     * 1.19.0: a web address printed in [tab] was Ctrl+clicked (or opened from the menu); any thread. An address on the
     * server itself (`http://localhost:5173/`, `http://127.0.0.1:8888/?token=…`) opens through a port forward to that
     * port: one this tab already has, or a new one-off forward listening on the same port here when it's free (the next
     * free one if not). The browser then opens the address at 127.0.0.1 on this PC (not "localhost", which a browser
     * may try as ::1 first, where another app could be listening). Anything else, or a line printed while the shell was
     * inside another ssh ([away]; that server's localhost isn't this tab's), opens as it is.
     */
    internal fun openWebLink(tab: Tab, url: String, away: String? = null) {
        val W = com.lulabs.consolu.desktop.fwd.LocalWebLink
        val port = W.serverPort(url)
        if (port == null || away != null) { shell.openBrowser(url); return }
        notifier.post(Runnable {
            val sid = tab.sessionId
            if (sid == null || tab.state != TabState.CONNECTED) { shell.notify(tr("weblink.notConnected")); return@Runnable }
            val key = "$sid:$port"
            webStarting[key]?.let { waiting -> waiting.add(url); return@Runnable }
            val now = forwards.list(sid)
            val have = now.firstOrNull { it.spec.kind == ForwardKind.LOCAL && it.state == ForwardState.LISTENING && it.spec.destPort == port && W.isServerItself(it.spec.destHost) }
            // 1.20.0 (1.19 review N3): a saved forward of this host that another pane of it holds listens here too
            val held = have ?: now.firstOrNull { it.spec.kind == ForwardKind.LOCAL && it.state != ForwardState.LISTENING && it.spec.destPort == port &&
                W.isServerItself(it.spec.destHost) && forwards.holder(sid, it.spec.id) != null }
            if (held != null) {
                go(W.onThisPc(url, held.spec.bindPort))
                // review N2: a forward listening on another port here opens at that port: say so
                if (held.spec.bindPort != port) shell.notify(tr("weblink.reused", port, held.spec.bindPort))
                return@Runnable
            }
            val taken = now.filter { it.state == ForwardState.LISTENING || it.state == ForwardState.STARTING }.map { it.spec.bindPort }.toSet()
            webStarting[key] = ArrayList()
            worker.execute {
                val bind = W.pickBind(port, taken) { p -> W.freeHere(p) }
                notifier.post(Runnable {
                    if (bind == null) { webStarting.remove(key); shell.notify(tr("weblink.noPort", port)); return@Runnable }
                    val spec = ForwardSpec(id = "fwd-web-" + port + "-" + java.util.UUID.randomUUID().toString().take(6), kind = ForwardKind.LOCAL,
                        bindPort = bind, destHost = W.destHost(url), destPort = port, label = tr("weblink.label", port))
                    forwards.start(sid, spec) { r ->
                        val also = webStarting.remove(key).orEmpty()
                        if (r.state == ForwardState.LISTENING) {
                            go(W.onThisPc(url, bind))
                            for (u in also) if (u != url) go(W.onThisPc(u, bind))
                            shell.notify(when {
                                bind == port -> tr("weblink.forwarded", port)
                                port < ForwardSpec.MIN_BIND_PORT -> tr("weblink.forwardedLow", port, bind)
                                else -> tr("weblink.forwardedOther", port, bind)
                            })
                        } else shell.notify(com.lulabs.consolu.desktop.fwd.forwardStateText(r))
                    }
                })
            }
        })
    }

    /** Opens [url] in the browser off the UI thread (it can take seconds). */
    private fun go(url: String) { lastWebLink = url; worker.execute { shell.openBrowser(url) } }

    /** Opens [host] and returns its tab (tests / panels). */
    fun openTab(host: Host, routeId: String? = null): Tab { open(host, routeId); return tabList.first { it.host.id == host.id } }

    override fun openQuick(spec: String) {
        when (val r = QuickConnect.parse(spec)) {
            is QuickConnect.Result.Err -> shell.notify(r.error.message(I18n.lang == I18n.Lang.ZH_TW))
            is QuickConnect.Result.Ok -> {
                val t = r.target
                val saved = stores.hosts.findSame(t.username, t.hostname, t.port)
                if (saved != null) { open(saved); return }
                // 0.1.15: no user typed = this PC's user (like ssh); sign-in = id_ed25519 if saved, else Ask (agent first)
                val user = t.username?.takeIf { it.isNotBlank() } ?: com.lulabs.consolu.desktop.ssh.QuickDefaults.osUser()
                if (user.isBlank()) { shell.notify(tr("quick.needUser")); return }
                val sameUser = if (t.username.isNullOrBlank()) stores.hosts.findSame(user, t.hostname, t.port) else null
                if (sameUser != null) { open(sameUser); return }
                val tu = t.copy(username = user)
                val host = com.lulabs.consolu.desktop.ssh.QuickDefaults.host(tu, HostGoneGuard.QUICK_PREFIX + tu.toString(), System.currentTimeMillis(), stores.keys)
                HostGoneGuard.markQuick(host.id)
                open(host)
                tabList.firstOrNull { it.host.id == host.id }?.quickSpec = tu.toString()
            }
        }
    }

    private fun connect(tab: Tab) {
        tab.lastExit = null
        tab.shellAttached = false
        val info = if (tab.routeId != null) registry.openVia(tab.host, tab.routeId) else registry.open(tab.host)
        tab.sessionId = info.id
        tab.info = info
    }

    override fun activate(id: String) {
        if (tabList.none { it.id == id }) return
        movePanel(activeId, id)
        activeId = id
        tabById(id)?.let { lastPane[it.group] = id }
        dialPending(id)
        if (notifyTab == id) { notifyTab = null; DesktopNotify.clear() }
        if (shell.sessionsOnScreen() && windowFocused()) tabList.firstOrNull { it.id == id }?.let { seen(it) }
        tabList.firstOrNull { it.id == id }?.terminal?.focus()
    }

    /** Makes [id] the active tab without moving the keyboard to its terminal (the tab's rename field takes it). */
    fun select(id: String) {
        if (tabList.none { it.id == id }) return
        movePanel(activeId, id)
        activeId = id
        tabById(id)?.let { lastPane[it.group] = id }
        dialPending(id)
    }

    /** A pane of the shown tab got the keyboard (a click into its terminal): it becomes the focused pane, focus stays. */
    internal fun focusPane(id: String) {
        val tab = tabById(id) ?: return
        if (newPane != null && newPane != id) newPane = null // moved elsewhere on purpose (click, Alt+Arrow): the new pane no longer takes the keyboard
        movePanel(activeId, id)
        activeId = id
        lastPane[tab.group] = id
        dialPending(id)
        if (shell.sessionsOnScreen() && windowFocused()) seen(tab)
    }

    /** Every pane of the tab [id] belongs to is on screen: reopened panes that haven't dialled yet dial now. */
    private fun dialPending(id: String) {
        val tab = tabList.firstOrNull { it.id == id } ?: return
        for (p in tabList.filter { it.group == tab.group }) {
            if (!p.pending) continue
            p.pending = false
            p.waitingTurn = false
            if (p.sessionId != null) reconnect(p.id) else connect(p)
        }
    }

    /**
     * 0.1.20: Files / Port forwards stay with the pane whose session they show (its SFTP connection, its forwards); moving
     * the focus to another pane no longer carries them along (0.1.19 did, so a panel seemed to switch servers or "lose"
     * forwards). Opening Files / Port forwards from another pane moves the tab's one side panel to that pane.
     */
    @Suppress("UNUSED_PARAMETER") private fun movePanel(fromId: String?, toId: String) = Unit

    /** The pane of tab [group] whose side panel is open (one per tab), or null. */
    fun panelOwner(group: String): Tab? = tabList.firstOrNull { it.group == group && it.panel != SidePanel.NONE }

    /** "Pane 2 · lab-box" for a pane of a split tab; the tab's title otherwise. */
    fun paneLabel(tab: Tab): String {
        val tree = layouts[tab.group] ?: return tab.title
        val i = Panes.leaves(tree).indexOf(tab.id)
        return if (i < 0) tab.title else tr("pane.label", i + 1, tab.host.displayName)
    }

    /**
     * Reopens the tabs of the last run (Settings → Reopen tabs on start): hosts deleted meanwhile are skipped, only the
     * active tab dials now, the others when they're first shown. Returns how many tabs came back.
     */
    fun restore(state: TabRestore.State, append: Boolean = false): Int {
        if (!state.enabled || state.tabs.isEmpty() || (tabList.isNotEmpty() && !append)) return 0
        val before = tabList.size
        var activeTab: Tab? = null
        // 0.1.19: split tabs come back split; [groupStart] = the entry index that opened the current group
        var groupStart = -1
        var groupId: String? = null
        val members = LinkedHashMap<Int, Tab>() // entry index → its pane
        val layoutsByStart = HashMap<Int, String>()
        state.tabs.forEachIndexed { i, e ->
            if (!e.joinPrev) { groupStart = i; groupId = null; e.split?.let { layoutsByStart[i] = it } }
            val host = try { stores.hosts.get(e.hostId) } catch (_: Exception) { null } ?: return@forEachIndexed
            val route = e.routeId?.takeIf { r -> host.routes.any { it.id == r } }
            val first = tabList.none { (it.originHostId ?: it.host.id) == host.id }
            val tab = if (first) Tab("tab-" + tabNo.incrementAndGet(), host, route) else {
                val copyId = HostGoneGuard.duplicateId(tabNo.get().toLong(), host.id)
                HostGoneGuard.markQuick(copyId)
                Tab("tab-" + tabNo.incrementAndGet(), host.copy(id = copyId, keyIdentity = com.lulabs.consolu.core.model.KnownHost.idFor(host)), route).also {
                    it.originHostId = host.id
                    it.dupNo = tabList.count { t -> (t.originHostId ?: t.host.id) == host.id } + 1
                }
            }
            tab.customTitle = e.title?.trim()?.take(60)?.ifEmpty { null }
            tab.startDir = e.dir
            tab.pending = true
            if (e.joinPrev && groupId != null) { tab.group = groupId!!; tab.dupNo = 0 } else groupId = tab.id
            members[i] = tab
            tabList.add(tab)
            if (i == state.active) activeTab = tab
        }
        if (tabList.size == before) return 0
        for ((start, text) in layoutsByStart) {
            val first = members[start] ?: members.entries.firstOrNull { it.key > start && state.tabs.getOrNull(it.key)?.joinPrev == true }?.value ?: continue
            val tree = Panes.decode(text) ?: continue
            val ids = tabList.filter { it.group == first.group }
            val byIndex = members.filter { it.value.group == first.group }.mapKeys { (it.key - start).toString() }.mapValues { it.value.id }
            // a repeated pane id or more than MAX_PANES (damaged / hand-edited file): first ones kept
            val mapped = Panes.retain(Panes.mapIds(tree) { byIndex[it] ?: "" }, ids.map { it.id }.toSet())?.let { Panes.dedupe(it) } ?: continue
            if (mapped is PaneNode.Split) {
                // panes the file didn't place: split off the last one, so nobody is lost; past the cap they become tabs
                var t: PaneNode = mapped
                for (p in ids) if (!Panes.contains(t, p.id)) {
                    if (Panes.leaves(t).size < Panes.MAX_PANES) t = Panes.split(t, Panes.leaves(t).last(), p.id, SplitDir.RIGHT)
                    else p.group = p.id
                }
                layouts[first.group] = t
            }
        }
        // a group whose layout didn't come back: its panes become tabs of their own
        for (t in tabList.subList(before, tabList.size)) if (t.group != t.id && layouts[t.group] == null) t.group = t.id
        activate((activeTab ?: tabList[before]).id)
        return tabList.size - before
    }

    // ------------------------------------------------------------------------------------- 1.2.0 reopen closed tabs
    /** Tabs the user closed (newest last), each as [TabRestore] would save it: host, route, name, split layout. */
    val closedTabs = androidx.compose.runtime.mutableStateListOf<TabRestore.State>()

    /** Remembers the whole tabs among [ids] (all their panes closing) before they close; saved hosts only. */
    private fun rememberClosed(ids: List<String>) {
        val set = ids.toSet()
        val groups = tabList.filter { it.id in set }.map { it.group }.distinct().filter { g -> panesOf(g).all { it.id in set } }
        for (g in groups) {
            val st = TabRestore.capture(this, true, onlyGroup = g)
            if (st.tabs.isEmpty()) continue
            closedTabs.add(st.copy(active = 0))
            while (closedTabs.size > MAX_CLOSED) closedTabs.removeAt(0)
        }
    }

    /** Opens the tab closed last again (a new session; splits come back split). False when there is nothing to reopen. */
    fun reopenClosed(): Boolean {
        if (closedTabs.isEmpty()) return false
        val st = closedTabs.removeAt(closedTabs.size - 1)
        if (restore(st, append = true) > 0) return true
        // its host was deleted meanwhile: say so rather than opening an older tab
        shell.notify(tr("reopen.gone"))
        return false
    }

    // ------------------------------------------------------------------------------------------ 1.2.0 reconnect all
    /** Tabs whose session dropped, failed or was disconnected (panes count one by one). */
    fun droppedTabs(): List<Tab> = tabList.filter { !it.pending && (it.state == TabState.FAILED || it.state == TabState.DISCONNECTED) && !originGone(it) }

    /** Reconnects every dropped tab at once (after a long sleep or a network change past the auto-reconnect window). */
    fun reconnectAll(): Int {
        val list = droppedTabs()
        for (t in list) reconnect(t.id)
        val tabs = list.map { it.group }.distinct().size
        if (list.isNotEmpty()) shell.notify(com.lulabs.consolu.desktop.i18n.trn("reco.all_done", tabs))
        return list.size
    }

    /** How many tabs (a split tab counts once) have a dropped session: Reconnect all shows from 2. */
    fun droppedTabCount(): Int = droppedTabs().map { it.group }.distinct().size

    // ------------------------------------------------------------------------------------------ 1.2.0 save output
    /** Tab menu → Save output…: the pane's screen and scrollback as a text file (the native Save dialog first). */
    fun saveOutput(id: String) {
        val tab = tabById(id) ?: return
        if (tab.terminal == null) return
        val name = com.lulabs.consolu.desktop.term.SessionLogs.fileName(tab.title, java.time.LocalDateTime.now()).removeSuffix(".log") + ".txt"
        val f = com.lulabs.consolu.desktop.platform.NativeFileDialog.save(com.lulabs.consolu.desktop.sftp.ownerFrame(), tr("out.dialog"), name) ?: return
        saveOutputTo(id, f)
    }

    /**
     * 1.6.0: the last command's output to the clipboard (tab menu, palette). It needs a shell that marks commands
     * (OSC 133, the Settings → Terminal lines); when the output is no longer in the scrollback, says so.
     */
    fun copyLastOutput(id: String): Boolean {
        val view = tabById(id)?.terminal ?: return false
        val text = view.lastOutputText()
        if (text == null) { shell.notify(tr("out.copy_gone")); return false }
        if (text.isEmpty()) { shell.notify(tr("out.copied_empty")); return false }
        com.lulabs.consolu.desktop.platform.Platform.copyToClipboard(text)
        shell.notify(tr("out.copied"))
        return true
    }

    /** [saveOutput] without the dialog (tests): true once written. */
    fun saveOutputTo(id: String, f: java.io.File): Boolean {
        val view = tabById(id)?.terminal ?: return false
        val text = com.lulabs.consolu.desktop.term.SessionLogs.outputText(view.outputText())
        return try {
            com.lulabs.consolu.data.AtomicFiles.writeText(f, text)
            shell.notify(tr("out.saved", f.name)); true
        } catch (_: Exception) { shell.notify(tr("out.failed", f.name)); false }
    }

    /** Tab waiting for the "Disconnect?" answer (SessionArea shows the dialog). */
    var disconnectAsk by mutableStateOf<String?>(null)

    /** User-initiated disconnect (shortcut, chrome icon, palette): asks first when the session is connected. */
    fun requestDisconnect(id: String) {
        val tab = tabList.firstOrNull { it.id == id } ?: return
        if (!DisconnectConfirm.shouldAsk(tab.state)) { disconnect(id); return }
        if (disconnectAsk != null) return
        disconnectAsk = id
        shell.present { close -> DisconnectCard(this, id, close) }
    }

    /** Tabs waiting for the "Close?" answer. */
    var closeAsk by mutableStateOf<List<String>?>(null)

    /**
     * Tab ×, middle-click, Ctrl+Shift+W, tab menu Close / Close others: closing a tab whose session is connected drops
     * the shell, so it asks first, the same way Disconnect does (and the same "Don't ask again"). Anything not
     * connected closes at once.
     */
    fun requestClose(ids: List<String>) {
        val all = ids.mapNotNull { id -> tabList.firstOrNull { it.id == id } }
        if (all.isEmpty()) return
        // Tabs with unsaved editor changes stay open anyway (closeTabs keeps them): settle those first (editors raised, one
        // notice), so the "Close?" card only names tabs that will really close, and never shows for a tab that stays.
        val plan = CloseSplit.of(all, dirty = { editors.dirty(it).isNotEmpty() }, ask = { DisconnectConfirm.shouldAsk(it.state) })
        if (plan.ask && (closeAsk != null || disconnectAsk != null)) return // a card is already up: nothing happens, as before
        val tabs = plan.closing
        // a Close card is coming: raise the held tabs' editors once it's answered, so an editor window doesn't cover it
        if (plan.held.isNotEmpty() && (tabs.isEmpty() || !plan.ask)) closeTabs(plan.held.map { it.id })
        if (tabs.isEmpty()) return
        if (!plan.ask) { closeTabs(tabs.map { it.id }, remember = true); return }
        if (closeAsk != null || disconnectAsk != null) return
        val list = tabs.map { it.id }
        closeAsk = list
        val held = plan.held.map { it.id }
        var settled = false
        shell.present { done -> CloseTabsCard(this, list) { done(); if (!settled) { settled = true; raiseHeld(held) } } }
    }

    override fun disconnect(id: String) {
        val tab = tabList.firstOrNull { it.id == id } ?: return
        val sid = tab.sessionId ?: return
        tab.sessionId = null
        tab.info = tab.info?.copy(state = SessionState.DISCONNECTED, failure = null, failureMessage = null)
        tab.lastExit = TerminalExit.closedByUser()
        prompts.cancelFor(sid)
        dropFiles(tab, carry = true)
        registry.close(sid)
    }

    override fun reconnect(id: String) {
        val tab = tabList.firstOrNull { it.id == id } ?: return
        tab.pending = false
        tab.waitingTurn = false
        if (originGone(tab)) return // a duplicated tab whose saved host was deleted: nothing to dial (its card says so)
        val sid = tab.sessionId
        val info = sid?.let { registry.session(it) }
        if (sid != null && info != null) registry.retry(sid) else connect(tab)
    }

    override fun close(id: String) { closeTabs(listOf(id), remember = true) }

    /**
     * Closes [ids] together (Close others, the Close card, Erase all data …). A tab with unsaved editor changes stays
     * open and its editors come to the front; ONE notice names how many tabs stayed (one notice per tab replaced each
     * other, so only the last showed). Returns the ids of the tabs that stayed.
     */
    fun closeTabs(ids: List<String>, discardUnsaved: Boolean = false, remember: Boolean = false): List<String> {
        val kept = ArrayList<String>()
        // 1.2.0: a tab the user closed can be reopened (palette → Reopen closed tab); a pane whose shell exited, or Erase all data, can't
        if (remember) rememberClosed(ids.filter { id -> tabById(id)?.let { editors.dirty(it).isEmpty() || discardUnsaved } == true })
        for (id in ids) {
            val tab = tabList.firstOrNull { it.id == id } ?: continue
            // never throw away unsaved editor changes with the tab: show those editors and keep the tab. Only Erase all
            // data passes [discardUnsaved] (its card says so and counts them): then the editors close with the tab.
            val unsaved = editors.dirty(tab)
            if (unsaved.isNotEmpty() && !discardUnsaved) { editors.raise(unsaved); kept += id; continue }
            closeNow(id)
        }
        if (kept.isNotEmpty()) shell.notify(unsavedNotice(kept.size))
        return kept
    }

    /** Tabs kept for unsaved editors once the Close card is answered: raise those editors, one notice; never closes them. */
    private fun raiseHeld(ids: List<String>) {
        val dirty = ids.mapNotNull { tabById(it) }.flatMap { editors.dirty(it) }
        if (dirty.isEmpty()) return
        editors.raise(dirty)
        shell.notify(unsavedNotice(dirty.map { it.tab }.distinct().size))
    }

    private fun closeNow(id: String) {
        val idx = tabList.indexOfFirst { it.id == id }
        if (idx < 0) return
        val tab = tabList[idx]
        val group = tab.group
        val groupIndex = groupIds().indexOf(group)
        // 0.1.19: a pane of a split tab: its neighbour takes the space (and the focus, and Files / Port forwards)
        var heir: String? = null
        layouts[group]?.let { tree ->
            heir = Panes.heir(tree, id)
            when (val rest = Panes.remove(tree, id)) {
                is PaneNode.Split -> layouts[group] = rest
                else -> layouts.remove(group)
            }
            if (zoomed[group] == id || layouts[group] == null) zoomed.remove(group)
            prevPane.remove(group)
            heir?.let { h -> tabById(h)?.let { if (tab.panel != SidePanel.NONE && it.panel == SidePanel.NONE) it.panel = tab.panel } }
        }
        if (lastPane[group] == id) { if (heir != null) lastPane[group] = heir!! else lastPane.remove(group) }
        tab.sessionId?.let { prompts.cancelFor(it); ServerGlance.forget(it); registry.close(it) }
        tab.sessionId = null
        editors.closeFor(tab)
        dropFiles(tab)
        tab.terminal?.dispose()
        tab.terminal = null
        tabList.removeAt(idx)
        // the group's first pane closed: the group keeps its id (its other panes still carry it)
        syncPaneZoom(group)
        if (activeId == id) activeId = heir ?: groupIds().let { gs -> gs.getOrNull(groupIndex.coerceAtMost(gs.size - 1))?.let { shownPane(it)?.id } }
        activeId?.let { a -> tabList.firstOrNull { it.id == a }?.terminal?.focus() }
        // the Close card (or the closed pane's own terminal) going away can take the keyboard back a moment later:
        // hand it to the focused pane again once that settles, unless something else really has it by then
        if (heir != null) focusSoon(heir!!)
    }

    private fun focusSoon(id: String) {
        val t = javax.swing.Timer(200) {
            val owner = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
            val typing = owner is javax.swing.text.JTextComponent || owner is com.jediterm.terminal.ui.TerminalPanel
            if (activeId == id && !typing) {
                val v = tabById(id)?.terminal
                v?.focus()
                // the closed pane's terminal held the keyboard and took the window's focus owner with it (owner = none):
                // a plain requestFocus also brings the focus back to the window
                if (owner == null) try { v?.widget?.terminalPanel?.requestFocus() } catch (_: Throwable) { }
            }
        }
        t.isRepeats = false; t.start()
    }

    // ------------------------------------------------------------------------------------------------ tab strip actions

    /** Set by the tab menu's Rename: that tab's chip opens its rename field (then clears it). */
    var renameRequest by mutableStateOf<String?>(null)

    /** The window's Compose surface (where the right-click / double-click landed): the rename field takes the AWT focus here first. */
    @Volatile var renameFocusHost: java.awt.Component? = null

    /** Moves tab [id] to position [to] (drag to reorder). */
    fun moveTab(id: String, to: Int) {
        val g = tabById(id)?.group ?: return
        val gs = groupIds()
        val from = gs.indexOf(g)
        val dest = to.coerceIn(0, gs.size - 1)
        if (from < 0 || dest == from) return
        if (gs.size == tabList.size) { tabList.add(dest, tabList.removeAt(from)); return }
        // tabs with panes move with all their panes (a pane's tabs stay next to each other in the list)
        val order = gs.toMutableList().apply { add(dest, removeAt(from)) }
        val next = order.flatMap { gg -> tabList.filter { it.group == gg } }
        tabList.clear(); tabList.addAll(next)
    }

    /** Renames tab [id]; blank = back to the host's name. */
    fun renameTab(id: String, name: String) {
        val tab = tabById(id) ?: return
        val n = name.trim().take(60).ifEmpty { null }
        // a split tab has one name: every pane carries it (the chip shows the focused pane's)
        for (p in tabList) if (p.group == tab.group) p.customTitle = n
    }

    /**
     * Opens a second tab on the same host: its own SSH session (the registry keeps one session per host id, so the
     * copy dials a private, never-stored copy of the host whose host key stays bound to the original: Host.keyIdentity,
     * as for multi-route dials). Edit / last result still point at the saved host.
     */
    fun duplicate(id: String): Tab? {
        val src = tabById(id) ?: return null
        val origin = src.originHostId ?: src.host.id
        val n = tabList.count { (it.originHostId ?: it.host.id) == origin } + 1
        val copyId = HostGoneGuard.duplicateId(tabNo.get().toLong(), origin)
        val copy = src.host.copy(id = copyId, keyIdentity = com.lulabs.consolu.core.model.KnownHost.idFor(src.host))
        HostGoneGuard.markQuick(copyId)
        val tab = Tab("tab-" + tabNo.incrementAndGet(), copy, src.routeId)
        tab.originHostId = src.hostId
        tab.dupNo = n
        tab.startDir = src.exactFolder
        // after the whole tab (all its panes)
        tabList.add(tabList.indexOfLast { it.group == src.group } + 1, tab)
        connect(tab)
        activate(tab.id)
        return tab
    }

    // ------------------------------------------------------------------------------------------- 0.1.19 split panes
    /** Layout of each split tab (group id → tree). A group of one pane has none. */
    private val layouts = mutableStateMapOf<String, PaneNode>()
    /** The pane shown full size in a split tab (Ctrl+Shift+Z). */
    private val zoomed = mutableStateMapOf<String, String>()
    /** The pane of each tab that last had the focus (the one the tab shows when you come back). */
    private val lastPane = mutableStateMapOf<String, String>()
    /** 1.12.0: per tab, the last Alt+Arrow move (from → to), so the reverse arrow goes straight back. EDT. */
    private val prevPane = HashMap<String, Pair<String, String>>()

    fun layoutOf(group: String): PaneNode? = layouts[group]
    fun isSplit(tab: Tab): Boolean = layouts[tab.group] != null
    fun zoomedPane(group: String): String? = zoomed[group]
    fun panesOf(group: String): List<Tab> = tabList.filter { it.group == group }
    /** The tabs of the strip, in order (each a group of one or more panes). */
    fun groupIds(): List<String> = tabList.map { it.group }.distinct()
    /** The pane a tab shows in the strip and gets the keyboard when the tab is picked: the focused one, else the last. */
    fun shownPane(group: String): Tab? {
        val a = tabById(activeId)
        if (a != null && a.group == group) return a
        return tabById(lastPane[group])?.takeIf { it.group == group } ?: tabList.firstOrNull { it.group == group }
    }

    /**
     * Splits the pane [id]: a new pane next to it ([SplitDir.RIGHT]) or below it ([SplitDir.DOWN]) with its own session to
     * the same host (route and sign-in of the pane, like Duplicate: a private copy of the host whose host key stays the
     * saved host's). The new pane gets the focus. Null when the tab already has [Panes.MAX_PANES] panes.
     */
    fun split(id: String?, dir: SplitDir): Tab? {
        val src = tabById(id) ?: return null
        val group = src.group
        val tree = layouts[group] ?: PaneNode.Leaf(src.id)
        if (Panes.leaves(tree).size >= Panes.MAX_PANES) { shell.notify(tr("pane.max", Panes.MAX_PANES)); return null }
        if (originGone(src)) { shell.notify(tr("session.dup_gone", src.title)); return null }
        val origin = src.originHostId ?: src.host.id
        val copyId = HostGoneGuard.duplicateId(tabNo.get().toLong(), origin)
        val copy = src.host.copy(id = copyId, keyIdentity = src.host.keyIdentity ?: com.lulabs.consolu.core.model.KnownHost.idFor(src.host))
        HostGoneGuard.markQuick(copyId)
        val tab = Tab("tab-" + tabNo.incrementAndGet(), copy, src.routeId)
        tab.originHostId = src.hostId
        tab.quickSpec = src.quickSpec
        tab.group = group
        tab.customTitle = src.customTitle
        tab.startDir = src.exactFolder
        tabList.add(tabList.indexOfLast { it.group == group } + 1, tab)
        zoomed.remove(group)
        layouts[group] = Panes.split(tree, src.id, tab.id, dir)
        syncPaneZoom(group)
        newPane = tab.id
        connect(tab)
        activate(tab.id)
        return tab
    }

    /** The pane [split] just made while it is still connecting (it takes the keyboard once its shell is up), else null. UI thread. */
    @Volatile private var newPane: String? = null
    private fun splitPending(): String? {
        val t = tabById(newPane) ?: return null.also { newPane = null }
        if (t.shellAttached || t.state == TabState.FAILED || t.state == TabState.DISCONNECTED) { newPane = null; return null }
        return t.id
    }

    /** Moves the keyboard to the pane next to the focused one ([d]); false when the tab isn't split or none is there. */
    fun moveFocus(d: PaneDir): Boolean {
        val tab = tabById(activeId) ?: return false
        val tree = layouts[tab.group] ?: return false
        // only straight back: the pane we're on is the one the last arrow brought us to
        val back = prevPane[tab.group]?.takeIf { it.second == tab.id }?.first
        val n = Panes.neighbor(tree, tab.id, d, prefer = back) ?: return true
        prevPane[tab.group] = tab.id to n
        // 1.12.0: a zoomed tab stays zoomed and the zoom moves along (it used to swallow the key and do nothing)
        if (zoomed[tab.group] != null) zoomed[tab.group] = n
        activate(n)
        return true
    }

    /**
     * 1.12.0: the pane [id] leaves its split tab and becomes a tab of its own, right after it, with its session as it is
     * (nothing reconnects). Its neighbour takes the freed space. Null when the tab isn't split.
     */
    fun movePaneToNewTab(id: String): Tab? {
        val tab = tabById(id) ?: return null
        val group = tab.group
        val tree = layouts[group] ?: return null
        val heir = Panes.heir(tree, id)
        when (val rest = Panes.remove(tree, id)) {
            is PaneNode.Split -> layouts[group] = rest
            else -> layouts.remove(group)
        }
        if (zoomed[group] == id) zoomed.remove(group)
        if (lastPane[group] == id) { if (heir != null) lastPane[group] = heir else lastPane.remove(group) }
        if (newPane == id) newPane = null
        if (layouts[group] == null) zoomed.remove(group)
        prevPane.remove(group)
        tabList.remove(tab)
        // its own title number, as Duplicate gives one, so the two tabs can be told apart
        if (tab.customTitle == null) {
            val origin = tab.originHostId ?: tab.host.id
            tab.dupNo = tabList.filter { (it.originHostId ?: it.host.id) == origin }.map { it.group }.distinct().size + 1
        }
        // a fresh group id: the old one may be this pane's own id, which the panes left behind still carry
        tab.group = "tab-" + tabNo.incrementAndGet()
        tabList.add(tabList.indexOfLast { it.group == group } + 1, tab)
        syncPaneZoom(group); syncPaneZoom(tab.group)
        activate(tab.id)
        return tab
    }

    /** 1.12.0: a double-click on a divider shares its split evenly again. */
    fun evenSplit(group: String, path: List<Boolean>) = setPaneRatio(group, path, 0.5f)

    /** Alt+Shift+Arrow: the focused pane's divider moves [Panes.RESIZE_STEP] that way. */
    fun resizePane(d: PaneDir): Boolean {
        val tab = tabById(activeId) ?: return false
        val tree = layouts[tab.group] ?: return false
        if (zoomed[tab.group] == null) layouts[tab.group] = Panes.resize(tree, tab.id, d)
        return true
    }

    /** A divider dragged to [ratio] of its split ([path] from the root). */
    fun setPaneRatio(group: String, path: List<Boolean>, ratio: Float) {
        val tree = layouts[group] ?: return
        layouts[group] = Panes.setRatio(tree, path, ratio)
    }

    /** The focused pane fills the tab, or the tab's panes come back. False when the tab isn't split. */
    fun toggleZoom(): Boolean {
        val tab = tabById(activeId) ?: return false
        if (layouts[tab.group] == null) return false
        if (zoomed[tab.group] != null) zoomed.remove(tab.group) else zoomed[tab.group] = tab.id
        tab.terminal?.focus()
        return true
    }

    /** Pane keys from the terminal / window: true = done (the key is used up), false = not for us now. */
    fun paneAction(s: AppShortcut): Boolean = when (s) {
        AppShortcut.SPLIT_RIGHT -> split(activeId, SplitDir.RIGHT) != null || activeId != null
        AppShortcut.SPLIT_DOWN -> split(activeId, SplitDir.DOWN) != null || activeId != null
        AppShortcut.FOCUS_LEFT -> moveFocus(PaneDir.LEFT)
        AppShortcut.FOCUS_RIGHT -> moveFocus(PaneDir.RIGHT)
        AppShortcut.FOCUS_UP -> moveFocus(PaneDir.UP)
        AppShortcut.FOCUS_DOWN -> moveFocus(PaneDir.DOWN)
        AppShortcut.RESIZE_LEFT -> resizePane(PaneDir.LEFT)
        AppShortcut.RESIZE_RIGHT -> resizePane(PaneDir.RIGHT)
        AppShortcut.RESIZE_UP -> resizePane(PaneDir.UP)
        AppShortcut.RESIZE_DOWN -> resizePane(PaneDir.DOWN)
        AppShortcut.ZOOM_PANE -> toggleZoom()
        AppShortcut.BROADCAST -> Broadcast.toggle(this)
        AppShortcut.PREV_COMMAND -> tabById(activeId)?.terminal?.jumpCommand(-1) == true
        AppShortcut.NEXT_COMMAND -> tabById(activeId)?.terminal?.jumpCommand(1) == true
        else -> false
    }

    /** The panes of [group] zoom their font on their own while the tab is split. */
    private fun syncPaneZoom(group: String) {
        val split = layouts[group] != null
        for (p in tabList) if (p.group == group) p.terminal?.paneZoom = split
    }

    /**
     * 0.1.19 tab menu → Log to file…: the native Save dialog (start: last folder / Downloads), then everything the pane
     * prints is written to that file as plain text (a file picked again is replaced: the dialog asked) until Stop logging or the pane closes.
     */
    fun startLog(id: String) {
        val tab = tabById(id) ?: return
        if (tab.terminal == null) return
        val f = com.lulabs.consolu.desktop.platform.NativeFileDialog.save(com.lulabs.consolu.desktop.sftp.ownerFrame(), tr("log.dialog"),
            com.lulabs.consolu.desktop.term.SessionLogs.fileName(tab.title, java.time.LocalDateTime.now())) ?: return
        startLogTo(id, f)
    }

    /**
     * [startLog] without the dialog (tests). 0.1.20: the file opens off the UI thread; true = asked (the notice and the
     * recording mark follow once it's open, or a "couldn't" notice), false = no such pane.
     */
    fun startLogTo(id: String, f: java.io.File): Boolean {
        val view = tabById(id)?.terminal ?: return false
        view.startLog(f) { ok -> shell.notify(if (ok) tr("log.started", f.name) else tr("log.failed", f.name)) }
        return true
    }

    fun stopLog(id: String) {
        val view = tabById(id)?.terminal ?: return
        val f = view.logFile ?: return
        view.stopLog()
        shell.notify(tr("log.stopped", f.name))
    }

    /** Tab ×, middle-click, tab menu Close: the whole tab with all its panes. */
    fun requestCloseTab(id: String) {
        val tab = tabById(id) ?: return
        requestClose(panesOf(tab.group).map { it.id })
    }

    /**
     * Saves a change to [tab]'s saved host (port forwards kept on the host…): the stored entry, re-read, so other edits stay.
     * A duplicated tab's change goes to the host it was duplicated from (never a new "quick-dup:…" entry in the hosts list);
     * the tab keeps its own private copy with the change. A quick connect saves its own host (as before). Null = not saved
     * (the duplicated tab's saved host is gone).
     */
    fun saveHostChange(tab: Tab, change: (Host) -> Host): Host? {
        val origin = tab.originHostId
        val base = stores.hosts.get(origin ?: tab.host.id) ?: if (origin != null) return null else tab.host
        val saved = stores.hosts.save(change(base))
        tab.host = if (origin != null) saved.copy(id = tab.host.id, keyIdentity = tab.host.keyIdentity) else saved
        return saved
    }

    /**
     * A duplicated tab whose saved host was deleted (and its Undo is over): it no longer reconnects (the registry refuses
     * it too) and its card says why, with Close tab.
     */
    fun originGone(tab: Tab): Boolean {
        val origin = tab.originHostId ?: return false
        if (HostGoneGuard.isHeld(origin)) return false
        return try { stores.hosts.get(origin) == null } catch (_: Exception) { false }
    }

    /** Closes every tab but [id] (each close keeps its own unsaved-editor guard). */
    fun closeOthers(id: String) { val g = tabById(id)?.group ?: return; closeTabs(tabList.filter { it.group != g }.map { it.id }) }

    /** Ctrl+1…8 = that tab, Ctrl+9 = the last one (browser convention). False when there is no such tab. */
    override fun jumpTo(n: Int): Boolean {
        if (tabList.isEmpty()) return false
        // no tab n: not ours, the key goes on to the remote program (Ctrl+5 with three tabs)
        val gs = groupIds()
        val g = if (n >= 9) gs.last() else gs.getOrNull(n - 1) ?: return false
        activate((shownPane(g) ?: return false).id)
        return true
    }

    /**
     * Error card "Sign in again" (Cloudflare Access, browser sign-in): the cached sign-in for the Access hostname was
     * refused, so drop it first, then reconnect: the next attempt asks for a fresh sign-in instead of resending it.
     */
    fun signInAgain(id: String) {
        val tab = tabById(id) ?: return
        val access = targetOf(this, tab).access
        if (access != null) try { stores.cfIdentities.browserFor(access)?.let { stores.cfIdentities.delete(it.id) } } catch (_: Exception) { }
        reconnect(id)
    }

    /** Error card "Copy details": the raw error on the clipboard for a support message. */
    fun copyDetails(text: String) {
        try { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null) } catch (_: Exception) { }
        shell.notify(tr("uic.copied"))
    }

    /** Error card "Try password": this tab asks for a password on the next attempt (the saved host is unchanged). */
    fun retryWithPassword(id: String) {
        val tab = tabList.firstOrNull { it.id == id } ?: return
        tab.sessionId?.let { sid -> prompts.cancelFor(sid); dropFiles(tab); registry.close(sid) }
        tab.sessionId = null
        tab.host = tab.host.copy(auth = com.lulabs.consolu.core.model.HostAuth.AskEveryTime)
        connect(tab)
    }

    override fun toggleFiles() { togglePanel(SidePanel.FILES) }

    /** 1.9.0: Go to folder from the palette: the Files panel opens on the active pane (if it isn't open) with its path as a field. */
    fun goToFolder(id: String): Boolean {
        val tab = tabById(id) ?: return false
        if (tab.state != TabState.CONNECTED) return false
        if (tab.panel != SidePanel.FILES) { if (activeId != id) activate(id); togglePanel(SidePanel.FILES) }
        if (tab.panel != SidePanel.FILES) return false
        tab.goToFolder = true
        return true
    }

    /**
     * 1.9.0: plain Enter in a terminal ([c] = the focused terminal component). In a pane whose session has ended
     * (Disconnected, The shell ended, or a failure whose card offers Reconnect), or is waiting to try again on its own
     * (Reconnect now), it reconnects, so the keyboard alone
     * brings a tab back after a sleep or a dropped network: true = taken (the key goes no further). In a live pane it
     * only notes the time: an Enter within [DeadEnter.GRACE_MS] of one the shell got (the one that ran `exit`, or a
     * double tap) doesn't reconnect.
     */
    fun enterOnPane(c: java.awt.Component, nowMs: Long = System.nanoTime() / 1_000_000): Boolean {
        val tab = tabList.firstOrNull { t -> t.terminal?.let { v -> javax.swing.SwingUtilities.isDescendingFrom(c, v.widget) } == true } ?: return false
        val st = tab.state
        // a dropped session counting down to its next try (after a sleep or a network drop): Enter = Reconnect now
        val waiting = tab.info?.state == SessionState.RECONNECTING && !tab.pending
        if (!waiting && (st == TabState.CONNECTED || st == TabState.CONNECTING || tab.pending)) { tab.lastEnterAt = nowMs; return false }
        val card = if (waiting) null else cardFor(this, tab)
        val primary = if (waiting) FixAction.RECONNECT else card?.primary
        // 1.10.0: the grace also follows a line end sent any other way (a pasted or snippet `exit`, Shift+Enter)
        val lastLive = maxOf(tab.lastEnterAt, tab.connector?.lastLineEndAt ?: Long.MIN_VALUE / 2)
        return when (DeadEnter.decide(primary, card?.reconnect == true, nowMs - lastLive)) {
            DeadEnter.Outcome.PASS -> false
            DeadEnter.Outcome.SWALLOW -> true
            DeadEnter.Outcome.RECONNECT -> { tab.lastEnterAt = nowMs; reconnect(tab.id); true }
        }
    }
    override fun showFind() { activeId?.let { a -> tabList.firstOrNull { it.id == a }?.terminal?.showFind() } }
    override fun toggleForwards() { togglePanel(SidePanel.FORWARDS) }
    private fun togglePanel(p: SidePanel) {
        val tab = tabById(activeId) ?: return
        val owner = panelOwner(tab.group)
        if (owner != null && owner !== tab) {
            // another pane of this tab shows a panel: it moves to the focused pane (one side panel per tab)
            if (tab.state != TabState.CONNECTED) return
            owner.panel = SidePanel.NONE
            tab.panel = p
            return
        }
        if (tab.state != TabState.CONNECTED && tab.panel != p) return
        tab.panel = if (tab.panel == p) SidePanel.NONE else p
    }

    override fun next() = step(1)
    override fun previous() = step(-1)
    private fun step(d: Int) {
        if (tabList.isEmpty()) return
        val gs = groupIds()
        val i = gs.indexOf(tabById(activeId)?.group).coerceAtLeast(0)
        shownPane(gs[(i + d + gs.size) % gs.size])?.let { activate(it.id) }
    }

    override fun sendToActive(text: String, enter: Boolean) {
        val tab = tabList.firstOrNull { it.id == activeId } ?: return
        val c = tab.connector
        if (c == null || !c.isConnected) { shell.notify(tr("session.notConnected")); return }
        val payload = if (enter) text + "\r" else text
        val view = tab.terminal
        if (view != null) { view.type(payload); view.focus() } else try { c.write(payload) } catch (_: Exception) { }
    }

    override fun shutdown() {
        quietTimer?.stop(); quietTimer = null
        editors.closeAll()
        for (t in tabList) dropFiles(t)
        prompts.cancelAll()
        registry.closeAll()
        for (t in tabList) t.terminal?.dispose()
        netWatch.shutdownNow()
        timers.shutdownNow()
        worker.shutdown()
    }

    @Composable override fun Area(modifier: Modifier) = SessionArea(this, modifier)

    /** The tab's SFTP session for its current registry session (opens it on first use); null when not connected. */
    fun files(tab: Tab, startAt: String? = null): SftpSession? {
        val sid = tab.sessionId ?: return null
        val cur = tab.sftp
        if (cur != null && cur.sessionId == sid && cur.phase != SftpSession.Phase.CLOSED) {
            if (tab.openCarry.isNotEmpty()) { cur.adopt(tab.openCarry); tab.openCarry = emptyList() }
            return cur
        }
        val carry = tab.openCarry + (cur?.handOff() ?: emptyList())
        tab.openCarry = emptyList()
        cur?.close()
        return SftpSession(registry, sid, worker, notifier).also {
            it.notice = { m -> shell.notify(m) }
            it.noticeAction = { m, label, action -> shell.notifyAction(m, label, action) }
            it.startAt = startAt // 1.16.0 (N7): opened for a clicked path: list its folder first, not home
            tab.sftp = it; it.open()
            it.adopt(carry)
        }
    }

    // ------------------------------------------------------------------------------- 0.1.15 bell / notify / drop
    private val notices = BellNotices()
    /** Tab of the pending Windows notification (its tray icon goes away once that tab is viewed). */
    private var notifyTab: String? = null
    /** Test hook: overrides "a Consolu window has the keyboard" (null = ask AWT). */
    @Volatile var windowFocusedForTest: Boolean? = null
    /** Notices shown, by channel (tests / harness). */
    val noticeLog = java.util.Collections.synchronizedList(ArrayList<Pair<BellNotices.Channel, String>>())

    internal fun windowFocused(): Boolean = windowFocusedForTest ?: !DesktopNotify.appInBackground()

    /** [tab] is in front of the user: its dot goes, and its next bell notifies at once. */
    fun seen(tab: Tab) {
        tab.bellBadge = false
        notices.forget(tab.id)
    }

    /** Any tab with an unseen bell / notice (the Sessions rail item's dot). */
    val anyBellBadge: Boolean get() = tabList.any { it.bellBadge }

    /**
     * A bell (or a notify sequence / finished command) in [tab]. Unless the tab is in front of the user (window
     * focused + Sessions screen + active tab) it gets a dot until viewed and, with Settings → "Notify on bell" on (at
     * most once per tab per 10 s), an in-app banner when the window is focused, else the Windows notification plus a
     * taskbar flash. Clicking either brings the window and the tab forward. UI thread. See [BellNotices].
     */
    // ------------------------------------------------------------------------------ 1.22.0: Tell me when text shows
    /** The pane whose "Tell me when text shows" box is open (tab menu), or null. */
    var watchAsk by mutableStateOf<String?>(null)

    /** Opens the box for [id] (a pane with a terminal). */
    fun askWatch(id: String) { if (tabById(id)?.terminal != null) watchAsk = id }

    /** Starts watching [id]'s output for [text] (one at a time per pane; a new one replaces the old). */
    fun watchFor(id: String, text: String): Boolean {
        val tab = tabById(id) ?: return false
        val v = tab.terminal ?: return false
        val t = v.textWatch.watch(text) ?: return false
        tab.watching = t
        tab.watchId = v.textWatch.id
        return true
    }

    fun stopWatch(id: String) {
        val tab = tabById(id) ?: return
        tab.terminal?.textWatch?.stop()
        tab.watching = null
    }

    /**
     * The text [tab] watched for has shown. The user asked for this one, so it's said even when bell notices are off
     * (Settings → Terminal) and the tab is in front: a banner while Consolu is in use, else a Windows notice + the
     * taskbar button flashing, and the tab's dot when it isn't the one on screen.
     */
    internal fun watchHit(tab: Tab, text: String, id: Long = tab.watchId) {
        if (tabList.none { it === tab }) return
        // 1.23.0 (review N1): × pressed (or another watch started) after the text showed but before this ran: the
        // watch the user sees now isn't the one that fired, so say nothing and leave it as it is
        if (tab.watching == null || id != tab.watchId) return
        tab.watching = null
        tellAsked(tab, tr("watch.found", text))
    }

    /**
     * Something the user asked to hear about in [tab] happened (a watched text, the output going quiet): said even when
     * bell notices are off and the tab is in front; a banner while Consolu is in use, else a Windows notice + the
     * taskbar button flashing, and the tab's dot when it isn't the one on screen.
     */
    private fun tellAsked(tab: Tab, body: String) {
        val focused = windowFocused()
        val onScreen = shell.sessionsOnScreen() && (tab.id == activeId || (isSplit(tab) && zoomed[tab.group] == null && tabById(activeId)?.group == tab.group))
        if (!(focused && onScreen)) tab.bellBadge = true
        fun goToTab() {
            if (tabList.none { it === tab }) return
            shell.showSessions()
            activate(tab.id)
        }
        if (focused) {
            noticeLog.add(BellNotices.Channel.BANNER to "${tab.title}: $body")
            shell.notice("${tab.title}: $body") { goToTab() }
        } else {
            noticeLog.add(BellNotices.Channel.TOAST to "${tab.title}: $body")
            notifyTab = tab.id
            DesktopNotify.show(tab.title, body) {
                if (tabList.none { it === tab }) return@show
                mainWindow(tab)?.let { com.lulabs.consolu.desktop.platform.Foreground.bring(it) }
                goToTab()
            }
            mainWindow(tab)?.let { com.lulabs.consolu.desktop.platform.Attention.flashTaskbar(it) }
        }
    }

    // ------------------------------------------------------------------------------ 1.25.0: Tell me when it goes quiet
    /** Once a second while any pane waits for quiet (UI thread); stopped when none does. */
    private var quietTimer: javax.swing.Timer? = null
    /** The real-window checks wait a few seconds, not [com.lulabs.consolu.desktop.term.QuietWatch.QUIET_MS]. */
    internal var quietMsForTest: Long? = null

    /** [id]'s pane starts waiting for its output to go quiet (again, if it already was). */
    fun quietFor(id: String): Boolean {
        val tab = tabById(id) ?: return false
        val v = tab.terminal ?: return false
        tab.quietId = v.quietWatch.arm(quietMsForTest ?: com.lulabs.consolu.desktop.term.QuietWatch.QUIET_MS)
        tab.quieting = true
        if (quietTimer == null) quietTimer = javax.swing.Timer(1_000) { quietTick() }.apply { isRepeats = true; start() }
        return true
    }

    fun stopQuiet(id: String) {
        val tab = tabById(id) ?: return
        tab.terminal?.quietWatch?.stop()
        tab.quieting = false
    }

    /**
     * One tick: a pane whose output has been still long enough is told about (once); a pane that isn't connected
     * waits on (a dropped connection is silent, not finished). Tests call it directly.
     */
    internal fun quietTick() {
        var any = false
        for (tab in tabList.toList()) {
            if (!tab.quieting) continue
            val q = tab.terminal?.quietWatch
            if (q == null || !q.armed || q.id != tab.quietId) { tab.quieting = false; continue }
            any = true
            if (tab.state != TabState.CONNECTED) { q.hold(); continue }
            val done = q.due() ?: continue
            if (done != tab.quietId) continue
            tab.quieting = false
            tellAsked(tab, tr("quiet.found", (q.quietMs / 1000).toInt()))
        }
        if (!any && tabList.none { it.quieting }) { quietTimer?.stop(); quietTimer = null }
    }

    /** Whether the once-a-second check runs (tests: it stops when nothing waits). */
    internal val quietTicking: Boolean get() = quietTimer != null

    internal fun attention(tab: Tab, message: String?, title: String? = null) {
        if (tabList.none { it === tab }) return
        val focused = windowFocused()
        // a pane of the shown split tab is on screen too
        val d = notices.decide(tab.id, focused, shell.sessionsOnScreen(), tab.id == activeId || (isSplit(tab) && zoomed[tab.group] == null && tabById(activeId)?.group == tab.group),
            com.lulabs.consolu.desktop.term.TerminalPrefs.get().values.notifyBell)
        if (d.badge) tab.bellBadge = true
        val head = if (title.isNullOrBlank()) tab.title else "${tab.title}: $title"
        fun goToTab() {
            if (tabList.none { it === tab }) return
            shell.showSessions()
            activate(tab.id)
        }
        when (d.channel) {
            BellNotices.Channel.NONE -> {}
            BellNotices.Channel.BANNER -> {
                val text = "$head: " + (message?.ifBlank { null } ?: tr("termx.banner.bell"))
                noticeLog.add(d.channel to text)
                shell.notice(text) { goToTab() }
            }
            BellNotices.Channel.TOAST -> {
                val body = message?.ifBlank { null } ?: tr("termx.notify.bell")
                noticeLog.add(d.channel to "$head: $body")
                notifyTab = tab.id
                DesktopNotify.show(head, body) {
                    if (tabList.none { it === tab }) return@show
                    mainWindow(tab)?.let { com.lulabs.consolu.desktop.platform.Foreground.bring(it) }
                    goToTab()
                }
                // Focus Assist can hide the toast; the taskbar button still flashes until the window is used
                mainWindow(tab)?.let { com.lulabs.consolu.desktop.platform.Attention.flashTaskbar(it) }
            }
        }
    }

    /** The main window (the tab's terminal is detached from it while another screen shows). */
    private fun mainWindow(tab: Tab): java.awt.Frame? =
        (tab.terminal?.widget?.let { javax.swing.SwingUtilities.getWindowAncestor(it) } as? java.awt.Frame)
            ?: com.lulabs.consolu.desktop.platform.FilePicker.owner

    private fun shellEvent(tab: Tab, ev: com.lulabs.consolu.desktop.term.OscScanner.Event) {
        when (ev) {
            is com.lulabs.consolu.desktop.term.OscScanner.Event.Notify -> attention(tab, ev.body, ev.title)
            is com.lulabs.consolu.desktop.term.OscScanner.Event.CommandDone -> if (ev.durationMs >= LONG_COMMAND_MS)
                attention(tab, com.lulabs.consolu.desktop.term.CommandTime.notice(ev.durationMs, ev.exitCode))
            // once the shell sent an exact report (OSC 7 …), title guesses no longer apply for this tab; an OSC 7 report
            // that names another machine (a nested ssh) is ignored
            // (1.16.0 review: while the tab knows its shell is on another machine, a report can't become the home name)
            is com.lulabs.consolu.desktop.term.OscScanner.Event.Cwd -> when {
                !ev.fromTitle && !com.lulabs.consolu.desktop.term.OscScanner.cwdHostOk(ev.host, tab.cwdHost, tab.host.hostname,
                    nested = tab.terminal?.nested?.away() != null) ->
                    tab.terminal?.nested?.report(own = false, host = ev.host) // 1.16.0: the shell is on another machine now
                !ev.fromTitle -> {
                    if (ev.host != null && tab.cwdHost == null) tab.cwdHost = ev.host
                    tab.terminal?.nested?.report(own = true, host = ev.host)
                    tab.exactCwd = true
                    tab.shellCwd = ev.path
                    tab.typing?.let { typeNow(tab, StartIn.onReport(it, ev.path, System.currentTimeMillis()))
                        if (tab.typing != null && !typingClock.isRunning) typingClock.start() }
                }
                !tab.exactCwd -> tab.shellCwd = ev.path
            }
        }
    }

    /**
     * Files dropped on [tab]'s terminal: upload them to its Files panel's folder (home when Files wasn't open yet). The
     * panel opens so the transfer rows and the Replace-or-skip card show; the panel does the upload ([Tab.pendingUpload]).
     */
    fun dropUpload(tab: Tab, dropped: List<java.io.File>): Boolean {
        if (dropped.isEmpty()) return false
        // 1.4.0: a copied file deleted since (or a Recent entry for one): say so, and don't open Files for nothing
        val there = dropped.filter { it.exists() }
        if (there.isEmpty()) {
            shell.notify(if (dropped.size == 1) tr("upload.gone.one", dropped[0].name) else tr("upload.gone.all"))
            return false
        }
        if (tab.state != TabState.CONNECTED || files(tab) == null) { shell.notify(tr("sftp.notConnected")); return false }
        if (there.size < dropped.size) shell.notify(tr("upload.gone.some", dropped.size - there.size))
        tab.pendingUpload = there
        tab.panel = SidePanel.FILES
        return true
    }

    /**
     * 1.3.0: a remote program copied [text] with OSC 52 (tmux, Neovim …): it goes on this PC's clipboard unless Settings
     * → Terminal turned that off. Windows can refuse the clipboard for a moment while another app holds it: try again.
     */
    private val lastRemoteCopy = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun remoteCopy(tab: Tab, text: String) {
        if (!TerminalPrefs.get().values.remoteClipboard) return
        // at most one copy per tab every half second (a runaway loop can't keep replacing what you copied)
        val now = System.currentTimeMillis()
        val prev = lastRemoteCopy[tab.id]
        if (prev != null && now - prev < 500) return
        lastRemoteCopy[tab.id] = now
        fun put(triesLeft: Int) {
            // only the tab (or split) you're looking at, while Consolu has the keyboard: a tab in the background can't
            // swap the clipboard behind your back. Each copy says where it came from.
            val active = tabById(activeId)
            if (active == null || active.group != tab.group || tabList.none { it === tab }) return
            if (java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusedWindow == null) return
            try {
                java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null)
                shell.notify(tr("osc52.copied", "%,d".format(text.length), tab.title))
            }
            catch (_: IllegalStateException) { if (triesLeft > 0) javax.swing.Timer(150) { put(triesLeft - 1) }.apply { isRepeats = false; start() } }
            catch (_: Throwable) { }
        }
        javax.swing.SwingUtilities.invokeLater { put(3) }
    }

    /**
     * 1.15.0: a path Ctrl+clicked in [tab]'s terminal (absolute or `~/…`): a folder opens in the Files panel, a file in
     * the editor (as a double-click in Files does), or in Files with it picked when [reveal] (the link's menu). A path
     * that isn't on the server only says so.
     */
    fun openPath(tab: Tab, path: String, reveal: Boolean = false) {
        if (!javax.swing.SwingUtilities.isEventDispatchThread()) { javax.swing.SwingUtilities.invokeLater { openPath(tab, path, reveal) }; return }
        val s = if (tab.state == TabState.CONNECTED && tabList.any { it === tab }) files(tab, startAt = path) else null
        if (s == null) { tab.revealPath = null; shell.notify(tr("sftp.notConnected")); return }
        s.probe(path) { abs, folder, plain, err ->
            when {
                tabList.none { it === tab } -> Unit
                err != null -> shell.notify(err)
                folder == null -> shell.notify(tr("termx.path.missing", abs))
                folder || reveal || !plain -> showInFiles(tab, abs) // a pipe, socket or device: shown, never read
                else -> openEditor(tab, abs)
            }
        }
    }

    /**
     * 1.16.0: a path printed while the shell was inside another ssh ([com.lulabs.consolu.desktop.term.NestedShell]) was
     * clicked: it's on [other], not on this tab's server. A notice says so; its button opens this server's path anyway.
     */
    fun pathElsewhere(tab: Tab, path: String, reveal: Boolean, other: String) {
        if (!javax.swing.SwingUtilities.isEventDispatchThread()) { javax.swing.SwingUtilities.invokeLater { pathElsewhere(tab, path, reveal, other) }; return }
        if (tabList.none { it === tab }) return
        val here = tab.host.name.ifBlank { tab.host.hostname }
        // 1.16.0 review: the guess can stick (`ssh -q`, Ctrl+C at a password prompt): "I'm back on …" clears it, then opens
        shell.notifyActions(tr("termx.path.elsewhere", other, here), tr("termx.path.open_here", here), { openPath(tab, path, reveal) },
            tr("termx.path.back_on", here)) { tab.terminal?.nested?.reset(); openPath(tab, path, reveal) }
    }

    /** 1.15.0: [tab]'s Files panel goes to [path] (a file: its folder, with the file picked); the panel opens if it was closed. */
    fun showInFiles(tab: Tab, path: String) {
        if (tabList.none { it === tab }) return
        if (activeId != tab.id) activate(tab.id)
        panelOwner(tab.group)?.takeIf { it !== tab }?.panel = SidePanel.NONE
        tab.revealPath = path
        tab.panel = SidePanel.FILES
    }

    /** Opens a remote file of [tab]'s host in an editor window. */
    fun openEditor(tab: Tab, path: String) = editors.open(tab, path)

    /** [carry] = the tab stays (disconnected): files opened in apps are kept for its next session (1.14.0). */
    private fun dropFiles(tab: Tab, carry: Boolean = false) {
        val s = tab.sftp
        if (carry && s != null) tab.openCarry = tab.openCarry + s.handOff()
        s?.close(); tab.sftp = null
        if (!carry) {
            // the tab goes for good: a save made in an app while it was disconnected is named, not dropped silently
            if (tab.openCarry.isNotEmpty()) SftpSession.dropCarried(tab.openCarry) { m, label, action -> shell.notifyAction(m, label, action) }
            tab.openCarry = emptyList()
        }
    }

    /** Closes [tab]'s Files panel and its SFTP channel (the soak check opens / closes Files this way). */
    fun closeFiles(tab: Tab) { if (tab.panel == SidePanel.FILES) tab.panel = SidePanel.NONE; dropFiles(tab) }

    /** Ad-hoc commands for panels (SFTP root probe, editor checks). */
    fun tabById(id: String?): Tab? = tabList.firstOrNull { it.id == id }
}

/** The notice when closing kept [n] tabs because of unsaved editor changes (pure; tested). */
internal fun unsavedNotice(n: Int): String = if (n <= 1) tr("session.unsavedEditor") else com.lulabs.consolu.desktop.i18n.trn("session.unsavedEditor_n", n)

/** How many closed tabs Reopen closed tab remembers. */
private const val MAX_CLOSED = 10
