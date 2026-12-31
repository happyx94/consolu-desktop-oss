package com.lulabs.consolu.desktop.platform

import com.lulabs.consolu.core.model.Json
import com.lulabs.consolu.core.model.JsonObj
import com.lulabs.consolu.data.AtomicFiles
import java.io.File

/**
 * Desktop-only preferences (`desktop_prefs.json` in the data dir): things the shared [com.lulabs.consolu.core.model.Settings]
 * has no field for: the language, accent, window bounds and each host's last connect result. Theme stays in
 * SettingsStore (shared with backups); terminal settings live in [com.lulabs.consolu.desktop.term.TerminalPrefs].
 */
data class DesktopPrefs(
    /** "system" | "en" | "zh_TW". */
    val language: String = "system",
    /** "consolu" (amber) | "windows" (the Windows accent colour). */
    val accent: String = "consolu",
    val window: WindowBounds? = null,
    /** Window bounds per monitor layout ([WindowMemory.layoutKey]), most recent last. */
    val windowByLayout: Map<String, WindowBounds> = emptyMap(),
    /** host id → last result. */
    val lastResults: Map<String, LastResult> = emptyMap(),
    /** Host list order: "recent" (pinned, then last used, then name) | "name" (pinned, then A–Z). */
    val hostSort: String = SORT_RECENT,
    /** Host groups folded in the list ("" = Ungrouped). */
    val collapsedGroups: Set<String> = emptySet(),
    /** Hosts → "Found on your network" (LAN SSH sweep, mDNS, Tailscale peers). On by default. */
    val findOnNetwork: Boolean = true,
    /** 1.0.0: the version "What's new" was last shown (or skipped, on a fresh install) for; "" = never. */
    val lastSeenVersion: String = "",
    /** 1.3.0: the show / hide key from any app ([GlobalHotkey]: "off" | "win" | "ctrlalt"). */
    val summonKey: String = "off",
) {
    data class WindowBounds(val x: Int, val y: Int, val width: Int, val height: Int, val maximized: Boolean)
    data class LastResult(val ok: Boolean, val atMs: Long)

    companion object {
        /** Windows' usual monospace families, offered next to whatever monospace fonts are installed. */
        val FONT_CHOICES = listOf("Cascadia Mono", "Consolas", "JetBrains Mono", "Lucida Console", "Courier New")
        val SCROLLBACK_CHOICES = listOf(1_000, 5_000, 10_000, 50_000, 100_000)
        const val SORT_RECENT = "recent"; const val SORT_NAME = "name"
    }
}

class DesktopPrefsStore(dir: File) {
    private val file = File(dir, "desktop_prefs.json")
    private val lock = Any()
    private var cache: DesktopPrefs? = null

    fun get(): DesktopPrefs = synchronized(lock) {
        cache ?: read().also { cache = it }
    }

    fun update(change: (DesktopPrefs) -> DesktopPrefs): DesktopPrefs = synchronized(lock) {
        val next = change(get())
        cache = next
        try { AtomicFiles.writeText(file, Json.write(encode(next), pretty = true) + "\n") } catch (_: Exception) { }
        next
    }

    private fun read(): DesktopPrefs {
        val text = try { AtomicFiles.readText(file) } catch (_: Exception) { null } ?: return DesktopPrefs()
        return try {
            val o = JsonObj(Json.parseObject(text))
            fun bounds(it: JsonObj) = DesktopPrefs.WindowBounds(it.int("x"), it.int("y"), it.int("width"), it.int("height"), it.bool("maximized", false))
            val w = o.objOrNull("window")?.let { bounds(it) }
            val layouts = o.objOrNull("window_layouts")?.let { m ->
                m.map.mapNotNull { (k, v) ->
                    @Suppress("UNCHECKED_CAST") val e = JsonObj(v as? Map<String, Any?> ?: return@mapNotNull null)
                    try { k to bounds(e) } catch (_: Exception) { null }
                }.toMap(LinkedHashMap())
            } ?: emptyMap()
            val lr = o.objOrNull("last_results")?.let { m ->
                m.map.mapNotNull { (k, v) ->
                    @Suppress("UNCHECKED_CAST") val e = JsonObj(v as? Map<String, Any?> ?: return@mapNotNull null)
                    k to DesktopPrefs.LastResult(e.bool("ok", false), e.long("at"))
                }.toMap()
            } ?: emptyMap()
            DesktopPrefs(
                language = o.str("language", "system"),
                accent = o.str("accent", "consolu"),
                window = w,
                windowByLayout = layouts,
                lastResults = lr,
                hostSort = o.str("host_sort", DesktopPrefs.SORT_RECENT).takeIf { it == DesktopPrefs.SORT_NAME } ?: DesktopPrefs.SORT_RECENT,
                collapsedGroups = o.list("collapsed_groups").filterIsInstance<String>().toSet(),
                findOnNetwork = o.bool("find_on_network", true),
                lastSeenVersion = o.str("last_seen_version", ""),
                summonKey = GlobalHotkey.normalize(o.str("summon_key", GlobalHotkey.OFF)),
            )
        } catch (_: Exception) {
            DesktopPrefs()
        }
    }

    private fun enc(it: DesktopPrefs.WindowBounds) = linkedMapOf("x" to it.x.toLong(), "y" to it.y.toLong(), "width" to it.width.toLong(), "height" to it.height.toLong(), "maximized" to it.maximized)

    private fun encode(p: DesktopPrefs): Map<String, Any?> = linkedMapOf(
        "v" to 1L,
        "language" to p.language,
        "accent" to p.accent,
        "window" to p.window?.let { enc(it) },
        "window_layouts" to LinkedHashMap(p.windowByLayout.mapValues { (_, b) -> enc(b) }),
        "last_results" to p.lastResults.mapValues { (_, r) -> linkedMapOf("ok" to r.ok, "at" to r.atMs) },
        "host_sort" to p.hostSort,
        "collapsed_groups" to p.collapsedGroups.sorted(),
        "find_on_network" to p.findOnNetwork,
        "last_seen_version" to p.lastSeenVersion,
        "summon_key" to p.summonKey,
    )
}
