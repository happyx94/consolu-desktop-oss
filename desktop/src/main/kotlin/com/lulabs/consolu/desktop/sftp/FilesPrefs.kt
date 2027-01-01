package com.lulabs.consolu.desktop.sftp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.Properties

/**
 * Files panel preferences: the list order (column + direction), Follow terminal folder and (1.16.0) pinned folders. Persisted in `<data dir>/files_prefs.properties`
 * and Compose-observable, so the chosen order outlives quiet refreshes, folder changes, leaving the Sessions view
 * (which disposes the panel) and app restarts. One order for every tab, like Explorer's per-user default.
 */
class FilesPrefs internal constructor(internal val file: File?) {
    var order by mutableStateOf(load())
        private set

    /** 0.1.18: the panel follows the terminal's folder (shell reports via OSC 7 or the prompt title). */
    var followTerminal by mutableStateOf(loadFollow())
        private set

    /** 1.16.0: pinned folders, by saved host id ([FolderPins]). */
    var pins by mutableStateOf(loadPins())
        private set

    /** The folders pinned for [host] (a saved host's id; null = none to keep them under). */
    fun pinsFor(host: String?): List<String> = host?.let { pins[it] }.orEmpty()

    /**
     * Pins [path] for [host], or unpins it when it's pinned already. Returns the oldest pin when this one more went past
     * [FolderPins.CAP] and it was dropped, else null.
     */
    fun togglePin(host: String?, path: String): String? {
        if (host.isNullOrBlank()) return null
        val before = pinsFor(host)
        val next = FolderPins.toggle(before, path)
        pins = if (next.isEmpty()) pins - host else pins + (host to next)
        save()
        return FolderPins.dropped(before, next)
    }

    /** 1.17.0: a deleted host's pins go with it. True when it had some. */
    fun forgetHost(host: String): Boolean {
        if (host !in pins) return false
        pins = pins - host
        save()
        return true
    }

    private fun loadPins(): Map<String, List<String>> {
        val p = props() ?: return emptyMap()
        return p.stringPropertyNames().filter { it.startsWith(PIN_KEY) }
            .associate { it.removePrefix(PIN_KEY) to FolderPins.decode(p.getProperty(it)) }
            .filter { (k, v) -> k.isNotBlank() && v.isNotEmpty() }
    }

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
            for ((host, list) in pins) if (list.isNotEmpty()) p[PIN_KEY + host] = FolderPins.encode(list)
            f.parentFile?.mkdirs()
            val text = java.io.StringWriter().also { p.store(it, "Consolu files panel") }.toString()
            com.lulabs.consolu.data.AtomicFiles.writeText(f, text)
        } catch (_: Exception) { }
    }

    companion object {
        private const val PIN_KEY = "pins."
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
