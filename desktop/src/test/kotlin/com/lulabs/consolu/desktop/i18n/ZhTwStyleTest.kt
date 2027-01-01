package com.lulabs.consolu.desktop.i18n

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Properties

/**
 * 0.1.21 (polish sweep): zh-TW strings read as Taiwan Traditional Chinese. Parity of keys is [I18nKeysTest]; this checks
 * the values: no English sentence left untranslated, full-width punctuation next to Chinese text, one separator (" · "),
 * and the agreed terms (連接埠, 指令片段, 密語, 捲動緩衝區 …) instead of their old variants.
 */
class ZhTwStyleTest {
    private val areas = listOf("app", "session", "ui", "ssh", "disc", "termx", "ux", "power")
    private fun load(tag: String): Map<String, String> {
        val m = HashMap<String, String>()
        for (a in areas) {
            val res = ZhTwStyleTest::class.java.getResourceAsStream("/i18n/${a}_$tag.properties") ?: error("missing ${a}_$tag")
            res.reader(Charsets.UTF_8).use { r -> Properties().apply { load(r) }.forEach { (k, v) -> m[k.toString()] = v.toString() } }
        }
        return m
    }
    private val en = load("en")
    private val zh = load("zh_TW")
    private val fmt = Regex("%(\\d+\\$)?[sd]")

    /** Two or more words with a lower-case one: a sentence, not a product name like "Cloudflare Access". */
    private fun englishSentence(v: String): Boolean {
        val words = Regex("[A-Za-z]+").findAll(v.replace(fmt, "")).map { it.value }.toList()
        return words.size >= 2 && words.any { w -> w.length >= 2 && w.all { it.isLowerCase() } }
    }

    @Test fun noEnglishSentenceLeftInZhTw() {
        val same = zh.filter { (k, v) -> en[k] == v && englishSentence(v) }.keys.sorted()
        assertEquals("zh-TW values identical to EN that read as English sentences: $same", emptyList<String>(), same)
    }

    @Test fun fullWidthPunctuationNextToChinese() {
        val han = "[\\u3400-\\u9fff]"
        val bad = Regex("$han[,;?!()]|[,;?!(]$han|$han:(?!連接埠)|(?<!主機):$han|$han\\.(\\s|$)|\\.\\.\\.")
        val hits = zh.filter { (k, v) -> !k.endsWith(".kw") && bad.containsMatchIn(v.replace(Regex("\\{\\{[^}]*\\}\\}"), "")) }
            .map { "${it.key}=${it.value}" }.sorted()
        assertEquals("half-width punctuation next to Chinese (use ，；：？！（）。…): $hits", emptyList<String>(), hits)
    }

    @Test fun oneSeparatorAndAgreedTerms() {
        val old = mapOf(
            "・" to "the separator is \" · \"",
            "通訊埠" to "port = 連接埠",
            "程式片段" to "snippet = 指令片段",
            "殼層" to "shell stays shell",
            "回捲" to "scrollback = 捲動緩衝區",
            "捲動記錄" to "scrollback = 捲動緩衝區",
            "捲動紀錄" to "scrollback = 捲動緩衝區",
            "家目錄" to "home folder = 主資料夾",
            "您" to "address the user as 你",
            "Client ID" to "Client ID = 用戶端 ID",
            "Client Secret" to "Client Secret = 用戶端密鑰",
        )
        val hits = zh.flatMap { (k, v) -> old.filter { v.contains(it.key) }.map { "$k (${it.value})" } }.sorted()
        assertEquals("old or mixed terms in zh-TW: $hits", emptyList<String>(), hits)
    }

    @Test fun keyPassphraseIsMiYu() {
        // a key's passphrase is 密語; 密碼 stays for sign-in passwords and 備份密碼 for the backup passphrase
        val keyPass = listOf("ssh.unlock", "ssh.locked.line.other", "ssh.report.locked.other", "keys.pass.title", "keys.pass.field")
        val hits = keyPass.filter { zh[it]?.contains("密碼") == true }
        assertEquals("key passphrase strings must say 密語: $hits", emptyList<String>(), hits)
    }

    /** 1.17.0: "shell" is written in lower case in Chinese text, as the release notes do (PowerShell, Shift stay). */
    @Test fun shellIsLowerCase() {
        val hits = zh.filter { (_, v) -> Regex("(?<![A-Za-z])Shell(?![A-Za-z])").containsMatchIn(v) }.keys.sorted()
        assertEquals("zh-TW strings with \"Shell\" (write shell): $hits", emptyList<String>(), hits)
    }
}
