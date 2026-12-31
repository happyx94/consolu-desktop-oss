package com.lulabs.consolu.desktop.term

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.awt.event.KeyEvent

/**
 * 1.2.0: split keys on keyboards that aren't US English. The tables are what Windows' MapVirtualKeyEx reports for each
 * layout's punctuation keys without Shift (scan code → character; dead keys left out).
 */
class LayoutKeysTest {
    companion object {
        // US English (00000409)
        val US = mapOf(0x29 to '`', 0x0C to '-', 0x0D to '=', 0x1A to '[', 0x1B to ']', 0x27 to ';', 0x28 to '\'', 0x2B to '\\', 0x33 to ',', 0x34 to '.', 0x35 to '/')
        // German (00000407): ´ and ^ are dead keys
        val DE = mapOf(0x0C to 'ß', 0x1A to 'ü', 0x1B to '+', 0x27 to 'ö', 0x28 to 'ä', 0x2B to '#', 0x33 to ',', 0x34 to '.', 0x35 to '-', 0x56 to '<')
        // French AZERTY (0000040C): - and the digits share the number row (6 types -), ^ is dead
        val FR = mapOf(0x29 to '²', 0x0C to ')', 0x0D to '=', 0x1B to '$', 0x27 to 'm', 0x28 to 'ù', 0x2B to '*', 0x33 to ',', 0x34 to ';', 0x35 to ':', 0x56 to '<')
        // Japanese (00000411): = and + only with Shift
        val JA = mapOf(0x0C to '-', 0x0D to '^', 0x7D to '\u00a5', 0x1A to '@', 0x1B to '[', 0x27 to ';', 0x28 to ':', 0x2B to ']', 0x33 to ',', 0x34 to '.', 0x35 to '/', 0x73 to '\\')
    }

    @Before fun setUp() { Keymap.resetForTest() }
    @After fun tearDown() { LayoutKeys.forceForTest(null); Keymap.resetForTest() }

    private val altShift = { code: Int -> KeyChord(code, alt = true, shift = true) }

    @Test fun usAndGermanNeedNothing() {
        for ((id, t) in listOf("00000409" to US, "00000407" to DE)) {
            val l = LayoutKeys.of(id, t)
            assertEquals(id, emptyList<KeyChord>(), LayoutKeys.extras(AppShortcut.SPLIT_RIGHT, l))
            assertEquals(id, emptyList<KeyChord>(), LayoutKeys.extras(AppShortcut.SPLIT_DOWN, l))
        }
        // German: its own + and - keys are VK_PLUS / VK_MINUS, both default split keys
        LayoutKeys.forceForTest(LayoutKeys.of("00000407", DE))
        assertEquals(AppShortcut.SPLIT_RIGHT, Keymap.lookup(altShift(KeyEvent.VK_PLUS)))
        assertEquals(AppShortcut.SPLIT_DOWN, Keymap.lookup(altShift(KeyEvent.VK_MINUS)))
    }

    @Test fun azertySplitsDownWithTheParenthesisKey() {
        val fr = LayoutKeys.of("0000040c", FR)
        assertTrue(fr.hasEquals); assertTrue(!fr.hasMinus)
        assertEquals(KeyEvent.VK_RIGHT_PARENTHESIS, fr.keyAtMinus)
        assertEquals(emptyList<KeyChord>(), LayoutKeys.extras(AppShortcut.SPLIT_RIGHT, fr))
        assertEquals(listOf(altShift(KeyEvent.VK_RIGHT_PARENTHESIS)), LayoutKeys.extras(AppShortcut.SPLIT_DOWN, fr))
        LayoutKeys.forceForTest(fr)
        assertEquals(AppShortcut.SPLIT_DOWN, Keymap.lookup(altShift(KeyEvent.VK_RIGHT_PARENTHESIS)))
        assertEquals(AppShortcut.SPLIT_RIGHT, Keymap.lookup(altShift(KeyEvent.VK_EQUALS)))
        assertEquals(listOf("Alt+Shift+-", "Alt+Shift+)"), Keymap.labels(AppShortcut.SPLIT_DOWN))
        // the user's own key replaces both
        Keymap.set(AppShortcut.SPLIT_DOWN, listOf(altShift(KeyEvent.VK_D)))
        assertNull(Keymap.lookup(altShift(KeyEvent.VK_RIGHT_PARENTHESIS)))
        Keymap.reset(AppShortcut.SPLIT_DOWN)
        assertEquals(AppShortcut.SPLIT_DOWN, Keymap.lookup(altShift(KeyEvent.VK_RIGHT_PARENTHESIS)))
        // setting exactly the shown defaults is "no change"
        Keymap.set(AppShortcut.SPLIT_DOWN, Keymap.defaults(AppShortcut.SPLIT_DOWN))
        assertTrue(!Keymap.isCustom(AppShortcut.SPLIT_DOWN))
        // removing the extra key (× on its chip) sticks: only Alt+Shift+- is left
        Keymap.set(AppShortcut.SPLIT_DOWN, Keymap.bindings(AppShortcut.SPLIT_DOWN) - altShift(KeyEvent.VK_RIGHT_PARENTHESIS))
        assertTrue(Keymap.isCustom(AppShortcut.SPLIT_DOWN))
        assertEquals(listOf("Alt+Shift+-"), Keymap.labels(AppShortcut.SPLIT_DOWN))
        assertNull(Keymap.lookup(altShift(KeyEvent.VK_RIGHT_PARENTHESIS)))
        Keymap.reset(AppShortcut.SPLIT_DOWN)
    }

    @Test fun japaneseSplitsRightWithTheCaretKey() {
        val ja = LayoutKeys.of("e0010411", JA)
        assertTrue(!ja.hasEquals && !ja.hasPlus && ja.hasMinus)
        assertEquals(listOf(altShift(KeyEvent.VK_CIRCUMFLEX)), LayoutKeys.extras(AppShortcut.SPLIT_RIGHT, ja))
        assertEquals(emptyList<KeyChord>(), LayoutKeys.extras(AppShortcut.SPLIT_DOWN, ja))
        LayoutKeys.forceForTest(ja)
        assertEquals(AppShortcut.SPLIT_RIGHT, Keymap.lookup(altShift(KeyEvent.VK_CIRCUMFLEX)))
        assertEquals("Alt+Shift+^", Keymap.labels(AppShortcut.SPLIT_RIGHT).last())
        // no other action shares the new key
        assertEquals(emptyMap<AppShortcut, Set<AppShortcut>>(), Keymap.conflicts())
    }

    @Test fun keysWithoutAJavaNameUseTheirCharacter() {
        val c = java.awt.Canvas()
        val ss = KeyEvent(c, KeyEvent.KEY_PRESSED, 0L, KeyEvent.ALT_DOWN_MASK or KeyEvent.SHIFT_DOWN_MASK, KeyEvent.VK_UNDEFINED, KeyEvent.CHAR_UNDEFINED)
        ss.setExtendedKeyCodeForTest(0x010000DF) // ß
        assertEquals(0x010000DF, KeyChord.keyCodeOf(ss))
        assertEquals(KeyChord(0x010000DF, alt = true, shift = true), KeyChord.of(ss))
        assertEquals("Alt+Shift+ß", KeyChord(0x010000DF, alt = true, shift = true).label)
        assertEquals(0x010000DF, LayoutKeys.javaKey('ß'))
        assertEquals(KeyEvent.VK_RIGHT_PARENTHESIS, LayoutKeys.javaKey(')'))
        assertEquals(KeyEvent.VK_CIRCUMFLEX, LayoutKeys.javaKey('^'))
        assertEquals(KeyEvent.VK_MINUS, LayoutKeys.javaKey('-'))
        // a letter with an accent (Hungarian ó in the US = place) gets the code AWT reports for it
        assertEquals(KeyEvent.getExtendedKeyCodeForChar('ó'.code), LayoutKeys.javaKey('ó'))
        // Ctrl+Alt on such a key types an AltGr character: not offered as an app key
        assertEquals(Keymap.Verdict.SHELL_KEY, Keymap.check(KeyChord(0x010000DF, ctrl = true, alt = true)).verdict)
        // stored and read back like any other key
        assertEquals(KeyChord(0x010000DF, ctrl = true, alt = true), KeyChord.decode(KeyChord(0x010000DF, ctrl = true, alt = true).encode()))
    }

    @Test fun deadOrMissingKeysAddNothing() {
        // a layout with no key at the US - place and no - key: nothing to offer, nothing breaks
        val l = LayoutKeys.of("x", mapOf(0x0D to '='))
        assertEquals(emptyList<KeyChord>(), LayoutKeys.extras(AppShortcut.SPLIT_DOWN, l))
    }
}

/** KeyEvent has no public setter for the extended code; tests set the private field. */
private fun KeyEvent.setExtendedKeyCodeForTest(code: Int) {
    val f = KeyEvent::class.java.getDeclaredField("extendedKeyCode")
    f.isAccessible = true
    f.setLong(this, code.toLong())
}

/** 1.2.0 Save output: trailing empty rows go, Windows line ends. */
class OutputTextTest {
    @Test fun text() {
        assertEquals("a\r\n  b\r\n", SessionLogs.outputText("a  \n  b\n\n\n   \n", "\r\n"))
        assertEquals("", SessionLogs.outputText("\n\n", "\r\n"))
        assertEquals("x\n\ny\n", SessionLogs.outputText("x\n\ny", "\n"))
    }
}
