package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.session.DeadEnter.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.9.0: Enter on a pane whose session ended. */
class DeadEnterTest {
    private val long = 60_000L

    @Test fun reconnectsWhenTheCardOffersIt() {
        assertEquals(Outcome.RECONNECT, DeadEnter.decide(FixAction.RECONNECT, false, long))          // Disconnected / shell ended
        assertEquals(Outcome.RECONNECT, DeadEnter.decide(FixAction.EDIT_ADDRESS, true, long))        // a failure with Reconnect beside the fix
        assertEquals(Outcome.RECONNECT, DeadEnter.decide(FixAction.RECONNECT, false, Long.MAX_VALUE / 2)) // never typed in it
    }

    @Test fun otherCardsLeaveTheKeyAlone() {
        assertEquals(Outcome.PASS, DeadEnter.decide(FixAction.CLOSE_TAB, false, long))
        assertEquals(Outcome.PASS, DeadEnter.decide(FixAction.TRY_PASSWORD, false, long))
        assertEquals(Outcome.PASS, DeadEnter.decide(FixAction.EDIT_SIGN_IN, false, 10))
        assertEquals(Outcome.PASS, DeadEnter.decide(null, false, long))
    }

    @Test fun theEnterThatEndedTheShellDoesNotDialBack() {
        assertEquals(Outcome.SWALLOW, DeadEnter.decide(FixAction.RECONNECT, false, 0))
        assertEquals(Outcome.SWALLOW, DeadEnter.decide(FixAction.RECONNECT, false, DeadEnter.GRACE_MS - 1))
        assertEquals(Outcome.RECONNECT, DeadEnter.decide(FixAction.RECONNECT, false, DeadEnter.GRACE_MS))
        // a clock that went backwards isn't a recent Enter
        assertEquals(Outcome.RECONNECT, DeadEnter.decide(FixAction.RECONNECT, false, -5))
    }

    @Test fun theKeyShowsOnTheButtonThatReconnects() {
        assertTrue(DeadEnter.shows(FixAction.RECONNECT, false))
        assertTrue(DeadEnter.shows(FixAction.EDIT_USER, true))
        assertFalse(DeadEnter.shows(FixAction.CLOSE_TAB, false))
    }
}
