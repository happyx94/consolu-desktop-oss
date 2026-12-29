package com.lulabs.consolu.desktop.i18n

import java.util.Locale
import java.util.Properties

/**
 * Tiny string table. Every `i18n/<area>_en.properties` resource is merged into the English table and every
 * `i18n/<area>_zh_TW.properties` into Traditional Chinese (UTF-8 files). Areas keep lanes from editing the same file:
 * `app_*` (shell), `session_*` (terminal / SFTP / editor / forwards), `ui_*` (0.1.4 polish: plurals, list / panel chrome), `disc_*` (network discovery). Missing zh-TW keys fall back to English, then the key.
 *
 *   tr("hosts.title")            tr("hosts.count", 3)  // String.format args
 */
object I18n {
    enum class Lang(val tag: String) { EN("en"), ZH_TW("zh_TW") }

    private val areas = listOf("app", "session", "ui", "ssh", "disc", "termx", "ux", "power")
    @Volatile var lang: Lang = systemLang()
    private val tables: Map<Lang, Map<String, String>> = Lang.values().associateWith { load(it) }

    fun systemLang(): Lang {
        val l = Locale.getDefault()
        return if (l.language == "zh" && (l.country in setOf("TW", "HK", "MO") || l.script == "Hant")) Lang.ZH_TW else Lang.EN
    }

    private fun load(lang: Lang): Map<String, String> {
        val out = HashMap<String, String>()
        for (a in areas) {
            val res = I18n::class.java.getResourceAsStream("/i18n/${a}_${lang.tag}.properties") ?: continue
            res.reader(Charsets.UTF_8).use { r -> Properties().apply { load(r) }.forEach { (k, v) -> out[k.toString()] = v.toString() } }
        }
        return out
    }

    fun has(key: String, l: Lang = lang) = tables[l]?.containsKey(key) == true
    fun keys(l: Lang): Set<String> = tables[l]?.keys ?: emptySet()

    fun tr(key: String, vararg args: Any?): String {
        val s = tables[lang]?.get(key) ?: tables[Lang.EN]?.get(key) ?: key
        return if (args.isEmpty()) s else String.format(s, *args)
    }
}

fun tr(key: String, vararg args: Any?): String = I18n.tr(key, *args)

/**
 * Plural-aware lookup: `<key>.one` when [n] == 1 and the current language has that form, else `<key>.other`
 * (Traditional Chinese may define only `.other`; it never falls back to the English `.one`). [n] is the first format arg.
 *   trn("ui.sftp.conflict.many", 3, "/etc")   // "3 items already exist in /etc."
 */
fun trn(key: String, n: Int, vararg more: Any?): String {
    val k = when {
        n == 1 && I18n.has("$key.one", I18n.lang) -> "$key.one"
        I18n.has("$key.other", I18n.Lang.EN) -> "$key.other"
        n == 1 && I18n.has("$key.one", I18n.Lang.EN) -> "$key.one"
        else -> key
    }
    return I18n.tr(k, n, *more)
}
