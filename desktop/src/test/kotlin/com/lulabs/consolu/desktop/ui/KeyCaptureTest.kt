package com.lulabs.consolu.desktop.ui

import com.lulabs.consolu.desktop.term.AppShortcut
import com.lulabs.consolu.desktop.term.KeyChord
import com.lulabs.consolu.desktop.term.Keymap
import com.lulabs.consolu.desktop.ui.settings.CaptureState
import com.lulabs.consolu.desktop.ui.settings.applyCapture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.event.KeyEvent

class KeyCaptureTest {
    private val csd = KeyChord(KeyEvent.VK_D, ctrl = true, shift = true)
    @After fun after() = Keymap.resetForTest()

    @Test fun captureFlows() {
        Keymap.resetForTest()
        val st = CaptureState.of(AppShortcut.DUPLICATE, csd, null)
        assertFalse(st.blocked); assertEquals(listOf(AppShortcut.DISCONNECT), st.users)
        assertTrue(CaptureState.of(AppShortcut.DUPLICATE, KeyChord(KeyEvent.VK_A), null).blocked)
        assertTrue(CaptureState.of(AppShortcut.DISCONNECT, csd, null).already)
        assertFalse(CaptureState.of(AppShortcut.DISCONNECT, csd, csd).already)
        // keep both
        applyCapture(AppShortcut.DUPLICATE, csd, null, move = false)
        assertEquals(AppShortcut.DUPLICATE, Keymap.lookup(csd)); assertEquals(listOf(csd), Keymap.bindings(AppShortcut.DISCONNECT))
        // replace a key in place
        val z = KeyChord(KeyEvent.VK_Y, ctrl = true, shift = true)
        applyCapture(AppShortcut.ZOOM_PANE, z, KeyChord(KeyEvent.VK_Z, ctrl = true, shift = true), move = true)
        assertEquals(listOf(z), Keymap.bindings(AppShortcut.ZOOM_PANE))
        // move: the other action loses it
        Keymap.resetForTest()
        applyCapture(AppShortcut.DUPLICATE, csd, null, move = true)
        assertEquals(emptyList<KeyChord>(), Keymap.bindings(AppShortcut.DISCONNECT))
        assertTrue(Keymap.conflicts().isEmpty())
    }
}
