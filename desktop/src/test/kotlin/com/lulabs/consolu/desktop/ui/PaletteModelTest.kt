package com.lulabs.consolu.desktop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteModelTest {
    private val entries = listOf(
        PaletteEntry(PaletteSection.HOSTS, "h1", "web-1", "deploy@web-1.example.com", keywords = listOf("prod")),
        PaletteEntry(PaletteSection.HOSTS, "h2", "nas", "admin@nas.lan"),
        PaletteEntry(PaletteSection.HOSTS, "h3", "bastion", "ops@bastion.example.com"),
        PaletteEntry(PaletteSection.TABS, "t1", "web-1", "Connected"),
        PaletteEntry(PaletteSection.SNIPPETS, "s1", "Disk usage", "df -h", keywords = listOf("df -h")),
        PaletteEntry(PaletteSection.SNIPPETS, "s2", "Tail syslog", "tail -f /var/log/syslog"),
        PaletteEntry(PaletteSection.ACTIONS, "a1", "New host", keywords = listOf("add create server")),
        PaletteEntry(PaletteSection.ACTIONS, "a2", "Settings", shortcut = "Ctrl+,"),
        PaletteEntry(PaletteSection.ACTIONS, "a3", "Disconnect", shortcut = "Ctrl+Shift+D"),
    )
    private fun ids(q: String, max: Int = 5) = PaletteModel.filter(entries, q, max).map { it.id }

    @Test fun emptyQueryShowsSectionsInOrder() {
        assertEquals(listOf("h1", "h2", "h3", "t1", "s1", "s2", "a1", "a2", "a3"), ids(""))
        assertEquals(listOf("h1", "h2", "h3", "t1", "s1", "a1", "a2", "a3"), ids("", max = 1))
    }

    @Test fun gtPrefixShowsActionsOnly() {
        assertEquals(listOf("a1", "a2", "a3"), ids(">"))
        assertEquals(listOf("a2"), ids("> sett"))
        assertEquals(listOf("a1"), ids(">server"))   // keyword match
    }

    @Test fun hashPrefixShowsSnippetsOnly() {
        assertEquals(listOf("s1", "s2"), ids("#"))
        assertEquals(listOf("s2"), ids("# syslog"))
    }

    @Test fun matchesTitleSubtitleKeywordsAcrossSections() {
        assertEquals(listOf("h1", "t1"), ids("web"))
        assertEquals(listOf("h1"), ids("prod"))
        assertEquals(listOf("h3"), ids("ops bast"))   // every word must match
        assertTrue(ids("zzz").isEmpty())
    }

    @Test fun rankPrefersTitlePrefixThenWordStart() {
        val e = listOf(
            PaletteEntry(PaletteSection.HOSTS, "x1", "my-db", "db.example.com"),
            PaletteEntry(PaletteSection.HOSTS, "x2", "staging", "user@db-host"),
            PaletteEntry(PaletteSection.HOSTS, "x3", "db-main", ""),
            PaletteEntry(PaletteSection.HOSTS, "x4", "oldb", ""),
        )
        assertEquals(listOf("x3", "x1", "x4", "x2"), PaletteModel.filter(e, "db").map { it.id })
    }

    @Test fun caseInsensitive() {
        assertEquals(listOf("a3"), ids(">DISC"))
    }

    @Test fun quickConnectRowPlacement() {
        val host = PaletteEntry(PaletteSection.HOSTS, "h", "keyboard-box")
        val act = PaletteEntry(PaletteSection.ACTIONS, "a", "Keyboard shortcuts")
        // an address is always first
        org.junit.Assert.assertEquals(0, PaletteModel.quickIndex(listOf(host, act), "me@keyboard"))
        // a bare word goes after every match (Enter runs the action / host that matched, not a new connection)
        org.junit.Assert.assertEquals(2, PaletteModel.quickIndex(listOf(host, act), "keyboard"))
        // nothing else matched: the quick row is first
        org.junit.Assert.assertEquals(0, PaletteModel.quickIndex(emptyList(), "lab-box"))
    }
}
