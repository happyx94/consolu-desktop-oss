package com.lulabs.consolu.desktop.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.term.EscStop
import java.lang.ref.WeakReference

/**
 * 0.1.20 "Type into all tabs" (palette, tab menu, a key in Settings → Keyboard): while it's on, what you type or paste in
 * the focused tab / pane also goes to the other chosen sessions. Default = every connected session (including ones that
 * connect later); the picker narrows it to some tabs. Only live shells ever get input: a tab that is connecting,
 * reconnecting, failed or disconnected is skipped (and gets nothing it missed later). A paste asks once (the multi-line
 * card, asked when any receiving shell would run the lines one by one), then each shell gets it with its own encoding.
 * Stop: the banner's Stop, the palette / tab menu, the key again, or Esc pressed three times (0.1.21: twice is a vim habit).
 */
object Broadcast {
    private var owner: WeakReference<SessionEngine>? = null
    private var onState by mutableStateOf(false)
    /** null = every connected session; else the tab ids picked. */
    private var chosenState by mutableStateOf<Set<String>?>(null)
    private val esc = EscStop()
    /**
     * 0.1.20 (review B1): sessions that dropped and came back on their own while this was on. Their new shell starts in
     * ~ while the others are wherever the user left them, so they stay out until the user includes them again.
     */
    private var leftOut by mutableStateOf<Set<String>>(emptySet())
    /** Sessions already counted in (so a session that joins the "all" set later is announced once). */
    private var announced: Set<String> = emptySet()

    /** Tests / harness: inputs and pastes relayed so far (one per receiving shell). */
    @Volatile var relayedForTest = 0

    fun isOn(engine: SessionEngine): Boolean = onState && owner?.get() === engine
    fun chosen(engine: SessionEngine): Set<String>? = if (isOn(engine)) chosenState else null

    /** A shell that can take input now. */
    fun isLive(tab: Tab): Boolean = liveState(tab.state, tab.shellAttached, tab.terminal != null)

    /** The pure rule: only a connected session with its shell and terminal up. RECONNECTING maps to CONNECTING (skipped), FAILED too. */
    fun liveState(state: TabState, shellAttached: Boolean, hasTerminal: Boolean): Boolean =
        state == TabState.CONNECTED && shellAttached && hasTerminal

    /** At send time too: the shell's connection is still up (a reconnect may have started since the last frame). */
    private fun canSend(tab: Tab): Boolean = isLive(tab) && tab.terminal?.connector?.isConnected != false

    /**
     * The pure rule (tested): from the tabs in order (id, live), the ids typed into from [sourceId]. Nothing unless the
     * source is live and chosen; never a tab that isn't live.
     */
    fun select(tabs: List<Pair<String, Boolean>>, chosen: Set<String>?, sourceId: String, leftOut: Set<String> = emptySet()): List<String> {
        val members = tabs.filter { (id, live) -> live && id !in leftOut && (chosen == null || id in chosen) }.map { it.first }
        return if (sourceId !in members) emptyList() else members.filter { it != sourceId }
    }

    /** The sessions typing goes to (the focused one included), in tab order; empty when off. */
    fun members(engine: SessionEngine): List<Tab> {
        if (!isOn(engine)) return emptyList()
        val c = chosenState
        return engine.tabObjects.filter { isLive(it) && it.id !in leftOut && (c == null || it.id in c) }
    }

    /** [tab] is one of the linked sessions (its tab shows the badge). */
    fun includes(engine: SessionEngine, tab: Tab): Boolean {
        if (!isOn(engine) || !isLive(tab) || tab.id in leftOut) return false
        val c = chosenState
        return c == null || tab.id in c
    }

    /** Where [source]'s input goes: the other members, and only while [source] is a member itself. */
    fun targets(engine: SessionEngine, source: Tab): List<Tab> {
        if (!isOn(engine)) return emptyList()
        val ids = select(engine.tabObjects.map { it.id to isLive(it) }, chosenState, source.id, leftOut).toSet()
        return engine.tabObjects.filter { it.id in ids && canSend(it) }
    }

    fun start(engine: SessionEngine, chosen: Set<String>? = null) {
        owner = WeakReference(engine)
        chosenState = chosen
        leftOut = emptySet()
        onState = true
        esc.reset()
        announced = engine.tabObjects.map { it.id }.toSet()
    }

    fun stop() {
        onState = false
        chosenState = null
        leftOut = emptySet()
        announced = emptySet()
        esc.reset()
    }

    /** Sessions left out after reconnecting on their own (the picker shows them unticked). */
    fun leftOut(engine: SessionEngine): Set<String> = if (isOn(engine)) leftOut else emptySet()

    /**
     * Review B1: [tab] dropped and reconnected on its own while this was on. It was a member: leave it out (a fresh shell
     * in ~ must not get the next command typed for the others) and say so. The tab menu's Include brings it back.
     */
    fun leaveOutReconnected(engine: SessionEngine, tab: Tab) {
        if (!isOn(engine) || tab.id in leftOut) return
        val c = chosenState
        if (c != null && tab.id !in c) return
        leftOut = leftOut + tab.id
        announced = announced + tab.id
        engine.shell.notify(tr("bcast.left_out", engine.paneLabel(tab)))
    }

    /** Review B2: a new session's shell is up while typing goes to "all": it joins, and the user is told. */
    fun announceJoined(engine: SessionEngine, tab: Tab) {
        if (!isOn(engine) || chosenState != null || tab.id in leftOut || tab.id in announced) return
        announced = announced + tab.id
        engine.shell.notify(tr("bcast.joined", engine.paneLabel(tab)))
    }

    /** The key / palette action: on with every connected session, or off. */
    fun toggle(engine: SessionEngine): Boolean {
        if (isOn(engine)) stop() else start(engine)
        return true
    }

    /** Tab menu: add [tab] to (or take it out of) the sessions typing goes to. */
    fun setIncluded(engine: SessionEngine, tab: Tab, include: Boolean) {
        if (!isOn(engine)) { if (include) start(engine); return }
        if (include) leftOut = leftOut - tab.id
        val c = chosenState
        // "all" with nobody left out stays "all" (new sessions keep joining); otherwise it becomes an explicit pick
        if (c == null && include && leftOut.isEmpty()) return
        val base = c ?: engine.tabObjects.filter { isLive(it) && it.id !in leftOut }.map { it.id }.toSet()
        chosenState = if (include) base + tab.id else base - tab.id
    }

    /** What the user typed in [source] (its terminal's [com.lulabs.consolu.desktop.term.TerminalView.onUserInput]). EDT. */
    fun onInput(engine: SessionEngine, source: Tab, text: String) {
        if (!isOn(engine) || source.id != engine.activeId) return
        if (esc.input(text)) {
            // the last Esc goes along too (every shell saw the ones before): all of them end in the same state
            for (t in targets(engine, source)) { t.terminal?.sendInput(text); relayedForTest++ }
            stop()
            engine.shell.notify(tr("bcast.stopped"))
            return
        }
        for (t in targets(engine, source)) { t.terminal?.sendInput(text); relayedForTest++ }
    }

    /** A paste in [source], after its card. EDT. */
    fun onPaste(engine: SessionEngine, source: Tab, text: String) {
        if (!isOn(engine) || source.id != engine.activeId) return
        esc.reset()
        for (t in targets(engine, source)) { t.terminal?.pasteText(text); relayedForTest++ }
    }

    /** Some receiving shell has no bracketed paste: the multi-line card asks even when [source] has it. */
    fun pasteAlsoElsewhere(engine: SessionEngine, source: Tab): Boolean =
        targets(engine, source).any { it.terminal?.isBracketed() != true }

    /** Tests. */
    internal fun resetForTest() { stop(); owner = null; relayedForTest = 0 }
}
