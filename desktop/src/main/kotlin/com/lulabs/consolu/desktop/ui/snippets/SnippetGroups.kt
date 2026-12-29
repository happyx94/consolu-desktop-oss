package com.lulabs.consolu.desktop.ui.snippets

import com.lulabs.consolu.core.model.Snippet

/** Snippets list shape: each snippet appears once, all-hosts ones first, then host-limited ones (pure; SnippetGroupsTest). */
object SnippetGroups {
    data class Groups(val global: List<Snippet>, val limited: List<Snippet>)

    /** [all] keeps its order inside each group; ids only once even if the store hands a duplicate. */
    fun group(all: List<Snippet>): Groups {
        val seen = HashSet<String>()
        val uniq = all.filter { seen.add(it.id) }
        return Groups(uniq.filter { it.hostIds.isEmpty() }, uniq.filter { it.hostIds.isNotEmpty() })
    }

    /** Host names a limited snippet is shown for, unknown (deleted) hosts dropped. */
    fun hostNames(s: Snippet, nameOf: (String) -> String?): List<String> = s.hostIds.distinct().mapNotNull(nameOf)

    /** Host picker search: case-insensitive substring on the name, selected hosts excluded. */
    fun <H> filterHosts(hosts: List<H>, query: String, selected: Set<String>, id: (H) -> String, name: (H) -> String): List<H> {
        val q = query.trim().lowercase()
        return hosts.filter { id(it) !in selected && (q.isEmpty() || name(it).lowercase().contains(q)) }
    }
}
