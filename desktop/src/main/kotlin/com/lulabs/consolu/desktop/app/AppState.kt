package com.lulabs.consolu.desktop.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.desktop.api.Sessions
import com.lulabs.consolu.desktop.api.SessionsFactory
import com.lulabs.consolu.desktop.api.ShellCallbacks
import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.platform.DesktopPrefs
import com.lulabs.consolu.desktop.platform.DesktopPrefsStore
import com.lulabs.consolu.desktop.platform.Platform
import com.lulabs.consolu.desktop.platform.VaultCiphers
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import javax.swing.SwingUtilities

const val APP_VERSION = "1.24.0"

enum class Nav { SESSIONS, HOSTS, KEYS, SNIPPETS, SETTINGS }

/** One overlay dialog. [content] gets a close callback; [dismissOnEsc] = Esc / scrim click closes it. */
class Modal(val id: Long, val dismissOnEsc: Boolean, val tag: String?, val content: @Composable (close: () -> Unit) -> Unit)

/**
 * The shell's state: stores, desktop prefs, navigation, dialogs, snackbar, and the session engine (lane A). Compose
 * reads the `*Rev` counters so store changes (posted to the Swing thread by the stores' [Notifier]) recompose the lists.
 */
class AppState(val dir: File, val stores: AppStores, val prefs: DesktopPrefsStore) {
    val loadProblems: List<String> = try { stores.loadProblems() } catch (e: Exception) { listOf(e.message ?: e.javaClass.simpleName) }

    var hostsRev by mutableIntStateOf(0); private set
    var keysRev by mutableIntStateOf(0); private set
    var snippetsRev by mutableIntStateOf(0); private set
    var settingsRev by mutableIntStateOf(0); private set
    var cfRev by mutableIntStateOf(0); private set
    var knownRev by mutableIntStateOf(0); private set
    var prefsRev by mutableIntStateOf(0); private set

    var nav by mutableStateOf(Nav.HOSTS)
    /** 0.1.19: scroll Settings to this section when it next shows (the shortcut sheet's "Customize" button). */
    var settingsJump by mutableStateOf<com.lulabs.consolu.desktop.ui.settings.SettingsSection?>(null)
    var problemsDismissed by mutableStateOf(false)
    val modals = mutableStateListOf<Modal>()
    var snack by mutableStateOf<String?>(null)
    private var snackSeq = AtomicLong()
    var snackId by mutableStateOf(0L); private set

    /** Live language / theme (applied without a restart). */
    var lang by mutableStateOf(resolveLang(prefs.get().language))
    var systemDark by mutableStateOf(Platform.systemDark())

    /** The session engine; null when it isn't wired into this build ([engineProblem] says why). */
    var sessions: Sessions? = null; private set
    var engineProblem: String? = null; private set

    private val modalSeq = AtomicLong()

    init {
        I18n.lang = lang
        stores.hosts.addListener { hostsRev++ }
        stores.keys.addListener { keysRev++ }
        stores.snippets.addListener { snippetsRev++ }
        stores.settings.addListener { settingsRev++ }
        stores.cfIdentities.addListener { cfRev++ }
        stores.knownHosts.addListener { knownRev++ }
        stores.vault.addListener { keysRev++; cfRev++ }
        com.lulabs.consolu.desktop.discovery.DiscoveryState.setEnabled(prefs.get().findOnNetwork)
    }

    fun startEngine() {
        val shell = object : ShellCallbacks {
            override fun openBrowser(url: String) { Platform.openBrowser(url) }
            override fun notify(message: String) { SwingUtilities.invokeLater { toast(message) } }
            override fun notifyAction(message: String, actionLabel: String, action: () -> Unit) { SwingUtilities.invokeLater { toast(message, actionLabel, action) } }
            override fun notifyActions(message: String, actionLabel: String, action: () -> Unit, actionLabel2: String, action2: () -> Unit) {
                SwingUtilities.invokeLater { toast2(message, actionLabel, action, actionLabel2, action2) }
            }
            override fun editHost(hostId: String, focus: String) {
                val f = com.lulabs.consolu.desktop.session.HostFocus.entries.firstOrNull { it.name == focus }
                SwingUtilities.invokeLater { com.lulabs.consolu.desktop.ui.hosts.openHostEditor(this@AppState, hostId, f) }
            }
            override fun present(content: @Composable (close: () -> Unit) -> Unit) { push(content = content) }
            override fun openPalette() { SwingUtilities.invokeLater { com.lulabs.consolu.desktop.ui.openPalette(this@AppState) } }
            override fun sessionsOnScreen(): Boolean = nav == Nav.SESSIONS
            override fun showSessions() { nav = Nav.SESSIONS }
            override fun notice(message: String, onClick: () -> Unit) { SwingUtilities.invokeLater { toast(message) { nav = Nav.SESSIONS; onClick() } } }
            override fun snackShowing(): Boolean = snack != null
        }
        try {
            sessions = SessionsFactory.create(stores, shell)
        } catch (e: Throwable) {
            sessions = null
            engineProblem = e.message ?: e.javaClass.simpleName
        }
    }

    // ------------------------------------------------------------------------------------------------ settings

    val theme: Theme get() { settingsRev; return stores.settings.get().theme }
    fun setTheme(t: Theme) { stores.settings.update { it.copy(theme = t) } }

    val darkNow: Boolean get() = when (theme) {
        Theme.DARK -> true
        Theme.LIGHT -> false
        Theme.SYSTEM -> systemDark ?: true
    }

    fun refreshSystemTheme() { systemDark = Platform.systemDark() }

    val desktopPrefs: DesktopPrefs get() { prefsRev; return prefs.get() }
    fun updatePrefs(change: (DesktopPrefs) -> DesktopPrefs) {
        val wasFinding = prefs.get().findOnNetwork
        prefs.update(change); prefsRev++
        // Settings → Find hosts on my network: Off stops a running scan and every later one (0.1.18)
        val finding = prefs.get().findOnNetwork
        if (finding != wasFinding) com.lulabs.consolu.desktop.discovery.DiscoveryState.setEnabled(finding)
    }

    fun setLanguage(choice: String) {
        updatePrefs { it.copy(language = choice) }
        lang = resolveLang(choice)
        I18n.lang = lang
    }

    private fun resolveLang(choice: String): I18n.Lang = when (choice) {
        "en" -> I18n.Lang.EN
        "zh_TW" -> I18n.Lang.ZH_TW
        else -> I18n.systemLang()
    }

    val zh: Boolean get() = lang == I18n.Lang.ZH_TW

    // ------------------------------------------------------------------------------------------------ dialogs / snack

    fun push(dismissOnEsc: Boolean = true, tag: String? = null, content: @Composable (close: () -> Unit) -> Unit): Long {
        val m = Modal(modalSeq.incrementAndGet(), dismissOnEsc, tag, content)
        modals.add(m)
        return m.id
    }

    fun close(id: Long) { modals.removeAll { it.id == id } }

    /** Esc: closes the top dialog when it allows it. True when something was closed. */
    fun escape(): Boolean {
        val top = modals.lastOrNull() ?: return false
        if (!top.dismissOnEsc) return false
        modals.remove(top)
        return true
    }

    /** The snackbar's click action (null = a plain message). */
    var snackAction: (() -> Unit)? by mutableStateOf(null); private set
    /** 0.1.18: the action's word on the snackbar (null = "Show"). */
    var snackActionLabel: String? by mutableStateOf(null); private set
    /** 1.16.0: a second named action (null = none): the snackbar then shows two buttons instead of being one. */
    var snackAction2: (() -> Unit)? by mutableStateOf(null); private set
    var snackActionLabel2: String? by mutableStateOf(null); private set
    fun toast(message: String, actionLabel: String? = null, action: (() -> Unit)? = null) {
        snack = message; snackAction = action; snackActionLabel = actionLabel; snackAction2 = null; snackActionLabel2 = null
        snackId = snackSeq.incrementAndGet()
    }
    /** 1.16.0: a notice with two named actions. */
    fun toast2(message: String, actionLabel: String, action: () -> Unit, actionLabel2: String, action2: () -> Unit) {
        snack = message; snackAction = action; snackActionLabel = actionLabel; snackAction2 = action2; snackActionLabel2 = actionLabel2
        snackId = snackSeq.incrementAndGet()
    }
    /** Click on the snackbar (its first action): run it once and hide it. */
    fun snackClicked() { val a = snackAction; snack = null; snackAction = null; snackAction2 = null; a?.invoke() }
    /** Click on the snackbar's second action. */
    fun snackClicked2() { val a = snackAction2; snack = null; snackAction = null; snackAction2 = null; a?.invoke() }

    // ------------------------------------------------------------------------------------------------ connect

    fun connect(host: Host, routeId: String? = null) {
        val s = sessions
        if (s == null) { toast(tr("engine.missing")); return }
        s.open(host, routeId)
        nav = Nav.SESSIONS
    }

    fun connectQuick(spec: String) {
        val s = sessions
        if (s == null) { toast(tr("engine.missing")); return }
        s.openQuick(spec)
        nav = Nav.SESSIONS
    }

    /** Records each tab's outcome as the host's last result (Hosts list status line). */
    fun recordResult(hostId: String, ok: Boolean) {
        val cur = prefs.get().lastResults[hostId]
        if (cur != null && cur.ok == ok && System.currentTimeMillis() - cur.atMs < 60_000) return
        updatePrefs { it.copy(lastResults = it.lastResults + (hostId to DesktopPrefs.LastResult(ok, System.currentTimeMillis()))) }
    }

    companion object {
        fun create(dir: File = Platform.dataDir()): AppState {
            val notifier = Notifier { r -> if (SwingUtilities.isEventDispatchThread()) r.run() else SwingUtilities.invokeLater(r) }
            val stores = AppStores(dir, notifier, VaultCiphers.forThisOs(dir), APP_VERSION)
            com.lulabs.consolu.desktop.term.TerminalPrefs.init(dir)
            com.lulabs.consolu.desktop.term.Keymap.init(dir)
            com.lulabs.consolu.desktop.sftp.FilesPrefs.init(dir)
            return AppState(dir, stores, DesktopPrefsStore(dir))
        }
    }
}
