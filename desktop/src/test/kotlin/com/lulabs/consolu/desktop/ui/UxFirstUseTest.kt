package com.lulabs.consolu.desktop.ui

import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.desktop.term.AppShortcut
import com.lulabs.consolu.desktop.term.ClipAction
import com.lulabs.consolu.desktop.term.TerminalKeymap
import com.lulabs.consolu.desktop.term.TerminalShortcuts
import com.lulabs.consolu.desktop.ui.keys.DotSshUi
import com.lulabs.consolu.desktop.ui.keys.welcomeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.event.KeyEvent
import java.io.File
import java.util.Properties

/** 0.1.16 first-use UX: ux_* strings, the Hosts welcome .ssh line, and the shortcut sheet matching the real key handlers. */
class UxFirstUseTest {
    private fun load(name: String): Properties = Properties().apply { File("src/main/resources/i18n/$name").reader(Charsets.UTF_8).use { load(it) } }
    private fun base(k: String) = k.removeSuffix(".one").removeSuffix(".other")

    @Test fun uxStringsComplete() {
        val en = load("ux_en.properties"); val zh = load("ux_zh_TW.properties")
        val enB = en.stringPropertyNames().map(::base).toSet(); val zhB = zh.stringPropertyNames().map(::base).toSet()
        assertTrue("only in en: ${enB - zhB}", (enB - zhB).isEmpty())
        assertTrue("only in zh_TW: ${zhB - enB}", (zhB - enB).isEmpty())
        val ph = Regex("%[sd]")
        for (k in en.stringPropertyNames()) {
            val zk = if (zh.getProperty(k) != null) k else base(k) + ".other"
            assertEquals("placeholders for $k", ph.findAll(en.getProperty(k)).count(), ph.findAll(zh.getProperty(zk) ?: "").count())
        }
        // every ux.* key the code uses, and every key of the sheet, exists
        val used = HashSet<String>()
        val re = Regex("tr[A-Za-z]*\\(\"(ux\\.[a-zA-Z0-9_.]+)\"")
        File("src/main/kotlin/com/lulabs/consolu/desktop").walkTopDown().filter { it.name.endsWith(".kt") }.forEach { f -> re.findAll(f.readText()).forEach { used.add(it.groupValues[1]) } }
        KeyboardShortcuts.groups.forEach { g -> used.add(g.titleKey); g.noteKey?.let { used.add(it) }; g.entries.forEach { used.add(it.labelKey) } }
        // 0.1.19: pane rows live in the power area
        val power = (load("power_en.properties").stringPropertyNames() intersect load("power_zh_TW.properties").stringPropertyNames())
        assertTrue("ux keys used but missing: ${used - enB - power}", (used - enB - power).isEmpty())
        listOf("palette.act.shortcuts", "palette.act.shortcuts.kw", "palette.act.duplicate", "palette.act.duplicate.kw").forEach { assertTrue(it, it in enB && it in zhB) }
    }

    @Test fun welcomeLine() {
        val prev = I18n.lang
        try {
            I18n.lang = I18n.Lang.EN
            assertEquals("Found 2 keys and 3 hosts in .ssh", welcomeText(DotSshUi.WelcomeInfo(2, 0, 3)))
            assertEquals("Found 1 key in .ssh", welcomeText(DotSshUi.WelcomeInfo(1, 0, 0)))
            assertEquals("Found 1 host in .ssh", welcomeText(DotSshUi.WelcomeInfo(0, 0, 1)))
            assertEquals("Found 3 keys in .ssh · 1 needs its passphrase", welcomeText(DotSshUi.WelcomeInfo(3, 1, 0)))
            assertEquals("Found 3 keys in .ssh · 2 need their passphrase", welcomeText(DotSshUi.WelcomeInfo(3, 2, 0)))
            I18n.lang = I18n.Lang.ZH_TW
            assertEquals("在 .ssh 中找到 2 把金鑰和 3 台主機", welcomeText(DotSshUi.WelcomeInfo(2, 0, 3)))
            assertEquals("在 .ssh 中找到 1 把金鑰", welcomeText(DotSshUi.WelcomeInfo(1, 0, 0)))
        } finally { I18n.lang = prev }
    }

    /** Each key on the sheet is what the handlers really do (or a JediTerm / window-level key checked by the harness). */
    @Test fun sheetMatchesHandlers() {
        com.lulabs.consolu.desktop.term.Keymap.resetForTest()
        val c = KeyEvent::class.java
        fun code(name: String): Int = when (name) {
            "PgDn" -> KeyEvent.VK_PAGE_DOWN; "PgUp" -> KeyEvent.VK_PAGE_UP; "Tab" -> KeyEvent.VK_TAB; "Insert" -> KeyEvent.VK_INSERT
            "," -> KeyEvent.VK_COMMA; "=" -> KeyEvent.VK_EQUALS; "-" -> KeyEvent.VK_MINUS; "F4" -> KeyEvent.VK_F4; "Plus" -> KeyEvent.VK_PLUS
            else -> c.getField("VK_" + name.uppercase()).getInt(null)
        }
        // 0.1.19: every rebindable action ([Keymap]) must be found again from the sheet's text by the handlers' lookup
        val byLabel = com.lulabs.consolu.desktop.term.Keymap.META.entries.associate { it.value.labelKey to it.key }
        // JediTerm action keys (TerminalView settings) and window-level keys: covered by the uxShots / uiDShots harnesses
        // 1.9.0: Enter on an ended pane and Ctrl+L in Files: DeadEnterTest + winAppCheck
        val elsewhere = setOf("Ctrl+Shift+A", "Ctrl+Shift+K", "Shift+PgUp", "Shift+PgDn", "Ctrl+Click", "Ctrl+/", "Enter", "Ctrl+L")
        var checked = 0
        for (g in KeyboardShortcuts.groups) for (e in g.entries) for (k in e.keys) {
            if (k in elsewhere) continue
            if (k == "Ctrl+1…9") { (1..9).forEach { n -> assertEquals(n, TerminalShortcuts.tabDigit(KeyEvent.VK_0 + n, true, false, false, true)) }; checked++; continue }
            val parts = k.split('+')
            val ctrl = "Ctrl" in parts; val shift = "Shift" in parts; val alt = "Alt" in parts
            val kc = code(parts.last().ifEmpty { "Plus" })
            val chord = com.lulabs.consolu.desktop.term.KeyChord(kc, ctrl, shift, alt)
            val action = byLabel[e.labelKey]
            val ok = when {
                action != null -> com.lulabs.consolu.desktop.term.Keymap.lookup(chord) == action && chord.label == k &&
                    (alt || TerminalShortcuts.classify(kc, ctrl, shift, false) == action)
                alt -> TerminalShortcuts.isWindowClose(kc, ctrl, shift, alt, false)
                e.labelKey == "ux.keys.copy" -> TerminalKeymap.clipAction(kc, ctrl, shift, false, hasSelection = true, ctrlVSendsLiteral = false) == ClipAction.COPY
                e.labelKey == "ux.keys.paste" -> TerminalKeymap.clipAction(kc, ctrl, shift, false, hasSelection = false, ctrlVSendsLiteral = false) == ClipAction.PASTE
                e.labelKey == "ux.keys.zoom" -> TerminalKeymap.zoomStep(kc, ctrl, shift, false) != null
                else -> false
            }
            assertTrue("sheet says $k for ${e.labelKey}, the handler disagrees", ok)
            checked++
        }
        assertTrue("checked $checked", checked >= 30)
        // a rebinding shows on the sheet and the old key is gone from it
        try {
            com.lulabs.consolu.desktop.term.Keymap.set(AppShortcut.DUPLICATE, listOf(com.lulabs.consolu.desktop.term.KeyChord(KeyEvent.VK_D, ctrl = true, shift = true)))
            val dup = KeyboardShortcuts.groups.flatMap { it.entries }.single { it.labelKey == "pane.keys.duplicate" }
            assertEquals(listOf("Ctrl+Shift+D"), dup.keys)
            assertEquals(AppShortcut.DUPLICATE, TerminalShortcuts.classify(KeyEvent.VK_D, true, true, false))
        } finally { com.lulabs.consolu.desktop.term.Keymap.resetForTest() }
        // the Panes group says Alt+Shift+- is a split while it is one, and not once it's rebound
        fun note() = KeyboardShortcuts.groups.single { it.titleKey == "pane.keys.sec" }.noteKey
        assertEquals("pane.keys.split_note", note())
        try {
            com.lulabs.consolu.desktop.term.Keymap.set(AppShortcut.SPLIT_DOWN, listOf(com.lulabs.consolu.desktop.term.KeyChord(KeyEvent.VK_F7, ctrl = true, shift = true)))
            assertEquals(null, note())
        } finally { com.lulabs.consolu.desktop.term.Keymap.resetForTest() }
    }
}
