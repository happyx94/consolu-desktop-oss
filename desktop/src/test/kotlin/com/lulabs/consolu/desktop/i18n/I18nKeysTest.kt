package com.lulabs.consolu.desktop.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Properties

class I18nKeysTest {
    private fun keys(name: String): Set<String> {
        val res = I18nKeysTest::class.java.getResourceAsStream("/i18n/$name.properties") ?: error("missing $name")
        return res.reader(Charsets.UTF_8).use { r -> Properties().apply { load(r) }.keys.map { it.toString() }.toSet() }
    }

    @Test fun appFilesHaveIdenticalKeys() {
        val en = keys("app_en"); val zh = keys("app_zh_TW")
        assertEquals("only in app_en: ${en - zh}", emptySet<String>(), en - zh)
        assertEquals("only in app_zh_TW: ${zh - en}", emptySet<String>(), zh - en)
        assertTrue(en.size > 300)
    }

    @Test fun sessionFilesHaveIdenticalKeys() {
        val en = keys("session_en"); val zh = keys("session_zh_TW")
        assertEquals("only in session_en: ${en - zh}", emptySet<String>(), en - zh)
        assertEquals("only in session_zh_TW: ${zh - en}", emptySet<String>(), zh - en)
    }

    @Test fun termxFilesHaveIdenticalKeys() {
        val en = keys("termx_en"); val zh = keys("termx_zh_TW")
        assertEquals("only in termx_en: ${en - zh}", emptySet<String>(), en - zh)
        assertEquals("only in termx_zh_TW: ${zh - en}", emptySet<String>(), zh - en)
        val prev = I18n.lang
        try {
            I18n.lang = I18n.Lang.ZH_TW
            assertEquals("放開以上傳到 /srv", tr("termx.drop", "/srv"))
            I18n.lang = I18n.Lang.EN
            assertEquals("Drop to upload to /srv", tr("termx.drop", "/srv"))
        } finally { I18n.lang = prev }
    }

    /** 0.1.19 area (panes, cursor, keyboard): same keys and placeholders in both languages, none shadowing another area. */
    @Test fun powerFilesHaveIdenticalKeysAndPlaceholders() {
        fun load(n: String) = I18nKeysTest::class.java.getResourceAsStream("/i18n/$n.properties")!!.reader(Charsets.UTF_8).use { Properties().apply { load(it) } }
        val en = load("power_en"); val zh = load("power_zh_TW")
        assertEquals(en.stringPropertyNames(), zh.stringPropertyNames())
        val re = Regex("%(\\d+\\$)?[sd]")
        for (k in en.stringPropertyNames()) assertEquals("placeholders differ for $k",
            re.findAll(en.getProperty(k)).map { it.value }.toList(), re.findAll(zh.getProperty(k)).map { it.value }.toList())
        for (a in listOf("app", "session", "ui", "ssh", "disc", "termx", "ux")) {
            val other = keys("${a}_en")
            assertEquals("power keys also in $a", emptySet<String>(), en.stringPropertyNames().intersect(other))
        }
    }

    /** Same printf placeholders in both languages, so String.format never throws on one of them. */
    @Test fun placeholdersMatch() {
        fun load(n: String) = I18nKeysTest::class.java.getResourceAsStream("/i18n/$n.properties")!!.reader(Charsets.UTF_8).use { Properties().apply { load(it) } }
        val en = load("app_en"); val zh = load("app_zh_TW")
        val re = Regex("%(\\d+\\$)?[sd]")
        for (k in en.stringPropertyNames()) {
            val a = re.findAll(en.getProperty(k)).map { it.value.last() }.sorted().toList()
            val b = re.findAll(zh.getProperty(k) ?: "").map { it.value.last() }.sorted().toList()
            assertEquals("placeholders differ for $k", a, b)
        }
    }

    @Test fun zhTwLoadsAndFallsBack() {
        val prev = I18n.lang
        try {
            I18n.lang = I18n.Lang.ZH_TW
            assertEquals("主機", tr("nav.hosts"))
            assertEquals("連線到 web-1", tr("hosts.quick", "web-1"))
            I18n.lang = I18n.Lang.EN
            assertEquals("Hosts", tr("nav.hosts"))
        } finally { I18n.lang = prev }
    }
}
