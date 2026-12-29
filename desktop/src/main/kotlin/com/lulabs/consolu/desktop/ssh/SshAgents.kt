package com.lulabs.consolu.desktop.ssh

import com.jcraft.jsch.AgentConnector
import com.jcraft.jsch.AgentIdentityRepository
import com.jcraft.jsch.IdentityRepository
import com.jcraft.jsch.PageantConnector
import com.jcraft.jsch.SSHAgentConnector
import com.jcraft.jsch.UnixDomainSocketFactory
import com.jcraft.jsch.WindowsSSHAgentConnector
import com.lulabs.consolu.service.AgentAuth
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * The SSH agent on this PC, through JSch's own connectors (no extra library: JNA is already in the app):
 *  - Windows: the OpenSSH agent service (`\\.\pipe\openssh-ssh-agent`), then Pageant.
 *  - macOS / Linux: `SSH_AUTH_SOCK` (a Unix socket, JDK 16+ API).
 * The agent is only asked for its key list and for signatures; nothing is added to or removed from it.
 */
object SshAgents {
    /** Test hook / override: a socket path used instead of SSH_AUTH_SOCK. */
    @Volatile var socketOverride: String? = null

    private fun isWindows() = System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)

    /** The connectors to try, in order (only ones that look present). Never throws. */
    fun connectors(): List<AgentConnector> {
        val out = ArrayList<AgentConnector>()
        try {
            if (isWindows() && socketOverride == null) {
                try { WindowsSSHAgentConnector().takeIf { it.isAvailable }?.let { out += it } } catch (_: Throwable) { }
                try { PageantConnector().takeIf { it.isAvailable }?.let { out += it } } catch (_: Throwable) { }
            } else {
                val sock = socketOverride ?: System.getenv("SSH_AUTH_SOCK")
                if (!sock.isNullOrBlank()) {
                    val p: Path = Paths.get(sock)
                    if (Files.exists(p)) out += SSHAgentConnector(UnixDomainSocketFactory(), p)
                }
            }
        } catch (_: Throwable) { }
        return out
    }

    /** The first agent that answers with at least one key, as a JSch repository; null = none. Never throws. */
    fun repository(): IdentityRepository? {
        for (c in connectors()) {
            try {
                val r = AgentIdentityRepository(c)
                if (r.status == IdentityRepository.RUNNING && r.identities.isNotEmpty()) return r
            } catch (_: Throwable) { }
        }
        return null
    }

    /** Agent name + key count for the UI ("OpenSSH agent · 2 keys"), or null when none is usable. */
    data class Status(val name: String, val keys: Int)

    fun status(): Status? {
        for (c in connectors()) {
            try {
                val n = AgentIdentityRepository(c).identities.size
                if (n > 0) return Status(friendly(c.name), n)
            } catch (_: Throwable) { }
        }
        return null
    }

    private fun friendly(n: String): String = when {
        n.contains("pageant", true) -> "Pageant"
        n.contains("windows", true) || n.contains("pipe", true) -> "OpenSSH agent"
        else -> "ssh-agent"
    }

    /** Called once at startup: the connect pipeline asks this for agent identities. */
    fun install() {
        AgentAuth.source = AgentAuth.Source { repository() }
    }
}
