package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.service.FailureCause
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 0.1.17: a refused / unreachable name says which address it was dialled on, offers Edit host, and explains short names. */
class ConnectAddressCardTest {
    private var prev = I18n.lang
    @Before fun en() { prev = I18n.lang; I18n.lang = I18n.Lang.EN }
    @After fun restore() { I18n.lang = prev }

    private val short = ConnectTarget("mini", 22, "dev", null, "id_ed25519", null, AuthKindLite.KEY, saved = true)
    private val fqdn = short.copy(host = "web-1.example.com")
    private val ip = short.copy(host = "192.0.2.6")

    @Test fun triedAddressIsReadFromTheEngineMessage() {
        assertEquals("203.0.113.9", ConnectFeedback.triedAddress("mini (203.0.113.9):22 refused the connection.", "mini"))
        assertEquals("fd7a:115c::1", ConnectFeedback.triedAddress("mini (fd7a:115c::1):22 refused the connection.", "mini"))
        assertEquals("203.0.113.9", ConnectFeedback.triedAddress("Jump host 1/2: mini (203.0.113.9):22 refused the connection.", "mini"))
        assertEquals("203.0.113.9", ConnectFeedback.triedAddress("No route to mini (203.0.113.9). Check your network.", "mini"))
        assertNull(ConnectFeedback.triedAddress("mini:22 refused the connection.", "mini"))
        assertNull(ConnectFeedback.triedAddress("other (203.0.113.9):22 refused the connection.", "mini"))
        assertNull(ConnectFeedback.triedAddress("minis (203.0.113.9):22 refused", "mini"))
        assertNull(ConnectFeedback.triedAddress(null, "mini"))
    }

    @Test fun refusedNameNamesTheAddressAndOffersEditHostFirst() {
        val c = ConnectFeedback.errorCard(FailureCause.UNREACHABLE, "refused", "mini (203.0.113.9):22 refused the connection.", short)
        assertEquals("mini (203.0.113.9):22 refused the connection", c.title)
        assertEquals(FixAction.EDIT_ADDRESS, c.primary)
        assertEquals(FixAction.EDIT_PORT, c.alt)
        assertTrue(c.reconnect)
        assertEquals("Edit host", c.primary.label())
        assertTrue(c.hint!!, c.hint!!.contains("203.0.113.9") && c.hint!!.contains("mini"))
        assertEquals(HostFocus.ADDRESS, c.primary.focus)
    }

    @Test fun loopbackV6FullFormFromTheHarness() {
        val lh = short.copy(host = "localhost", port = 1)
        val c = ConnectFeedback.errorCard(FailureCause.UNREACHABLE, "refused", "localhost (0:0:0:0:0:0:0:1):1 refused the connection.", lh)
        assertEquals(FixAction.EDIT_ADDRESS, c.primary)
        assertTrue(c.title, c.title.contains("0:0:0:0:0:0:0:1"))
        assertTrue(c.hint != null)
    }

    @Test fun refusedIpKeepsThePortFirst() {
        val c = ConnectFeedback.errorCard(FailureCause.UNREACHABLE, "refused", "192.0.2.6:22 refused the connection.", ip)
        assertEquals("192.0.2.6:22 refused the connection", c.title)
        assertEquals(FixAction.EDIT_PORT, c.primary)
        assertEquals(FixAction.EDIT_ADDRESS, c.alt)
        assertNull(c.hint)
    }

    @Test fun refusedWithoutAnAddressKeepsTheOldCard() {
        val c = ConnectFeedback.errorCard(FailureCause.UNREACHABLE, "refused", null, fqdn)
        assertEquals(FixAction.EDIT_PORT, c.primary)
        assertEquals(FixAction.EDIT_ADDRESS, c.alt)
        assertNull(c.hint)
    }

    @Test fun dnsFailureOnAShortNameExplainsIt() {
        val c = ConnectFeedback.errorCard(FailureCause.DNS, "dns", "Can't find mini.", short)
        assertEquals(FixAction.EDIT_ADDRESS, c.primary)
        assertTrue(c.hint!!, c.hint!!.contains("short name"))
        assertNull(ConnectFeedback.errorCard(FailureCause.DNS, "dns", "Can't find web-1.example.com.", fqdn).hint)
    }

    @Test fun unreachableNameNamesTheAddress() {
        val c = ConnectFeedback.errorCard(FailureCause.UNREACHABLE, "unreachable", "No route to mini (203.0.113.9). Check your network.", short)
        assertEquals("Couldn't reach mini (203.0.113.9):22", c.title)
        assertEquals(FixAction.EDIT_ADDRESS, c.alt)
    }

    @Test fun quickConnectTabCantEditAHost() {
        val c = ConnectFeedback.errorCard(FailureCause.UNREACHABLE, "refused", "mini (203.0.113.9):22 refused the connection.", short.copy(saved = false))
        assertEquals(FixAction.RECONNECT, c.primary)
        assertNull(c.alt)
    }

    @Test fun traditionalChineseHasTheNewLines() {
        I18n.lang = I18n.Lang.ZH_TW
        val c = ConnectFeedback.errorCard(FailureCause.UNREACHABLE, "refused", "mini (203.0.113.9):22 refused the connection.", short)
        assertTrue(c.title, c.title.contains("203.0.113.9") && !c.title.contains("err."))
        assertTrue(c.hint!!, !c.hint!!.contains("err.") && c.hint!!.contains("203.0.113.9"))
        assertEquals("編輯主機", c.primary.label())
    }

    @Test fun tailscaleNameThatWontResolveSaysTurnTailscaleOn() {
        val ts = short.copy(host = "mini.tailnet-0000.ts.net")
        val c = ConnectFeedback.errorCard(FailureCause.DNS, "dns", "Can't find mini.tailnet-0000.ts.net.", ts)
        assertTrue(c.hint!!, c.hint!!.contains("Tailscale"))
        val t = ConnectFeedback.errorCard(FailureCause.TIMEOUT, "timeout", "Timed out while connecting.", short.copy(host = "100.100.1.2"))
        assertTrue(t.hint!!, t.hint!!.contains("Tailscale"))
        // a refusal is the machine's own answer: no Tailscale advice
        assertNull(ConnectFeedback.errorCard(FailureCause.UNREACHABLE, "refused", "100.100.1.2:22 refused the connection.", short.copy(host = "100.100.1.2")).hint)
    }

    @Test fun ipLiterals() {
        assertTrue(ConnectFeedback.isIpLiteral("192.0.2.6"))
        assertTrue(ConnectFeedback.isIpLiteral("fe80::1"))
        assertTrue(ConnectFeedback.isIpLiteral("[2001:db8::5]"))
        assertTrue(!ConnectFeedback.isIpLiteral("mini"))
        assertTrue(!ConnectFeedback.isIpLiteral("1.2.3.4.example.com"))
        assertTrue(!ConnectFeedback.isIpLiteral("999.1.1.1"))
    }
}
