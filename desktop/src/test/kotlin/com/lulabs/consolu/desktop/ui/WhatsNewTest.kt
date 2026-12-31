package com.lulabs.consolu.desktop.ui

import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.desktop.platform.DesktopPrefsStore
import com.lulabs.consolu.desktop.ui.WhatsNew.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 1.0.0: "What's new" shows once after an upgrade, never on a fresh install, and its version sticks in desktop_prefs.json. */
class WhatsNewTest {
    @Test fun decide() {
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("", "1.0.0", hadData = false, card = "1.0.0")) // fresh install: no card
        assertEquals(Decision.SHOW, WhatsNew.decide("", "1.0.0", hadData = true, card = "1.0.0"))          // upgrade from a build without the card
        assertEquals(Decision.NOTHING, WhatsNew.decide("1.0.0", "1.0.0", hadData = true, card = "1.0.0"))  // seen
        assertEquals(Decision.SHOW, WhatsNew.decide("0.1.21", "1.0.0", hadData = true, card = "1.0.0"))
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.0.0", "1.0.1", hadData = true, card = "1.0.0")) // patch: card already seen
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.0.1", "1.0.2", hadData = true, card = "1.0.0"))
        assertEquals(Decision.SHOW, WhatsNew.decide("0.1.21", "1.0.1", hadData = true, card = "1.0.0"))        // skipped 1.0.0: still once
        assertEquals(Decision.SHOW, WhatsNew.decide("0.1.20", "0.1.21", hadData = true, card = "1.0.0"))       // testers on this build
        assertEquals(Decision.SHOW, WhatsNew.decide("1.0.0", "1.1.0", hadData = true, card = "1.1.0")) // a new card
        assertEquals("1.7.0", WhatsNew.WHATS_NEW_VERSION)
        assertEquals(Decision.SHOW, WhatsNew.decide("1.6.0", "1.7.0", hadData = true))        // 1.6.0 → 1.7.0: the new card, once
        assertEquals(Decision.SHOW, WhatsNew.decide("1.4.0", "1.7.0", hadData = true))        // skipped 1.6.0: still once
        assertEquals(Decision.NOTHING, WhatsNew.decide("1.7.0", "1.7.0", hadData = true))     // the next start: not again
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.7.0", "1.7.1", hadData = true))
        assertEquals(Decision.NOTHING, WhatsNew.decide("1.0.1", "1.0.0", hadData = true, card = "1.0.0"))  // downgrade
        assertTrue(WhatsNew.compare("0.1.21", "1.0.0") < 0); assertTrue(WhatsNew.compare("0.1.10", "0.1.9") > 0)
        assertEquals(0, WhatsNew.compare("1.0", "1.0.0"))
    }

    @Test fun hadDataAndPrefsRoundTrip() {
        val dir = Files.createTempDirectory("consolu-wn").toFile()
        try {
            assertFalse(WhatsNew.hadDataAt(dir))
            File(dir, "hosts.json").writeText("[]")
            assertTrue(WhatsNew.hadDataAt(dir))
            File(dir, "hosts.json").delete()
            // a 0.1.20 prefs file (no last_seen_version) reads as "" and counts as an earlier version's data
            File(dir, "desktop_prefs.json").writeText("{\"v\":1,\"language\":\"en\"}")
            assertTrue(WhatsNew.hadDataAt(dir))
            assertEquals("", DesktopPrefsStore(dir).get().lastSeenVersion)
            DesktopPrefsStore(dir).update { it.copy(lastSeenVersion = "1.0.0") }
            assertEquals("1.0.0", DesktopPrefsStore(dir).get().lastSeenVersion)
            assertEquals("en", DesktopPrefsStore(dir).get().language)
        } finally { dir.deleteRecursively() }
    }

    @Test fun everyHighlightHasBothLanguages() {
        val prev = I18n.lang
        try {
            for (l in I18n.Lang.values()) {
                val keys = WhatsNew.HIGHLIGHTS.flatMap { listOf("wn.$it", "wn.$it.d") } + listOf("wn.title", "wn.sub", "wn.ok", "wn.about", "wn.about_desc", "wn.about_show")
                assertEquals("missing in $l", emptyList<String>(), keys.filterNot { I18n.has(it, l) })
            }
            assertEquals(3, WhatsNew.HIGHLIGHTS.size)
            assertEquals("1.6.0", WhatsNew.SINCE)
            I18n.lang = I18n.Lang.ZH_TW
            assertEquals("Consolu 1.0.0 新功能", com.lulabs.consolu.desktop.i18n.tr("wn.title", "1.0.0"))
        } finally { I18n.lang = prev }
    }
}

/** 1.0.0: the delete-host warning names direct and nested users. */
class DeleteHostBodyTest {
    @Test fun body() {
        val prev = I18n.lang
        try {
            I18n.lang = I18n.Lang.EN
            val hosts = com.lulabs.consolu.desktop.ui.hosts.deleteHostBody("A", emptyList(), emptyList())
            assertTrue(hosts, hosts.startsWith("A and its saved password"))
            assertEquals("A is the jump host for B, C. Those hosts won't connect through it any more.",
                com.lulabs.consolu.desktop.ui.hosts.deleteHostBody("A", listOf("B", "C"), emptyList()))
            val nested = com.lulabs.consolu.desktop.ui.hosts.deleteHostBody("A", emptyList(), listOf("T"))
            assertTrue(nested, nested.contains("jump path of T"))
            val both = com.lulabs.consolu.desktop.ui.hosts.deleteHostBody("A", listOf("B"), listOf("T", "U"))
            assertTrue(both, both.contains("jump host for B") && both.contains("T, U"))
            I18n.lang = I18n.Lang.ZH_TW
            val zh = com.lulabs.consolu.desktop.ui.hosts.deleteHostBody("A", listOf("B"), listOf("T", "U"))
            assertTrue(zh, zh.contains("B 的跳板主機") && zh.contains("T、U"))
        } finally { I18n.lang = prev }
    }
}
