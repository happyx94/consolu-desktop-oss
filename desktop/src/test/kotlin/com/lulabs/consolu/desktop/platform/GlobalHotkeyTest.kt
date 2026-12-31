package com.lulabs.consolu.desktop.platform

import org.junit.Assert.assertEquals
import org.junit.Test

class GlobalHotkeyTest {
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
}
