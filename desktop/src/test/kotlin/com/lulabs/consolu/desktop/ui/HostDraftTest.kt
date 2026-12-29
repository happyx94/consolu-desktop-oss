package com.lulabs.consolu.desktop.ui

import com.lulabs.consolu.core.model.AccessAuth
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.RouteCondition
import com.lulabs.consolu.core.model.RouteOption
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.desktop.platform.DesktopPrefsStore
import com.lulabs.consolu.desktop.platform.DevFileVaultCipher
import com.lulabs.consolu.desktop.ui.hosts.AuthKind
import com.lulabs.consolu.desktop.ui.hosts.HostDraft
import com.lulabs.consolu.desktop.ui.hosts.RouteDraft
import com.lulabs.consolu.desktop.ui.hosts.RouteKind
import com.lulabs.consolu.desktop.ui.hosts.validateDraft
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** The editor's draft → Host mapping and validation (the same calls Android's editor makes). */
class HostDraftTest {
    private val dir = Files.createTempDirectory("consolu-editor").toFile()
    private val app = AppState(dir, AppStores(dir, Notifier { it.run() }, DevFileVaultCipher(dir), "0.1.0-test"), DesktopPrefsStore(dir))
    @After fun cleanup() { dir.deleteRecursively() }

    @Test fun multiRouteDraftBuildsAndSaves() {
        val d = HostDraft(null)
        d.name = "web-1"; d.username = "deploy"; d.authKind = AuthKind.ASK
        d.routes[0].hostname = "web-1.lan.example.com"
        d.routes[0].condition = RouteCondition.ON_SUBNET; d.routes[0].subnet = "192.168.10.0/24"
        d.routes.add(RouteDraft(null).also { it.kind = RouteKind.CLOUDFLARE; it.hostname = "localhost"; it.accessHostname = "ssh.example.com" })
        assertTrue(validateDraft(app, d))
        val h = d.build()
        assertEquals(2, h.routes.size)
        assertEquals(RouteOption.PRIMARY_ID, h.routes[0].id)
        assertTrue(h.routes[1].id.isNotBlank() && h.routes[1].id != RouteOption.PRIMARY_ID)
        assertEquals(Route.CloudflareAccess("ssh.example.com", AccessAuth.BrowserSignIn), h.routes[1].route)
        val saved = app.stores.hosts.save(h)
        // Re-open in the editor: same routes come back.
        val d2 = HostDraft(saved)
        assertEquals(2, d2.routes.size)
        assertEquals(RouteKind.CLOUDFLARE, d2.routes[1].kind)
        assertEquals("192.168.10.0/24", d2.routes[0].subnet)
    }

    @Test fun errorsLandOnFields() {
        I18n.lang = I18n.Lang.EN
        val d = HostDraft(null)
        d.routes[0].port = "abc"
        d.authKind = AuthKind.KEY
        assertFalse(validateDraft(app, d))
        assertNotNull(d.routes[0].portError)
        assertNotNull(d.authError)
        assertNotNull(d.routes[0].hostError ?: d.userError ?: d.nameError)
    }

    @Test fun addressFillsUserPortAndName() {
        val d = HostDraft(null)
        d.setAddress("deploy@10.0.0.5:2222")
        assertEquals("10.0.0.5", d.routes[0].hostname)
        assertEquals("deploy", d.username)
        assertEquals("2222", d.routes[0].port)
        assertEquals("10.0.0.5", d.name)
        // typing a bare host later keeps the user and port, and the auto name follows
        d.setAddress("10.0.0.6")
        assertEquals("deploy", d.username); assertEquals("2222", d.routes[0].port); assertEquals("10.0.0.6", d.name)
        // once the user names it, the name stays
        d.typeName("lab"); d.setAddress("10.0.0.7")
        assertEquals("lab", d.name)
        d.authKind = AuthKind.ASK
        assertTrue(validateDraft(app, d))
    }

    @Test fun badAddressErrorsOnTheField() {
        I18n.lang = I18n.Lang.EN
        val d = HostDraft(null)
        d.setAddress("host:99999"); d.username = "u"; d.authKind = AuthKind.ASK
        assertFalse(validateDraft(app, d))
        assertNotNull(d.routes[0].hostError)
    }

    @Test fun cloudflareDefaultsToLocalhostBehindAccess() {
        val d = HostDraft(null)
        d.setAddress("ssh.example.com")
        d.routes[0].pickKind(RouteKind.CLOUDFLARE)
        assertEquals("ssh.example.com", d.routes[0].accessHostname)
        assertEquals("localhost", d.routes[0].hostname)
        assertEquals("22", d.routes[0].port)
        d.setAccessHost("https://ssh2.example.com/")
        d.username = "u"; d.authKind = AuthKind.ASK
        assertTrue(validateDraft(app, d))
        val h = d.build()
        assertEquals(Route.CloudflareAccess("ssh2.example.com", AccessAuth.BrowserSignIn), h.routes[0].route)
        assertEquals("ssh2.example.com", d.name)
    }
}
