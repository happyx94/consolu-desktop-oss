package com.lulabs.consolu.desktop.net

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.RouteOption
import com.lulabs.consolu.core.route.NetAddr
import com.lulabs.consolu.core.route.NetInfo
import com.lulabs.consolu.core.route.NetSnapshot
import com.lulabs.consolu.core.route.NetTransport
import com.lulabs.consolu.core.route.RouteAttempt
import com.lulabs.consolu.core.route.RoutePick
import com.lulabs.consolu.core.route.RoutePicker
import com.lulabs.consolu.core.route.RouteProbe
import com.lulabs.consolu.core.route.RouteRules
import com.lulabs.consolu.core.route.WifiName
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.service.DesktopRouteSupport
import com.lulabs.consolu.service.RouteFailLine
import com.lulabs.consolu.service.RouteResolution
import com.lulabs.consolu.service.RouteResolver
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Windows (and Linux, for tests) replacement of Android's AndroidRoutes + WifiNameReader: reads this PC's networks for
 * Auto pick (LAN / Tailnet / Cloudflare Access) and runs core/route RoutePicker with the real RouteProbe.
 *
 *  - transports: Wi-Fi adapters → WIFI, Tailscale / WireGuard / VPN adapters (or a 100.64.0.0/10 address) → VPN, other
 *    physical adapters → ETHERNET. Virtual switches (Hyper-V, WSL, VirtualBox, VMware, Docker) are left out so their
 *    private subnets never look like "on the home LAN".
 *  - default network: the adapter owning the local address a UDP socket picks for a public address (no packet is sent).
 *  - Wi-Fi name: `netsh wlan show interfaces` (Windows only), kept as a salted hash ([WifiName]); never logged.
 */
object NetReader {
    private val VIRTUAL = Regex("(?i)(hyper-v|vethernet|virtualbox|vmware|vmnet|docker|wsl|loopback|bluetooth|teredo|isatap|6to4|npcap|br-[0-9a-f]+|veth|virbr)")
    private val VPN = Regex("(?i)(tailscale|wireguard|wintun|\\bvpn\\b|openvpn|tap-windows|zerotier|^tun|^utun|^wg)")
    private val WIFI = Regex("(?i)(wi-?fi|wireless|802\\.11|wlan|^wl)")
    private val TAILNET = com.lulabs.consolu.core.model.Ipv4Cidr(0x64400000L, 10) // 100.64.0.0/10

    /** Virtual switch / VM / container adapter names (shared with network discovery). */
    fun isVirtualLabel(label: String) = VIRTUAL.containsMatchIn(label)
    /** VPN adapter names (Tailscale, WireGuard, …). */
    fun isVpnLabel(label: String) = VPN.containsMatchIn(label)

    private val isWindows = System.getProperty("os.name", "").lowercase(Locale.ROOT).contains("win")

    fun read(): NetSnapshot = try {
        val defaultAddr = defaultLocalAddress()
        val infos = ArrayList<NetInfo>()
        var defaultName = ""
        var anyWifi = false
        for (ni in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
            if (!ni.isUp || ni.isLoopback) continue
            val label = ni.name + " " + (ni.displayName ?: "")
            val v4 = ni.interfaceAddresses.filter { it.address is Inet4Address }
            if (v4.isEmpty()) continue
            val addrs = v4.map { NetAddr(toLong(it.address as Inet4Address), it.networkPrefixLength.toInt()) }
            val tailnet = addrs.any { TAILNET.contains(it.addr) }
            val vpn = tailnet || VPN.containsMatchIn(label)
            if (!vpn && VIRTUAL.containsMatchIn(label)) continue
            val t = HashSet<NetTransport>()
            when {
                vpn -> t.add(NetTransport.VPN)
                WIFI.containsMatchIn(label) -> { t.add(NetTransport.WIFI); anyWifi = true }
                else -> t.add(NetTransport.ETHERNET)
            }
            val isDefault = defaultAddr != null && v4.any { it.address == defaultAddr }
            if (isDefault) defaultName = ni.name
            infos.add(NetInfo(t, addrs, isDefault))
        }
        // A VPN over Wi-Fi carries the Wi-Fi transport too on Android; here the Wi-Fi adapter is its own entry, so the
        // union already has both.
        val key = (defaultName + "|" + infos.joinToString(";") { it.transports.sorted().joinToString(",") + "=" + it.ipv4.joinToString(",") })
        val handle = (key.hashCode().toLong() and 0x7fffffffL).coerceAtLeast(1L)
        RouteRules.snapshotOf(infos, if (infos.isEmpty()) 0L else handle).copy(wifi = if (anyWifi) WifiSsid.state() else WifiName.NO_WIFI)
    } catch (_: Exception) {
        NetSnapshot.NONE
    }

    /** Any non-loopback adapter with an address that is up (fails open like Android's check). */
    fun isOnline(): Boolean = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().any { ni ->
            ni.isUp && !ni.isLoopback && ni.inetAddresses.toList().any { !it.isLinkLocalAddress && !it.isLoopbackAddress }
        }
    } catch (_: Exception) { true }

    /** "wifi", "eth", "vpn" (+ joined) of the current snapshot, for drop records: never an SSID or address. */
    fun describe(): String = read().let { s ->
        if (s.transports.isEmpty()) "none" else "${s.networkHandle}/" + s.transports.joinToString("+") { it.name.lowercase(Locale.ROOT) }
    }

    private fun defaultLocalAddress(): InetAddress? = try {
        DatagramSocket().use { s -> s.connect(InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1)), 53); s.localAddress?.takeIf { !it.isAnyLocalAddress } }
    } catch (_: Exception) { null }

    private fun toLong(a: Inet4Address): Long {
        val b = a.address
        return ((b[0].toLong() and 255) shl 24) or ((b[1].toLong() and 255) shl 16) or ((b[2].toLong() and 255) shl 8) or (b[3].toLong() and 255)
    }

    /** The Wi-Fi name (hash only) on Windows via netsh, cached for 15 s. */
    object WifiSsid {
        @Volatile private var cached: Pair<Long, WifiName>? = null
        @Volatile private var lastName: String? = null

        fun state(): WifiName {
            if (!isWindows) return WifiName.UNREAD
            val c = cached
            val now = System.currentTimeMillis()
            if (c != null && now - c.first < 15_000) return c.second
            val names = readNames()
            lastName = names.firstOrNull()
            val w = if (names.isEmpty()) WifiName.UNREAD else WifiName.decide(names)
            cached = now to w
            return w
        }

        /** The current Wi-Fi's name for a "Use current Wi-Fi" button (UI only); null when it can't be read. */
        fun current(): String? { state(); return lastName }

        /**
         * netsh prints in the console code page (OEM: 950 on zh-TW Windows, 437 / 850 on Western ones), so a UTF-8 decode
         * garbled every non-ASCII Wi-Fi name and they never matched the names saved on the phone. Ask for UTF-8 output
         * (`chcp 65001`), fall back to the OEM code page if that output still isn't valid UTF-8. The read runs on its own
         * thread so a hung netsh can't block the caller past the 3 s timeout.
         */
        private fun readNames(): List<String> {
            var p: Process? = null
            return try {
                p = ProcessBuilder("cmd.exe", "/d", "/c", "chcp 65001 >nul & netsh wlan show interfaces").redirectErrorStream(true).start()
                val proc = p
                val bytes = java.util.concurrent.CompletableFuture.supplyAsync { proc.inputStream.readBytes() }
                if (!proc.waitFor(3, TimeUnit.SECONDS)) { proc.destroyForcibly(); return emptyList() }
                parseNetsh(decodeConsole(bytes.get(2, TimeUnit.SECONDS)))
            } catch (_: Exception) {
                p?.destroyForcibly()
                emptyList()
            }
        }

        /** UTF-8 when the bytes are valid UTF-8, else the OEM code page (else Latin-1, which never fails). */
        internal fun decodeConsole(bytes: ByteArray, oem: () -> java.nio.charset.Charset? = ::oemCharset): String {
            val utf8 = Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            return try { utf8.decode(java.nio.ByteBuffer.wrap(bytes)).toString() } catch (_: java.nio.charset.CharacterCodingException) {
                String(bytes, (try { oem() } catch (_: Throwable) { null }) ?: Charsets.ISO_8859_1)
            }
        }

        private interface Kernel32Cp : com.sun.jna.Library { fun GetOEMCP(): Int }

        private fun oemCharset(): java.nio.charset.Charset? {
            val cp = com.sun.jna.Native.load("kernel32", Kernel32Cp::class.java).GetOEMCP()
            for (name in listOf("cp$cp", "x-IBM$cp", "IBM$cp", "MS$cp", "x-windows-$cp")) {
                try { return java.nio.charset.Charset.forName(name) } catch (_: Exception) { }
            }
            return null
        }

        /** Lines "    SSID                   : name" (BSSID / AP BSSID lines are skipped). */
        fun parseNetsh(out: String): List<String> = out.lineSequence().mapNotNull { line ->
            val m = Regex("^\\s*SSID\\s*:\\s?(.*)$").find(line) ?: return@mapNotNull null
            m.groupValues[1].trimEnd().takeIf { it.isNotEmpty() }
        }.toList()
    }
}

/** Auto pick for multi-route hosts (= Android AndroidRoutes) over [NetReader]. */
class DesktopRoutes(private val stores: AppStores, log: (String) -> Unit) {
    val picker = RoutePicker(log = log)
    private val netGeneration = AtomicLong()

    fun snapshot(): NetSnapshot = NetReader.read()

    fun onNetworkChanged() {
        netGeneration.incrementAndGet()
        picker.onNetworkChanged(snapshot())
    }

    val resolver: RouteResolver = object : RouteResolver {
        override fun resolve(host: Host, cancelled: () -> Boolean): RouteResolution {
            val probe = RouteProbe({ opt -> DesktopRouteSupport.probeTransport(stores, host, opt) })
            return when (val p = picker.pickFresh(host, { snapshot() }, { netGeneration.get() }, probe, cancelled)) {
                is RoutePick.Chosen -> RouteResolution.Use(p.opt)
                is RoutePick.AllFailed -> RouteResolution.AllFailed(p.attempts.map(::line))
                RoutePick.Cancelled -> RouteResolution.Cancelled
            }
        }

        override fun invalidate(hostId: String) { picker.invalidate(hostId) }

        override fun forced(host: Host, opt: RouteOption): RouteResolution = RouteResolution.Use(picker.forced(host, opt, snapshot()).opt)
    }

    companion object {
        fun line(a: RouteAttempt): RouteFailLine = RouteFailLine(
            routeId = a.opt.id, skipped = a.skipped,
            condition = if (a.skipped) RouteRules.effectiveCondition(a.opt).key else null,
            code = a.result?.code ?: if (a.skipped) null else "cancelled", ms = a.result?.ms ?: 0L,
        )
    }
}
