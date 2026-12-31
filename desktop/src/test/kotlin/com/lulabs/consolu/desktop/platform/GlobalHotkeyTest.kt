package com.lulabs.consolu.desktop.platform

import org.junit.Assert.assertEquals
import org.junit.Test

class GlobalHotkeyTest {
    @Test fun takenAgainAfterALayoutChange() {
        val g = GlobalHotkey
        // same key on the same layout: nothing to do
        assertEquals(false, g.needsReapply(g.WIN, GlobalHotkey.Status.ON, 0xC0, 0xC0, altGrNow = false))
        // the key left of 1 is another virtual key now (US -> German ^): register again
        assertEquals(true, g.needsReapply(g.WIN, GlobalHotkey.Status.ON, 0xC0, 0xDC, altGrNow = false))
        // Ctrl+Alt on a layout where AltGr + that key types: give it back
        assertEquals(true, g.needsReapply(g.CTRL_ALT, GlobalHotkey.Status.ON, 0xC0, 0xC0, altGrNow = true))
        assertEquals(false, g.needsReapply(g.WIN, GlobalHotkey.Status.ON, 0xC0, 0xC0, altGrNow = true))
        // left alone for AltGr, and the new layout no longer types with it: take it now
        assertEquals(true, g.needsReapply(g.CTRL_ALT, GlobalHotkey.Status.ALTGR, 0, 0xC0, altGrNow = false))
        assertEquals(false, g.needsReapply(g.CTRL_ALT, GlobalHotkey.Status.ALTGR, 0, 0xC0, altGrNow = true))
        // another app held it: try again
        assertEquals(true, g.needsReapply(g.WIN, GlobalHotkey.Status.IN_USE, 0, 0xC0, altGrNow = false))
        // off / unsupported: never
        assertEquals(false, g.needsReapply(g.OFF, GlobalHotkey.Status.IN_USE, 0, 0xC0, altGrNow = false))
        assertEquals(false, g.needsReapply(g.WIN, GlobalHotkey.Status.UNSUPPORTED, 0, 0xC0, altGrNow = false))
    }

    @Test fun modifiersPerChoice() {
        assertEquals(0, GlobalHotkey.modifiers(GlobalHotkey.OFF))
        assertEquals(0x8 or 0x4000, GlobalHotkey.modifiers(GlobalHotkey.WIN))
        assertEquals(0x2 or 0x1 or 0x4000, GlobalHotkey.modifiers(GlobalHotkey.CTRL_ALT))
        assertEquals(0, GlobalHotkey.modifiers("nonsense"))
    }

    @Test fun labelsUseTheKeyThisKeyboardTypes() {
        assertEquals("Win+`", GlobalHotkey.label(GlobalHotkey.WIN, "`"))
        assertEquals("Ctrl+Alt+^", GlobalHotkey.label(GlobalHotkey.CTRL_ALT, "^"))
        assertEquals("", GlobalHotkey.label(GlobalHotkey.OFF, "`"))
    }

    @Test fun unknownValuesMeanOff() {
        assertEquals(GlobalHotkey.OFF, GlobalHotkey.normalize(null))
        assertEquals(GlobalHotkey.OFF, GlobalHotkey.normalize("f12"))
        assertEquals(GlobalHotkey.WIN, GlobalHotkey.normalize("win"))
    }

    @Test fun offAndNonWindowsNeverRegister() {
        GlobalHotkey.apply(GlobalHotkey.OFF) {}
        assertEquals(GlobalHotkey.Status.OFF, GlobalHotkey.status)
        if (!Platform.isWindows) {
            GlobalHotkey.apply(GlobalHotkey.CTRL_ALT) {}
            assertEquals(GlobalHotkey.Status.UNSUPPORTED, GlobalHotkey.status)
            GlobalHotkey.apply(GlobalHotkey.OFF) {}
            assertEquals(GlobalHotkey.Status.OFF, GlobalHotkey.status)
        }
    }

    @Test fun recheckRunsAtMostOncePerGap() {
        assertEquals(true, GlobalHotkey.recheckDue(10_000, 0))                    // never ran
        assertEquals(false, GlobalHotkey.recheckDue(10_050, 10_000))              // the second focus event of the same switch
        assertEquals(true, GlobalHotkey.recheckDue(10_000 + GlobalHotkey.RECHECK_GAP_MS, 10_000))
        assertEquals(true, GlobalHotkey.recheckDue(5_000, 10_000))                // clock went back
    }
}
