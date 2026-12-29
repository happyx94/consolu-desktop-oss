package com.lulabs.consolu.desktop.ui

/** The palette's sections, in display order. */
enum class PaletteSection { HOSTS, TABS, SNIPPETS, ACTIONS }

/**
 * One palette row. [keywords] widen matching (address, group, tags, snippet body…); [shortcut] is shown as a chip.
 * [run] is what Enter / click does.
 */
data class PaletteEntry(
    val section: PaletteSection,
    val id: String,
    val title: String,
    val subtitle: String = "",
    val keywords: List<String> = emptyList(),
    val shortcut: String? = null,
    val payload: Any? = null,
    val run: () -> Unit = {},
)

/**
 * Pure filtering for the command palette.
 *  - `>` prefix: actions only; `#` prefix: snippets only; otherwise every section.
 *  - Match = every word of the query appears in the title, subtitle or keywords (case-insensitive).
 *  - Rank inside a section: title starts with the query → a title word starts with it → title contains it → elsewhere;
 *    ties keep the caller's order (hosts sorted, snippets by recent use…).
 *  - An empty query keeps every entry, except snippets, which are capped at [emptySnippets] (most recent first).
 */
object PaletteModel {
    enum class Mode { ALL, ACTIONS, SNIPPETS }

    data class Query(val mode: Mode, val text: String)

    fun parse(raw: String): Query {
        val s = raw.trimStart()
        return when {
            s.startsWith(">") -> Query(Mode.ACTIONS, s.drop(1).trim())
            s.startsWith("#") -> Query(Mode.SNIPPETS, s.drop(1).trim())
            else -> Query(Mode.ALL, s.trim())
        }
    }

    /**
     * Where the "Connect to …" row for typed text goes among the [matches]: user@host… is the top item; a bare word goes
     * after everything that matched it (0.1.16: "keyboard" + Enter opens Keyboard shortcuts instead of dialing a host
     * called keyboard; an open tab or saved host with that name wins too), and is first when nothing else matches.
     */
    fun quickIndex(matches: List<PaletteEntry>, quick: String): Int = if ('@' in quick) 0 else matches.size

    fun filter(entries: List<PaletteEntry>, raw: String, emptySnippets: Int = 5): List<PaletteEntry> {
        val q = parse(raw)
        val pool = entries.filter {
            when (q.mode) {
                Mode.ALL -> true
                Mode.ACTIONS -> it.section == PaletteSection.ACTIONS
                Mode.SNIPPETS -> it.section == PaletteSection.SNIPPETS
            }
        }
        val needle = q.text.lowercase()
        val words = needle.split(' ').filter { it.isNotBlank() }
        val out = ArrayList<PaletteEntry>()
        for (section in PaletteSection.entries) {
            val inSection = pool.withIndex().filter { it.value.section == section }
            if (words.isEmpty()) {
                val list = inSection.map { it.value }
                out += if (section == PaletteSection.SNIPPETS && q.mode == Mode.ALL) list.take(emptySnippets) else list
                continue
            }
            out += inSection
                .mapNotNull { (i, e) -> rank(e, needle, words)?.let { r -> Triple(r, i, e) } }
                .sortedWith(compareBy({ it.first }, { it.second }))
                .map { it.third }
        }
        return out
    }

    /** Lower is better; null = no match. */
    internal fun rank(e: PaletteEntry, needle: String, words: List<String>): Int? {
        val title = e.title.lowercase()
        val hay = (listOf(title, e.subtitle.lowercase()) + e.keywords.map { it.lowercase() }).joinToString("\n")
        if (words.any { !hay.contains(it) }) return null
        return when {
            title.startsWith(needle) -> 0
            title.split(' ', '-', '.', '_', '@', '/').any { it.startsWith(needle) } -> 1
            title.contains(needle) -> 2
            else -> 3
        }
    }
}
