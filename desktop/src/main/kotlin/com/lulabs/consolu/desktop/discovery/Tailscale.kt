package com.lulabs.consolu.desktop.discovery

import com.lulabs.consolu.core.model.Json
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** One online peer of the user's tailnet, from `tailscale status --json`. */
data class TailnetPeer(
    /** MagicDNS name without the trailing dot ("box.tail1234.ts.net"); empty when MagicDNS is off. */
    val dnsName: String,
    val hostName: String,
    val ip: String,
    val os: String,
    val tags: List<String>,
    /** The peer runs Tailscale SSH (it published SSH host keys). */
    val tailscaleSsh: Boolean,
) {
    /** "box" (first MagicDNS label, else the host name). */
    val shortName: String get() = dnsName.substringBefore('.').ifBlank { hostName }
    /** What a saved host should connect to: the MagicDNS name when there is one, else the 100.x address. */
    val address: String get() = dnsName.ifBlank { ip }
}

/** Reads the tailnet's peers through the local `tailscale` CLI (no CLI, not running, logged out → empty). */
object Tailscale {
    /** The CLI: PATH first, then the usual install places (Windows: C:\Program Files\Tailscale\tailscale.exe). */
    fun locate(env: Map<String, String> = System.getenv(), os: String = System.getProperty("os.name", ""), exists: (File) -> Boolean = { it.isFile && it.canExecute() }): File? {
        val win = os.lowercase().contains("win")
        val name = if (win) "tailscale.exe" else "tailscale"
        val sep = if (win) ';' else ':'
        val path = (env["PATH"] ?: env["Path"] ?: "").split(sep).filter { it.isNotBlank() }
        for (d in path) { val f = File(d, name); if (exists(f)) return f }
        val extra = if (win) listOfNotNull(env["ProgramFiles"]?.let { "$it\\Tailscale\\tailscale.exe" }, "C:\\Program Files\\Tailscale\\tailscale.exe")
        else listOf("/usr/bin/tailscale", "/usr/local/bin/tailscale", "/opt/homebrew/bin/tailscale", "/Applications/Tailscale.app/Contents/MacOS/Tailscale")
        return extra.distinct().map(::File).firstOrNull(exists)
    }

    /** Runs `tailscale status --json` with a [timeoutMs] cap and returns the online peers. */
    fun peers(timeoutMs: Long = 2000, cli: File? = locate()): List<TailnetPeer> {
        val exe = cli ?: return emptyList()
        var p: Process? = null
        return try {
            p = ProcessBuilder(exe.path, "status", "--json").redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val proc = p
            proc.outputStream.close()
            val out = CompletableFuture.supplyAsync { proc.inputStream.readBytes() }
            if (!proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) { proc.destroyForcibly(); return emptyList() }
            parse(String(out.get(500, TimeUnit.MILLISECONDS), Charsets.UTF_8))
        } catch (_: Exception) {
            p?.destroyForcibly(); emptyList()
        }
    }

    /** Online peers in [json] (pure; TailscaleStatusTest). A stopped / logged-out backend yields none. */
    fun parse(json: String): List<TailnetPeer> {
        val root = try { Json.parseObject(json) } catch (_: Exception) { return emptyList() }
        val state = root["BackendState"] as? String
        if (state != null && state != "Running") return emptyList()
        @Suppress("UNCHECKED_CAST") val peers = root["Peer"] as? Map<String, Any?> ?: return emptyList()
        return peers.values.mapNotNull { v ->
            @Suppress("UNCHECKED_CAST") val m = v as? Map<String, Any?> ?: return@mapNotNull null
            if (m["Online"] != true) return@mapNotNull null
            val ips = (m["TailscaleIPs"] as? List<*>).orEmpty().filterIsInstance<String>()
            val ip = ips.firstOrNull { Ipv4.parse(it) != null } ?: ips.firstOrNull() ?: return@mapNotNull null
            val keys = (m["sshHostKeys"] as? List<*>).orEmpty()
            TailnetPeer((m["DNSName"] as? String).orEmpty().trimEnd('.'), (m["HostName"] as? String).orEmpty(), ip,
                (m["OS"] as? String).orEmpty(), (m["Tags"] as? List<*>).orEmpty().filterIsInstance<String>(), keys.isNotEmpty())
        }.sortedBy { it.shortName.lowercase() }
    }

    /** Tailscale's OS strings → labels ("linux" → "Linux"). */
    fun osLabel(os: String): String? = when (os.lowercase()) {
        "" -> null
        "linux" -> "Linux"; "windows" -> "Windows"; "macos" -> "macOS"; "ios" -> "iOS"; "android" -> "Android"
        "freebsd" -> "FreeBSD"; "openbsd" -> "OpenBSD"
        else -> os
    }
}
