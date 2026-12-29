package com.lulabs.consolu.desktop.term

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.awt.event.KeyEvent
import java.nio.file.Files

class KeymapTest {
    private val ctrlShiftD = KeyChord(KeyEvent.VK_D, ctrl = true, shift = true)

    @Before fun clean() = Keymap.resetForTest()
    @After fun after() = Keymap.resetForTest()

    @Test fun defaults() {
        assertEquals(AppShortcut.DISCONNECT, Keymap.lookup(ctrlShiftD))
        assertEquals(AppShortcut.SPLIT_RIGHT, Keymap.lookup(KeyChord(KeyEvent.VK_EQUALS, shift = true, alt = true)))
        assertEquals(AppShortcut.SPLIT_RIGHT, Keymap.lookup(KeyChord(KeyEvent.VK_PLUS, shift = true, alt = true)))
        assertEquals(AppShortcut.SPLIT_DOWN, Keymap.lookup(KeyChord.of(KeyEvent.VK_SUBTRACT, false, true, true)))
        assertEquals(AppShortcut.FOCUS_LEFT, Keymap.lookup(KeyChord(KeyEvent.VK_LEFT, alt = true)))
        assertEquals(AppShortcut.FOCUS_LEFT, Keymap.lookup(KeyChord(KeyEvent.VK_LEFT, ctrl = true, alt = true)))
        assertEquals(AppShortcut.RESIZE_UP, Keymap.lookup(KeyChord(KeyEvent.VK_UP, shift = true, alt = true)))
        assertEquals(AppShortcut.ZOOM_PANE, Keymap.lookup(KeyChord(KeyEvent.VK_Z, ctrl = true, shift = true)))
        assertEquals(emptyList<KeyChord>(), Keymap.bindings(AppShortcut.DUPLICATE))
        assertEquals("", Keymap.label(AppShortcut.DUPLICATE))
        assertEquals("Alt+Shift+=", Keymap.label(AppShortcut.SPLIT_RIGHT))
        assertTrue("defaults never clash", Keymap.conflicts().isEmpty())
        // every action has meta and a label key
        for (a in AppShortcut.values()) assertTrue(a.name, Keymap.META[a] != null)
        // plain typing keys and Ctrl+C / Ctrl+D are nobody's
        assertNull(Keymap.lookup(KeyChord(KeyEvent.VK_D, ctrl = true)))
        assertNull(Keymap.lookup(KeyChord(KeyEvent.VK_C, ctrl = true)))
        assertNull(Keymap.lookup(null))
        assertNull(KeyChord.of(KeyEvent.VK_SHIFT, false, true, false))
        assertNull(KeyChord.of(KeyEvent.VK_Q, true, false, true, altGraphOrMeta = true))
    }

    @Test fun duplicateOnCtrlShiftDWinsAndWarns() {
        Keymap.set(AppShortcut.DUPLICATE, listOf(ctrlShiftD))
        assertEquals("the newest binding wins the shared key", AppShortcut.DUPLICATE, Keymap.lookup(ctrlShiftD))
        assertEquals(mapOf(AppShortcut.DUPLICATE to setOf(AppShortcut.DISCONNECT), AppShortcut.DISCONNECT to setOf(AppShortcut.DUPLICATE)), Keymap.conflicts())
        // "Move it here": Disconnect loses it, nothing clashes
        Keymap.take(ctrlShiftD, AppShortcut.DISCONNECT)
        assertTrue(Keymap.conflicts().isEmpty())
        assertEquals(emptyList<KeyChord>(), Keymap.bindings(AppShortcut.DISCONNECT))
        assertEquals(AppShortcut.DUPLICATE, Keymap.lookup(ctrlShiftD))
        Keymap.reset(AppShortcut.DISCONNECT)
        assertEquals(listOf(ctrlShiftD), Keymap.bindings(AppShortcut.DISCONNECT))
        Keymap.resetAll()
        assertEquals(AppShortcut.DISCONNECT, Keymap.lookup(ctrlShiftD))
        assertFalse(Keymap.isCustom(AppShortcut.DUPLICATE))
    }

    @Test fun rebindReplacesTheOldKey() {
        val f9 = KeyChord(KeyEvent.VK_F9, ctrl = true, shift = true)
        Keymap.set(AppShortcut.FILES, listOf(f9))
        assertEquals(AppShortcut.FILES, Keymap.lookup(f9))
        assertNull("the old Ctrl+Shift+E no longer opens Files", Keymap.lookup(KeyChord(KeyEvent.VK_E, ctrl = true, shift = true)))
        assertEquals("Ctrl+Shift+F9", Keymap.label(AppShortcut.FILES))
        // setting it back to the defaults is the same as reset
        Keymap.set(AppShortcut.FILES, Keymap.META[AppShortcut.FILES]!!.defaults)
        assertFalse(Keymap.isCustom(AppShortcut.FILES))
    }

    @Test fun savedAndLoaded() {
        val dir = Files.createTempDirectory("keymap").toFile()
        try {
            Keymap.init(dir)
            Keymap.set(AppShortcut.DUPLICATE, listOf(ctrlShiftD))
            Keymap.set(AppShortcut.ZOOM_PANE, emptyList())
            assertTrue(java.io.File(dir, Keymap.FILE).isFile)
            Keymap.resetForTest()
            assertEquals(AppShortcut.DISCONNECT, Keymap.lookup(ctrlShiftD))
            Keymap.init(dir)
            assertEquals(AppShortcut.DUPLICATE, Keymap.lookup(ctrlShiftD))
            assertEquals(emptyList<KeyChord>(), Keymap.bindings(AppShortcut.ZOOM_PANE))
            assertTrue(Keymap.isCustom(AppShortcut.ZOOM_PANE))
            // a broken file is ignored, never a crash
            Keymap.resetForTest()
            java.io.File(dir, Keymap.FILE).writeText("order=NOPE,FILES\nkey.FILES=ctrl+banana\nkey.NOPE=1\n")
            Keymap.init(dir)
            assertEquals(AppShortcut.FILES, Keymap.lookup(KeyChord(KeyEvent.VK_E, ctrl = true, shift = true)).let { it ?: AppShortcut.FILES })
        } finally { Keymap.resetForTest(); dir.deleteRecursively() }
    }

    @Test fun encodeDecode() {
        for (k in listOf(ctrlShiftD, KeyChord(KeyEvent.VK_LEFT, ctrl = true, alt = true), KeyChord(KeyEvent.VK_F5))) assertEquals(k, KeyChord.decode(k.encode()))
        assertNull(KeyChord.decode("ctrl+meta+5")); assertNull(KeyChord.decode("")); assertNull(KeyChord.decode("ctrl+x"))
    }

    @Test fun captureVerdicts() {
        fun v(k: KeyChord) = Keymap.check(k).verdict
        assertEquals(Keymap.Verdict.SHELL_KEY, v(KeyChord(KeyEvent.VK_D, ctrl = true)))
        assertEquals(Keymap.Verdict.SHELL_KEY, v(KeyChord(KeyEvent.VK_F, ctrl = true)))
        assertEquals(Keymap.Verdict.SHELL_KEY, v(KeyChord(KeyEvent.VK_B, alt = true)))
        assertEquals(Keymap.Verdict.SHELL_KEY, v(KeyChord(KeyEvent.VK_F5)))
        assertEquals(Keymap.Verdict.RESERVED, v(KeyChord(KeyEvent.VK_C, ctrl = true)))       // copy
        assertEquals(Keymap.Verdict.RESERVED, v(KeyChord(KeyEvent.VK_V, ctrl = true, shift = true)))
        assertEquals(Keymap.Verdict.RESERVED, v(KeyChord(KeyEvent.VK_3, ctrl = true)))
        assertEquals(Keymap.Verdict.RESERVED, v(KeyChord(KeyEvent.VK_F4, alt = true)))
        assertEquals(Keymap.Verdict.TYPING, v(KeyChord(KeyEvent.VK_A)))
        assertEquals(Keymap.Verdict.TYPING, v(KeyChord(KeyEvent.VK_A, shift = true)))
        assertEquals(Keymap.Verdict.OK, v(ctrlShiftD))
        assertEquals(Keymap.Verdict.OK, v(KeyChord(KeyEvent.VK_EQUALS, shift = true, alt = true)))
        assertEquals(Keymap.Verdict.OK, v(KeyChord(KeyEvent.VK_LEFT, alt = true)))
        // every default is acceptable without a warning (or is a deliberate shell-safe pick)
        for ((a, m) in Keymap.META) for (k in m.defaults) assertTrue("$a ${k.label} ${v(k)}", v(k) == Keymap.Verdict.OK)
    }

    @Test fun loadDropsReservedTypingAndUnconfirmedShellKeys() {
        val dir = java.nio.file.Files.createTempDirectory("consolu-keys").toFile()
        try {
            val f = java.io.File(dir, Keymap.FILE)
            f.writeText(listOf(
                "order=FIND,FILES,FORWARDS,PALETTE,SETTINGS",
                "key.FIND=67",                  // plain C: typing
                "key.FILES=ctrl+67",            // Ctrl+C: copy / interrupt, reserved
                "key.FORWARDS=ctrl+68",         // Ctrl+D with no confirm mark: the shell's
                "key.PALETTE=ctrl+70!",         // Ctrl+F bound anyway in Settings: kept
                "key.SETTINGS=ctrl+shift+75,ctrl+alt+shift+116", // Ctrl+Shift+K (clear) reserved; Ctrl+Alt+Shift+F5 is fine
            ).joinToString("\n"))
            val m = Keymap.loadForTest(f).toMap()
            // nothing usable left: the action keeps its default keys (no override)
            assertNull(m[AppShortcut.FIND])
            assertNull(m[AppShortcut.FILES])
            assertNull(m[AppShortcut.FORWARDS])
            assertEquals(listOf(KeyChord(KeyEvent.VK_F, ctrl = true)), m[AppShortcut.PALETTE])
            assertEquals(listOf(KeyChord(KeyEvent.VK_F5, ctrl = true, shift = true, alt = true)), m[AppShortcut.SETTINGS])
            // what the app saves comes back as it was, shell keys included
            val mine = listOf(AppShortcut.FIND to listOf(KeyChord(KeyEvent.VK_F, ctrl = true)), AppShortcut.ZOOM_PANE to listOf(KeyChord(KeyEvent.VK_Z, ctrl = true, shift = true)))
            assertEquals(mine, Keymap.roundTripForTest(mine, dir))
        } finally { dir.deleteRecursively() }
    }
}
