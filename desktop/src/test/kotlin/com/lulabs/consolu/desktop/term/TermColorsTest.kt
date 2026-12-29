package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TermColorsTest {
    private fun lum(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch(c shr 16 and 255) + 0.7152 * ch(c shr 8 and 255) + 0.0722 * ch(c and 255)
    }
    private fun ratio(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    @Test fun lightForegroundsReadableOnPage() {
        val c = TermColors.LIGHT
        for (i in (1..6) + (8..14)) assertTrue("ansi $i fg ${ratio(c.ansi[i], c.bg)}", ratio(c.ansi[i], c.bg) >= 4.5)
    }

    @Test fun lightGreenYellowCyanBackgroundsReadableUnderDarkText() {
        val c = TermColors.LIGHT
        for (i in listOf(2, 3, 6, 10, 11, 14)) assertTrue("ansi $i bg ${ratio(c.fg, c.ansiBg[i])}", ratio(c.fg, c.ansiBg[i]) >= 7.0)
        for (i in listOf(1, 4, 5)) assertTrue("ansi $i bg under white", ratio(0xFFFFFF, c.ansiBg[i]) >= 4.5)
    }

    @Test fun darkSchemeUnchanged() { assertArrayEquals(TermColors.DARK.ansi, TermColors.DARK.ansiBg) }

    @Test fun paddingCentresTheRemainder() {
        // 800 px wide, 9 px pad left, 3 right, 10 px scrollbar → 778 px for 8 px cells = 97 cells + 2 px remainder
        val ins = TermPadding.insets(800, 600, 8, 17, 10)
        assertArrayEquals(intArrayOf(10, 9 + (582 % 17) / 2, 4, 9 + 582 % 17 - (582 % 17) / 2), ins)
        assertTrue((800 - ins[0] - ins[2] - 10) % 8 == 0)
        assertTrue((600 - ins[1] - ins[3]) % 17 == 0)
        assertArrayEquals(intArrayOf(9, 9, 3, 9), TermPadding.insets(0, 0, 8, 17, 10))
    }
}
