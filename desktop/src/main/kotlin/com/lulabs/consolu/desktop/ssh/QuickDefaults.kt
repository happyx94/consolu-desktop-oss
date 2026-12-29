package com.lulabs.consolu.desktop.ssh

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.QuickConnect
import com.lulabs.consolu.core.model.QuickTarget
import com.lulabs.consolu.data.SshKeyStore

/**
 * Quick connect without a saved host, the way `ssh <target>` would do it on this PC:
 *  - no user typed → this computer's user name (OpenSSH's default);
 *  - sign-in → `id_ed25519` (or the only key) when one is saved, else Ask, which also tries the SSH agent first.
 */
object QuickDefaults {
    fun osUser(): String = (System.getProperty("user.name") ?: "").trim().let { u ->
        // a Windows domain login reads "DOMAIN\\user"; ssh sends only the user part
        u.substringAfterLast('\\').filter { !it.isWhitespace() }
    }

    /** Parses [spec]; null on a parse error (the caller shows it). */
    fun parse(spec: String): QuickTarget? = (QuickConnect.parse(spec) as? QuickConnect.Result.Ok)?.target

    /** "user@host:port" as the palette / search shows it (the user filled in). */
    fun label(t: QuickTarget): String {
        val u = t.username?.takeIf { it.isNotBlank() } ?: osUser()
        val h = if (t.hostname.contains(':')) "[${t.hostname}]" else t.hostname
        return (if (u.isEmpty()) "" else "$u@") + h + ":" + t.port
    }

    fun host(t: QuickTarget, id: String, nowMs: Long, keys: SshKeyStore?): Host {
        val base = t.toHost(id, nowMs, defaultUser = osUser())
        val keyId = keys?.let { DotSsh.defaultKeyId(it) }
        return if (keyId != null) base.copy(auth = HostAuth.Key(keyId)) else base
    }
}
