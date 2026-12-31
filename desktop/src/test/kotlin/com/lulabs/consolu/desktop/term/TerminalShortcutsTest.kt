package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import javax.swing.JPanel

/** The terminal shortcut policy: plain Ctrl+T / Ctrl+W reach the remote shell; Shift variants, tab cycling and the palette are the app's. */
class TerminalShortcutsTest {
    private fun c(code: Int, shift: Boolean = false, other: Boolean = false, ctrl: Boolean = true) = TerminalShortcuts.classify(code, ctrl, shift, other)

    @Test fun plainCtrlTAndWGoToTheShell() {
        assertNull(c(KeyEvent.VK_T))
        assertNull(c(KeyEvent.VK_W))
        assertNull(c(KeyEvent.VK_P))
        assertNull(c(KeyEvent.VK_K))
        assertNull(c(KeyEvent.VK_C))
        assertNull(c(KeyEvent.VK_L))
    }

    @Test fun shiftVariantsAreAppShortcuts() {
        assertEquals(AppShortcut.NEW_TAB, c(KeyEvent.VK_T, shift = true))
        assertEquals(AppShortcut.CLOSE_TAB, c(KeyEvent.VK_W, shift = true))
        assertEquals(AppShortcut.PALETTE, c(KeyEvent.VK_P, shift = true))
    }

    @Test fun panelAndSettingsShortcuts() {
        assertEquals(AppShortcut.FILES, c(KeyEvent.VK_E, shift = true))
        assertEquals(AppShortcut.FORWARDS, c(KeyEvent.VK_O, shift = true))
        assertEquals(AppShortcut.DISCONNECT, c(KeyEvent.VK_D, shift = true))
        assertEquals(AppShortcut.SETTINGS, c(KeyEvent.VK_COMMA))
        assertNull(c(KeyEvent.VK_E))   // plain Ctrl+E / Ctrl+D / Ctrl+O stay the shell's
        assertNull(c(KeyEvent.VK_D))
        assertNull(c(KeyEvent.VK_O))
    }

    @Test fun tabCycling() {
        assertEquals(AppShortcut.NEXT_TAB, c(KeyEvent.VK_TAB))
        assertEquals(AppShortcut.PREV_TAB, c(KeyEvent.VK_TAB, shift = true))
        assertEquals(AppShortcut.NEXT_TAB, c(KeyEvent.VK_PAGE_DOWN))
        assertEquals(AppShortcut.PREV_TAB, c(KeyEvent.VK_PAGE_UP))
        // 1.6.0: Ctrl+Shift+Page Up / Down jump between commands, not tabs
        assertEquals(AppShortcut.NEXT_COMMAND, c(KeyEvent.VK_PAGE_DOWN, shift = true))
        assertEquals(AppShortcut.PREV_COMMAND, c(KeyEvent.VK_PAGE_UP, shift = true))
    }

    @Test fun noCtrlOrExtraModifiersIsNeverAnAppShortcut() {
        assertNull(c(KeyEvent.VK_T, shift = true, ctrl = false))
        assertNull(c(KeyEvent.VK_TAB, ctrl = false))
        assertNull(c(KeyEvent.VK_T, shift = true, other = true))   // Ctrl+Alt+Shift+T / AltGr
        assertNull(c(KeyEvent.VK_TAB, other = true))
    }

    @Test fun awtEventsClassifyTheSameWay() {
        val src = JPanel()
        fun ev(id: Int, code: Int, mods: Int) = KeyEvent(src, id, 0L, mods, code, KeyEvent.CHAR_UNDEFINED)
        val ctrl = InputEvent.CTRL_DOWN_MASK
        val cs = ctrl or InputEvent.SHIFT_DOWN_MASK
        assertNull(TerminalShortcuts.classify(ev(KeyEvent.KEY_PRESSED, KeyEvent.VK_T, ctrl)))
        assertNull(TerminalShortcuts.classify(ev(KeyEvent.KEY_PRESSED, KeyEvent.VK_W, ctrl)))
        assertEquals(AppShortcut.NEW_TAB, TerminalShortcuts.classify(ev(KeyEvent.KEY_PRESSED, KeyEvent.VK_T, cs)))
        assertEquals(AppShortcut.CLOSE_TAB, TerminalShortcuts.classify(ev(KeyEvent.KEY_PRESSED, KeyEvent.VK_W, cs)))
        assertEquals(AppShortcut.PALETTE, TerminalShortcuts.classify(ev(KeyEvent.KEY_PRESSED, KeyEvent.VK_P, cs)))
        assertEquals(AppShortcut.NEXT_TAB, TerminalShortcuts.classify(ev(KeyEvent.KEY_PRESSED, KeyEvent.VK_PAGE_DOWN, ctrl)))
        assertNull(TerminalShortcuts.classify(ev(KeyEvent.KEY_RELEASED, KeyEvent.VK_T, cs)))
        assertNull(TerminalShortcuts.classify(ev(KeyEvent.KEY_PRESSED, KeyEvent.VK_T, cs or InputEvent.ALT_DOWN_MASK)))
    }

    @Test fun multiLinePasteAsksOnlyWithoutBracketedPaste() {
        assertEquals(0, PasteGuard.lineCount(null)); assertEquals(0, PasteGuard.lineCount(""))
        assertEquals(1, PasteGuard.lineCount("ls -la")); assertEquals(1, PasteGuard.lineCount("ls -la\n"))
        assertEquals(2, PasteGuard.lineCount("a\nb")); assertEquals(3, PasteGuard.lineCount("a\r\nb\rc\n"))
        org.junit.Assert.assertTrue(PasteGuard.shouldAsk(2, bracketed = false, warn = true))
        org.junit.Assert.assertFalse(PasteGuard.shouldAsk(2, bracketed = true, warn = true))
        org.junit.Assert.assertFalse(PasteGuard.shouldAsk(2, bracketed = false, warn = false))
        org.junit.Assert.assertFalse(PasteGuard.shouldAsk(1, bracketed = false, warn = true))
    }

    @Test fun pasteKeysGoThroughTheMultiLineCheck() {
        assertTrue(TerminalShortcuts.isPasteKey(KeyEvent.VK_V, ctrl = true, shift = true, otherMods = false))
        assertTrue(TerminalShortcuts.isPasteKey(KeyEvent.VK_INSERT, ctrl = false, shift = true, otherMods = false))
        assertTrue("0.1.15: plain Ctrl+V pastes (Windows Terminal)", TerminalShortcuts.isPasteKey(KeyEvent.VK_V, ctrl = true, shift = false, otherMods = false))
        assertFalse("…unless Settings gives it to the shell", TerminalShortcuts.isPasteKey(KeyEvent.VK_V, ctrl = true, shift = false, otherMods = false, ctrlVSendsLiteral = true))
        assertTrue("Ctrl+Shift+V still pastes then", TerminalShortcuts.isPasteKey(KeyEvent.VK_V, ctrl = true, shift = true, otherMods = false, ctrlVSendsLiteral = true))
        assertFalse(TerminalShortcuts.isPasteKey(KeyEvent.VK_V, ctrl = true, shift = true, otherMods = true))
        assertFalse(TerminalShortcuts.isPasteKey(KeyEvent.VK_INSERT, ctrl = true, shift = true, otherMods = false))
        assertNull("not an app shortcut either", c(KeyEvent.VK_V, shift = true))
    }

    @Test fun altF4IsTheWindowsCloseKeyNotTheShells() {
        assertTrue(TerminalShortcuts.isWindowClose(KeyEvent.VK_F4, ctrl = false, shift = false, alt = true, meta = false))
        assertFalse(TerminalShortcuts.isWindowClose(KeyEvent.VK_F4, ctrl = false, shift = false, alt = false, meta = false)) // F4 → shell
        assertFalse(TerminalShortcuts.isWindowClose(KeyEvent.VK_F4, ctrl = true, shift = false, alt = true, meta = false))
        assertFalse(TerminalShortcuts.isWindowClose(KeyEvent.VK_F4, ctrl = false, shift = true, alt = true, meta = false))
        assertFalse(TerminalShortcuts.isWindowClose(KeyEvent.VK_F3, ctrl = false, shift = false, alt = true, meta = false))
    }

    @Test fun aClaimedKeysReleaseGoesOnWhileAltIsHeld() {
        // Alt+Arrow (pane keys): Windows must see the arrow come up, or the Alt release opens the menu and eats a key
        assertFalse(TerminalShortcuts.consumeClaimedRelease(altDown = true))
        // Ctrl / Ctrl+Shift shortcuts: their release stays away from the terminal as before
        assertTrue(TerminalShortcuts.consumeClaimedRelease(altDown = false))
        // Alt let go before the arrow (Alt down, Right down, Alt up, Right up): still a chord for Windows
        assertFalse(TerminalShortcuts.consumeClaimedRelease(altDown = false, altAtPress = true))
    }

    @Test fun altChordEndsOnceAndNotAfterTheWindowLostFocus() {
        val a = TerminalShortcuts.AltChord()
        a.claimed(KeyEvent.VK_RIGHT, altDown = true)
        assertTrue(a.altReleased())                       // Alt up before the arrow: kept from Windows
        assertFalse(a.altReleased())                      // the next lone Alt tap goes through
        a.claimed(KeyEvent.VK_RIGHT, altDown = true)
        a.focusOwnerChanged(newOwnerIsTerminal = false, newOwnerIsNull = true)  // pane to pane: kept
        a.focusOwnerChanged(newOwnerIsTerminal = true, newOwnerIsNull = false)
        assertFalse(a.isEmpty)
        a.windowFocusLost()                               // Alt+Tab away mid chord
        assertFalse(a.altReleased())                      // back in the window: a lone Alt tap isn't eaten
        a.claimed(KeyEvent.VK_LEFT, altDown = true); a.released(KeyEvent.VK_LEFT)
        assertFalse(a.altReleased())                      // arrow came up first: nothing to keep
        a.claimed(KeyEvent.VK_LEFT, altDown = true)
        a.focusOwnerChanged(newOwnerIsTerminal = false, newOwnerIsNull = false) // a card took the focus
        assertFalse(a.altReleased())
        a.claimed(KeyEvent.VK_T, altDown = false)
        assertFalse(a.altReleased())                      // not an Alt chord
    }
}
