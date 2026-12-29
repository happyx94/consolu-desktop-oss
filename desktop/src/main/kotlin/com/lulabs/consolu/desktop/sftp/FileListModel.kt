package com.lulabs.consolu.desktop.sftp

import com.lulabs.consolu.core.sftp.ConflictPolicy
import com.lulabs.consolu.core.sftp.RemoteEntry

/** Files panel columns and sort (folders always first, like Explorer). Pure; FileListModelTest covers it. */
object FileSort {
    enum class Key { NAME, SIZE, MODIFIED }
    data class Order(val key: Key = Key.NAME, val ascending: Boolean = true) {
        /** Clicking a column header: same column flips the direction, another column starts ascending (name) / newest-biggest first. */
        fun click(k: Key): Order = if (k == key) copy(ascending = !ascending) else Order(k, ascending = k == Key.NAME)
    }

    fun sort(list: List<RemoteEntry>, o: Order): List<RemoteEntry> {
        val byName = compareBy<RemoteEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.name }
        val inner: Comparator<RemoteEntry> = when (o.key) {
            Key.NAME -> if (o.ascending) byName else byName.reversed()
            Key.SIZE -> (if (o.ascending) compareBy<RemoteEntry> { if (it.isDirectoryLike) 0L else it.size } else compareByDescending { if (it.isDirectoryLike) 0L else it.size }).then(byName)
            Key.MODIFIED -> (if (o.ascending) compareBy<RemoteEntry> { it.mtimeSec } else compareByDescending { it.mtimeSec }).then(byName)
        }
        return list.sortedWith(compareBy<RemoteEntry> { !it.isDirectoryLike }.then(inner))
    }

    /** Breadcrumb segments of an absolute remote path: ("/" to "/"), ("home" to "/home"), ("me" to "/home/me"). */
    fun crumbs(path: String): List<Pair<String, String>> {
        if (path.isEmpty()) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        out.add("/" to "/")
        var acc = ""
        for (part in path.split('/').filter { it.isNotEmpty() }) { acc += "/$part"; out.add(part to acc) }
        return out
    }
}

/**
 * Upload name clashes: which of the dropped / picked items already exist in the target folder, and what to do with
 * them once the user picks Replace / Skip / Keep both. Only the top-level names are compared (the prompt is one
 * decision per drop); a replaced folder is merged into, its files replaced. Pure; FileListModelTest covers it.
 */
object UploadConflicts {
    enum class Choice { REPLACE, SKIP, KEEP_BOTH }

    fun clashes(localNames: List<String>, existing: Set<String>): List<String> = localNames.filter { it in existing }.distinct()

    /** One planned top-level item: upload [localName] as [remoteName] with [policy]; null when skipped. */
    data class Item(val localName: String, val remoteName: String, val policy: ConflictPolicy)

    fun plan(localNames: List<String>, isDir: (String) -> Boolean, existing: Set<String>, choice: Choice?): List<Item> {
        val taken = HashSet(existing)
        val out = ArrayList<Item>()
        for (n in localNames) {
            val clash = n in existing
            if (!clash || choice == null) { out.add(Item(n, n, ConflictPolicy.KEEP_BOTH)); taken.add(n); continue }
            when (choice) {
                Choice.SKIP -> {}
                Choice.REPLACE -> out.add(Item(n, n, ConflictPolicy.REPLACE))
                // files: the SFTP layer picks "name (1).ext"; folders get a fresh name here (their files can't clash then)
                Choice.KEEP_BOTH -> if (isDir(n)) { val u = uniqueName(n, taken, splitExt = false); taken.add(u); out.add(Item(n, u, ConflictPolicy.KEEP_BOTH)) }
                    else out.add(Item(n, n, ConflictPolicy.KEEP_BOTH))
            }
        }
        return out
    }

    /**
     * [plan] for a picked / dropped batch, index for index with [localNames] (null = skipped). Two items with the same
     * name from different local folders are both kept: the later one gets "name (1)" (it must never replace the one
     * this same batch just uploaded, whatever [choice] says about names already on the server).
     */
    fun planBatch(localNames: List<String>, isDir: (Int) -> Boolean, existing: Set<String>, choice: Choice?): List<Item?> {
        val taken = HashSet(existing)
        val batch = HashSet<String>()
        return localNames.mapIndexed { i, n ->
            val dir = isDir(i)
            if (n in batch) {
                // Skip means "leave that name alone on the server": the twin isn't slipped in as "name (1)" either
                if (choice == Choice.SKIP && n in existing) return@mapIndexed null
                val u = uniqueName(n, taken + batch, splitExt = !dir); batch.add(u); taken.add(u)
                return@mapIndexed Item(n, u, ConflictPolicy.KEEP_BOTH)
            }
            batch.add(n)
            val clash = n in existing
            if (!clash || choice == null) { taken.add(n); return@mapIndexed Item(n, n, ConflictPolicy.KEEP_BOTH) }
            when (choice) {
                Choice.SKIP -> null
                Choice.REPLACE -> Item(n, n, ConflictPolicy.REPLACE)
                // the free name is picked here for files too: left to the server, the first copy became "name (1)"
                // and a same-named twin planned as "name (1)" then landed as "name (1) (1)" (0.1.10 E2E)
                Choice.KEEP_BOTH -> { val u = uniqueName(n, taken + batch, splitExt = !dir); taken.add(u); batch.add(u); Item(n, u, ConflictPolicy.KEEP_BOTH) }
            }
        }
    }

    /** "logs" → "logs (1)", "a.txt" → "a (1).txt" (first free number); folders keep dots in the base ([splitExt] false). */
    fun uniqueName(name: String, taken: Set<String>, splitExt: Boolean = true): String {
        val dot = if (!splitExt) name.length else name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val base = name.substring(0, dot); val ext = name.substring(dot)
        var i = 1
        while (true) { val c = "$base ($i)$ext"; if (c !in taken) return c; i++ }
    }
}
