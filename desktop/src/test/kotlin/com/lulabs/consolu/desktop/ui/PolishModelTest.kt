package com.lulabs.consolu.desktop.ui

import com.lulabs.consolu.core.edit.Encoding
import com.lulabs.consolu.core.edit.Eol
import com.lulabs.consolu.core.edit.TextMeta
import com.lulabs.consolu.core.model.Snippet
import com.lulabs.consolu.desktop.edit.EditorStatus
import com.lulabs.consolu.desktop.ui.snippets.SnippetGroups
import com.lulabs.consolu.desktop.ui.theme.UiFonts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PolishModelTest {
    @Test fun uiMonoChain() {
        assertEquals("Cascadia Mono", UiFonts.pick(setOf("Consolas", "cascadia mono", "Courier New")))
        assertEquals("Consolas", UiFonts.pick(setOf("Consolas", "Courier New")))
        assertNull(UiFonts.pick(setOf("Courier New", "DejaVu Sans Mono")))
    }

    @Test fun lineCol() {
        val s = "ab\ncde\n\nf"
        assertEquals(1 to 1, EditorStatus.lineCol(s, 0))
        assertEquals(1 to 3, EditorStatus.lineCol(s, 2))
        assertEquals(2 to 1, EditorStatus.lineCol(s, 3))
        assertEquals(2 to 4, EditorStatus.lineCol(s, 6))
        assertEquals(4 to 2, EditorStatus.lineCol(s, 99))
    }

    @Test fun encodingAndEol() {
        assertEquals("UTF-8", EditorStatus.encoding(null))
        assertEquals("UTF-8 BOM", EditorStatus.encoding(TextMeta(Encoding.UTF8_BOM, Eol.LF, false, true)))
        assertEquals("CRLF", EditorStatus.eol(TextMeta(Encoding.UTF8, Eol.CRLF, false, true), "Mixed"))
        assertEquals("Mixed", EditorStatus.eol(TextMeta(Encoding.UTF8, Eol.LF, true, true), "Mixed"))
        assertEquals("LF", EditorStatus.eol(null, "Mixed"))
    }

    @Test fun snippetsListedOnce() {
        val a = Snippet("1", "a", "ls"); val b = Snippet("2", "b", "df", hostIds = listOf("h1", "h2")); val c = Snippet("3", "c", "w", hostIds = listOf("h2"))
        val g = SnippetGroups.group(listOf(b, a, c, b))
        assertEquals(listOf("1"), g.global.map { it.id })
        assertEquals(listOf("2", "3"), g.limited.map { it.id })
        assertEquals(listOf("web"), SnippetGroups.hostNames(b) { if (it == "h1") "web" else null })
    }

    @Test fun hostPickerFilter() {
        val hosts = listOf("h1" to "web-1", "h2" to "Web-2", "h3" to "db")
        assertEquals(listOf("h2"), SnippetGroups.filterHosts(hosts, "WEB", setOf("h1"), { it.first }, { it.second }).map { it.first })
        assertEquals(listOf("h1", "h2", "h3"), SnippetGroups.filterHosts(hosts, " ", emptySet(), { it.first }, { it.second }).map { it.first })
    }
}
