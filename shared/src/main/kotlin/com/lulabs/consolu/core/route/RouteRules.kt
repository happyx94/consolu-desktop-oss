package com.lulabs.consolu.core.route

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.Ipv4Cidr
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.RouteCondition
import com.lulabs.consolu.core.model.RouteOption
import com.lulabs.consolu.core.net.PrivateNetHint

/*
 * Consolu 1.3.0 (lane C83-B, fix106): multi-route hosts. Pure Kotlin (no android.*, no sockets, no lookups): which routes
 * of a host may be tried on the phone's current network, and the defaults the editor fills in.
 */

/** The phone's networks right now, as SessionManager reads them from ConnectivityManager (never a location). */
enum class NetTransport { WIFI, ETHERNET, CELLULAR, VPN, OTHER }

/** One IPv4 address of the phone with its prefix length (LinkProperties.linkAddresses). */
data class NetAddr(val addr: Long, val prefix: Int) {
    override fun toString() = "${Ipv4Cidr.toDotted(addr)}/$prefix"
}

/**
 * [transports] = union over the phone's current networks (a VPN network reports its underlying transport too);
 * [ipv4] = the phone's own IPv4 addresses on them; [networkHandle] = the default network's handle (0 = none / unknown:
 * nothing is cached).
 */
data class NetSnapshot(val transports: Set<NetTransport>, val ipv4: List<NetAddr>, val networkHandle: Long,
                       /** 1.3.2 (C85-B, item 1b): the current Wi-Fi's name as a hash only (never the name), or why it's unknown. */
                       val wifi: WifiName = WifiName.UNREAD) {
    companion object {
        val NONE = NetSnapshot(emptySet(), emptyList(), 0L)
    }
}

/**
 * 1.3.2 (C85-B, item 1b): what the phone knows of the Wi-Fi it is on, for the "On Wi-Fi network…" condition. Holds a
 * salted SHA-256 prefix of the name ([hash]) and never the name itself, so a snapshot, a cache key or a log line built
 * from it can't carry the Wi-Fi name. [state] != KNOWN = the name can't be read now (no Wi-Fi, location permission not
 * given, location off, or Android didn't say): such a route is then judged as "On Wi-Fi or Ethernet".
 */
data class WifiName(val state: State, val hash: String? = null) {
    enum class State { KNOWN, UNKNOWN, DENIED, LOCATION_OFF, NO_WIFI }

    val known: Boolean get() = state == State.KNOWN && hash != null

    /** The word for the cache key: the hash, or the state (never a name). */
    val keyWord: String get() = if (known) "w:" + hash else "w:" + state.name.lowercase()

    override fun toString(): String = "WifiName(" + keyWord + ")"

    companion object {
        val UNREAD = WifiName(State.UNKNOWN)
        val NO_WIFI = WifiName(State.NO_WIFI)
        val DENIED = WifiName(State.DENIED)
        val LOCATION_OFF = WifiName(State.LOCATION_OFF)

        /** Android's "no name" answer (WifiManager.UNKNOWN_SSID). */
        const val UNKNOWN_SSID = "<unknown ssid>"

        /**
         * A Wi-Fi name as Android reports it ("\"Home\"" for a UTF-8 name, bare hex for others) → the name to compare /
         * store: surrounding quotes stripped; null when Android didn't give one ([UNKNOWN_SSID], empty, null).
         */
        fun normalize(raw: String?): String? {
            if (raw == null) return null
            val s = if (raw.length >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) raw.substring(1, raw.length - 1) else raw
            return if (s.isEmpty() || raw == UNKNOWN_SSID || s == UNKNOWN_SSID) null else s
        }

        /** A typed / saved name → the name compared (quotes stripped like Android's, outer spaces trimmed); null = none. */
        fun cleanSaved(typed: String): String? = normalize(typed.trim())?.trim()?.ifEmpty { null }

        fun hashOf(name: String): String {
            val d = java.security.MessageDigest.getInstance("SHA-256").digest(("consolu-ssid\u0000" + name).toByteArray(Charsets.UTF_8))
            return d.take(12).joinToString("") { "%02x".format(it.toInt() and 255) }
        }

        /** The phone is on Wi-Fi [rawSsid] (as Android reports it): KNOWN with its hash, else UNKNOWN. */
        fun of(rawSsid: String?): WifiName = normalize(rawSsid)?.trim()?.ifEmpty { null }?.let { WifiName(State.KNOWN, hashOf(it)) } ?: UNREAD

        /**
         * 1.3.2 (C85-C, rev-vc96 SHOULD-3): the phone's Wi-Fi networks' names now ([names], one per network, null = not
         * read for that network) → what Auto pick may know. Networks with no name are dropped once at least one name was
         * read (a VPN over Wi-Fi also carries the Wi-Fi transport but never gets a name of its own); one name left = KNOWN,
         * none or two different names = unknown. The caller passes no VPN networks.
         */
        fun decide(names: List<String?>): WifiName {
            val seen = names.filterNotNull().distinct()
            return if (seen.size == 1) of(seen[0]) else UNREAD
        }
    }
}

object RouteRules {

    /** What the editor shows / stores when the user hasn't picked a condition: from the route's target alone. */
    fun defaultCondition(opt: RouteOption): RouteCondition = when (opt.route) {
        is Route.CloudflareAccess -> RouteCondition.ALWAYS
        is Route.Jump -> RouteCondition.ALWAYS
        Route.Direct -> when (PrivateNetHint.classify(opt.hostname)) {
            PrivateNetHint.Kind.TAILSCALE -> RouteCondition.ON_VPN
            PrivateNetHint.Kind.PRIVATE -> RouteCondition.ON_WIFI_OR_ETHERNET
            PrivateNetHint.Kind.NONE -> RouteCondition.ALWAYS
        }
    }

    fun effectiveCondition(opt: RouteOption): RouteCondition = opt.condition ?: defaultCondition(opt)

    /** Does [opt]'s condition hold on [net]? */
    fun holds(opt: RouteOption, net: NetSnapshot): Boolean = when (effectiveCondition(opt)) {
        RouteCondition.ALWAYS -> true
        RouteCondition.ON_WIFI_OR_ETHERNET -> wifiOrEthernet(net)
        // 1.3.2 (C85-B, item 1b): name known = one of the saved names; unknown = the Wi-Fi-or-Ethernet check instead
        RouteCondition.ON_WIFI_SSID -> ssidMatch(opt, net) ?: wifiOrEthernet(net)
        RouteCondition.ON_VPN -> NetTransport.VPN in net.transports
        RouteCondition.ON_SUBNET -> {
            val c = Ipv4Cidr.parse(opt.subnet)
            c != null && net.ipv4.any { c.contains(it.addr) }
        }
    }

    private fun wifiOrEthernet(net: NetSnapshot) = NetTransport.WIFI in net.transports || NetTransport.ETHERNET in net.transports

    /**
     * 1.3.2 (C85-B, item 1b): for an "On Wi-Fi network…" route: true = the phone is on one of its saved Wi-Fi names, false
     * = the name is known and isn't one of them (or none is saved), null = the name can't be read now (fallback) or the
     * route has another condition.
     */
    fun ssidMatch(opt: RouteOption, net: NetSnapshot): Boolean? {
        if (effectiveCondition(opt) != RouteCondition.ON_WIFI_SSID || !net.wifi.known) return null
        return opt.ssids.any { s -> WifiName.cleanSaved(s)?.let { WifiName.hashOf(it) } == net.wifi.hash }
    }

    /**
     * 1.3.2 (C85-B, item 1b): the order Auto pick races the eligible routes in: a route whose saved Wi-Fi name matches goes
     * first (no head start to wait for: it starts at once and wins if it answers), the rest keep their order.
     */
    fun raceOrder(eligible: List<RouteOption>, net: NetSnapshot): List<RouteOption> {
        val hit = eligible.filter { ssidMatch(it, net) == true }
        return if (hit.isEmpty()) eligible else hit + eligible.filter { it !in hit }
    }

    /** Kind of label to show when the user left a route's label blank (the UI maps it to its own strings). */
    enum class LabelKind { HOME_LAN, TAILNET, CLOUDFLARE, JUMP, DIRECT }

    fun labelKind(opt: RouteOption): LabelKind = when (opt.route) {
        is Route.CloudflareAccess -> LabelKind.CLOUDFLARE
        is Route.Jump -> LabelKind.JUMP
        Route.Direct -> when (PrivateNetHint.classify(opt.hostname)) {
            PrivateNetHint.Kind.TAILSCALE -> LabelKind.TAILNET
            PrivateNetHint.Kind.PRIVATE -> LabelKind.HOME_LAN
            PrivateNetHint.Kind.NONE -> LabelKind.DIRECT
        }
    }

    /**
     * The order a new route list gets when the user adds a route: Cloudflare last (the slow, always-there fallback), the
     * rest in the order given. Stable.
     */
    fun defaultOrder(list: List<RouteOption>): List<RouteOption> =
        list.filter { it.route !is Route.CloudflareAccess } + list.filter { it.route is Route.CloudflareAccess }

    /** A fresh id not used by [host]'s routes ("r2", "r3", …). */
    fun newRouteId(existing: List<RouteOption>): String {
        var n = existing.size + 1
        while (existing.any { it.id == "r$n" }) n++
        return "r$n"
    }

    /** Short words for the pick log line: condition key + held / skip. Never a hostname. */
    fun conditionWord(opt: RouteOption, net: NetSnapshot): String {
        val ok = if (holds(opt, net)) "ok" else "skip"
        // 1.3.2 (C85-B, item 1b): "ssid=ok" / "ssid=skip", or "ssid=unknown→wifi_or_ethernet=ok|skip". Never the name.
        if (effectiveCondition(opt) == RouteCondition.ON_WIFI_SSID)
            return if (net.wifi.known) "ssid=$ok" else "ssid=unknown→" + RouteCondition.ON_WIFI_OR_ETHERNET.key + "=" + ok
        return effectiveCondition(opt).key + "=" + ok
    }

    fun kindWord(opt: RouteOption): String = when (opt.route) {
        is Route.CloudflareAccess -> "cf"
        is Route.Jump -> "jump"
        Route.Direct -> "direct"
    }

    /** true = [host] has more than one route (Auto pick applies); false = vc93 behaviour, no probe. */
    fun needsPick(host: Host): Boolean = host.isMultiRoute

    /**
     * 1.3.1 (C84-B, rev-vc94b NIT-5): the snapshot Auto pick uses. Transports = union over every network (a route's
     * condition asks "is Wi-Fi up"); IPv4 addresses (cache key + ON_SUBNET) from every network EXCEPT a cellular link
     * that isn't the default network: the background cellular link kept up by "mobile data always active" changing its
     * CGNAT address must not look like a new network. (Not "default + VPN only": with Tailscale on, the default network
     * is the VPN, and the Wi-Fi's own address must still count for ON_SUBNET and the cache key.)
     */
    fun snapshotOf(nets: List<NetInfo>, defaultHandle: Long): NetSnapshot {
        val t = LinkedHashSet<NetTransport>()
        val a = ArrayList<NetAddr>()
        for (n in nets) {
            val backgroundCell = !n.isDefault && NetTransport.CELLULAR in n.transports && NetTransport.VPN !in n.transports
            // 1.3.2 (C85-B, rev-vc95 NIT-3): a background cellular link's transports don't count either (it isn't the
            // network a route would go over); a VPN default keeps the Wi-Fi's transports + address (R5).
            if (!backgroundCell) { t.addAll(n.transports); a.addAll(n.ipv4) }
        }
        return NetSnapshot(t, a.distinct(), defaultHandle)
    }
}

/** 1.3.1 (C84-B): one of the phone's networks as ConnectivityManager reports it ([isDefault] = the active network). */
data class NetInfo(val transports: Set<NetTransport>, val ipv4: List<NetAddr>, val isDefault: Boolean)

/**
 * 1.3.1 (C84-B, user report finding 1): the add / edit-route sheet's "When to try" choice. [cond] null = Automatic, whose words
 * ("Automatic: When a VPN is on (Tailscale)") follow the route AS TYPED NOW: the sheet calls [retarget] on every address /
 * kind change. 1.3.0 worked the automatic condition out once, when the sheet opened with an empty address, so a typed
 * `*.ts.net` / 100.64.0.0/10 / fd7a:115c:a1e0::/48 address still read "Automatic: Always".
 */
class CondDraft(var cond: RouteCondition?, private var target: RouteOption) {
    fun retarget(o: RouteOption) { target = o }

    /** What "Automatic" means for the route as typed now. */
    val autoCondition: RouteCondition get() = RouteRules.defaultCondition(target)

    /** The condition the route will be tried under once saved. */
    fun effective(): RouteCondition = cond ?: autoCondition

    /** [o] with this choice applied (null stays null: the saved route keeps following its address). */
    fun applyTo(o: RouteOption, subnet: String, ssids: List<String> = emptyList()): RouteOption =
        o.copy(condition = cond, subnet = subnet, ssids = if (cond == RouteCondition.ON_WIFI_SSID) ssids else emptyList())
}
