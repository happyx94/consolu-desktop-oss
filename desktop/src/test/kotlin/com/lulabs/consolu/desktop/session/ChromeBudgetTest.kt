package com.lulabs.consolu.desktop.session

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.23.0: at a window's narrowest the watch chip and the server glance pushed the tabs and Files / Forwards / Disconnect
 * out of the window. They now share only what the tabs and the buttons leave.
 */
class ChromeBudgetTest {
    private val b = ChromeBudget

    @Test fun roomyRowsKeepTheFullSizes() {
        for (row in listOf(868.dp, 1100.dp, 1800.dp)) {
            val r = b.of(row, watching = true)
            assertEquals(b.CHIP_TEXT_MAX, r.chipText); assertEquals(b.GLANCE_MAX, r.glance)
        }
        assertEquals(b.GLANCE_MAX, b.of(868.dp, watching = false).glance)
    }

    @Test fun notLaidOutYetIsTheFullSize() {
        val r = b.of(0.dp, watching = true)
        assertEquals(b.CHIP_TEXT_MAX, r.chipText); assertEquals(b.GLANCE_MAX, r.glance)
        assertEquals(240.dp, b.hint(0.dp, 0.dp, watching = true))
    }

    @Test fun aNarrowRowSharesWhatIsLeft() {
        // 508 dp: 226 dp for the chip and the glance, about half each
        val r = b.of(508.dp, watching = true)
        assertTrue("${r.chipText}", r.chipText in 40.dp..120.dp)
        assertTrue("${r.glance}", r.glance in b.GLANCE_MIN..130.dp)
    }

    @Test fun aGlanceTooShortToReadGivesItsRoomToTheChip() {
        val r = b.of(350.dp, watching = true) // 68 dp left
        assertEquals(0.dp, r.glance)
        assertEquals(68.dp - b.CHIP_FRAME, r.chipText)
        assertEquals(0.dp, b.of(300.dp, watching = false).glance)
    }

    @Test fun theTabsAndTheButtonsAlwaysFit() {
        // 1.25.0 (fix review NIT3): from just the tabs and the buttons (far under the real minimum), where the chip has to hide
        var row = 290.dp
        while (row <= 1500.dp) {
            for (watching in listOf(true, false)) {
                val r = b.of(row, watching)
                val chip = if (watching && r.chip) r.chipText + b.CHIP_FRAME else 0.dp
                if (watching && r.chip) assertTrue("row $row: a drawn chip has a few letters (${r.chipText})", r.chipText >= b.CHIP_TEXT_MIN)
                assertTrue("row $row watching $watching: $chip + ${r.glance}", b.TABS_MIN + b.BUTTONS + chip + r.glance <= row + 0.5.dp)
                val actions = b.BUTTONS + chip + r.glance
                val hint = b.hint(row, actions, watching)
                assertTrue("row $row hint $hint", b.TABS_MIN + actions + hint <= row + 0.5.dp)
                assertTrue(hint <= (if (watching) 240.dp else 420.dp))
            }
            row += 10.dp
        }
    }

    @Test fun noRoomForAFewLettersHidesTheChip() {
        // 300 dp: 18 dp left, less than the chip's frame
        val r = b.of(300.dp, watching = true)
        assertTrue(!r.chip); assertEquals(0.dp, r.chipText); assertEquals(0.dp, r.glance)
        // negative control: 350 dp (68 dp left) still draws it
        assertTrue(b.of(350.dp, watching = true).chip)
    }
}
