package com.lulabs.consolu.desktop.ui

import com.lulabs.consolu.desktop.ui.common.TipPlace
import org.junit.Assert.assertEquals
import org.junit.Test

class TipPlaceTest {
    @Test fun belowThePointerWhenItFits() = assertEquals(100 to 218, TipPlace.at(100, 200, 18, 300, 40, 1280, 800))

    @Test fun pushedLeftAtTheRightEdge() {
        // Files panel: pointer 20 px from the right edge, a 340 px tip: it ends at the window edge, not past it
        val (x, _) = TipPlace.at(1260, 200, 18, 340, 40, 1280, 800)
        assertEquals(1280 - 340, x)
    }

    @Test fun aboveThePointerAtTheBottomEdge() {
        val (_, y) = TipPlace.at(100, 780, 18, 300, 40, 1280, 800)
        assertEquals(780 - 40 - 6, y)
    }

    @Test fun neverNegativeInATinyWindow() = assertEquals(0 to 0, TipPlace.at(10, 10, 18, 500, 900, 300, 200))
}
