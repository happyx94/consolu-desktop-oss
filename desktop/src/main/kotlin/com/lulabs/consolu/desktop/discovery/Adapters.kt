package com.lulabs.consolu.desktop.discovery

import com.lulabs.consolu.desktop.net.NetReader
import java.net.Inet4Address
import java.net.NetworkInterface

/** One IPv4 address of an adapter (address as an unsigned 32-bit value in a Long). */
data class Ipv4Net(val addr: Long, val prefix: Int) {
    val text: String get() = Ipv4.text(addr)
}

/** What discovery needs to know about a network adapter (built from [NetworkInterface]; plain data so tests can fake it). */
data class AdapterInfo(
    val name: String,
    val displayName: String,
    val up: Boolean,
    val loopback: Boolean,
    val virtual: Boolean,
    val ipv4: List<Ipv4Net>,
    /** The live interface (null in tests); used to pick the multicast interface. */
    val iface: NetworkInterface? = null,
)

/** An adapter that gets swept: its own address and the (capped) range to sweep. */
data class SweepTarget(val adapter: AdapterInfo, val own: Ipv4Net, val range: Ipv4Range)

data class Ipv4Range(val first: Long, val last: Long) {
    val size: Int get() = (last - first + 1).toInt().coerceAtLeast(0)
    fun hosts(exclude: Long? = null): List<String> = (first..last).filter { it != exclude }.map { Ipv4.text(it) }
}

object Ipv4 {
    fun text(a: Long): String = "${(a shr 24) and 255}.${(a shr 16) and 255}.${(a shr 8) and 255}.${a and 255}"

    fun parse(s: String): Long? {
        val p = s.trim().split('.')
        if (p.size != 4) return null
        var v = 0L
        for (x in p) {
            if (x.isEmpty() || x.length > 3 || (x.length > 1 && x[0] == '0')) return null
            val n = x.toIntOrNull() ?: return null
            if (n !in 0..255) return null
            v = (v shl 8) or n.toLong()
        }
        return v
    }

    fun mask(prefix: Int): Long = if (prefix <= 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
    private fun inNet(a: Long, net: Long, prefix: Int): Boolean { val m = mask(prefix); return (a and m) == (net and m) }

    /** RFC 1918 only (10/8, 172.16/12, 192.168/16): the home-LAN ranges worth sweeping. */
    fun isPrivate(a: Long) = inNet(a, 0x0A000000L, 8) || inNet(a, 0xAC100000L, 12) || inNet(a, 0xC0A80000L, 16)
    /** 100.64.0.0/10 (CGNAT, Tailscale's range). */
    fun isTailnet(a: Long) = inNet(a, 0x64400000L, 10)
    fun isLinkLocal(a: Long) = inNet(a, 0xA9FE0000L, 16)

    /**
     * Hosts to sweep for [own] / [prefix], capped at a /24: a wider subnet sweeps only the /24 around the own address.
     * Network and broadcast addresses are left out (for /31 and /32 there is nothing to sweep).
     */
    fun sweepRange(own: Long, prefix: Int): Ipv4Range? {
        val p = prefix.coerceIn(0, 32).coerceAtLeast(24)
        if (p >= 31) return null
        val net = own and mask(p)
        val bcast = net or (mask(p) xor 0xFFFFFFFFL)
        return Ipv4Range(net + 1, bcast - 1)
    }
}

object Adapters {
    /** All adapters of this PC (failures → empty: discovery just finds nothing). */
    fun read(): List<AdapterInfo> = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().map { ni ->
            val label = ni.name + " " + (ni.displayName ?: "")
            AdapterInfo(ni.name, ni.displayName ?: ni.name, runCatching { ni.isUp }.getOrDefault(false), runCatching { ni.isLoopback }.getOrDefault(false),
                runCatching { ni.isVirtual }.getOrDefault(false) || NetReader.isVirtualLabel(label) || NetReader.isVpnLabel(label),
                ni.interfaceAddresses.mapNotNull { ia -> (ia.address as? Inet4Address)?.let { Ipv4Net(toLong(it), ia.networkPrefixLength.toInt()) } }, ni)
        }
    } catch (_: Exception) { emptyList() }

    /**
     * Adapters worth sweeping: up, not loopback, not a virtual switch / VPN (Hyper-V and WSL vEthernet, VirtualBox,
     * VMware, Docker, Tailscale / WireGuard: Tailscale peers come from its own CLI), with a private (RFC 1918) IPv4.
     * One target per adapter (its first private address); two adapters on the same /24 sweep it once.
     */
    fun targets(all: List<AdapterInfo>): List<SweepTarget> {
        val out = ArrayList<SweepTarget>(); val seen = HashSet<Long>()
        for (a in all) {
            if (!a.up || a.loopback || a.virtual) continue
            val own = a.ipv4.firstOrNull { Ipv4.isPrivate(it.addr) } ?: continue
            val r = Ipv4.sweepRange(own.addr, own.prefix) ?: continue
            if (!seen.add(r.first)) continue
            out.add(SweepTarget(a, own, r))
        }
        return out
    }

    private fun toLong(a: Inet4Address): Long {
        val b = a.address
        return ((b[0].toLong() and 255) shl 24) or ((b[1].toLong() and 255) shl 16) or ((b[2].toLong() and 255) shl 8) or (b[3].toLong() and 255)
    }
}
