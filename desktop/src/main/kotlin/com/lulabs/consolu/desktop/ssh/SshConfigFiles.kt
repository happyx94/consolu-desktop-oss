package com.lulabs.consolu.desktop.ssh

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.KeyEntry
import com.lulabs.consolu.core.power.ImportPlan
import com.lulabs.consolu.core.power.SshConfigImport
import com.lulabs.consolu.core.power.SshConfigParser
import com.lulabs.consolu.core.power.SshIncludeResolver
import com.lulabs.consolu.core.power.SshIncludedFile
import com.lulabs.consolu.core.power.SshPatterns
import java.io.File
import java.io.IOException

/**
 * `~/.ssh/config` on this PC → hosts, with the shared Android importer ([SshConfigParser] + [SshConfigImport.plan]):
 * Host / HostName / User / Port, IdentityFile → the imported key of the same file name, ProxyJump → jump hosts,
 * `Host *` and other patterns only as defaults (never a host of their own), `Match host|originalhost|all` applied in
 * file order (0.1.18; Match on exec / user / … skipped and listed), Include followed (≤ 16 files, 256 KiB).
 * Files that look like keys are never opened as config.
 */
object SshConfigFiles {
    fun configFile(dir: File = DotSsh.dir()): File = File(dir, "config")

    /** Plan for [dir]'s config, or null when there is no readable config. Off the UI thread. */
    fun plan(hosts: List<Host>, keys: List<KeyEntry>, dir: File = DotSsh.dir(), newId: () -> String = { com.lulabs.consolu.data.newId() }): ImportPlan? {
        val f = configFile(dir)
        val text = read(f, SshConfigParser.MAX_BYTES + 1) ?: return null
        if (SshConfigParser.looksLikeKeyMaterial(text)) return null
        val resolver = LocalIncludes(dir, text.toByteArray(Charsets.UTF_8).size)
        val parsed = SshConfigParser.parse(text, f.path, resolver)
        return SshConfigImport.plan(parsed, hosts, keys, newId)
    }

    /** 0.1.17: how this PC looks up one imported host's address (null addresses = it can't find it). */
    data class Lookup(val hostname: String, val addresses: List<String>?)

    /**
     * 0.1.17: looks up every direct (not jump / Access) item's HostName on this PC, in parallel, [timeoutMs] in all. The
     * import card shows the answer, so an alias with no HostName that this PC can't place (a Tailscale short name on a PC
     * without Tailscale) is visible before it's saved, not after a refused connect. IP literals are skipped.
     */
    fun lookups(plan: ImportPlan, timeoutMs: Long = 2000, resolve: (String) -> List<String> = ::systemLookup): Map<String, Lookup> {
        val todo = plan.items.filter { it.host.route is com.lulabs.consolu.core.model.Route.Direct && !it.fromProxyJump }
            .filter { !com.lulabs.consolu.desktop.session.ConnectFeedback.isIpLiteral(it.host.hostname) && it.host.hostname.isNotBlank() }
        if (todo.isEmpty()) return emptyMap()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(minOf(8, todo.size)) { r -> Thread(r, "consolu-cfg-lookup").apply { isDaemon = true } }
        try {
            val futures = todo.associate { it.alias to pool.submit(java.util.concurrent.Callable { runCatching { resolve(it.host.hostname) }.getOrNull() }) }
            val deadline = System.nanoTime() + timeoutMs * 1_000_000
            val out = LinkedHashMap<String, Lookup>()
            for (item in todo) {
                val f = futures.getValue(item.alias)
                val left = (deadline - System.nanoTime()) / 1_000_000
                val addrs = try { f.get(left.coerceAtLeast(1), java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Exception) { f.cancel(true); null }
                out[item.alias] = Lookup(item.host.hostname, addrs?.takeIf { it.isNotEmpty() })
            }
            return out
        } finally { pool.shutdownNow() }
    }

    /** System resolver, IPv4 first (as the dialer tries them). */
    fun systemLookup(name: String): List<String> {
        val all = java.net.InetAddress.getAllByName(name).toList()
        return (all.filter { it.address.size == 4 } + all.filter { it.address.size != 4 }).mapNotNull { it.hostAddress?.substringBefore('%')?.let(com.lulabs.consolu.core.net.IpText::compactV6) }.distinct()
    }

    /** Hosts the config would add that aren't saved yet (the first-run card's count). */
    fun newHostCount(plan: ImportPlan?): Int = plan?.items?.count { it.duplicateOf == null && !it.fromProxyJump } ?: 0

    private fun read(f: File, max: Int): String? = try {
        if (!f.isFile) null else f.inputStream().use { s ->
            val buf = s.readNBytes(max)
            String(buf, Charsets.UTF_8)
        }
    } catch (_: Exception) { null }

    /** Include over the local disk: `~/x`, absolute, or relative to the .ssh folder; a glob in the last part only. */
    class LocalIncludes(private val dir: File, budgetUsed: Int) : SshIncludeResolver {
        private var files = 0
        private var bytes = budgetUsed

        private fun expand(p: String): File {
            val home = dir.parentFile ?: dir
            return when {
                p.startsWith("~/") || p.startsWith("~\\") -> File(home, p.substring(2))
                File(p).isAbsolute -> File(p)
                else -> File(dir, p)
            }
        }

        override fun resolve(pattern: String, includingSource: String): List<SshIncludedFile> {
            val abs = expand(pattern.trim())
            val parent = abs.parentFile ?: return emptyList()
            val leaf = abs.name
            if (leaf.isEmpty()) return emptyList()
            if (SshPatterns.isWildcard(parent.path)) throw IOException("glob in a directory isn't followed")
            val paths = if (SshPatterns.isWildcard(leaf)) {
                (parent.listFiles()?.take(1000) ?: return emptyList())
                    .filter { it.isFile && (leaf.startsWith(".") || !it.name.startsWith(".")) && SshPatterns.glob(it.name, leaf) }
                    .sortedBy { it.name }
            } else listOf(abs)
            val out = ArrayList<SshIncludedFile>()
            for (p in paths) {
                if (DotSsh.ignoredName(p.name) && !p.name.equals("config", true) || p.name.lowercase().let { it.startsWith("id_") || it.endsWith(".ppk") || it.endsWith(".pem") || it.endsWith(".key") }) continue
                if (files >= SshConfigParser.MAX_INCLUDE_FILES) break
                if (!p.isFile) continue
                val left = SshConfigParser.MAX_BYTES - bytes
                val text = read(p, (left + 1).coerceAtLeast(1)) ?: continue
                if (SshConfigParser.looksLikeKeyMaterial(text)) continue
                bytes += text.toByteArray(Charsets.UTF_8).size
                files++
                out.add(SshIncludedFile(p.path, text))
                if (bytes > SshConfigParser.MAX_BYTES) break
            }
            return out
        }
    }
}
