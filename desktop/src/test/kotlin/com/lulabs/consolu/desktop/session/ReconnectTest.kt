package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.service.SessionInfo
import com.lulabs.consolu.service.SessionRegistry
import com.lulabs.consolu.service.SessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.1.20 auto-reconnect: the backoff schedule, the 10-minute window, the strip line and the divider. */
class ReconnectTest {
    @Test fun backoffIs1_2_4_8_15_30ThenEvery30() {
        val s = Reconnect.schedule()
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 15000L, 30000L), s.take(6))
        assertTrue("then every 30 s", s.drop(6).all { it == 30_000L })
        assertTrue("the whole plan fits in 10 minutes", s.sum() < Reconnect.WINDOW_MS)
        assertTrue("…and fills it (the next one would pass it)", s.sum() + 30_000L >= Reconnect.WINDOW_MS)
        assertEquals("1+2+4+8+15+30 = 60 s, then 30 s steps up to 600 s", 6 + 17, s.size)
        assertEquals(30_000L, Reconnect.delayMs(40))
    }

    @Test fun windowDecidesRetriesNotTheAttemptCap() {
        val w = Reconnect.WINDOW_MS
        assertTrue(SessionRegistry.mayRetry(attempt = 50, windowMs = w, sinceMs = 0, nowMs = w - 1))
        assertFalse("10 minutes after the drop it stops", SessionRegistry.mayRetry(attempt = 3, windowMs = w, sinceMs = 0, nowMs = w))
        assertTrue("unknown drop time counts from now", SessionRegistry.mayRetry(1, w, null, 123))
        // without a window (the phone app): the old attempt cap
        assertTrue(SessionRegistry.mayRetry(SessionRegistry.MAX_RECONNECT_ATTEMPTS - 1, 0, 0, 10_000_000))
        assertFalse(SessionRegistry.mayRetry(SessionRegistry.MAX_RECONNECT_ATTEMPTS, 0, 0, 0))
    }

    @Test fun retriesAreJitteredWithinTwentyPercent() {
        assertEquals(800L, SessionRegistry.jittered(1000, Reconnect.JITTER, 0.0))
        assertEquals(1000L, SessionRegistry.jittered(1000, Reconnect.JITTER, 0.5))
        assertTrue(SessionRegistry.jittered(30_000, Reconnect.JITTER, 0.999999) in 35_999..36_000)
        assertEquals("no jitter = the exact ladder (phone app)", 4000L, SessionRegistry.jittered(4000, 0.0, 0.9))
        assertEquals(0L, SessionRegistry.jittered(0, Reconnect.JITTER, 0.9))
        val r = java.util.Random(7)
        val spread = (1..200).map { SessionRegistry.jittered(15_000, Reconnect.JITTER, r.nextDouble()) }
        assertTrue(spread.all { it in 12_000..18_000 })
        assertTrue("not lockstep", spread.distinct().size > 50)
    }

    @Test fun secondsLeftRoundsUpAndNeverNegative() {
        assertEquals(4L, Reconnect.secondsLeft(10_000, 6_001))
        assertEquals(1L, Reconnect.secondsLeft(10_000, 9_999))
        assertEquals(0L, Reconnect.secondsLeft(10_000, 12_000))
    }

    private val host = Host(id = "h", name = "lab", hostname = "example.test", username = "u")
    private fun info(state: SessionState, attempt: Int = 3, next: Long? = null) =
        SessionInfo(id = "s", host = host, state = state, attempt = attempt, nextRetryAtMs = next, startedAtMs = 0)

    @Test fun stripLineEnglishAndChinese() {
        val was = I18n.lang
        try {
            I18n.lang = I18n.Lang.EN
            assertEquals("Reconnecting… (attempt 3, next in 4 s)", Reconnect.line(info(SessionState.RECONNECTING, next = 10_000), 6_500))
            assertEquals("Waiting for the network… (attempt 3)", Reconnect.line(info(SessionState.RECONNECTING, next = null), 0))
            assertNull(Reconnect.line(info(SessionState.CONNECTED), 0))
            assertNull(Reconnect.line(null, 0))
            assertTrue(Reconnect.divider(java.time.LocalTime.of(12, 34)).contains("— reconnected 12:34 —"))
            I18n.lang = I18n.Lang.ZH_TW
            assertEquals("重新連線中…（第 3 次，4 秒後重試）", Reconnect.line(info(SessionState.RECONNECTING, next = 10_000), 6_500))
            assertTrue(Reconnect.divider(java.time.LocalTime.of(9, 5)).contains("已重新連線 09:05"))
        } finally { I18n.lang = was }
    }
}

/** 0.1.20: sleep / resume seen as a wall-clock jump against the monotonic clock. */
class SleepDetectorTest {
    private var wall = 1_000_000L
    private var mono = 5_000L
    private val d = SleepDetector({ wall }, { mono }, thresholdMs = 20_000, tickMs = 2_000)

    private fun step(wallMs: Long, monoMs: Long): Long? { wall += wallMs; mono += monoMs; return d.tick() }

    @Test fun firstTickOnlyPrimes() { assertNull(d.tick()) }

    @Test fun normalTicksAndSmallJitterAreQuiet() {
        d.tick()
        repeat(50) { assertNull(step(2_000, 2_000)) }
        assertNull("a 3 s hiccup is not a sleep", step(5_000, 5_000))
        assertNull("NTP nudging the clock by 15 s is not a sleep", step(17_000, 2_000))
    }

    @Test fun wallJumpOver20sIsASleep() {
        d.tick()
        val away = step(2_000 + 90_000, 2_000)
        assertEquals("90 s asleep (monotonic clock stood still)", 90_000L, away)
        assertNull("the next normal tick is quiet again", step(2_000, 2_000))
    }

    @Test fun lateTickCountsWhenMonotonicIncludesSleep() {
        d.tick()
        assertEquals(58_000L, step(60_000, 60_000))
    }

    @Test fun clockSetBackwardsIsNotASleep() {
        d.tick()
        assertNull(step(-3_600_000, 2_000))
    }

    @Test fun exactlyAtThresholdDoesNotFire() {
        d.tick()
        assertNull(step(22_000, 2_000))
        assertEquals(20_001L, step(22_001, 2_000))
    }
}
