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
        assertEquals(Decision.SHOW, WhatsNew.decide("1.8.0", "1.9.0", hadData = true, card = "1.9.0"))
        assertEquals("1.25.0", WhatsNew.WHATS_NEW_VERSION)
        assertEquals(Decision.SHOW, WhatsNew.decide("1.24.0", "1.25.0", hadData = true))       // 1.24.0 → 1.25.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.25.0", "1.25.1", hadData = true))
        assertEquals(Decision.SHOW, WhatsNew.decide("1.23.0", "1.24.0", hadData = true, card = "1.24.0"))       // 1.23.0 → 1.24.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.24.0", "1.24.1", hadData = true, card = "1.24.0"))
        assertEquals(Decision.SHOW, WhatsNew.decide("1.22.0", "1.23.0", hadData = true, card = "1.23.0"))       // 1.22.0 → 1.23.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.23.0", "1.23.1", hadData = true, card = "1.23.0"))
        assertEquals(Decision.SHOW, WhatsNew.decide("1.21.0", "1.22.0", hadData = true, card = "1.22.0"))       // 1.21.0 → 1.22.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.22.0", "1.22.1", hadData = true, card = "1.22.0"))
        assertEquals(Decision.SHOW, WhatsNew.decide("1.20.0", "1.21.0", hadData = true, card = "1.21.0"))       // 1.20.0 → 1.21.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.21.0", "1.21.1", hadData = true, card = "1.21.0"))
        assertEquals(Decision.SHOW, WhatsNew.decide("1.19.0", "1.20.0", hadData = true, card = "1.20.0"))       // 1.19.0 → 1.20.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.20.0", "1.20.1", hadData = true, card = "1.20.0"))
        assertEquals(Decision.SHOW, WhatsNew.decide("1.18.0", "1.19.0", hadData = true, card = "1.19.0"))       // 1.18.0 → 1.19.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.19.0", "1.19.1", hadData = true, card = "1.19.0"))
        assertEquals(Decision.SHOW, WhatsNew.decide("1.17.0", "1.18.0", hadData = true, card = "1.18.0"))       // 1.17.0 → 1.18.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.18.0", "1.18.1", hadData = true, card = "1.18.0"))
        assertEquals(Decision.SHOW, WhatsNew.decide("1.16.0", "1.17.0", hadData = true, card = "1.17.0"))       // 1.16.0 → 1.17.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.17.0", "1.17.1", hadData = true, card = "1.17.0"))
        assertEquals(Decision.SHOW, WhatsNew.decide("1.15.0", "1.16.0", hadData = true, card = "1.16.0"))       // 1.15.0 → 1.16.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.16.0", "1.16.1", hadData = true, card = "1.16.0"))
        assertEquals(Decision.SHOW, WhatsNew.decide("1.14.0", "1.15.0", hadData = true, card = "1.15.0"))       // 1.14.0 → 1.15.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.15.0", "1.15.1", hadData = true, card = "1.15.0"))
        assertEquals(Decision.SHOW, WhatsNew.decide("1.13.0", "1.14.0", hadData = true, card = "1.14.0"))       // 1.13.0 → 1.14.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.14.0", "1.14.1", hadData = true, card = "1.14.0"))
        assertEquals(Decision.SHOW, WhatsNew.decide("1.12.0", "1.13.0", hadData = true, card = "1.13.0"))       // 1.12.0 → 1.13.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.13.0", "1.13.1", hadData = true, card = "1.13.0"))
        assertEquals(Decision.SHOW, WhatsNew.decide("1.11.0", "1.12.0", hadData = true, card = "1.12.0"))       // 1.11.0 → 1.12.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.12.0", "1.12.1", hadData = true, card = "1.12.0"))
        assertEquals(Decision.SHOW, WhatsNew.decide("1.10.0", "1.11.0", hadData = true, card = "1.11.0"))       // 1.10.0 → 1.11.0: the new card, once
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.11.0", "1.11.1", hadData = true, card = "1.11.0"))
        // 1.10.0: two-digit minor versions compare as numbers, not text ("1.10.0" sorts before "1.9.0" as a string)
        assertTrue(WhatsNew.compare("1.10.0", "1.9.0") > 0); assertTrue(WhatsNew.compare("1.9.9", "1.10.0") < 0)
        assertTrue(WhatsNew.compare("1.10.0", "1.10.1") < 0); assertTrue(WhatsNew.compare("2.0.0", "1.10.0") > 0)
        assertEquals(Decision.SHOW, WhatsNew.decide("1.9.0", "1.10.0", hadData = true, card = "1.10.0"))       // 1.9.0 → 1.10.0: that card, once
        assertEquals(Decision.SHOW, WhatsNew.decide("1.8.0", "1.10.0", hadData = true, card = "1.10.0"))       // skipped 1.9.0
        assertEquals(Decision.NOTHING, WhatsNew.decide("1.10.0", "1.10.0", hadData = true))
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.10.0", "1.10.1", hadData = true, card = "1.10.0"))
        assertEquals(Decision.NOTHING, WhatsNew.decide("1.10.0", "1.9.0", hadData = true))    // back to 1.9.0: nothing
        assertEquals(Decision.SHOW, WhatsNew.decide("1.6.0", "1.9.0", hadData = true, card = "1.9.0"))
        assertEquals(Decision.RECORD_ONLY, WhatsNew.decide("1.9.0", "1.9.1", hadData = true, card = "1.9.0"))
        assertEquals(Decision.NOTHING, WhatsNew.decide("1.0.1", "1.0.0", hadData = true, card = "1.0.0"))  // downgrade
        assertTrue(WhatsNew.compare("0.1.21", "1.0.0") < 0); assertTrue(WhatsNew.compare("0.1.10", "0.1.9") > 0)
        assertEquals(0, WhatsNew.compare("1.0", "1.0.0"))
    }

    /**
     * 1.10.0: the first two-digit minor. The app, the What's new card and the build agree on the version, and it is one
     * Windows Installer takes (major.minor.build, each part a number; major and minor at most 255, build at most 65535),
     * so the MSI upgrades 1.9.0 in place rather than installing beside it.
     */
    @Test fun versionIsOneTheInstallerTakes() {
        val gradle = File("build.gradle.kts").takeIf { it.isFile } ?: File("desktop/build.gradle.kts")
        val built = Regex("val appVersion = \"([^\"]+)\"").find(gradle.readText())!!.groupValues[1]
        assertEquals(built, com.lulabs.consolu.desktop.app.APP_VERSION)
        assertEquals(built, WhatsNew.WHATS_NEW_VERSION)
        val parts = built.split('.').map { it.toInt() }
        assertEquals(3, parts.size)
        assertTrue(parts[0] in 0..255 && parts[1] in 0..255 && parts[2] in 0..65535)
        assertTrue("newer than the last release", WhatsNew.compare(built, "1.9.0") > 0)
        assertTrue("the card's since is older", WhatsNew.compare(WhatsNew.SINCE, built) < 0)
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
            assertEquals(listOf("quiet"), WhatsNew.HIGHLIGHTS)
            assertEquals("1.24.0", WhatsNew.SINCE)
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
