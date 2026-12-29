package com.lulabs.consolu.desktop.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Properties

class I18nUiPluralTest {
    private fun load(n: String) = I18nUiPluralTest::class.java.getResourceAsStream("/i18n/$n.properties")!!.reader(Charsets.UTF_8).use { Properties().apply { load(it) } }

    @Test fun uiKeysMatchExceptEnglishOneForms() {
        val en = load("ui_en").stringPropertyNames(); val zh = load("ui_zh_TW").stringPropertyNames()
        val enNoOne = en.filterNot { it.endsWith(".one") }.toSet()
        assertEquals("only in ui_en: ${enNoOne - zh}", emptySet<String>(), enNoOne - zh)
        assertEquals("only in ui_zh_TW: ${zh - en}", emptySet<String>(), zh - en)
        // every .one has its .other
        for (k in en.filter { it.endsWith(".one") }) assertTrue("$k has no .other", k.removeSuffix(".one") + ".other" in en)
        assertFalse("zh has no plural .one forms", zh.any { it.endsWith(".one") })
    }

    @Test fun uiPlaceholdersMatch() {
        val en = load("ui_en"); val zh = load("ui_zh_TW")
        val re = Regex("%(\\d+\\$)?[sd]")
        fun ph(s: String?) = re.findAll(s ?: "").map { it.value.last() }.sorted().toList()
        for (k in zh.stringPropertyNames()) assertEquals("placeholders differ for $k", ph(en.getProperty(k)), ph(zh.getProperty(k)))
    }

    @Test fun noParenthesisedPluralsLeftInVisibleKeys() {
        for (n in listOf("ui_en")) for (k in load(n).stringPropertyNames()) assertFalse("$k uses (s)", load(n).getProperty(k).contains("(s)"))
    }

    @Test fun pluralFormsPickedByCount() {
        val prev = I18n.lang
        try {
            I18n.lang = I18n.Lang.EN
            assertEquals("1 session still open will be disconnected.", trn("exit.body", 1))
            assertEquals("2 sessions still open will be disconnected.", trn("exit.body", 2))
            assertEquals("0 hosts", trn("ui.hosts.count", 0))
            assertEquals("1 host", trn("ui.hosts.count", 1))
            assertEquals("1 item already exists in /etc.", trn("ui.sftp.conflict.many", 1, "/etc"))
            assertEquals("3 items already exist in /etc.", trn("ui.sftp.conflict.many", 3, "/etc"))
            assertEquals("Only on 2 hosts", trn("ui.snip.only_on_n", 2))
            I18n.lang = I18n.Lang.ZH_TW
            assertEquals("仍開啟的 1 個工作階段將會中斷連線。", trn("exit.body", 1))
            assertEquals("仍開啟的 2 個工作階段將會中斷連線。", trn("exit.body", 2))
            assertEquals("1 台主機", trn("ui.hosts.count", 1))   // zh has only .other: never the English .one
            assertEquals("/etc 中已有 3 個同名項目。", trn("ui.sftp.conflict.many", 3, "/etc"))
            assertEquals("/etc 中已有「a.conf」。", tr("ui.sftp.conflict.single", "a.conf", "/etc"))
        } finally { I18n.lang = prev }
    }
}
