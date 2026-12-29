package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.event.KeyEvent

/** 0.1.15 terminal keymap (copy / paste / zoom), URL detector, zoom clamp, notify throttle and the OSC notify scanner. */
class TerminalKeymapTest {
    private fun clip(code: Int, ctrl: Boolean = true, shift: Boolean = false, other: Boolean = false, sel: Boolean = false, literal: Boolean = false) =
        TerminalKeymap.clipAction(code, ctrl, shift, other, sel, literal)

    @Test fun pasteKeys() {
        assertEquals("Ctrl+V pastes", ClipAction.PASTE, clip(KeyEvent.VK_V))
        assertEquals("Ctrl+Shift+V pastes", ClipAction.PASTE, clip(KeyEvent.VK_V, shift = true))
        assertEquals("Shift+Insert pastes", ClipAction.PASTE, clip(KeyEvent.VK_INSERT, ctrl = false, shift = true))
        assertNull("Ctrl+V with the ^V setting goes to the shell", clip(KeyEvent.VK_V, literal = true))
        assertEquals("Ctrl+Shift+V still pastes with the ^V setting", ClipAction.PASTE, clip(KeyEvent.VK_V, shift = true, literal = true))
        assertNull("plain V", clip(KeyEvent.VK_V, ctrl = false))
        assertNull("Shift+V is a capital V", clip(KeyEvent.VK_V, ctrl = false, shift = true))
        assertNull("Ctrl+Alt+V / AltGr+V (layouts) never paste", clip(KeyEvent.VK_V, other = true))
        assertNull("Ctrl+Shift+Insert", clip(KeyEvent.VK_INSERT, shift = true))
        assertNull("plain Insert", clip(KeyEvent.VK_INSERT, ctrl = false))
    }

    @Test fun copyKeys() {
        assertNull("Ctrl+C without a selection = interrupt (shell)", clip(KeyEvent.VK_C))
        assertEquals("Ctrl+C with a selection copies", ClipAction.COPY, clip(KeyEvent.VK_C, sel = true))
        assertEquals("Ctrl+Shift+C always copies", ClipAction.COPY, clip(KeyEvent.VK_C, shift = true))
        assertEquals(ClipAction.COPY, clip(KeyEvent.VK_C, shift = true, sel = true))
        assertEquals("Ctrl+Insert copies", ClipAction.COPY, clip(KeyEvent.VK_INSERT))
        assertEquals(ClipAction.COPY, clip(KeyEvent.VK_INSERT, sel = true))
        assertNull("Ctrl+Alt+C", clip(KeyEvent.VK_C, other = true, sel = true))
        assertNull("C alone", clip(KeyEvent.VK_C, ctrl = false, sel = true))
        assertNull("other Ctrl letters stay the shell's", clip(KeyEvent.VK_D, sel = true))
    }

    @Test fun zoomKeys() {
        fun z(code: Int, shift: Boolean = false, ctrl: Boolean = true, other: Boolean = false) = TerminalKeymap.zoomStep(code, ctrl, shift, other)
        assertEquals(1, z(KeyEvent.VK_EQUALS)); assertEquals("Ctrl++ on US = Ctrl+Shift+=", 1, z(KeyEvent.VK_EQUALS, shift = true))
        assertEquals(1, z(KeyEvent.VK_ADD)); assertEquals(1, z(KeyEvent.VK_PLUS))
        assertEquals(-1, z(KeyEvent.VK_MINUS)); assertEquals(-1, z(KeyEvent.VK_SUBTRACT))
        assertEquals(0, z(KeyEvent.VK_0)); assertEquals(0, z(KeyEvent.VK_NUMPAD0))
        assertNull("Ctrl+Shift+- (Ctrl+_) stays the shell's", z(KeyEvent.VK_MINUS, shift = true))
        assertNull("no Ctrl", z(KeyEvent.VK_EQUALS, ctrl = false))
        assertNull("AltGr", z(KeyEvent.VK_0, other = true))
        assertNull("Ctrl+1 is a tab, not zoom", z(KeyEvent.VK_1))
    }

    @Test fun zoomClampsAndResets() {
        assertEquals(14, TermZoom.next(13, 1)); assertEquals(12, TermZoom.next(13, -1))
        assertEquals(TermZoom.DEFAULT, TermZoom.next(30, 0))
        assertEquals(36, TermZoom.next(36, 1)); assertEquals(8, TermZoom.next(8, -1))
        assertEquals("clamp an out-of-range size", 36, TermZoom.next(50, -1))
        assertEquals(8, TerminalPrefs.MIN_SIZE); assertEquals(36, TerminalPrefs.MAX_SIZE)
        // every step visible: sizes with the same cell are skipped; reset and limits unchanged
        val cell = { pt: Int -> pt / 2 }          // 13 and 12 share a cell, 14 and 15 too
        assertEquals(14, TermZoom.visibleNext(13, 1, cell))
        assertEquals(11, TermZoom.visibleNext(13, -1, cell))
        assertEquals(36, TermZoom.visibleNext(36, 1, cell))
        assertEquals(TermZoom.DEFAULT, TermZoom.visibleNext(30, 0, cell))
        assertEquals("gives up after a few sizes", 19, TermZoom.visibleNext(13, 1) { 0 })
        val w = TermZoom.Wheel()
        assertEquals("one notch up = bigger", 1, w.steps(-1.0))
        assertEquals("one notch down = smaller", -1, w.steps(1.0))
        assertEquals("touchpad fractions add up", 0, w.steps(-0.4)); assertEquals(0, w.steps(-0.4)); assertEquals(1, w.steps(-0.4))
    }

    @Test fun notifyThrottleOnePerTabPer10s() {
        var now = 1_000L
        val t = NotifyThrottle(10_000) { now }
        assertTrue(t.allow("a")); assertFalse(t.allow("a")); assertTrue("other tab", t.allow("b"))
        now += 9_999; assertFalse(t.allow("a"))
        now += 1; assertTrue(t.allow("a"))
        t.forget("b"); assertTrue(t.allow("b"))
    }

    @Test fun copiedLinesLoseTrailingSpaces() {
        assertEquals("ls -la\nfoo", CopyText.trimLines("ls -la    \nfoo   "))
        assertEquals("a\n\nb\n", CopyText.trimLines("a  \n   \nb \n"))
        assertEquals("  indented kept", CopyText.trimLines("  indented kept  "))
        assertEquals("crlf\r\nx", CopyText.trimLines("crlf  \r\nx "))
        assertEquals("", CopyText.trimLines(""))
    }

    // ---------------------------------------------------------------------------------------------- URL detector
    private fun urls(line: String) = TermLinks.find(line).map { it.second }

    @Test fun urlTrailingPunctuation() {
        assertEquals(listOf("https://example.com/a"), urls("see https://example.com/a."))
        assertEquals(listOf("https://example.com/a"), urls("https://example.com/a, then"))
        assertEquals(listOf("https://example.com/a?b=1&c=2"), urls("go to https://example.com/a?b=1&c=2;"))
        assertEquals(listOf("https://example.com/x"), urls("'https://example.com/x'"))
        assertEquals(listOf("https://example.com/x"), urls("\"https://example.com/x\""))
        assertEquals(listOf("https://example.com/x"), urls("<https://example.com/x>"))
        assertEquals(listOf("https://example.com/x"), urls("is it https://example.com/x?"))
        assertEquals(listOf("https://example.com/x"), urls("wow https://example.com/x!"))
        assertEquals(listOf("http://10.0.0.5:8080/ui#top"), urls("open http://10.0.0.5:8080/ui#top:"))
    }

    @Test fun urlBrackets() {
        assertEquals("balanced parens stay", listOf("https://en.wikipedia.org/wiki/Foo_(bar)"), urls("https://en.wikipedia.org/wiki/Foo_(bar)"))
        assertEquals("wrapping parens go", listOf("https://example.com/a"), urls("(see https://example.com/a)"))
        assertEquals(listOf("https://en.wikipedia.org/wiki/Foo_(bar)"), urls("(https://en.wikipedia.org/wiki/Foo_(bar)),"))
        assertEquals("markdown link", listOf("https://example.com/doc"), urls("[docs](https://example.com/doc)"))
        assertEquals(listOf("https://example.com/a"), urls("[https://example.com/a]"))
        assertEquals("ipv6 brackets", listOf("http://[::1]:8080/x"), urls("at http://[::1]:8080/x."))
    }

    @Test fun urlRangesAndSchemes() {
        val line = "x https://a.example/b. y HTTPS://B.EXAMPLE z"
        val found = TermLinks.find(line)
        assertEquals(2, found.size)
        assertEquals("https://a.example/b", line.substring(found[0].first))
        assertEquals("HTTPS://B.EXAMPLE", line.substring(found[1].first))
        assertTrue("no scheme-only links", urls("https:// and http://.").isEmpty())
        assertTrue("ftp / file / ssh stay text", urls("ftp://x.y/z file:///etc/passwd ssh://h").isEmpty())
        assertEquals("two links", listOf("https://a.example", "https://b.example/x"), urls("https://a.example https://b.example/x"))
    }

    /** A URL the terminal wrapped across rows reaches the filter as one logical line (JediTerm joins soft-wrapped rows). */
    @Test fun wrappedUrlIsOneLink() {
        val joined = "log: https://example.com/a/very/long/path/that/wrapped/at/the/edge?x=1 done"
        val items = UrlFilter { }.apply(joined)!!.items
        assertEquals(1, items.size)
        assertEquals("https://example.com/a/very/long/path/that/wrapped/at/the/edge?x=1", joined.substring(items[0].startOffset, items[0].endOffset))
    }

    @Test fun urlFilterOnlyLinksWebUrlsAndOsc8TakesTheWholeUri() {
        assertNull(UrlFilter { }.apply("nothing here"))
        assertNull(UrlFilter { }.apply("file:///C:/x.exe"))
        val osc8 = Osc8Filter { }
        val r = osc8.apply("https://example.com/a_(b)")!!.items.single()
        assertEquals(0, r.startOffset); assertEquals("https://example.com/a_(b)".length, r.endOffset)
        assertNull("OSC 8 file: link refused", osc8.apply("file:///etc/passwd"))
        assertNull(osc8.apply("javascript:alert(1)"))
    }

    @Test fun linkNavigateNeedsCtrlButMenuOpens() {
        val opened = ArrayList<String>()
        val li = TermLinks.linkInfo("https://example.com/") { opened.add(it) }
        li.navigate()   // no current AWT event = code / menu: opens
        assertEquals(listOf("https://example.com/"), opened)
        val group = (li as com.jediterm.terminal.ui.hyperlinks.LinkInfoEx).popupMenuGroupProvider!!
            .getPopupMenuGroup(java.awt.event.MouseEvent(java.awt.Canvas(), java.awt.event.MouseEvent.MOUSE_CLICKED, 0L, 0, 1, 1, 1, false, java.awt.event.MouseEvent.BUTTON3))
        assertEquals(2, group.size)
    }

    // -------------------------------------------------------------------------------------------- OSC scanner
    private fun scan(text: String, clock: () -> Long = { 0L }): List<OscScanner.Event> {
        val out = ArrayList<OscScanner.Event>()
        OscScanner(clock) { out.add(it) }.feed(text)
        return out
    }

    @Test fun oscNotifySequences() {
        assertEquals(listOf(OscScanner.Event.Notify(null, "build done")), scan("x\u001b]9;build done\u0007y"))
        assertEquals("ST terminator", listOf(OscScanner.Event.Notify(null, "hi")), scan("\u001b]9;hi\u001b\\"))
        assertEquals(listOf(OscScanner.Event.Notify("Agent", "Task finished")), scan("\u001b]777;notify;Agent;Task finished\u0007"))
        assertTrue("ConEmu progress is not a notice", scan("\u001b]9;4;1;50\u0007").isEmpty())
        assertTrue("ConEmu cwd", scan("\u001b]9;9;C:\\x\u0007").isEmpty())
        assertTrue("window title is not a notice", scan("\u001b]0;title\u0007\u001b]2;t\u0007").isEmpty())
        assertTrue("OSC 8 link is not a notice", scan("\u001b]8;;https://x.y\u001b\\text\u001b]8;;\u001b\\").isEmpty())
        assertTrue("plain BEL is not an OSC event (the emulator rings it)", scan("ding\u0007").isEmpty())
        assertTrue("777 other than notify", scan("\u001b]777;preexec\u0007").isEmpty())
    }

    @Test fun oscSplitAcrossReadsAndOversize() {
        // reads can split a sequence anywhere
        val events = ArrayList<OscScanner.Event>()
        val sx = OscScanner({ 0L }) { events.add(it) }
        listOf("\u001b", "]", "9;par", "ts\u001b", "\\").forEach { p -> sx.feed(p) }
        assertEquals(listOf(OscScanner.Event.Notify(null, "parts")), events)
        assertTrue("oversized payload dropped", scan("\u001b]9;" + "x".repeat(5000) + "\u0007").isEmpty())
        assertEquals("control chars stripped", listOf(OscScanner.Event.Notify(null, "ab")), scan("\u001b]9;a\u0001b\u0007"))
    }

    @Test fun oscCommandFinishedReportsDuration() {
        var now = 0L
        val ev = ArrayList<OscScanner.Event>()
        val s = OscScanner({ now }) { ev.add(it) }
        s.feed("\u001b]133;A\u0007$ \u001b]133;B\u0007make\r\n\u001b]133;C\u0007")
        now = 42_000
        s.feed("ok\r\n\u001b]133;D;0\u0007")
        assertEquals(listOf(OscScanner.Event.CommandDone(42_000, 0)), ev)
        s.feed("\u001b]133;D;0\u0007")
        assertEquals("D without C is ignored", 1, ev.size)
        s.feed("\u001b]133;C\u0007"); now = 43_000; s.feed("\u001b]133;D;2\u0007")
        assertEquals(OscScanner.Event.CommandDone(1_000, 2), ev.last())
    }
}
