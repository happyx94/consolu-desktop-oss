package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.core.model.Json
import com.lulabs.consolu.core.model.JsonObj
import java.io.File

/**
 * "Reopen tabs on start" (Settings, on by default): the open tabs at quit, in order, with the active one. Saved hosts
 * only, by id (a quick-connect tab has nothing to come back to); never a password or any other secret.
 * File: `open_tabs.json` in the data folder.
 */
object TabRestore {
    const val FILE = "open_tabs.json"
    const val MAX_TABS = 30

    data class Entry(
        val hostId: String,
        val routeId: String? = null,
        /** The user's own tab name (Rename), if any. */
        val title: String? = null,
        /** A second tab on the same host (Duplicate). */
        val duplicate: Boolean = false,
        /** The host's tmux session at quit (when auto-attach was on), shown for reference only. */
        val tmuxSession: String? = null,
        /**
         * 0.1.19: this entry opens a split tab laid out as [Panes.encode] (leaves = entry offsets from this one: 0 = this
         * pane, 1 = the next entry …). The tab's other panes follow it with [joinPrev].
         */
        val split: String? = null,
        /** 0.1.19: a further pane of the split tab opened by the entry before it (not a tab of its own). */
        val joinPrev: Boolean = false,
        /** 1.4.0: the folder the shell last reported exactly; the reopened tab goes back there ([StartIn]). */
        val dir: String? = null,
    )

    data class State(val enabled: Boolean = true, val tabs: List<Entry> = emptyList(), val active: Int = -1)

    fun encode(s: State): String = Json.write(linkedMapOf(
        "schema" to 1, "kind" to "consolu.open_tabs", "enabled" to s.enabled, "active" to s.active,
        "tabs" to s.tabs.take(MAX_TABS).map { e ->
            linkedMapOf<String, Any?>("host" to e.hostId).apply {
                e.routeId?.let { put("route", it) }
                e.title?.let { put("title", it) }
                if (e.duplicate) put("dup", true)
                e.tmuxSession?.let { put("tmux", it) }
                e.split?.let { put("split", it) }
                if (e.joinPrev) put("pane", true)
                e.dir?.let { put("dir", it) }
            }
        },
    ), pretty = true)

    /** Lenient: a damaged file = defaults (on, nothing to reopen). */
    fun decode(text: String): State = try {
        val o = JsonObj(Json.parseObject(text))
        val tabs = o.list("tabs").mapNotNull { v ->
            @Suppress("UNCHECKED_CAST") val m = v as? Map<String, Any?> ?: return@mapNotNull null
            val host = m["host"] as? String ?: return@mapNotNull null
            if (host.isBlank()) null else Entry(host, m["route"] as? String, (m["title"] as? String)?.take(60), m["dup"] == true, m["tmux"] as? String,
                (m["split"] as? String)?.take(400), m["pane"] == true,
                (m["dir"] as? String)?.takeIf { StartIn.cdLine(it) != null })
        }.take(MAX_TABS)
        State(o.bool("enabled", true), tabs, ((o.map["active"] as? Number)?.toInt() ?: -1).coerceIn(-1, tabs.size - 1))
    } catch (_: Exception) { State() }

    fun load(dir: File): State = try {
        val f = File(dir, FILE)
        if (f.isFile && f.length() < 256 * 1024) decode(f.readText()) else State()
    } catch (_: Exception) { State() }

    fun save(dir: File, s: State) {
        try {
            val f = File(dir, FILE)
            val tmp = File(dir, "$FILE.tmp")
            tmp.writeText(encode(s))
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (_: Exception) { }
    }

    fun setEnabled(dir: File, on: Boolean) {
        val cur = load(dir)
        save(dir, if (on) cur.copy(enabled = true) else State(false))
    }

    /** The tabs to remember from the engine's current tab list. */
    fun capture(engine: SessionEngine, enabled: Boolean, onlyGroup: String? = null): State {
        if (!enabled) return State(false)
        val list = engine.tabObjects.filter { it.hostId != null && (onlyGroup == null || it.group == onlyGroup) }
        val seen = HashSet<String>()
        // 0.1.19: a split tab = its first pane with the layout, then its other panes marked as joining it
        val starts = HashMap<String, Int>()
        val tabs = list.mapIndexed { i, t ->
            val id = t.hostId!!
            val tree = engine.layoutOf(t.group)
            val start = starts[t.group]
            if (tree != null && start == null) starts[t.group] = i
            val split = if (tree != null && start == null) {
                val pos = list.withIndex().filter { it.value.group == t.group }.associate { it.value.id to it.index - i }
                Panes.encode(tree) { pos[it] }?.takeIf { it.contains('(') }
            } else null
            Entry(
                hostId = id, routeId = t.routeId, title = t.customTitle, duplicate = !seen.add(id),
                tmuxSession = t.host.takeIf { it.tmuxAutoAttach == true }?.tmuxSessionName,
                split = split, joinPrev = tree != null && start != null,
                dir = t.exactFolder ?: t.startDir,
            )
        }
        return State(true, tabs, list.indexOfFirst { it.id == engine.activeId })
    }
}

/** App start / quit glue for [TabRestore] (Main). */
object TabRestoreHook {
    fun enabled(app: com.lulabs.consolu.desktop.app.AppState): Boolean = TabRestore.load(app.dir).enabled

    fun atStart(app: com.lulabs.consolu.desktop.app.AppState) {
        val engine = app.sessions as? SessionEngine ?: return
        val n = try { engine.restore(TabRestore.load(app.dir)) } catch (_: Exception) { 0 }
        if (n > 0) app.nav = com.lulabs.consolu.desktop.app.Nav.SESSIONS
    }

    fun atQuit(app: com.lulabs.consolu.desktop.app.AppState) {
        val engine = app.sessions as? SessionEngine ?: return
        try { TabRestore.save(app.dir, TabRestore.capture(engine, enabled(app))) } catch (_: Exception) { }
    }
}
