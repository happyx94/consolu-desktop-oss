package com.lulabs.consolu.desktop.api

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.data.AppStores

/*
 * Seam between the app shell (lane B: window, nav, hosts, keys, snippets, settings, import) and the session engine
 * (lane A: connect, terminal, SFTP, editor, forwards). Lane A implements [SessionsFactory.create]; lane B only calls
 * these members. Changing this file goes through the coordinator.
 */

/** One open tab. */
interface SessionTab {
    val id: String
    val title: String          // host label (or user@host)
    val hostId: String?
    val state: TabState
}

enum class TabState { CONNECTING, CONNECTED, DISCONNECTED, FAILED }

/** The session engine as the shell sees it. Compose-observable (backed by mutableState inside). */
interface Sessions {
    val tabs: List<SessionTab>
    val activeId: String?
    /** Open a new tab connecting to a saved host (route Auto unless [routeId] names one). */
    fun open(host: Host, routeId: String? = null)
    /** Quick connect "user@host[:port]" (direct route). */
    fun openQuick(spec: String)
    fun activate(id: String)
    /** One-click Disconnect: ends the SSH session, keeps the tab with a Reconnect button. */
    fun disconnect(id: String)
    fun reconnect(id: String)
    /** 1.18.0: the tab [hostId] itself opened in (not a duplicate of it), null when it has none. */
    fun primaryTab(hostId: String): String? = tabs.firstOrNull { it.hostId == hostId }?.id
    /** Close tab (disconnects first). */
    fun close(id: String)
    fun next(); fun previous()
    /** Type text (a snippet) into the active terminal; [enter] appends a newline. */
    fun sendToActive(text: String, enter: Boolean)
    /** Disconnect everything (app exit). */
    fun shutdown()
    /** The active tab's side panels (palette / shortcuts): Files, Port forwards. */
    fun toggleFiles() {}
    /** Ctrl+1…9: tab n (9 = the last). False = nothing to switch to. */
    fun jumpTo(n: Int): Boolean = false
    fun toggleForwards() {}
    /** The active terminal's find bar (palette; Ctrl+Shift+F in the terminal). */
    fun showFind() {}

    /** The tab strip + the active session's content (terminal with SFTP / editor / forwards side panels). */
    @Composable fun Area(modifier: Modifier)
}

/** Host callbacks the engine needs from the shell. */
interface ShellCallbacks {
    /** Open a URL in the system browser (Cloudflare Access sign-in). */
    fun openBrowser(url: String)
    /** Non-blocking toast / snackbar. */
    fun notify(message: String)
    /** Open the host editor for [hostId] at [focus] (a `HostFocus` name: ADDRESS, USER, PORT, AUTH, ACCESS_HOST, ACCESS_TOKEN, ROUTES). */
    fun editHost(hostId: String, focus: String) {}
    /** Show an in-window dialog card (the shell's dialog stack: above the terminal, in the app theme). */
    fun present(content: @Composable (close: () -> Unit) -> Unit) {}
    /** The host palette (the tab strip's "+" button). */
    fun openPalette() {}
    /** True while the Sessions screen (tab strip + terminal) is showing, not Hosts / Keys / Snippets / Settings. */
    fun sessionsOnScreen(): Boolean = true
    /** Switch the main window to the Sessions screen. */
    fun showSessions() {}
    /** A short in-app notice with an action: clicking it runs [onClick] (after switching to Sessions). */
    fun notice(message: String, onClick: () -> Unit) = notify(message)
    /** 1.14.0: a short notice with one named action button (e.g. "Upload anyway"). */
    fun notifyAction(message: String, actionLabel: String, action: () -> Unit) = notify(message)
    /** 1.16.0: a short notice with two named action buttons. */
    fun notifyActions(message: String, actionLabel: String, action: () -> Unit, actionLabel2: String, action2: () -> Unit) =
        notifyAction(message, actionLabel, action)
    /** True while a snackbar shows (Compose state): the tab row hides its hover hint, which would sit under the pill. */
    fun snackShowing(): Boolean = false
}

object SessionsFactory {
    /** Replaced by lane A's implementation. */
    @Volatile var create: (stores: AppStores, shell: ShellCallbacks) -> Sessions = { _, _ -> error("session engine not wired") }
}
