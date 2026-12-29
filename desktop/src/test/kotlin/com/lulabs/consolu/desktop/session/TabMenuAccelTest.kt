package com.lulabs.consolu.desktop.session

import org.junit.Assert.assertEquals
import org.junit.Test
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import javax.swing.KeyStroke

/** 0.1.21: the tab menu writes punctuation keys as Settings → Keyboard does ("Alt+Shift+=", not "Alt+Shift-Equals"). */
class TabMenuAccelTest {
    @Test fun punctuationShowsAsItsCharacter() {
        val m = InputEvent.ALT_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK
        val eq = TabMenu.shown(KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, m))
        assertEquals('=', eq.keyChar); assertEquals(0, eq.keyCode); assertEquals(m, eq.modifiers and m)
        assertEquals('-', TabMenu.shown(KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, m)).keyChar)
    }

    @Test fun lettersStayAsTheyAre() {
        val w = KeyStroke.getKeyStroke(KeyEvent.VK_W, InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK)
        assertEquals(w, TabMenu.shown(w))
    }
}
