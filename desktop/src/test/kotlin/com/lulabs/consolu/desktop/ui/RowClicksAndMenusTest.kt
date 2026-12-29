package com.lulabs.consolu.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.lulabs.consolu.desktop.ui.common.MenuPlacement
import com.lulabs.consolu.desktop.ui.common.RowClicks
import org.junit.Assert.assertEquals
import org.junit.Test

class RowClicksAndMenusTest {
    @Test fun hostRowClicks() {
        assertEquals(RowClicks.Action.SELECT, RowClicks.action(primary = true, clickCount = 1))
        assertEquals(RowClicks.Action.OPEN, RowClicks.action(primary = true, clickCount = 2))
        assertEquals(RowClicks.Action.NONE, RowClicks.action(primary = true, clickCount = 3))   // triple click: no second connect
        assertEquals(RowClicks.Action.NONE, RowClicks.action(primary = true, clickCount = 4))
        assertEquals(RowClicks.Action.NONE, RowClicks.action(primary = false, clickCount = 1))   // right-click = context menu
        assertEquals(RowClicks.Action.OPEN, RowClicks.keyAction(Key.Enter))
        assertEquals(RowClicks.Action.OPEN, RowClicks.keyAction(Key.NumPadEnter))
        assertEquals(RowClicks.Action.NONE, RowClicks.keyAction(Key.Spacebar))
    }

    private val win = IntSize(1000, 700)

    @Test fun menuOpensBelowLeftAligned() {
        assertEquals(IntOffset(100, 130), MenuPlacement.place(IntRect(100, 100, 130, 130), win, IntSize(200, 150)))
    }

    @Test fun menuFlipsLeftAtRightEdge() {
        // ⋮ at the far right: ends at the anchor's right edge, fully inside
        val p = MenuPlacement.place(IntRect(960, 100, 990, 130), win, IntSize(200, 150))
        assertEquals(790, p.x); assertEquals(130, p.y)
    }

    @Test fun menuOpensUpAtBottomAndClamps() {
        assertEquals(IntOffset(100, 450), MenuPlacement.place(IntRect(100, 600, 130, 630), win, IntSize(200, 150)))
        // taller than the space above and below: clamped inside
        val p = MenuPlacement.place(IntRect(100, 100, 130, 130), win, IntSize(200, 690))
        assertEquals(6, p.y)   // bottom-aligned inside the 4 px margin
        // wider than the window: pinned to the left margin
        assertEquals(4, MenuPlacement.place(IntRect(500, 10, 530, 40), IntSize(300, 700), IntSize(400, 100)).x)
    }
}
