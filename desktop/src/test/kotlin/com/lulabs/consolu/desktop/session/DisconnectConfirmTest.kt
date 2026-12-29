package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.api.TabState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DisconnectConfirmTest {
    @Test fun asksOnlyForConnectedAndRemembersDontAsk() {
        val dir = Files.createTempDirectory("dc").toFile()
        DisconnectConfirm.init(dir)
        assertTrue(DisconnectConfirm.shouldAsk(TabState.CONNECTED))
        assertFalse(DisconnectConfirm.shouldAsk(TabState.CONNECTING))   // Cancel stays one click
        assertFalse(DisconnectConfirm.shouldAsk(TabState.DISCONNECTED))
        DisconnectConfirm.set(false)
        DisconnectConfirm.init(dir)                                       // next start
        assertFalse(DisconnectConfirm.shouldAsk(TabState.CONNECTED))
        DisconnectConfirm.set(true)
        DisconnectConfirm.init(dir)
        assertTrue(DisconnectConfirm.shouldAsk(TabState.CONNECTED))
        dir.deleteRecursively()
    }
}
