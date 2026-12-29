package com.lulabs.consolu.desktop

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

/** Every tr("…") key used by the session area exists in session_en and session_zh_TW, and both files have the same keys. */
class I18nSessionKeysTest {
    private fun load(name: String): Properties = Properties().apply {
        File("src/main/resources/i18n/$name").reader(Charsets.UTF_8).use { load(it) }
    }

    @Test fun keysComplete() {
        val en = load("session_en.properties").stringPropertyNames()
        val zh = load("session_zh_TW.properties").stringPropertyNames()
        assertTrue("only in en: ${en - zh}", (en - zh).isEmpty())
        assertTrue("only in zh_TW: ${zh - en}", (zh - en).isEmpty())
        val src = File("src/main/kotlin/com/lulabs/consolu/desktop")
        val used = HashSet<String>()
        val re = Regex("tr\\(\"([a-zA-Z0-9_.]+)\"")
        val reIf = Regex("tr\\(if \\([^)]*\\) \"([a-zA-Z0-9_.]+)\" else \"([a-zA-Z0-9_.]+)\"")
        for (d in listOf("session", "term", "sftp", "edit", "fwd", "net")) {
            File(src, d).walkTopDown().filter { it.name.endsWith(".kt") }.forEach { f ->
                val t = f.readText()
                re.findAll(t).forEach { used.add(it.groupValues[1]) }
                reIf.findAll(t).forEach { used.add(it.groupValues[1]); used.add(it.groupValues[2]) }
            }
        }
        val ui = load("ui_en.properties").stringPropertyNames().map { it.removeSuffix(".one").removeSuffix(".other") }.toSet()
        val ssh = load("ssh_en.properties").stringPropertyNames().map { it.removeSuffix(".one").removeSuffix(".other") }.toSet()
        val termx = load("termx_en.properties").stringPropertyNames()   // 0.1.15 terminal extras area
        val disc = load("disc_en.properties").stringPropertyNames()
        val power = load("power_en.properties").stringPropertyNames().map { it.removeSuffix(".one").removeSuffix(".other") }.toSet()   // 0.1.19
        val missing = used - en - ui - ssh - termx - disc - power
        assertTrue("tr keys missing from session_en: $missing", missing.isEmpty())
        // dynamic keys: every FailureCause and ConnectStage
        com.lulabs.consolu.service.FailureCause.entries.forEach { assertTrue("fail.${it.name}", "fail.${it.name}" in en) }
        com.lulabs.consolu.service.ConnectStage.entries.forEach { assertTrue("session.stage.${it.key}", "session.stage.${it.key}" in en) }
    }

    @Test fun placeholdersMatch() {
        val en = load("session_en.properties"); val zh = load("session_zh_TW.properties")
        val ph = Regex("%[sd]")
        for (k in en.stringPropertyNames()) {
            val a = ph.findAll(en.getProperty(k)).count(); val b = ph.findAll(zh.getProperty(k) ?: "").count()
            assertTrue("placeholder count differs for $k ($a vs $b)", a == b)
        }
    }
}
