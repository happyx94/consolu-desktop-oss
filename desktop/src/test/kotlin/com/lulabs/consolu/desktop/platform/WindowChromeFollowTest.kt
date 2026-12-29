package com.lulabs.consolu.desktop.platform

import com.sun.jna.Native
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import java.awt.GraphicsEnvironment
import javax.swing.JDialog
import javax.swing.JFrame
import javax.swing.JWindow
import javax.swing.SwingUtilities

/**
 * 0.1.11: every decorated window the app opens (Trust-server / Replace-or-skip / Unsaved-changes dialogs, editor windows)
 * gets the app's title bar, and a theme switch restyles the open ones. Runs via :desktop:windowChromeTest (non-headless); on Windows CI it reads the real
 * DWMWA_USE_IMMERSIVE_DARK_MODE value back from the dialog's HWND.
 */
class WindowChromeFollowTest {
    private interface Dwm : StdCallLibrary {
        fun DwmGetWindowAttribute(hwnd: WinDef.HWND, attr: Int, value: IntByReference, size: Int): Int
    }

    private fun <T> edt(f: () -> T): T { var r: T? = null; SwingUtilities.invokeAndWait { r = f() }; @Suppress("UNCHECKED_CAST") return r as T }

    private fun darkOf(w: java.awt.Window): Int? {
        if (!Platform.isWindows) return null
        val v = IntByReference(-1)
        val hr = Native.load("dwmapi", Dwm::class.java).DwmGetWindowAttribute(WinDef.HWND(Native.getWindowPointer(w)), 20, v, 4)
        return if (hr == 0) v.value else null
    }

    @Test fun dialogsAndEditorWindowsFollowTheTheme() {
        assumeFalse("needs a display", GraphicsEnvironment.isHeadless())
        val main = edt { JFrame("main").apply { setSize(400, 300); isVisible = true } }
        val popup = edt { JWindow(main).apply { setSize(50, 50); isVisible = true } }
        val card = edt { JDialog(main).apply { isUndecorated = true; setSize(50, 50); isVisible = true } }
        try {
            edt { WindowChrome.follow(main, true, 0x151A21, 0xE6E6E6, 0x2A313A) }
            // opened after follow(): the window-open hook styles it
            val dialog = edt { JDialog(main, "Trust this server?").apply { setSize(300, 200); isVisible = true } }
            val editor = edt { JFrame("notes.txt").apply { setSize(300, 200); isVisible = true } }
            val deadline = System.currentTimeMillis() + 5000
            while (System.currentTimeMillis() < deadline && !(dialog in WindowChrome.styled && editor in WindowChrome.styled)) Thread.sleep(20)
            edt { }
            assertTrue("dialog styled", dialog in WindowChrome.styled)
            assertTrue("editor window styled", editor in WindowChrome.styled)
            assertTrue("main styled", main in WindowChrome.styled)
            assertFalse("popup has no caption", popup in WindowChrome.styled)
            assertFalse("undecorated card has no caption", card in WindowChrome.styled)
            darkOf(dialog)?.let { assertEquals("dialog dark caption", 1, it) }
            darkOf(editor)?.let { assertEquals("editor dark caption", 1, it) }
            // live switch to light restyles the open ones
            edt { WindowChrome.follow(main, false, 0xFFFFFF, 0x1A1A1A, 0xDDDDDD) }
            darkOf(dialog)?.let { assertEquals("dialog back to light", 0, it) }
            darkOf(editor)?.let { assertEquals("editor back to light", 0, it) }
            edt { dialog.dispose(); editor.dispose() }
        } finally {
            edt { card.dispose(); popup.dispose(); main.dispose() }
        }
    }
}
