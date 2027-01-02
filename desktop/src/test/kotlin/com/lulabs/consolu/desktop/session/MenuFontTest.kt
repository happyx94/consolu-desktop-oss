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
 * Linux has Chinese in its default faces, so the real windows here can't show it: these tests stand in a Latin-only
 * font for Segoe UI and check the menu still ends up with one that draws every label.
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

    private fun <T> inLang(l: I18n.Lang, f: () -> T): T {
        val before = I18n.lang
        I18n.lang = l
        try { return f() } finally { I18n.lang = before }
    }

    private fun zhLabels(): List<String> = inLang(I18n.Lang.ZH_TW) { keys.map { tr(it) } }

    @Test fun everyMenuLabelHasAChineseText() {
        for (k in keys) assertTrue("$k has no 繁中 text", I18n.has(k, I18n.Lang.ZH_TW))
        // the stand-in really can't draw them (else the tests below prove nothing)
        for (l in zhLabels()) assertNotEquals("the Latin-only font draws $l", -1, latinOnly.canDisplayUpTo(l))
    }

    @Test fun theMenuFontDrawsEveryChineseLabel() {
        val labels = zhLabels()
        assumeTrue("no font on this machine draws Chinese", SwingFonts.fallbacks(Font.PLAIN, 13).any { it.canDisplayUpTo(labels.joinToString("")) == -1 })
        val f = TabMenu.menuFont(labels.joinToString(""), latinOnly)
        for (l in labels) assertEquals("$l in ${f.fontName}", -1, f.canDisplayUpTo(l))
    }

    @Test fun aStyledMenuGetsAFontForItsLabels() {
        val labels = zhLabels()
        assumeTrue("no font on this machine draws Chinese", SwingFonts.fallbacks(Font.PLAIN, 13).any { it.canDisplayUpTo(labels.joinToString("")) == -1 })
        for (dark in listOf(true, false)) {
            val menu = JPopupMenu()
            for (l in labels) menu.add(JMenuItem(l))
            TabMenu.style(menu, dark, latinOnly)
            for (item in menu.components.filterIsInstance<JMenuItem>())
                assertEquals("${item.text} in ${item.font.fontName}", -1, item.font.canDisplayUpTo(item.text))
        }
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
