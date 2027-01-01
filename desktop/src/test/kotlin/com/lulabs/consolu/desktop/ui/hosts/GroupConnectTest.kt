package com.lulabs.consolu.desktop.ui.hosts

import com.lulabs.consolu.desktop.i18n.I18n
import org.junit.Assert.assertEquals
import org.junit.Test

/** 1.17.0: Connect all on a host group. */
class GroupConnectTest {
    @Test fun countsHostsThatAlreadyHaveATab() {
        assertEquals(0, GroupConnect.alreadyOpen(listOf("a", "b", "c"), emptySet()))
        assertEquals(2, GroupConnect.alreadyOpen(listOf("a", "b", "c"), setOf("a", "c", "zz")))
    }

    @Test fun theNoticeSaysWhatHappened() {
        val prev = I18n.lang
        try {
            I18n.lang = I18n.Lang.EN
            assertEquals("Opened 3 hosts from Web", GroupConnect.message("Web", 3, 0))
            assertEquals("Opened 1 host from Web (2 already had a tab)", GroupConnect.message("Web", 3, 2))
            assertEquals("Opened 2 hosts from Web (1 already had a tab)", GroupConnect.message("Web", 3, 1))
            assertEquals("Every host in Web already has a tab", GroupConnect.message("Web", 3, 3))
            I18n.lang = I18n.Lang.ZH_TW
            assertEquals("已開啟 Web 裡的 3 台主機", GroupConnect.message("Web", 3, 0))
            assertEquals("已開啟 Web 裡的 1 台主機（2 台原本就有分頁）", GroupConnect.message("Web", 3, 2))
            assertEquals("Web 裡的每台主機都已經有分頁", GroupConnect.message("Web", 2, 2))
        } finally { I18n.lang = prev }
    }

    @Test fun aBigGroupAsksFirst() {
        assertEquals(8, GroupConnect.ASK_OVER)
    }
}
