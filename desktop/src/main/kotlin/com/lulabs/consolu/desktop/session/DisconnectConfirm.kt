package com.lulabs.consolu.desktop.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/**
 * "Disconnect this session?" before Ctrl+Shift+D / the Disconnect icon drops a connected session. On by default;
 * "Don't ask again" (or Settings → Connections) turns it off, remembered as a marker file in the data folder.
 */
object DisconnectConfirm {
    @Volatile private var marker: File? = null
    var enabled by mutableStateOf(true)
        private set

    fun init(dataDir: File) {
        marker = File(dataDir, "disconnect-confirm-off")
        enabled = marker?.exists() != true
    }

    fun set(on: Boolean) {
        enabled = on
        val m = marker ?: return
        try { if (on) m.delete() else m.writeText("off\n") } catch (_: Exception) { }
    }

    /** Ask first only for a session that is really connected (Cancel while connecting stays one click). */
    fun shouldAsk(state: com.lulabs.consolu.desktop.api.TabState): Boolean = enabled && state == com.lulabs.consolu.desktop.api.TabState.CONNECTED
}
