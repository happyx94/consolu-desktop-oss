package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.service.ConnectStage
import com.lulabs.consolu.service.FailureCause
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Staged connecting text and the error → fixing-action map. */
class ConnectFeedbackTest {
    private var prev = I18n.lang
    @Before fun en() { prev = I18n.lang; I18n.lang = I18n.Lang.EN }
    @After fun restore() { I18n.lang = prev }

    private val direct = ConnectTarget("web-1.example.com", 22, "deploy", null, "Desk PC", null, AuthKindLite.KEY, saved = true)
    private val cf = ConnectTarget("localhost", 22, "deploy", "ssh.example.com", "Desk PC", "Deploy bot", AuthKindLite.KEY, saved = true)
    private val quick = direct.copy(saved = false)

    @Test fun stagesReadInOrder() {
        assertEquals("Connecting to web-1.example.com:22…", ConnectFeedback.stageText(ConnectStage.DNS, direct))
        assertEquals("Connecting to web-1.example.com:22…", ConnectFeedback.stageText(ConnectStage.TCP, direct))
        assertEquals("Verifying server…", ConnectFeedback.stageText(ConnectStage.SSH, direct))
        assertEquals("Waiting for you to check the server's key…", ConnectFeedback.stageText(ConnectStage.SSH, direct, hostKeyPrompt = true))
        assertEquals("Signing in as deploy…", ConnectFeedback.stageText(ConnectStage.AUTH, direct))
        assertEquals("Signing in…", ConnectFeedback.stageText(ConnectStage.AUTH, direct.copy(user = "")))
        assertEquals("Opening shell…", ConnectFeedback.stageText(ConnectStage.SHELL, direct))
    }

    @Test fun cloudflareStageNamesTheAccessHost() {
        assertEquals("Contacting Cloudflare Access (ssh.example.com)…", ConnectFeedback.stageText(ConnectStage.ACCESS, cf))
        assertEquals("Contacting Cloudflare Access (ssh.example.com)…", ConnectFeedback.stageText(null, cf))
    }

    @Test fun ipv6HostPortIsBracketed() {
        assertEquals("Connecting to [fe80::1]:2222…", ConnectFeedback.stageText(ConnectStage.TCP, direct.copy(host = "fe80::1", port = 2222)))
    }

    @Test fun elapsedShowsFromThreeSeconds() {
        assertEquals("", ConnectFeedback.elapsedSuffix(2999))
        assertEquals(" · 3 s", ConnectFeedback.elapsedSuffix(3000))
        assertEquals(" · 25 s", ConnectFeedback.elapsedSuffix(25_400))
    }

    @Test fun errorsMapToFixingActions() {
        fun card(c: FailureCause, t: ConnectTarget = direct, code: String? = null) = ConnectFeedback.errorCard(c, code, "raw message", t)
        card(FailureCause.DNS).let { assertEquals(FixAction.EDIT_ADDRESS, it.primary); assertTrue(it.title.contains("web-1.example.com")); assertTrue(it.reconnect) }
        assertEquals(FixAction.EDIT_ACCESS_HOST, card(FailureCause.DNS, cf).primary)
        card(FailureCause.UNREACHABLE, code = "refused").let { assertEquals(FixAction.EDIT_PORT, it.primary); assertTrue(it.title.contains("web-1.example.com:22")) }
        card(FailureCause.TIMEOUT).let { assertEquals(FixAction.RECONNECT, it.primary); assertEquals(FixAction.EDIT_ADDRESS, it.alt); assertFalse(it.reconnect) }
        card(FailureCause.ACCESS_DENIED, cf).let { assertEquals(FixAction.CHANGE_TOKEN, it.primary); assertTrue(it.title.contains("Deploy bot")) }
        card(FailureCause.ACCESS_DENIED, cf.copy(tokenName = null)).let { assertEquals(FixAction.SIGN_IN_AGAIN, it.primary); assertFalse(it.reconnect) }
        card(FailureCause.AUTH_FAILED).let {
            assertEquals(FixAction.CHOOSE_KEY, it.primary); assertEquals(FixAction.TRY_PASSWORD, it.alt)
            assertTrue(it.title.contains("Desk PC") && it.title.contains("deploy"))
        }
        assertEquals(FixAction.TRY_PASSWORD, card(FailureCause.AUTH_FAILED, direct.copy(auth = AuthKindLite.PASSWORD)).primary)
        assertEquals(FixAction.CHOOSE_KEY, card(FailureCause.KEY_UNUSABLE).primary)
        assertEquals(FixAction.EDIT_PORT, card(FailureCause.PROTOCOL).primary)
    }

    /** 0.1.7: auth timeout / unknown errors get a second action that fits them (not "Edit address"). */
    @Test fun timeoutAndUnknownGetFittingSecondActions() {
        ConnectFeedback.errorCard(FailureCause.AUTH_TIMED_OUT, "auth_timeout", "x", direct).let {
            assertEquals(FixAction.RECONNECT, it.primary); assertEquals(FixAction.EDIT_SIGN_IN, it.alt)
            assertTrue(it.title, it.title.contains("Desk PC") || it.title.contains("web-1.example.com"))
        }
        for (c in listOf(null, FailureCause.UNKNOWN, FailureCause.ENGINE_MISSING)) ConnectFeedback.errorCard(c, null, "boom", direct).let {
            assertEquals(FixAction.RECONNECT, it.primary); assertEquals("$c", FixAction.COPY_DETAILS, it.alt)
        }
        // a quick-connect tab (nothing saved to edit) still gets Copy details, but no editor action
        assertEquals(FixAction.COPY_DETAILS, ConnectFeedback.errorCard(null, null, "boom", direct.copy(saved = false)).alt)
        assertEquals(null, ConnectFeedback.errorCard(FailureCause.AUTH_TIMED_OUT, null, null, direct.copy(saved = false)).alt)
        assertEquals("Change sign-in", FixAction.EDIT_SIGN_IN.label())
        assertEquals("Copy details", FixAction.COPY_DETAILS.label())
    }

    @Test fun detailsCarryTheRawError() {
        val c = ConnectFeedback.errorCard(FailureCause.UNREACHABLE, "no_route", "java.net.NoRouteToHostException: boom", direct)
        assertTrue(c.details.contains("UNREACHABLE") && c.details.contains("no_route") && c.details.contains("boom"))
    }

    @Test fun quickConnectCannotEditAHost() {
        val c = ConnectFeedback.errorCard(FailureCause.DNS, null, null, quick)
        assertEquals(FixAction.RECONNECT, c.primary); assertNull(c.alt); assertFalse(c.reconnect)
        assertEquals(FixAction.TRY_PASSWORD, ConnectFeedback.errorCard(FailureCause.AUTH_FAILED, null, null, quick).alt)
    }

    @Test fun everyFixHasALabelInBothLanguages() {
        for (l in I18n.Lang.entries) for (a in FixAction.entries) assertTrue("${a.name} $l", I18n.has("fix.${a.name.lowercase()}", l))
    }
    @Test fun fixesPointAtTheFieldThatFailed() {
        fun card(c: FailureCause, t: ConnectTarget, code: String? = null) = ConnectFeedback.errorCard(c, code, null, t)
        // an Access route has no Address field: its address fix is the Access hostname
        assertEquals(FixAction.EDIT_ACCESS_HOST, card(FailureCause.TIMEOUT, cf).alt)
        assertEquals(FixAction.EDIT_ACCESS_HOST, card(FailureCause.UNREACHABLE, cf).alt)
        // route 2+ failing on its own (pinned / single attempt): the fix opens the routes section, not route 1
        val r2 = direct.copy(host = "wan.example.com", primaryRoute = false)
        assertEquals(FixAction.EDIT_ROUTES, card(FailureCause.DNS, r2).primary)
        assertEquals(FixAction.EDIT_ROUTES, card(FailureCause.UNREACHABLE, r2, "refused").primary)
        assertEquals(FixAction.EDIT_ROUTES, card(FailureCause.ACCESS_DENIED, cf.copy(primaryRoute = false)).primary)
        card(FailureCause.TIMEOUT, r2).let { assertEquals(FixAction.RECONNECT, it.primary); assertEquals(FixAction.EDIT_ROUTES, it.alt) }
        // host-wide fields stay where they are
        assertEquals(FixAction.CHOOSE_KEY, card(FailureCause.AUTH_FAILED, r2).primary)
    }

    @Test fun targetKnowsWhichRouteIsDialled() {
        val h = com.lulabs.consolu.core.model.Host(id = "h", name = "h", hostname = "10.0.0.5", port = 22, username = "u",
            auth = com.lulabs.consolu.core.model.HostAuth.AskEveryTime,
            altRoutes = listOf(com.lulabs.consolu.core.model.RouteOption("wan", "WAN", com.lulabs.consolu.core.model.Route.Direct, "wan.example.com", 2022)))
        assertTrue(ConnectFeedback.target(h, null, { null }, { null }).primaryRoute)
        assertTrue(ConnectFeedback.target(h, h.routes[0].id, { null }, { null }).primaryRoute)
        ConnectFeedback.target(h, "wan", { null }, { null }).let { assertFalse(it.primaryRoute); assertEquals("wan.example.com", it.host); assertEquals(2022, it.port) }
    }
}
