package com.lulabs.consolu.desktop.ui.hosts

import com.lulabs.consolu.desktop.i18n.I18n
import org.junit.Assert.assertEquals
import org.junit.Test

/** 1.17.0: Connect all on a host group. */
class GroupConnectTest {
    @Test fun countsTheTabsThatWouldBeNew() {
        assertEquals(3, GroupConnect.newTabs(listOf("a", "b", "c")) { false })
        assertEquals(1, GroupConnect.newTabs(listOf("a", "b", "c")) { it in setOf("a", "c", "zz") })
        assertEquals(0, GroupConnect.newTabs(listOf("a", "a")) { it == "a" })
        assertEquals(1, GroupConnect.newTabs(listOf("a", "a")) { false })
    }

    @Test fun theNoticeSaysWhatHappened() {
        val prev = I18n.lang
        try {
            I18n.lang = I18n.Lang.EN
            // the third number is how many tabs really opened
            assertEquals("Opened 3 hosts from Web", GroupConnect.message("Web", 3, 3))
            assertEquals("Opened 1 host from Web (2 already had a tab)", GroupConnect.message("Web", 3, 1))
            assertEquals("Opened 2 hosts from Web (1 already had a tab)", GroupConnect.message("Web", 3, 2))
            assertEquals("Every host in Web already has a tab", GroupConnect.message("Web", 3, 0))
            assertEquals("Connect all 5 hosts in Web", com.lulabs.consolu.desktop.i18n.tr("hosts.group.connect_all", 5, "Web"))
            I18n.lang = I18n.Lang.ZH_TW
            assertEquals("已開啟「Web」群組的 3 台主機", GroupConnect.message("Web", 3, 3))
            assertEquals("已開啟「Web」群組的 1 台主機（2 台原本就有分頁）", GroupConnect.message("Web", 3, 1))
            assertEquals("「Web」群組的主機都已經有分頁", GroupConnect.message("Web", 2, 0))
            assertEquals("全部連線：Web（5 台）", com.lulabs.consolu.desktop.i18n.tr("hosts.group.connect_all", 5, "Web"))
        } finally { I18n.lang = prev }
    }

    @Test fun aBigGroupAsksFirst() {
        assertEquals(8, GroupConnect.ASK_OVER)
    }
}
