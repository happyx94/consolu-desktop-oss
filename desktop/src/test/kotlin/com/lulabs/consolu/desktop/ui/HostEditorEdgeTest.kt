package com.lulabs.consolu.desktop.ui

import com.lulabs.consolu.core.model.AccessAuth
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.RouteCondition
import com.lulabs.consolu.core.model.RouteOption
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.desktop.platform.DesktopPrefsStore
import com.lulabs.consolu.desktop.platform.DevFileVaultCipher
import com.lulabs.consolu.desktop.ui.hosts.AddressParse
import com.lulabs.consolu.desktop.ui.hosts.AuthKind
import com.lulabs.consolu.desktop.ui.hosts.HostDraft
import com.lulabs.consolu.desktop.ui.hosts.RouteKind
import com.lulabs.consolu.desktop.ui.hosts.validateDraft
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** Review of the 0.1.4 host editor: address edge cases, and editing a saved host never changes what wasn't touched. */
class HostEditorEdgeTest {
    private val dir = Files.createTempDirectory("consolu-editor-edge").toFile()
    private val app = AppState(dir, AppStores(dir, Notifier { it.run() }, DevFileVaultCipher(dir), "0.1.0-test"), DesktopPrefsStore(dir))
    @After fun cleanup() { dir.deleteRecursively() }

    // ---- address parsing

    @Test fun ipv6WithPortAndUser() {
        AddressParse.of("[::1]:2222").let { assertEquals("::1", it.host); assertEquals(2222, it.port); assertNull(it.user) }
        AddressParse.of("ops@[2001:db8::5]:2200").let { assertEquals("2001:db8::5", it.host); assertEquals(2200, it.port); assertEquals("ops", it.user) }
    }

    @Test fun atSignInsideTheUserName() {
        val p = AddressParse.of("first.last@corp.example@jump.example.com")
        assertEquals("jump.example.com", p.host); assertEquals("first.last@corp.example", p.user)
    }

    @Test fun pastedSshCommand() {
        AddressParse.of("ssh -p 2200 bob@build.example.com").let { assertEquals("build.example.com", it.host); assertEquals("bob", it.user); assertEquals(2200, it.port) }
        AddressParse.of("  ssh -l alice files.example.com  ").let { assertEquals("files.example.com", it.host); assertEquals("alice", it.user); assertNull(it.port) }
        assertNotNull(AddressParse.of("ssh -i ~/.ssh/id host").error)
    }

    @Test fun portsOutOfRangeAndTrailingSpaces() {
        assertNotNull(AddressParse.of("host:0").error)
        assertNotNull(AddressParse.of("host:65536").error)
        AddressParse.of("host:65535  ").let { assertNull(it.error); assertEquals(65535, it.port) }
        AddressParse.of("  web.example.com\t").let { assertNull(it.error); assertEquals("web.example.com", it.host) }
    }

    // ---- editing a saved host

    private fun saveAndReopen(h: Host): Pair<Host, HostDraft> {
        val saved = app.stores.hosts.save(h)
        return saved to HostDraft(saved)
    }

    private fun assertSameConnection(a: Host, b: Host) {
        assertEquals(a.username, b.username)
        assertEquals(a.routes, b.routes)
        assertEquals(a.pinnedRouteId, b.pinnedRouteId)
    }

    @Test fun untouchedSavedHostsSaveUnchanged() {
        I18n.lang = I18n.Lang.EN
        val hosts = listOf(
            Host(id = "v6", name = "v6 box", hostname = "fe80::1", port = 2222, username = "root", auth = HostAuth.AskEveryTime),
            // the older / Android shape of an Access route: hostname = the Access hostname itself
            Host(id = "cf-old", name = "", hostname = "ssh.example.com", port = 22, username = "u", auth = HostAuth.AskEveryTime,
                route = Route.CloudflareAccess("ssh.example.com", AccessAuth.BrowserSignIn)),
            Host(id = "multi", name = "multi", hostname = "10.0.0.5", port = 2222, username = "deploy", auth = HostAuth.AskEveryTime,
                route = Route.Direct, routeId = "lan", routeLabel = "LAN", routeCondition = RouteCondition.ON_SUBNET, routeSubnet = "10.0.0.0/24",
                altRoutes = listOf(
                    RouteOption("wan", "WAN", Route.Direct, "wan.example.com", 2022),
                    RouteOption("cf", "Access", Route.CloudflareAccess("ssh.example.com", AccessAuth.BrowserSignIn), "localhost", 22),
                )),
        )
        for (h in hosts) {
            val (saved, d) = saveAndReopen(h)
            assertTrue("validates untouched: ${h.id}", validateDraft(app, d))
            assertSameConnection(saved, d.build())
        }
    }

    @Test fun removingThePortFromTheAddressRestoresTheSavedPort() {
        val (_, d) = saveAndReopen(Host(id = "p", name = "p", hostname = "box.example.com", port = 2222, username = "root", auth = HostAuth.AskEveryTime))
        // typing "box.example.com:8" on the way somewhere, then deleting ":8" again
        d.setAddress("box.example.com:"); d.setAddress("box.example.com:8"); d.setAddress("box.example.com:"); d.setAddress("box.example.com")
        assertEquals("2222", d.routes[0].port)
        // same for the user
        d.setAddress("admin@box.example.com"); d.setAddress("box.example.com")
        assertEquals("root", d.username)
        // while the address names them, they follow it
        d.setAddress("admin@box.example.com:2200")
        assertEquals("admin", d.username); assertEquals("2200", d.routes[0].port)
    }

    @Test fun typedPortOrUserIsNotUndoneByTheAddress() {
        val (_, d) = saveAndReopen(Host(id = "p2", name = "p2", hostname = "box.example.com", port = 2222, username = "root", auth = HostAuth.AskEveryTime))
        d.setAddress("box.example.com:8")
        d.typePort("2022")              // the user types a port in its own field
        d.setAddress("box.example.com")  // then cleans the address
        assertEquals("2022", d.routes[0].port)
        d.setAddress("admin@box.example.com"); d.typeUser("ops"); d.setAddress("box.example.com")
        assertEquals("ops", d.username)
    }

    @Test fun switchingToCloudflareAndBackKeepsHostAndPort() {
        val (_, d) = saveAndReopen(Host(id = "k", name = "k", hostname = "box.example.com", port = 2222, username = "root", auth = HostAuth.AskEveryTime))
        val r1 = d.routes[0]
        r1.pickKind(RouteKind.CLOUDFLARE)
        assertEquals("localhost", r1.hostname); assertEquals("22", r1.port)
        r1.pickKind(RouteKind.DIRECT)
        assertEquals("box.example.com", r1.hostname); assertEquals("2222", r1.port)
        d.authKind = AuthKind.ASK
        assertTrue(validateDraft(app, d))
        assertEquals(2222, d.build().port)
    }
}
