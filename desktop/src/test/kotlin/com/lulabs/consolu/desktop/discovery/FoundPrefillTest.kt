package com.lulabs.consolu.desktop.discovery

import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.desktop.platform.DesktopPrefsStore
import com.lulabs.consolu.desktop.platform.DevFileVaultCipher
import com.lulabs.consolu.desktop.ui.hosts.AuthKind
import com.lulabs.consolu.desktop.ui.hosts.FoundPrefill
import com.lulabs.consolu.desktop.ui.hosts.HostDraft
import com.lulabs.consolu.desktop.ui.hosts.validateDraft
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities

class FoundPrefillTest {
    private val dir = Files.createTempDirectory("consolu-disc").toFile()
    private val app = AppState(dir, AppStores(dir, Notifier { it.run() }, DevFileVaultCipher(dir), "0.1.0-test"), DesktopPrefsStore(dir))
    @After fun cleanup() { dir.deleteRecursively(); DiscoveryState.reset(); DiscoveryState.scanner = { Discovery.scan() } }

    @Test fun lanHostPrefill() {
        val d = HostDraft(null)
        FoundPrefill.apply(d, Found("Lab Box", "10.0.0.7", 2222, "Ubuntu", user = "deploy"), keyId = null)
        assertEquals("Lab Box", d.name); assertEquals("10.0.0.7", d.routes[0].hostname); assertEquals("2222", d.routes[0].port)
        assertEquals("deploy", d.username); assertEquals(AuthKind.ASK, d.authKind); assertEquals(1, d.routes.size)
        assertTrue(validateDraft(app, d))
        val h = d.build()
        assertEquals("10.0.0.7", h.hostname); assertEquals(2222, h.port); assertEquals("deploy@10.0.0.7:2222", h.address); assertEquals("deploy", h.username)
    }

    @Test fun lanPlusTailnetGetsTwoRoutesAndKey() {
        val d = HostDraft(null)
        FoundPrefill.apply(d, Found("build-box", "10.0.0.20", 22, "Ubuntu", tailnet = true, tailnetAddress = "build-box.tail1234.ts.net"), keyId = "k1")
        assertEquals(2, d.routes.size)
        assertEquals("build-box.tail1234.ts.net", d.routes[1].hostname); assertEquals("22", d.routes[0].port)
        assertEquals(AuthKind.KEY, d.authKind); assertEquals("k1", d.keyId)
        assertEquals("", d.username)                                       // user left blank to type
        d.authKind = AuthKind.ASK; d.username = "me"
        assertTrue(validateDraft(app, d))
        assertEquals(listOf("10.0.0.20", "build-box.tail1234.ts.net"), d.build().routes.map { it.hostname })
    }

    @Test fun tailnetOnlyPeerOneRoute() {
        val d = HostDraft(null)
        FoundPrefill.apply(d, Found("phone", "phone.tail1234.ts.net", 22, null, tailnet = true, tailnetAddress = "phone.tail1234.ts.net"), null)
        assertEquals(1, d.routes.size); assertEquals("phone.tail1234.ts.net", d.routes[0].hostname)
    }

    @Test fun settingDefaultsOnAndPersists() {
        assertTrue(app.desktopPrefs.findOnNetwork)
        app.updatePrefs { it.copy(findOnNetwork = false) }
        assertFalse(DesktopPrefsStore(dir).get().findOnNetwork)
        app.updatePrefs { it.copy(findOnNetwork = true) }
        assertTrue(DesktopPrefsStore(dir).get().findOnNetwork)
    }

    @Test fun stringsInBothLanguages() {
        for (k in listOf("disc.title", "disc.refresh", "disc.scanning", "disc.none", "disc.add", "disc.add_desc", "disc.ssh", "disc.setting")) {
            assertTrue(k, I18n.has(k, I18n.Lang.EN)); assertTrue(k, I18n.has(k, I18n.Lang.ZH_TW))
        }
    }

    @Test fun stateScansInBackgroundOnceAndCaches() {
        val calls = AtomicInteger(); val gate = CountDownLatch(1)
        DiscoveryState.reset()
        DiscoveryState.scanner = { calls.incrementAndGet(); gate.await(5, TimeUnit.SECONDS); listOf(Found("x", "10.0.0.1", 22, null)) }
        SwingUtilities.invokeAndWait { DiscoveryState.scanIfStale(); DiscoveryState.scanIfStale(); DiscoveryState.scan() }
        assertTrue(DiscoveryState.scanning)                                // caller didn't wait for the scan
        gate.countDown()
        val end = System.currentTimeMillis() + 5000
        while (DiscoveryState.scanning && System.currentTimeMillis() < end) Thread.sleep(20)
        SwingUtilities.invokeAndWait { }
        assertEquals(1, calls.get()); assertTrue(DiscoveryState.scanned); assertEquals(1, DiscoveryState.found.size)
        SwingUtilities.invokeAndWait { DiscoveryState.scanIfStale() }      // fresh: no new scan
        Thread.sleep(100)
        assertEquals(1, calls.get())
        SwingUtilities.invokeAndWait { DiscoveryState.scanIfStale(now = System.currentTimeMillis() + DiscoveryState.STALE_MS + 1) }
        val end2 = System.currentTimeMillis() + 5000
        while (calls.get() < 2 && System.currentTimeMillis() < end2) Thread.sleep(20)
        assertEquals(2, calls.get())
    }
}
