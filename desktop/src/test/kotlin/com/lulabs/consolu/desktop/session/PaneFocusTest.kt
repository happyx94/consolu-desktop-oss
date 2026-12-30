package com.lulabs.consolu.desktop.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.1.0: the pane a split makes keeps the keyboard while it connects, unless the user clicks back into the old one. */
class PaneFocusTest {
    @Test fun oldPaneGettingFocusBackDoesNotTakeOverTheNewPane() {
        assertTrue(PaneFocus.keepForNewPane(pending = "tab-2", gotFocus = "tab-1", clicked = false))
    }

    @Test fun aClickIntoTheOldPaneWins() {
        assertFalse(PaneFocus.keepForNewPane(pending = "tab-2", gotFocus = "tab-1", clicked = true))
    }

    @Test fun nothingPendingOrTheNewPaneItself() {
        assertFalse(PaneFocus.keepForNewPane(pending = null, gotFocus = "tab-1", clicked = false))
        assertFalse(PaneFocus.keepForNewPane(pending = "tab-2", gotFocus = "tab-2", clicked = false))
    }
}
