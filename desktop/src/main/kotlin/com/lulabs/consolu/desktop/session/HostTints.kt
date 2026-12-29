package com.lulabs.consolu.desktop.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostColor
import com.lulabs.consolu.data.AppStores

/**
 * 0.1.20: the colour of a tab's / pane's host as saved now, so a colour picked in the Host editor shows on tabs that
 * are already open. A tab keeps a copy of its host from connect time; this reads the store and falls back to that copy
 * (quick-connect hosts, a host deleted while its tab is open).
 */
object HostTints {
    /** Bumped on every Hosts store change; read by [colorOf] so composables re-read after a save. */
    var rev by mutableIntStateOf(0)
        private set
    private val watched = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Any, Boolean>())

    private fun watch(stores: AppStores) {
        synchronized(watched) { if (watched.add(stores.hosts)) stores.hosts.addListener { rev++ } }
    }

    fun colorOf(stores: AppStores, host: Host): HostColor? {
        rev
        watch(stores)
        val saved = try { stores.hosts.get(host.id) } catch (_: Exception) { null }
        return (saved ?: host).color
    }
}
