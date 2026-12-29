package com.lulabs.consolu.desktop.discovery

import com.lulabs.consolu.core.model.Host
import java.net.InetAddress
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** One machine found on the network. */
data class Found(
    /** Best name: mDNS name > reverse DNS / NetBIOS > MagicDNS short name > IP. */
    val name: String,
    /** What "Add" puts in Address: the LAN IP, or the MagicDNS name (else 100.x) for a tailnet-only peer. */
    val address: String,
    val port: Int,
    /** OS / device family, else the SSH product ("OpenSSH 9.6p1"), else null. */
    val hint: String?,
    val user: String? = null,
    /** Seen on the tailnet; [tailnetAddress] is its MagicDNS name (else 100.x). */
    val tailnet: Boolean = false,
    val tailnetAddress: String? = null,
    /** Answered as SSH (LAN), or a tailnet peer that accepted on 22 / runs Tailscale SSH. */
    val sshOpen: Boolean = true,
    /** Every name / address it goes by (dedupe against saved hosts). */
    val aliases: Set<String> = emptySet(),
)

/** Is a found machine already one of the saved hosts? Address or host name match on any route (MagicDNS name vs IP too). */
object FoundDedupe {
    fun norm(s: String): String = s.trim().trimEnd('.').lowercase()

    /** Saved hosts' identifiers: each route's host name, plus the first label of a MagicDNS (`*.ts.net`) / `.local` name. */
    fun savedKeys(hosts: List<Host>): Set<String> {
        val out = HashSet<String>()
        for (h in hosts) for (n in listOf(h.address) + h.routes.map { it.hostname }) {
            val k = norm(n); if (k.isEmpty() || k == "localhost") continue
            out.add(k)
            if (k.endsWith(".ts.net") || k.endsWith(".local")) out.add(k.substringBefore('.'))
        }
        return out
    }

    fun isSaved(f: Found, saved: Set<String>): Boolean = (f.aliases + f.address).any { norm(it) in saved }

    fun filter(found: List<Found>, hosts: List<Host>): List<Found> { val s = savedKeys(hosts); return found.filterNot { isSaved(it, s) } }
}

/** Builds the found list from the pieces (pure; DiscoveryPureTest). */
object FoundMerge {
    /**
     * [hits] = LAN addresses that sent an SSH line; [tailnetSsh] = tailnet peer IPs that sent one on port 22. Only those
     * are listed (an mDNS ad, an open port or a Tailscale SSH flag alone doesn't count). One machine is one row: LAN
     * addresses with the same mDNS / DNS name and the same SSH line (Wi-Fi + Ethernet) merge, and a tailnet peer whose
     * name matches a LAN row joins it as its second way in.
     */
    fun merge(hits: List<SshHit>, mdns: List<MdnsHost>, reverse: Map<String, String>, peers: List<TailnetPeer>, tailnetSsh: Set<String>): List<Found> {
        val byIp = LinkedHashMap<String, Found>()
        val mdnsByIp = mdns.filter { it.ip != null }.associateBy { it.ip!! }
        // machine key (name + SSH line) → the row's IP
        val byMachine = HashMap<String, String>()
        for (h in hits.sortedWith(compareBy({ Ipv4.parse(it.ip) ?: 0L }, { it.port }))) {
            if (byIp.containsKey(h.ip)) continue
            val m = mdnsByIp[h.ip]
            val rev = reverse[h.ip]
            val aliases = setOfNotNull(h.ip, m?.hostname, m?.hostname?.let(MdnsResolve::shortName), rev)
            val nameKey = (m?.hostname?.let(MdnsResolve::shortName) ?: rev)?.let { FoundDedupe.norm(it).substringBefore('.') }?.takeIf { it.isNotEmpty() }
            val key = nameKey?.let { "$it|${h.port}|${h.banner.raw}" }
            val same = key?.let { byMachine[it] }
            if (same != null) {
                val f = byIp.getValue(same)
                byIp[same] = f.copy(aliases = f.aliases + aliases, user = f.user ?: m?.user)
                continue
            }
            if (key != null) byMachine[key] = h.ip
            byIp[h.ip] = Found(m?.name ?: rev ?: h.ip, h.ip, h.port, h.banner.osHint ?: h.banner.product, m?.user, aliases = aliases)
        }
        val out = byIp.values.toMutableList()
        for (p in peers) {
            val names = setOfNotNull(p.shortName.lowercase().takeIf { it.isNotEmpty() }, p.hostName.lowercase().substringBefore('.').takeIf { it.isNotEmpty() })
            val aliases = setOfNotNull(p.ip, p.dnsName.takeIf { it.isNotBlank() }, p.hostName.takeIf { it.isNotBlank() }, p.shortName.takeIf { it.isNotBlank() })
            // the same machine on the LAN (name match, or the LAN sweep reached its tailnet IP): one row with both ways in
            val lan = out.indexOfFirst { f ->
                !f.tailnet && (p.ip in f.aliases || (f.aliases + f.name).any { FoundDedupe.norm(it).substringBefore('.') in names })
            }
            if (lan >= 0) {
                val f = out[lan]
                out[lan] = f.copy(tailnet = true, tailnetAddress = p.address, aliases = f.aliases + aliases)
            } else if (p.ip in tailnetSsh) {
                out.add(Found(p.shortName.ifBlank { p.ip }, p.address, 22, Tailscale.osLabel(p.os), tailnet = true, tailnetAddress = p.address,
                    sshOpen = true, aliases = aliases))
            }
        }
        // LAN rows first (by address), then tailnet peers that answer on SSH, then the rest
        return out.sortedWith(compareBy({ if (it.address != it.tailnetAddress) 0 else if (it.sshOpen) 1 else 2 }, { if (it.address != it.tailnetAddress) Ipv4.parse(it.address) ?: 0L else 0L }, { it.name.lowercase() }))
    }
}

/**
 * One scan: Tailscale CLI, mDNS browse and the SSH sweep run side by side; then names for the IPs that answered (mDNS
 * reverse lookup, the OS resolver: DNS PTR, and NetBIOS on Windows). Never throws. Nothing leaves this PC except the
 * probes themselves, and nothing about other devices is logged (with -Dconsolu.discovery.debug=1: counts only).
 */
object Discovery {
    data class Options(val mdns: Boolean = System.getProperty("consolu.discovery.mdns", "1") != "0", val sweepBudgetMs: Long = 4500,
                       val mdnsWindowMs: Long = 1500, val tailscale: Boolean = true,
                       /** mDNS destination (tests point it at a responder on another port; 5353 in the app). */
                       val mdnsTarget: java.net.InetSocketAddress = MdnsSession.GROUP)

    /**
     * [control]: Stop ends the scan at once (empty result, sockets closed); its progress hears (done, total) over the
     * sweep's addresses plus one step for the naming phase.
     */
    fun scan(opts: Options = Options(), adapters: List<AdapterInfo> = Adapters.read(), control: ScanControl = ScanControl()): List<Found> {
        if (control.cancelled) return emptyList()
        val targets = Adapters.targets(adapters)
        // tailnet peers, then an SSH-line check on port 22 of each (≤ 1 s connect + 1 s line, parallel), beside the sweep
        val ts: CompletableFuture<Pair<List<TailnetPeer>, Set<String>>> = if (!opts.tailscale) CompletableFuture.completedFuture(emptyList<TailnetPeer>() to emptySet())
        else CompletableFuture.supplyAsync {
            val peers = if (control.cancelled) emptyList() else Tailscale.peers()
            peers to probeSsh(peers.filter { Ipv4.parse(it.ip) != null }.take(64).map { it.ip }, 1000, control)
        }.exceptionally { emptyList<TailnetPeer>() to emptySet() }

        val session = if (opts.mdns && targets.isNotEmpty()) MdnsSession(targets.mapNotNull { t ->
            runCatching { InetAddress.getByName(t.own.text) to t.adapter.iface }.getOrNull()
        }) else null
        if (session != null && !control.track(session)) return emptyList()
        val records: MutableList<Dns.Record> = java.util.Collections.synchronizedList(ArrayList())
        val mdnsDone = CompletableFuture.runAsync {
            if (session == null || !session.open) return@runAsync
            session.send(MdnsSession.browseQuestions(), repeat = 2, target = opts.mdnsTarget)
            records.addAll(session.collect(System.currentTimeMillis() + opts.mdnsWindowMs))
            // ask once more for SRV / TXT of instances and A records of targets the first answers didn't carry
            val pend = synchronized(records) { MdnsResolve.pending(records.toList()) }
            val qs = pend.instances.flatMap { listOf(Dns.Question(it, Dns.TYPE_SRV), Dns.Question(it, Dns.TYPE_TXT)) } + pend.targets.map { Dns.Question(it, Dns.TYPE_A) }
            if (qs.isNotEmpty()) { session.send(qs, target = opts.mdnsTarget); records.addAll(session.collect(System.currentTimeMillis() + 700)) }
        }

        val sweepTargets = targets.flatMap { t -> t.range.hosts(exclude = t.own.addr).map { it to 22 } }
        val total = sweepTargets.size + 1
        val report = control.onProgress
        val sweepControl = ScanControl { d, _ -> report(d, total) }
        // the sweep shares this scan's stop switch: cancelling [control] cancels it too
        val link = AutoCloseable { sweepControl.cancel() }
        if (!control.track(link)) return emptyList()
        val hits = SshSweep.sweep(sweepTargets, opts.sweepBudgetMs, control = sweepControl).toMutableList()
        control.untrack(link)
        report(sweepTargets.size, total)
        if (control.cancelled) { session?.close(); return emptyList() }
        runCatching { mdnsDone.get(3, TimeUnit.SECONDS) }
        if (control.cancelled) { session?.close(); return emptyList() }
        val mdnsHosts = synchronized(records) { MdnsResolve.hosts(records.toList()) }
        // SSH on a port other than 22, advertised over mDNS: probe just those
        val extra = mdnsHosts.filter { it.ip != null && it.port != null && it.port != 22 && hits.none { h -> h.ip == it.ip } }.map { it.ip!! to it.port!! }
        if (extra.isNotEmpty()) hits.addAll(SshSweep.sweep(extra, 1500, control = control))
        if (control.cancelled) { session?.close(); return emptyList() }

        // names for the IPs that answered without an mDNS name: mDNS reverse lookup and the OS resolver side by side
        val unnamed = hits.map { it.ip }.distinct().filter { ip -> mdnsHosts.none { it.ip == ip } }
        val os = CompletableFuture.supplyAsync { osNames(unnamed, 1500) }.exceptionally { emptyMap() }
        val reverse = HashMap<String, String>()
        if (session != null && session.open && unnamed.isNotEmpty()) {
            session.send(unnamed.map { Dns.Question(Dns.reverseName(it), Dns.TYPE_PTR) }, target = opts.mdnsTarget)
            reverse.putAll(MdnsResolve.reverseNames(session.collect(System.currentTimeMillis() + 600)))
        }
        session?.close()
        for ((ip, n) in runCatching { os.get(2, TimeUnit.SECONDS) }.getOrDefault(emptyMap())) reverse.putIfAbsent(ip, n)

        val (peers, open) = runCatching { ts.get(3, TimeUnit.SECONDS) }.getOrDefault(emptyList<TailnetPeer>() to emptySet())
        if (control.cancelled) return emptyList()
        report(total, total)
        val out = FoundMerge.merge(hits, mdnsHosts, reverse, peers, open)
        if (System.getProperty("consolu.discovery.debug") == "1")
            com.lulabs.consolu.desktop.platform.AppLog.info("discovery: adapters=${targets.size} ssh=${hits.size} mdns=${mdnsHosts.size} tailnet=${peers.size}")
        return out
    }

    /** Reverse names from the OS resolver (DNS PTR; Windows also asks NetBIOS), in parallel, capped at [budgetMs]. */
    fun osNames(ips: List<String>, budgetMs: Long): Map<String, String> {
        if (ips.isEmpty()) return emptyMap()
        val pool = Executors.newFixedThreadPool(ips.size.coerceAtMost(16), SshSweep.daemonThreads("consolu-rdns"))
        return try {
            pool.invokeAll(ips.map { ip -> Callable { ip to runCatching { InetAddress.getByName(ip).canonicalHostName }.getOrNull() } }, budgetMs, TimeUnit.MILLISECONDS)
                .mapNotNull { f -> if (f.isCancelled) null else runCatching { f.get() }.getOrNull() }
                .mapNotNull { (ip, n) -> cleanName(n, ip)?.let { ip to it } }.toMap()
        } finally { pool.shutdownNow() }
    }

    /** A resolver answer worth showing: not the IP echoed back; "box.lan" / "box.local" / "box.home.arpa" → "box". */
    internal fun cleanName(n: String?, ip: String): String? {
        val s = n?.trim()?.trimEnd('.') ?: return null
        if (s.isEmpty() || s == ip || Ipv4.parse(s) != null) return null
        val local = listOf(".local", ".lan", ".home.arpa", ".home", ".localdomain", ".internal")
        val suffix = local.firstOrNull { s.lowercase().endsWith(it) } ?: return s
        return s.substring(0, s.length - suffix.length).takeIf { it.isNotEmpty() }
    }

    /** Tailnet IPs whose port 22 sends an SSH line (an open port alone, or a Tailscale SSH flag, isn't enough). */
    private fun probeSsh(ips: List<String>, ms: Int, control: ScanControl): Set<String> {
        if (ips.isEmpty() || control.cancelled) return emptySet()
        val sub = ScanControl()
        val link = AutoCloseable { sub.cancel() }
        if (!control.track(link)) return emptySet()
        return try {
            SshSweep.sweep(ips.map { it to 22 }, ms + 1300L, concurrency = 32, connectMs = ms, bannerMs = 1000, control = sub).map { it.ip }.toSet()
        } finally { control.untrack(link) }
    }
}
