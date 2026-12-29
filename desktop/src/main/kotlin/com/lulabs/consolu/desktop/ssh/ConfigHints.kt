package com.lulabs.consolu.desktop.ssh

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.KeyEntry
import com.lulabs.consolu.core.power.ImportItem
import com.lulabs.consolu.core.power.ImportPlan
import com.lulabs.consolu.core.power.SshPatterns
import com.lulabs.consolu.service.AgentAuth
import java.io.File

/**
 * 0.1.18: what `~/.ssh/config` says about an "ask" host at connect time ([AgentAuth.Hint]): the saved key its
 * IdentityFile names (offered first) and `IdentitiesOnly`. The config is parsed with the importer and cached until the
 * file or the saved keys change. Runs on the connect thread, never on the UI thread. Only public material is read
 * (saved keys' public lines, `<IdentityFile>.pub`).
 */
object ConfigHints {
    private class Cached(val stamp: String, val plan: ImportPlan?)
    @Volatile private var cached: Cached? = null

    fun install(keys: () -> List<KeyEntry>, dir: () -> File = { DotSsh.dir() }) {
        AgentAuth.hints = AgentAuth.Hints { host ->
            val d = dir()
            val ks = keys()
            val cfg = SshConfigFiles.configFile(d)
            val stamp = "${cfg.lastModified()}:${cfg.length()}:${ks.joinToString(",") { it.id }}"
            val plan = cached?.takeIf { it.stamp == stamp }?.plan
                ?: (try { SshConfigFiles.plan(emptyList(), ks, d) } catch (_: Exception) { null }).also { cached = Cached(stamp, it) }
            hintFrom(plan, ks, host) { path -> readPub(d, path) }
        }
    }

    /** Pure part (tests): the plan item for [host] → a hint, or null when the config has nothing for it. */
    fun hintFrom(plan: ImportPlan?, keys: List<KeyEntry>, host: Host, pub: (String) -> ByteArray? = { null }): AgentAuth.Hint? {
        if (plan == null || host.auth !is HostAuth.AskEveryTime) return null
        val item = pick(plan, host) ?: return null
        val keyId = (item.host.auth as? HostAuth.Key)?.keyId?.takeIf { it != AgentAuth.KEY_ID }
        val blobs = ArrayList<ByteArray>()
        for (path in item.identityFiles) {
            val base = path.substringAfterLast('/').substringAfterLast('\\')
            val stem = base.substringBeforeLast('.', base)
            val saved = keys.firstOrNull { it.name.trim().equals(base, true) } ?: keys.firstOrNull { stem != base && it.name.trim().equals(stem, true) }
            (saved?.let { AgentAuth.blobOf(it.publicKeyOpenSsh) } ?: pub(path))?.let { b -> if (blobs.none { it.contentEquals(b) }) blobs += b }
        }
        if (keyId == null && blobs.isEmpty() && !item.identitiesOnly) return null
        return AgentAuth.Hint(keyId, item.identitiesOnly, blobs)
    }

    /**
     * 0.1.20 (review 3a): the config entry for [host]. Several aliases can share one HostName (two GitHub accounts:
     * `Host gh-work` / `Host gh-home`, both `HostName github.com`, different keys), so a HostName match alone isn't
     * enough: the alias whose Host name matches the saved host's name wins; when several still fit and they'd offer
     * different keys, there's no hint (the agent / password path runs as before rather than trying the wrong key).
     */
    internal fun pick(plan: ImportPlan, host: Host): ImportItem? {
        val target = host.hostname.trim().lowercase()
        val name = host.name.trim()
        val c = plan.items.filter { !it.fromProxyJump && it.host.port == host.port }
            .filter { it.host.username.isBlank() || host.username.isBlank() || it.host.username == host.username }
        val byHostname = c.filter { it.host.hostname.trim().lowercase() == target }
        if (byHostname.isNotEmpty()) {
            if (byHostname.size == 1) return byHostname[0]
            val named = byHostname.filter { aliasFits(it.alias, name) }
            if (named.size == 1) return named[0]
            val pool = named.ifEmpty { byHostname }
            return pool[0].takeIf { first -> pool.all { sameIdentity(it, first) } }
        }
        // The saved host's address is itself an alias (`ssh gh-work`): that block, if it's the only one.
        return c.filter { it.alias.trim().lowercase() == target }.singleOrNull()
    }

    /** [alias] names the saved host: same text, a word of its name ("GitHub gh-work"), or a glob that matches it. */
    internal fun aliasFits(alias: String, name: String): Boolean {
        val a = alias.trim()
        if (a.isEmpty() || name.isEmpty()) return false
        if (a.equals(name, true)) return true
        if (SshPatterns.isWildcard(a)) return SshPatterns.glob(name, a)
        return name.split(' ', '\t', '(', ')', '[', ']', ',', ';', '/', '|').any { it.equals(a, true) }
    }

    private fun sameIdentity(a: ImportItem, b: ImportItem): Boolean =
        a.identitiesOnly == b.identitiesOnly && (a.host.auth as? HostAuth.Key)?.keyId == (b.host.auth as? HostAuth.Key)?.keyId &&
            a.identityFiles.map { it.lowercase() } == b.identityFiles.map { it.lowercase() }

    /** `<path>.pub` (`~/` = the folder above .ssh, relative = inside .ssh), as a blob; null when missing / unreadable. */
    private fun readPub(dir: File, path: String): ByteArray? = try {
        val home = dir.parentFile ?: dir
        val f = when {
            path.startsWith("~/") || path.startsWith("~\\") -> File(home, path.substring(2))
            File(path).isAbsolute -> File(path)
            else -> File(dir, path)
        }
        val pubFile = File(f.path + ".pub")
        if (pubFile.isFile && pubFile.length() < 16_384) AgentAuth.blobOf(pubFile.readText()) else null
    } catch (_: Exception) { null }
}
