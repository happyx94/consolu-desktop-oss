package com.lulabs.consolu.desktop.uic

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.desktop.platform.DesktopPrefs
import com.lulabs.consolu.desktop.platform.DesktopPrefsStore
import com.lulabs.consolu.desktop.sftp.DropFiles
import com.lulabs.consolu.desktop.term.TermColors
import com.lulabs.consolu.desktop.term.TermLinks
import com.lulabs.consolu.desktop.term.TermThemes
import com.lulabs.consolu.desktop.term.TerminalPrefs
import com.lulabs.consolu.desktop.term.TerminalShortcuts
import com.lulabs.consolu.desktop.ui.hosts.HostOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.event.KeyEvent
import java.io.File
import java.nio.file.Files

/** 0.1.7: terminal themes, Ctrl+digit policy, link rule, host sort / folded groups, drop parsing. */
class UiCModelTest {
    private fun lum(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch(c shr 16 and 255) + 0.7152 * ch(c shr 8 and 255) + 0.0722 * ch(c and 255)
    }
    private fun ratio(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    @Test fun themesAreCompleteAndReadable() {
        assertTrue(TermThemes.ALL.size in 4..8)
        assertEquals(TermThemes.ALL.size, TermThemes.ALL.map { it.id }.toSet().size)
        for (th in TermThemes.ALL) {
            val c = th.colors
            assertEquals(th.id, 16, c.ansi.size)
            // body text: Solarized's published fg sits at ~4.1:1 on its light page, so the floor is 4.0
            assertTrue("${th.id} fg ${ratio(c.fg, c.bg)}", ratio(c.fg, c.bg) >= 4.0)
            assertTrue("${th.id} selection ${ratio(c.selFg, c.selBg)}", ratio(c.selFg, c.selBg) >= 4.5)
            assertEquals(th.id, c.dark, lum(c.bg) < 0.2)
        }
    }

    @Test fun autoFollowsTheApp() {
        assertSame(TermColors.DARK, TermThemes.resolve(TermThemes.AUTO, true))
        assertSame(TermColors.LIGHT, TermThemes.resolve(TermThemes.AUTO, false))
        assertSame(TermThemes.DRACULA.colors, TermThemes.resolve("dracula", false))
        assertSame(TermColors.LIGHT, TermThemes.resolve("no-such-theme", false))
        assertEquals(TermThemes.AUTO, TermThemes.PICKER.first().first)
    }

    @Test fun ctrlDigitPolicy() {
        val s = TerminalShortcuts
        assertEquals(3, s.tabDigit(KeyEvent.VK_3, ctrl = true, shift = false, otherMods = false, enabled = true))
        assertEquals(9, s.tabDigit(KeyEvent.VK_NUMPAD9, true, false, false, true))
        assertNull("switch off = the shell gets it", s.tabDigit(KeyEvent.VK_3, true, false, false, false))
        assertNull("no Ctrl", s.tabDigit(KeyEvent.VK_3, false, false, false, true))
        assertNull("Ctrl+Shift+3", s.tabDigit(KeyEvent.VK_3, true, true, false, true))
        assertNull("AltGr / Alt", s.tabDigit(KeyEvent.VK_3, true, false, true, true))
        assertNull("Ctrl+0 is not a tab", s.tabDigit(KeyEvent.VK_0, true, false, false, true))
        assertNull("plain Ctrl letters stay the shell's", s.tabDigit(KeyEvent.VK_F, true, false, false, true))
    }

    @Test fun linksNeedCtrl() {
        val line = "see https://example.com/a?b=1, then ftp://x.y/z and file:///C:/Windows/calc.exe."
        assertEquals("web links only", listOf("https://example.com/a?b=1"), TermLinks.find(line).map { it.second })
        val c = java.awt.Canvas()
        fun click(mods: Int) = java.awt.event.MouseEvent(c, java.awt.event.MouseEvent.MOUSE_CLICKED, 0L, mods, 1, 1, 1, false, java.awt.event.MouseEvent.BUTTON1)
        assertFalse(TermLinks.shouldFollow(click(0)))
        assertTrue(TermLinks.shouldFollow(click(java.awt.event.InputEvent.CTRL_DOWN_MASK)))
        assertTrue("menu / code", TermLinks.shouldFollow(null))
    }

    /** Every link the terminal opens (Ctrl+click, OSC 8, "Open link" on a selection) goes through TermLinks.isSafe. */
    @Test fun linkOpenerOnlyOpensWebLinks() {
        for (ok in listOf("https://example.com", "http://10.0.0.5:8080/x?y=1#z", "HTTPS://Example.com/a"))
            assertTrue(ok, TermLinks.isSafe(ok))
        for (bad in listOf("file:///C:/Windows/System32/calc.exe", "file://server/share/x.exe", "\\\\server\\share\\x.exe",
            "javascript:alert(1)", "ms-msdt:/id PCWDiagnostic", "search-ms:query=x", "ftp://x.y/z", "ssh://root@host",
            "cmd.exe /c calc", "https://", "https:///path", "http://a b.com", "https://x.com/\u0000", "mailto:a@b.c", "", "https://x.com/" + "a".repeat(3000)))
            assertFalse(bad, TermLinks.isSafe(bad))
        val opened = java.util.concurrent.LinkedBlockingQueue<String>()
        val caller = Thread.currentThread()
        var onCaller = true
        assertFalse(TermLinks.open("file:///etc/passwd") { opened.add(it) })
        assertTrue(TermLinks.open("https://example.com/") { onCaller = Thread.currentThread() === caller; opened.add(it) })
        assertEquals("https://example.com/", opened.poll(5, java.util.concurrent.TimeUnit.SECONDS))
        assertFalse("opened off the calling (UI) thread", onCaller)
        assertNull(opened.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS))
    }

    @Test fun terminalPrefsRoundTrip() {
        val dir = Files.createTempDirectory("tp").toFile()
        try {
            val p = TerminalPrefs.init(dir)
            assertEquals(TermThemes.AUTO, p.values.theme)
            assertEquals(TerminalPrefs.BELL_FLASH, p.values.bell)
            assertEquals(TerminalPrefs.RIGHT_MENU, p.values.rightClick)
            assertFalse(p.values.ligatures); assertTrue(p.values.ctrlDigitTabs)
            p.update { it.copy(theme = "solarizeddark", ligatures = true, bell = "off", rightClick = "paste", ctrlDigitTabs = false) }
            val tmp = Files.createTempDirectory("tp-other").toFile()
            TerminalPrefs.init(tmp); tmp.deleteRecursively()
            val p2 = TerminalPrefs.init(dir)
            val q = p2.values
            assertEquals("solarizeddark", q.theme); assertTrue(q.ligatures); assertEquals("off", q.bell); assertEquals("paste", q.rightClick); assertFalse(q.ctrlDigitTabs)
            p2.update { it.copy(theme = "bogus", bell = "loud", rightClick = "x") }
            assertEquals(TermThemes.AUTO, p2.values.theme); assertEquals(TerminalPrefs.BELL_FLASH, p2.values.bell); assertEquals(TerminalPrefs.RIGHT_MENU, p2.values.rightClick)
        } finally { dir.deleteRecursively() }
    }

    @Test fun hostSortAndFoldedGroupsPersist() {
        val a = Host(id = "a", name = "zeta", hostname = "z", port = 22, username = "u", lastConnectedAt = 300)
        val b = Host(id = "b", name = "Alpha", hostname = "a", port = 22, username = "u", lastConnectedAt = 100)
        val c = Host(id = "c", name = "mid", hostname = "m", port = 22, username = "u", pinned = true)
        val recent = listOf(c, a, b)
        assertEquals(recent, HostOrder.sort(recent, DesktopPrefs.SORT_RECENT))
        assertEquals(listOf("c", "b", "a"), HostOrder.sort(recent, DesktopPrefs.SORT_NAME).map { it.id })

        val dir = Files.createTempDirectory("dp").toFile()
        try {
            DesktopPrefsStore(dir).update { it.copy(hostSort = DesktopPrefs.SORT_NAME, collapsedGroups = setOf("prod", "")) }
            val back = DesktopPrefsStore(dir).get()
            assertEquals(DesktopPrefs.SORT_NAME, back.hostSort)
            assertEquals(setOf("prod", ""), back.collapsedGroups)
            assertEquals(DesktopPrefs.SORT_RECENT, DesktopPrefsStore(Files.createTempDirectory("dp2").toFile()).get().hostSort)
        } finally { dir.deleteRecursively() }
    }

    @Test fun dropFilesFromExplorerAndUriLists() {
        val f1 = File("C:/Users/x/a.txt"); val f2 = File("/tmp/b c.bin")
        val explorer = object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
            override fun isDataFlavorSupported(f: DataFlavor) = f == DataFlavor.javaFileListFlavor
            override fun getTransferData(f: DataFlavor): Any = listOf(f1, f2)
        }
        assertEquals(listOf(f1, f2), DropFiles.extract(explorer))
        val uri = DataFlavor("text/uri-list;class=java.lang.String")
        val nautilus = object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(uri)
            override fun isDataFlavorSupported(f: DataFlavor) = f == uri
            override fun getTransferData(f: DataFlavor): Any = "# comment\r\nfile:///tmp/b%20c.bin\r\nhttps://not.a.file/\r\n"
        }
        assertEquals(listOf(File("/tmp/b c.bin")), DropFiles.extract(nautilus))
        assertNull("plain text is not a file drop", DropFiles.extract(StringSelection("hello")))
        val empty = object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
            override fun isDataFlavorSupported(f: DataFlavor) = true
            override fun getTransferData(f: DataFlavor): Any = emptyList<File>()
        }
        assertNull(DropFiles.extract(empty))
    }
}
