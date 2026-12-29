package com.lulabs.consolu.desktop

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

/** ssh_en / ssh_zh_TW: same keys (zh has no `.one` plural form), same placeholders, and every tr("ssh.…") used exists. */
class I18nSshKeysTest {
    private fun load(name: String): Properties = Properties().apply {
        File("src/main/resources/i18n/$name").reader(Charsets.UTF_8).use { load(it) }
    }
    private fun base(k: String) = k.removeSuffix(".one").removeSuffix(".other")

    @Test fun keysComplete() {
        val en = load("ssh_en.properties").stringPropertyNames().map(::base).toSet()
        val zh = load("ssh_zh_TW.properties").stringPropertyNames().map(::base).toSet()
        assertTrue("only in en: ${en - zh}", (en - zh).isEmpty())
        assertTrue("only in zh_TW: ${zh - en}", (zh - en).isEmpty())
        val used = HashSet<String>()
        val re = Regex("tr[A-Za-z]*\\(\"(ssh\\.[a-zA-Z0-9_.]+)\"")
        File("src/main/kotlin/com/lulabs/consolu/desktop").walkTopDown().filter { it.name.endsWith(".kt") }.forEach { f ->
            re.findAll(f.readText()).forEach { used.add(base(it.groupValues[1])) }
        }
        assertTrue("ssh keys used but missing: ${used - en}", (used - en).isEmpty())
    }

    @Test fun placeholdersMatch() {
        val en = load("ssh_en.properties"); val zh = load("ssh_zh_TW.properties")
        val ph = Regex("%[sd]")
        for (k in en.stringPropertyNames()) {
            val zk = if (zh.getProperty(k) != null) k else base(k) + ".other"
            val a = ph.findAll(en.getProperty(k)).count(); val b = ph.findAll(zh.getProperty(zk) ?: "").count()
            assertTrue("placeholder count differs for $k ($a vs $b)", a == b)
        }
    }
}
