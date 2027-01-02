package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.ui.theme.SwingFonts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Font
import javax.swing.JMenuItem
import javax.swing.JPopupMenu

/**
 * 1.23.0: the tab menu and the terminal's right-click menu are Swing, and Swing doesn't fall back to another font for a
 * character its font lacks. Segoe UI (the menu font on Windows) has no Chinese, so in 繁中 every label drew as boxes.
 * Segoe UI can't be exercised off Windows, so most tests here stand in a Latin-only font for it and check the menu still
 * ends up with one that draws every label. 1.24.0: on Windows (the desktop unit tests run on a Windows build machine)
 * a missing Chinese face fails instead of skipping, and [theRealSegoeUiNeedsAndGetsAChineseFace] checks the real fonts.
 */
class MenuFontTest {
    /** Draws Latin, punctuation and symbols but nothing from CJK onwards: Segoe UI as a Swing font on Windows. */
    private val latinOnly = object : Font(Font.SANS_SERIF, Font.PLAIN, 13) {
        override fun canDisplayUpTo(str: String): Int = str.indexOfFirst { it.code >= 0x2E80 }
    }

    /** Every label of the terminal's own menu, its link / path menus, and the tab menu. */
    private val termKeys = listOf("term.menu.copy", "term.menu.paste", "term.menu.selectAll", "term.menu.clear", "term.menu.find",
        "term.menu.pageUp", "term.menu.pageDown", "term.menu.lineUp", "term.menu.lineDown", "term.menu.openUrl", "termx.menu.copyLink",
        "termx.path.open", "termx.path.reveal", "termx.path.copy")
    private val keys = TabMenu.ALL_KEYS + termKeys

    /** Sets the global [I18n.lang] for [f] (1.25.0, fix review NIT8: fine while Gradle runs test classes one at a time; revisit if maxParallelForks or JUnit parallel runs are turned on). */
    private fun <T> inLang(l: I18n.Lang, f: () -> T): T {
        val before = I18n.lang
        I18n.lang = l
        try { return f() } finally { I18n.lang = before }
    }

    private fun zhLabels(): List<String> = inLang(I18n.Lang.ZH_TW) { keys.map { tr(it) } }

    private val onWindows = System.getProperty("os.name").orEmpty().startsWith("Windows")

    /** Some face here draws Chinese: on Windows that must hold (the build machine has Microsoft JhengHei), elsewhere the test is skipped without one. */
    private fun needChineseFace(labels: List<String>) {
        val any = SwingFonts.fallbacks(Font.PLAIN, 13).any { it.canDisplayUpTo(labels.joinToString("")) == -1 }
        if (onWindows) assertTrue("no installed face draws the 繁中 labels on Windows", any) else assumeTrue("no font on this machine draws Chinese", any)
    }

    @Test fun everyMenuLabelHasAChineseText() {
        for (k in keys) assertTrue("$k has no 繁中 text", I18n.has(k, I18n.Lang.ZH_TW))
        // the stand-in really can't draw them (else the tests below prove nothing)
        for (l in zhLabels()) assertNotEquals("the Latin-only font draws $l", -1, latinOnly.canDisplayUpTo(l))
    }

    @Test fun theMenuFontDrawsEveryChineseLabel() {
        val labels = zhLabels()
        needChineseFace(labels)
        val f = TabMenu.menuFont(labels.joinToString(""), latinOnly)
        for (l in labels) assertEquals("$l in ${f.fontName}", -1, f.canDisplayUpTo(l))
    }

    @Test fun aStyledMenuGetsAFontForItsLabels() {
        val labels = zhLabels()
        needChineseFace(labels)
        for (dark in listOf(true, false)) {
            val menu = JPopupMenu()
            for (l in labels) menu.add(JMenuItem(l))
            TabMenu.style(menu, dark, latinOnly)
            for (item in menu.components.filterIsInstance<JMenuItem>())
                assertEquals("${item.text} in ${item.font.fontName}", -1, item.font.canDisplayUpTo(item.text))
        }
    }

    /** The Windows premise and the fix with the real fonts: Segoe UI can't draw 繁中, the menu font picked for it can. */
    @Test fun theRealSegoeUiNeedsAndGetsAChineseFace() {
        assumeTrue("Segoe UI is a Windows font", onWindows)
        val zh = zhLabels().joinToString("")
        val base = SwingFonts.base(Font.PLAIN, 13)
        assertEquals("Segoe UI", base.getFamily(java.util.Locale.ROOT))
        assertNotEquals("Segoe UI drew the 繁中 labels: the premise is gone", -1, base.canDisplayUpTo(zh))
        assertEquals("the menu font (${TabMenu.menuFont(zh).fontName}) can't draw the 繁中 labels", -1, TabMenu.menuFont(zh).canDisplayUpTo(zh))
        assertEquals(-1, SwingFonts.forText("搜尋", Font.PLAIN, 13).canDisplayUpTo("搜尋"))
    }

    /** 1.24.0 (review S4): every label the tab menu can show is in [TabMenu.ALL_KEYS], so a new entry can't skip the 繁中 check. */
    @Test fun allKeysCoversEveryTabMenuEntry() {
        val src = java.io.File("src/main/kotlin/com/lulabs/consolu/desktop/session/TabMenu.kt")
        assumeTrue("the source isn't next to the tests", src.isFile)
        // review M1: a Windows checkout has CRLF line ends
        val text = src.readText().replace("\r\n", "\n")
        val after = text.substringAfter("fun entries(")
        assertTrue("the end of entries() wasn't found", after.contains("\n    )\n"))
        val body = after.substringBefore("\n    )\n")
        val used = Regex("\"([a-z_]+(?:\\.[a-z_]+)+)\"").findAll(body).map { it.groupValues[1] }.toSet()
        assertTrue("found only ${used.size} entries in entries()", used.size >= 15)
        assertEquals("keys in entries() missing from ALL_KEYS", emptySet<String>(), used - TabMenu.ALL_KEYS.toSet())
        assertEquals("keys in ALL_KEYS that entries() never shows", emptySet<String>(), TabMenu.ALL_KEYS.toSet() - used)
    }

    @Test fun aFieldKeepsTheUsualFaceForEnglishAndSwitchesOnlyWhenItMust() {
        val cjk = object : Font(Font.SANS_SERIF, Font.PLAIN, 13) { override fun canDisplayUpTo(str: String): Int = str.indexOfFirst { it in '\uAC00'..'\uD7AF' } }
        var asked = 0
        val chain = { asked++; listOf<Font>(cjk) }
        assertSame(latinOnly, SwingFonts.forField("error", null, latinOnly, chain))
        assertEquals("English never builds the fallbacks", 0, asked)
        assertSame(cjk, SwingFonts.forField("錯誤", latinOnly, latinOnly, chain))
        // already on a face that draws it: stays (no switching back and forth while typing)
        assertSame(cjk, SwingFonts.forField("錯誤 x", cjk, latinOnly, chain))
        assertSame(latinOnly, SwingFonts.forField("", cjk, latinOnly, chain))
        assertSame(latinOnly, SwingFonts.forField("back to English", cjk, latinOnly, chain))
        // Hangul: nothing here draws it: the one that gets furthest, the usual face on a tie
        assertSame(latinOnly, SwingFonts.forField("한국", cjk, latinOnly, chain))
    }

    @Test fun englishKeepsTheUsualFace() {
        val labels = inLang(I18n.Lang.EN) { keys.map { tr(it) } }
        assertSame(latinOnly, TabMenu.menuFont(labels.joinToString(""), latinOnly))
        assertSame(latinOnly, SwingFonts.pick(latinOnly, "", SwingFonts.fallbacks(Font.PLAIN, 13)))
    }

    @Test fun withNothingThatDrawsItTheFontThatGetsFurthestIsKept() {
        val none = object : Font(Font.SANS_SERIF, Font.PLAIN, 13) { override fun canDisplayUpTo(str: String): Int = if (str.isEmpty()) -1 else 0 }
        assertSame(latinOnly, SwingFonts.pick(latinOnly, "ab複製", listOf(none)))
    }
}
