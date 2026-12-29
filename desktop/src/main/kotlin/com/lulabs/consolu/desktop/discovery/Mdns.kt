package com.lulabs.consolu.desktop.discovery

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.StandardSocketOptions
import kotlin.random.Random

/**
 * One-shot mDNS queries (RFC 6762 §5.1 "one-shot multicast DNS queries", §6.7 legacy unicast).
 *
 * Firewall-friendly by design: nothing binds UDP 5353 or joins the multicast group (a listening socket is what makes
 * Windows Defender Firewall ask "allow this app on private networks?"). Each socket binds the adapter's own address on
 * an EPHEMERAL port, sends the query to 224.0.0.251:5353 with the QU bit, and reads replies for a short window.
 * Responders answer a query from a port other than 5353 with a unicast reply to that port, and Windows Firewall lets
 * unicast replies to an outgoing multicast in for 3 seconds, from any address, to the sending port (its default
 * "Allow unicast response" setting), so they arrive with no inbound rule and no prompt. Where a policy turns that
 * off, replies are simply dropped: mDNS is best-effort and the TCP sweep + reverse names still find the hosts.
 */
class MdnsSession(sources: List<Pair<InetAddress, NetworkInterface?>>) : AutoCloseable {
    private val sockets: List<DatagramSocket> = sources.mapNotNull { (addr, ni) ->
        try {
            DatagramSocket(null as java.net.SocketAddress?).apply {
                bind(InetSocketAddress(addr, 0))
                if (ni != null) runCatching { setOption(StandardSocketOptions.IP_MULTICAST_IF, ni) }
                runCatching { setOption(StandardSocketOptions.IP_MULTICAST_TTL, 255) }
                soTimeout = 40
            }
        } catch (_: Exception) { null }
    }

    val open: Boolean get() = sockets.isNotEmpty()
    /** The ephemeral ports in use (tests). */
    val localPorts: List<Int> get() = sockets.map { it.localPort }

    /** Sends [questions] (≤ 12 per packet) on every socket, [repeat] times 150 ms apart. */
    fun send(questions: List<Dns.Question>, repeat: Int = 1, target: InetSocketAddress = GROUP) {
        if (questions.isEmpty()) return
        val packets = questions.chunked(12).map { Dns.encodeQuery(Random.nextInt(1, 0xFFFF), it) }
        repeat(repeat) { i ->
            if (i > 0) Thread.sleep(150)
            for (s in sockets) for (p in packets) runCatching { s.send(DatagramPacket(p, p.size, target)) }
        }
    }

    /** Every record that arrives on any socket until [untilMs] (wall clock). */
    fun collect(untilMs: Long): List<Dns.Record> {
        val out = ArrayList<Dns.Record>(); val buf = ByteArray(9000)
        while (System.currentTimeMillis() < untilMs && sockets.isNotEmpty()) {
            for (s in sockets) {
                if (s.isClosed) return out   // closed by Stop (0.1.18): don't spin until the window ends
                try {
                    val p = DatagramPacket(buf, buf.size); s.receive(p)
                    val m = runCatching { Dns.decode(p.data.copyOf(p.length)) }.getOrNull() ?: continue
                    if (m.isResponse) out.addAll(m.records)
                } catch (_: SocketTimeoutException) { } catch (_: Exception) { }
            }
        }
        return out
    }

    override fun close() { sockets.forEach { runCatching { it.close() } } }

    companion object {
        val GROUP = InetSocketAddress(InetAddress.getByAddress(byteArrayOf(224.toByte(), 0, 0, 251.toByte())), 5353)
        const val SSH = "_ssh._tcp.local"
        const val SFTP = "_sftp-ssh._tcp.local"
        const val WORKSTATION = "_workstation._tcp.local"
        val SERVICE_TYPES = listOf(SSH, SFTP, WORKSTATION)
        fun browseQuestions() = SERVICE_TYPES.map { Dns.Question(it, Dns.TYPE_PTR) }
    }
}

/** A host seen over mDNS. [port] / [user] only when an SSH / SFTP service advertised them. */
data class MdnsHost(val name: String, val hostname: String, val ip: String?, val port: Int?, val user: String?, val services: Set<String>)

/** Turns a bag of mDNS records into hosts (pure; MdnsResolveTest). */
object MdnsResolve {
    data class Pending(val instances: List<String>, val targets: List<String>)

    fun hosts(records: List<Dns.Record>): List<MdnsHost> {
        val a = HashMap<String, String>()
        for (r in records) if (r.type == Dns.TYPE_A && r.data is Dns.Data.A) a.putIfAbsent(key(r.name), r.data.address)
        val srv = HashMap<String, Dns.Data.Srv>(); val txt = HashMap<String, Dns.Data.Txt>()
        for (r in records) when (val d = r.data) { is Dns.Data.Srv -> srv.putIfAbsent(key(r.name), d); is Dns.Data.Txt -> txt.putIfAbsent(key(r.name), d); else -> {} }
        val byHost = LinkedHashMap<String, MdnsHost>()
        for ((inst, type) in instances(records)) {
            val s = srv[key(inst)] ?: continue
            val host = key(s.target)
            val ssh = type != MdnsSession.WORKSTATION
            val user = if (ssh) txt[key(inst)]?.let { it.value("u") ?: it.value("user") }?.trim()?.takeIf { it.isNotEmpty() && it.length <= 64 && it.none { c -> c.isWhitespace() } } else null
            val label = instanceLabel(inst, type).ifBlank { shortName(host) }
            val port = if (ssh) s.port else null
            val prev = byHost[host]
            byHost[host] = if (prev == null) MdnsHost(label, host, a[host], port, user, setOf(type))
            else prev.copy(
                // an SSH service's own name beats the workstation entry ("box [mac]")
                name = if (prev.services == setOf(MdnsSession.WORKSTATION) && ssh) label else prev.name,
                ip = prev.ip ?: a[host], port = if (type == MdnsSession.SSH) port else prev.port ?: port, user = prev.user ?: user, services = prev.services + type)
        }
        return byHost.values.toList()
    }

    /** Instances with no SRV yet and SRV targets with no A record yet (asked for once more). */
    fun pending(records: List<Dns.Record>): Pending {
        val withSrv = records.filter { it.type == Dns.TYPE_SRV }.map { key(it.name) }.toSet()
        val inst = instances(records).map { it.first }.filter { key(it) !in withSrv }.distinct()
        val aNames = records.filter { it.type == Dns.TYPE_A }.map { key(it.name) }.toSet()
        val targets = records.mapNotNull { (it.data as? Dns.Data.Srv)?.target?.let(::key) }.filter { it !in aNames }.distinct()
        return Pending(inst, targets)
    }

    /** Reverse (in-addr.arpa) PTR answers: ip → host name without ".local". */
    fun reverseNames(records: List<Dns.Record>): Map<String, String> = records.mapNotNull { r ->
        val d = r.data as? Dns.Data.Ptr ?: return@mapNotNull null
        val n = key(r.name)
        if (!n.endsWith(".in-addr.arpa")) return@mapNotNull null
        val ip = n.removeSuffix(".in-addr.arpa").split('.').reversed().joinToString(".")
        if (Ipv4.parse(ip) == null) null else ip to shortName(d.target)
    }.toMap()

    private fun key(n: String) = n.trimEnd('.').lowercase()

    private fun instances(records: List<Dns.Record>): List<Pair<String, String>> = records.mapNotNull { r ->
        val type = MdnsSession.SERVICE_TYPES.firstOrNull { it == key(r.name) } ?: return@mapNotNull null
        (r.data as? Dns.Data.Ptr)?.target?.let { it to type }
    }.distinct()

    /** "My Box._ssh._tcp.local" → "My Box"; a workstation instance "box [aa:bb:cc:dd:ee:ff]" → "box". */
    internal fun instanceLabel(inst: String, type: String): String {
        val suffix = ".$type"
        val l = if (inst.lowercase().endsWith(suffix)) inst.substring(0, inst.length - suffix.length) else inst.substringBefore('.')
        return l.replace("\\.", ".").replace(Regex("\\s*\\[[0-9a-fA-F:]{11,}]$"), "").trim()
    }

    fun shortName(host: String): String { val h = host.trimEnd('.'); return if (h.lowercase().endsWith(".local")) h.dropLast(6) else h }
}
