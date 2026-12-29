package com.lulabs.consolu.desktop.sftp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.Properties

/**
 * Files panel preferences: the list order (column + direction) and Follow terminal folder. Persisted in `<data dir>/files_prefs.properties`
 * and Compose-observable, so the chosen order outlives quiet refreshes, folder changes, leaving the Sessions view
 * (which disposes the panel) and app restarts. One order for every tab, like Explorer's per-user default.
 */
class FilesPrefs internal constructor(internal val file: File?) {
    var order by mutableStateOf(load())
        private set

    /** 0.1.18: the panel follows the terminal's folder (shell reports via OSC 7 or the prompt title). */
    var followTerminal by mutableStateOf(loadFollow())
        private set

    fun choose(o: FileSort.Order) {
        if (o == order) return
        order = o
        save()
    }

    fun setFollow(on: Boolean) {
        if (on == followTerminal) return
        followTerminal = on
        save()
    }

    private fun props(): Properties? {
        val f = file ?: return null
        if (!f.isFile) return null
        return try { Properties().apply { f.reader(Charsets.UTF_8).use { load(it) } } } catch (_: Exception) { null }
    }

    private fun loadFollow(): Boolean = props()?.getProperty("followTerminal")?.toBooleanStrictOrNull() ?: false

    private fun load(): FileSort.Order {
        val f = file ?: return FileSort.Order()
        if (!f.isFile) return FileSort.Order()
        return try {
            val p = Properties().apply { f.reader(Charsets.UTF_8).use { load(it) } }
            val key = p.getProperty("sortKey")?.let { k -> FileSort.Key.values().firstOrNull { it.name == k } } ?: return FileSort.Order()
            FileSort.Order(key, p.getProperty("sortAscending")?.toBooleanStrictOrNull() ?: (key == FileSort.Key.NAME))
        } catch (_: Exception) { FileSort.Order() }
    }

    private fun save() {
        val f = file ?: return
        try {
            val p = Properties()
            p["sortKey"] = order.key.name; p["sortAscending"] = order.ascending.toString()
            p["followTerminal"] = followTerminal.toString()
            f.parentFile?.mkdirs()
            val text = java.io.StringWriter().also { p.store(it, "Consolu files panel") }.toString()
            com.lulabs.consolu.data.AtomicFiles.writeText(f, text)
        } catch (_: Exception) { }
    }

    companion object {
        @Volatile private var instance: FilesPrefs? = null
        /** The one instance for [dir] (the shell calls it at startup, the engine again: same dir → same instance). */
        @Synchronized fun init(dir: File?): FilesPrefs {
            val f = dir?.let { File(it, "files_prefs.properties") }
            instance?.let { cur -> if (f != null && cur.file?.absoluteFile == f.absoluteFile) return cur }
            return FilesPrefs(f).also { instance = it }
        }
        fun get(): FilesPrefs = instance ?: init(null)
    }
}
