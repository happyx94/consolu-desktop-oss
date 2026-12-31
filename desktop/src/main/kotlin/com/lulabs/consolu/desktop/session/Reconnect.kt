package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.service.SessionInfo
import com.lulabs.consolu.service.SessionRegistry
import com.lulabs.consolu.service.SessionState

/**
 * 0.1.20 auto-reconnect. A dropped session (network loss, server restart, sleep, Wi-Fi change) keeps its tab, terminal
 * and scrollback and tries again with backoff: 1, 2, 4, 8, 15, 30 s, then every 30 s, for up to [WINDOW_MS] after the
 * drop. The registry does the retrying ([SessionRegistry.reconnectWindowMs]); this file holds the desktop's numbers, the
 * strip text and the sleep / resume detector.
 */
object Reconnect {
    /** How long automatic reconnects keep going after a drop. */
    const val WINDOW_MS = 10 * 60_000L

    /** Each retry delay is spread by up to ± 20 % so panes that dropped together don't retry in lockstep. */
    const val JITTER = 0.2

    /** After sleep / a network change, the sessions' attempts start 150 ms apart instead of all at once. */
    const val WAKE_STAGGER_MS = 150L

    /** The delay before attempt [n] (1-based), as the registry schedules it. */
    fun delayMs(n: Int): Long = SessionRegistry.backoffMs(n)

    /** The planned delays of a whole window (tests / docs): attempt 1 … until [windowMs] would be passed. */
    fun schedule(windowMs: Long = WINDOW_MS): List<Long> {
        val out = ArrayList<Long>()
        var t = 0L
        var n = 1
        while (true) {
            val d = delayMs(n)
            if (t + d >= windowMs) break
            out.add(d); t += d; n++
        }
        return out
    }

    /** Whole seconds until [atMs] (rounded up, never below 0). */
    fun secondsLeft(atMs: Long, nowMs: Long): Long = ((atMs - nowMs + 999) / 1000).coerceAtLeast(0)

    /**
     * The strip's line while RECONNECTING: "Reconnecting… (attempt 3, next in 4 s)"; while an attempt runs, "Reconnecting…
     * (attempt 3)"; with no network, "Waiting for the network… (attempt 3)". Null for any other state.
     */
    fun line(i: SessionInfo?, nowMs: Long): String? {
        if (i == null || i.state != SessionState.RECONNECTING) return null
        val next = i.nextRetryAtMs
        return when {
            i.stage != null -> tr("reconnect.trying", i.attempt)
            next != null -> tr("reconnect.next", i.attempt, secondsLeft(next, nowMs))
            else -> tr("reconnect.offline", i.attempt)
        }
    }

    /** The divider written into the terminal when a dropped session is back: "— reconnected 12:34 —". */
    fun divider(at: java.time.LocalTime): String =
        "\u001b[2m" + tr("reconnect.divider", at.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))) + "\u001b[0m"
}

/**
 * Sleep / resume detection without an OS callback: ticked every couple of seconds, it compares how far the wall clock
 * moved with how far the monotonic clock moved. A laptop that slept shows a wall-clock jump the monotonic clock didn't
 * see (or, where the monotonic clock counts sleep too, a tick that came far too late). Either over [thresholdMs] = the
 * machine was away: the caller probes every connection at once instead of waiting for keepalives to time out.
 */
class SleepDetector(
    private val wall: () -> Long = System::currentTimeMillis,
    private val mono: () -> Long = { System.nanoTime() / 1_000_000 },
    val thresholdMs: Long = 20_000,
    /** How often [tick] is meant to run; a gap this much longer than it counts as a pause too. */
    val tickMs: Long = 2_000,
) {
    private var lastWall = Long.MIN_VALUE
    private var lastMono = 0L

    /** The time away (ms) when this tick sees a sleep / long pause, else null. */
    @Synchronized fun tick(): Long? {
        val w = wall(); val m = mono()
        if (lastWall == Long.MIN_VALUE) { lastWall = w; lastMono = m; return null }
        val wallGap = w - lastWall
        val monoGap = m - lastMono
        lastWall = w; lastMono = m
        val drift = wallGap - monoGap // the wall clock ran on while the monotonic one stood (sleep)
        val late = monoGap - tickMs   // the tick itself came late (monotonic clock that counts sleep, or a frozen process)
        val away = maxOf(drift, late)
        return if (away > thresholdMs) away else null
    }
}

/**
 * 1.9.0: Enter in a pane whose session ended. What the key does is decided here (pure, DeadEnterTest): it reconnects
 * when the pane's card offers Reconnect (its main action, or the Reconnect beside a fix such as Edit host); it does
 * nothing at all within [GRACE_MS] of an Enter the live shell got, so the Enter that ran `exit` (or a quick second tap
 * on it) can't dial straight back; otherwise the key goes on as before (a card that only offers Close tab, Try a
 * password …).
 */
object DeadEnter {
    const val GRACE_MS = 1_000L

    enum class Outcome { RECONNECT, SWALLOW, PASS }

    fun decide(primary: FixAction?, offersReconnect: Boolean, sinceLiveEnterMs: Long): Outcome = when {
        primary != FixAction.RECONNECT && !offersReconnect -> Outcome.PASS
        sinceLiveEnterMs in 0 until GRACE_MS -> Outcome.SWALLOW
        else -> Outcome.RECONNECT
    }

    /** Whether the strip's Reconnect button shows the Enter key next to it. */
    fun shows(primary: FixAction?, offersReconnect: Boolean): Boolean = primary == FixAction.RECONNECT || offersReconnect
}
