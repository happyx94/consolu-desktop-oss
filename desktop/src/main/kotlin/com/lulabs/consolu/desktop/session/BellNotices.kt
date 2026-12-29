package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.term.NotifyThrottle

/**
 * Who hears about a bell / notify sequence / finished command in a tab (0.1.16; pure, BellNoticesTest).
 *
 * The tab is "being looked at" only when a Consolu window has the keyboard AND the Sessions screen is showing AND the
 * tab is the active one. Anything else (another tab, Hosts / Keys / Snippets / Settings, the app in the background)
 * puts a dot on the tab (and on the Sessions rail item while off Sessions) that stays until the tab is viewed, plus,
 * with "Notify on bell" on and at most once per tab per throttle window:
 *  - window focused → an in-app banner (Windows can hide toasts with Focus Assist / Do Not Disturb),
 *  - window not focused → the Windows notification + a taskbar flash.
 */
class BellNotices(private val throttle: NotifyThrottle = NotifyThrottle(10_000)) {
    enum class Channel { NONE, BANNER, TOAST }
    data class Decision(val badge: Boolean, val channel: Channel)

    fun decide(tabId: String, windowFocused: Boolean, sessionsOnScreen: Boolean, activeTab: Boolean, notifyOn: Boolean): Decision {
        if (windowFocused && sessionsOnScreen && activeTab) return Decision(badge = false, channel = Channel.NONE)
        if (!notifyOn || !throttle.allow(tabId)) return Decision(badge = true, channel = Channel.NONE)
        return Decision(badge = true, channel = if (windowFocused) Channel.BANNER else Channel.TOAST)
    }

    /** The tab was viewed or closed: its next bell notifies again at once. */
    fun forget(tabId: String) = throttle.forget(tabId)

    companion object {
        /** The tab is on screen in front of the user (its dot can go). */
        fun viewed(windowFocused: Boolean, sessionsOnScreen: Boolean, activeTab: Boolean) = windowFocused && sessionsOnScreen && activeTab
    }
}
