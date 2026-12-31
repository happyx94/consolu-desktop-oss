package com.lulabs.consolu.desktop.fwd

import com.lulabs.consolu.core.fwd.ForwardState
import com.lulabs.consolu.core.fwd.ForwardStatus
import com.lulabs.consolu.desktop.i18n.tr

/**
 * 1.12.0: port forwards at a glance. The Port forwards button above the terminal carries a small badge (how many forwards
 * are listening, or "!" when one failed) and its hover hint names the ports, so you don't have to open the panel to see
 * whether the tunnel is still up. A split tab counts the forwards of all its panes, like the panel does. Pure (tested).
 */
object ForwardGlance {
    data class Summary(val on: List<Int>, val failed: List<Int>) {
        val isEmpty: Boolean get() = on.isEmpty() && failed.isEmpty()
        /** What the badge shows: "!" when one failed, else how many are listening; null = no badge. */
        val badge: String? get() = when { failed.isNotEmpty() -> "!"; on.isNotEmpty() -> on.size.toString(); else -> null }
    }

    val NONE = Summary(emptyList(), emptyList())

    fun of(list: List<ForwardStatus>): Summary {
        val listening = list.filter { it.state == ForwardState.LISTENING }
        val on = listening.map { it.spec.bindPort }.distinct().sorted()
        // the same saved forward already listening in another pane of the tab isn't a failure you need to see (a split
        // pane of a host whose forward starts on connect finds the port taken by the first pane); any other one is
        val onIds = listening.map { it.spec.id }.toSet()
        val failed = list.filter { it.state == ForwardState.FAILED && !(it.spec.id in onIds && it.errorCode == com.lulabs.consolu.core.fwd.ForwardErrors.PORT_IN_USE) }
            .map { it.spec.bindPort }.distinct().sorted() // 1.13.0: the same rule as the panel's rows ([shown])
        return Summary(on, failed)
    }

    /**
     * 1.13.0: the panel's rows for a split tab without the duplicates: a saved forward that is on in one pane is listed
     * once, not again as off (or as failed on its port) in each sibling pane of the same host.
     */
    fun <P> shown(all: List<Pair<P, ForwardStatus>>, borrowed: (P, ForwardStatus) -> Boolean = { _, _ -> false }): List<Pair<P, ForwardStatus>> {
        // 1.14.0: a pane that shows another pane's failed try of a shared forward ([borrowed]) is left out when the tab
        // already lists that forward from another pane (the one that tried, or the first of several that show it)
        val seen = HashSet<String>()
        val own = all.filter { (p, st) -> !borrowed(p, st) }.map { it.second.spec.id }.toSet()
        val rows = all.filter { (p, st) -> !borrowed(p, st) || (st.spec.id !in own && seen.add(st.spec.id)) }
        val on = rows.filter { it.second.state == ForwardState.LISTENING || it.second.state == ForwardState.STARTING }.map { it.second.spec.id }.toSet()
        return rows.filter { (_, st) ->
            st.spec.id !in on || st.state == ForwardState.LISTENING || st.state == ForwardState.STARTING ||
                !(st.state == ForwardState.STOPPED || (st.state == ForwardState.FAILED && st.errorCode == com.lulabs.consolu.core.fwd.ForwardErrors.PORT_IN_USE))
        }
    }

    /** ":8080 :5432 listening · :3000 failed", or null when nothing is on or failed. */
    fun text(s: Summary): String? {
        if (s.isEmpty) return null
        fun ports(p: List<Int>) = p.joinToString(" ") { ":$it" }
        return listOfNotNull(
            if (s.on.isNotEmpty()) tr("fwd.glance.on", ports(s.on)) else null,
            if (s.failed.isNotEmpty()) tr("fwd.glance.failed", ports(s.failed)) else null,
        ).joinToString(" · ")
    }
}
