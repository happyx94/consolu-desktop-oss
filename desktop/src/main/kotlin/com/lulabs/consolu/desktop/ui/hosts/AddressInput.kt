package com.lulabs.consolu.desktop.ui.hosts

import com.lulabs.consolu.core.model.ParseError
import com.lulabs.consolu.core.model.QuickConnect

/**
 * The host editor's Address field: `host`, `host:port`, `user@host`, `user@host:port`, `[v6]:port`, `ssh://…` or a
 * pasted `ssh -p 2222 user@host` line. Parsed live with the quick-connect parser; [user] / [port] are set only when the
 * text names them, so typing a bare host never clears a user or port typed elsewhere.
 */
data class AddressParse(val host: String, val user: String?, val port: Int?, val error: ParseError?) {
    val empty: Boolean get() = host.isEmpty() && error == null

    companion object {
        val EMPTY = AddressParse("", null, null, null)

        fun of(text: String): AddressParse {
            if (text.isBlank()) return EMPTY
            return when (val r = QuickConnect.parse(text)) {
                is QuickConnect.Result.Ok -> AddressParse(r.target.hostname, r.target.username, r.target.port.takeIf { r.target.portExplicit }, null)
                is QuickConnect.Result.Err -> AddressParse(text.trim(), null, null, r.error)
            }
        }
    }
}

/** The editor's Address text for a saved host (just the host; user and port have their own fields). */
fun addressText(hostname: String): String = if (hostname.contains(':') && !hostname.startsWith("[")) "[$hostname]" else hostname
