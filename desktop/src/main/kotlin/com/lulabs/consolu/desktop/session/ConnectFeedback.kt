package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.core.model.AccessAuth
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.service.ConnectStage
import com.lulabs.consolu.service.FailureCause
import com.lulabs.consolu.service.HostGoneGuard
import com.lulabs.consolu.service.RouteFailLine

/** Where the host editor should open when a fix needs it (the editor scrolls to and focuses that field). */
enum class HostFocus { ADDRESS, USER, PORT, AUTH, ACCESS_HOST, ACCESS_TOKEN, ROUTES }

/** What a connection error card offers. Each maps to one button. */
enum class FixAction(val focus: HostFocus?) {
    EDIT_ADDRESS(HostFocus.ADDRESS), EDIT_USER(HostFocus.USER), EDIT_PORT(HostFocus.PORT), EDIT_ACCESS_HOST(HostFocus.ACCESS_HOST),
    EDIT_ROUTES(HostFocus.ROUTES), CHANGE_TOKEN(HostFocus.ACCESS_TOKEN), CHOOSE_KEY(HostFocus.AUTH),
    /** 0.1.7: the sign-in method (key / password / ask) in the host editor. */
    EDIT_SIGN_IN(HostFocus.AUTH),
    TRY_PASSWORD(null), SIGN_IN_AGAIN(null), RECONNECT(null),
    /** 0.1.7: the raw error on the clipboard (an unknown error has nothing to edit). */
    COPY_DETAILS(null),
    /** 0.1.8: a duplicated tab whose saved host was deleted can only be closed. */
    CLOSE_TAB(null);

    val editsHost: Boolean get() = focus != null
    fun label(): String = tr("fix.${name.lowercase()}")
}

/** The connection a tab is making, as the user knows it: names only (never secrets). */
data class ConnectTarget(
    val host: String, val port: Int, val user: String,
    /** The Cloudflare Access hostname on an Access route, else null. */
    val access: String?,
    val keyName: String?, val tokenName: String?,
    val auth: AuthKindLite, val saved: Boolean,
    /** False when the tab dials route 2+ of the host: its address / port / Access fields live under "More ways". */
    val primaryRoute: Boolean = true,
    /** 1.13.0: the route dials [host] itself (no jump host, no Access), so a name lookup is this host's. */
    val direct: Boolean = false,
) {
    val hostPort: String get() = if (host.contains(':')) "[$host]:$port" else "$host:$port"
}

enum class AuthKindLite { KEY, PASSWORD, ASK }

/** One error card: a title naming what failed, the fixing action first, Reconnect second, raw details for support. */
data class ErrorCard(
    val title: String, val primary: FixAction, val alt: FixAction?, val reconnect: Boolean, val details: String,
    /** 0.1.17: one plain line under the title when the address itself is the likely problem (a name this PC can't place). */
    val hint: String? = null,
)

object ConnectFeedback {
    private val ROUTE_FIELDS = setOf(FixAction.EDIT_ADDRESS, FixAction.EDIT_PORT, FixAction.EDIT_ACCESS_HOST, FixAction.CHANGE_TOKEN)

    /** The route actually being dialled ([routeId] from the session) or the host's own. */
    fun target(host: Host, routeId: String?, keyName: (String) -> String?, tokenName: (String) -> String?): ConnectTarget {
        val opt = host.routeById(routeId)
        val route = opt?.route ?: host.route
        val cf = route as? Route.CloudflareAccess
        val auth = host.auth
        return ConnectTarget(
            host = opt?.hostname ?: host.hostname, port = opt?.port ?: host.port, user = host.username,
            access = cf?.accessHostname,
            keyName = (auth as? HostAuth.Key)?.keyId?.let(keyName),
            tokenName = (cf?.auth as? AccessAuth.ServiceToken)?.tokenRef?.let(tokenName),
            auth = when (auth) { is HostAuth.Key -> AuthKindLite.KEY; is HostAuth.Password -> AuthKindLite.PASSWORD; else -> AuthKindLite.ASK },
            saved = !host.id.startsWith(HostGoneGuard.QUICK_PREFIX),
            primaryRoute = opt == null || opt.id == host.routes.firstOrNull()?.id,
            direct = route is Route.Direct,
        )
    }

    /** The connecting line for [stage]; [hostKeyPrompt] = the trust-this-server window is up for this tab. */
    fun stageText(stage: ConnectStage?, t: ConnectTarget, hostKeyPrompt: Boolean = false): String = when (stage) {
        // 1.13.0: a slow name lookup says so (with the seconds, like every stage), instead of looking like the server is slow
        ConnectStage.DNS -> if (t.direct && t.access == null && !isIpLiteral(t.host)) tr("stage.dns", t.host) else stageText(null, t, hostKeyPrompt)
        null, ConnectStage.TCP, ConnectStage.ACCESS ->
            if (t.access != null) tr("stage.access", t.access) else tr("stage.connecting", t.hostPort)
        ConnectStage.SSH -> if (hostKeyPrompt) tr("stage.hostkey") else tr("stage.verifying")
        ConnectStage.AUTH -> if (t.user.isBlank()) tr("stage.signing_in") else tr("stage.signing_in_as", t.user)
        ConnectStage.CREDENTIALS -> tr("stage.credentials")
        ConnectStage.SHELL -> tr("stage.shell")
    }

    /** " · 12 s" once a stage has taken 3 s or more, else "". */
    fun elapsedSuffix(elapsedMs: Long): String = if (elapsedMs < 3000) "" else tr("stage.elapsed", elapsedMs / 1000)

    fun errorCard(cause: FailureCause?, netCode: String?, message: String?, t: ConnectTarget, routeFailures: List<RouteFailLine> = emptyList()): ErrorCard {
        val details = buildString {
            append(cause?.name ?: "UNKNOWN")
            if (!netCode.isNullOrBlank()) append(" · ").append(netCode)
            if (!message.isNullOrBlank()) append('\n').append(message)
            for (l in routeFailures) append('\n').append(tr("route.failLine", l.routeId, l.code ?: l.condition ?: "-", l.ms))
        }
        val where = t.access ?: t.host
        // 0.1.17: the address a name was really dialled on (from the engine's "name (addr):port refused" wording)
        val tried = if (t.access == null) triedAddress(message, t.host) else null
        val triedHostPort = if (tried == null) t.hostPort else tr("err.tried_hostport", t.host, tried, t.port)
        val literal = isIpLiteral(t.host)
        // a Tailscale name / address that this PC can't reach or look up: Tailscale is off (or not installed) here
        val tailnet = t.access == null && com.lulabs.consolu.core.net.PrivateNetHint.hint(
            t.host, com.lulabs.consolu.core.net.PrivateNetHint.failureOf(cause?.name, netCode), com.lulabs.consolu.core.net.PrivateNetHint.Link.UNKNOWN,
        ) == com.lulabs.consolu.core.net.PrivateNetHint.Hint.TAILSCALE
        val addressHint: String? = when {
            tailnet -> tr("err.hint.tailnet", t.host)
            t.access != null || literal || t.host.isBlank() -> null
            tried != null -> tr("err.hint.tried", t.host, tried)
            !t.host.contains('.') -> tr("err.hint.short_name", t.host)
            else -> null
        }
        // the editor field that really holds what failed: an Access route has no Address field, and route 2+ is edited
        // under "More ways to reach this server", not in the top fields
        fun field(a: FixAction): FixAction = when {
            !t.primaryRoute && a in ROUTE_FIELDS -> FixAction.EDIT_ROUTES
            a == FixAction.EDIT_ADDRESS && t.access != null -> FixAction.EDIT_ACCESS_HOST
            else -> a
        }
        fun card(title: String, primary0: FixAction, alt0: FixAction? = null, reconnect: Boolean = true, hint: String? = null): ErrorCard {
            val primary = field(primary0); val alt = alt0?.let(::field)
            // a quick-connect tab has no saved host to edit: Reconnect is the only fix (Try password still works)
            val p = if (!t.saved && primary.editsHost) FixAction.RECONNECT else primary
            val a = alt?.takeUnless { (!t.saved && it.editsHost) || it == p }
            return ErrorCard(title, p, a, reconnect && p != FixAction.RECONNECT && p != FixAction.SIGN_IN_AGAIN, details, hint)
        }
        if (routeFailures.isNotEmpty() && cause != FailureCause.HOST_KEY_CHANGED) return card(tr("err.routes", t.host.ifBlank { where }), FixAction.RECONNECT, FixAction.EDIT_ROUTES)
        val keyLabel = t.keyName ?: tr("err.this_key")
        return when (cause) {
            FailureCause.DNS -> if (t.access != null) card(tr("err.dns", t.access), FixAction.EDIT_ACCESS_HOST)
                else card(tr("err.dns", t.host), FixAction.EDIT_ADDRESS, hint = addressHint)
            FailureCause.UNREACHABLE ->
                // 0.1.17: a refused name that we know was dialled on some address ("name (addr):22") is most often the
                // wrong machine (a short name this PC resolves elsewhere): Edit host first, the port second. Otherwise the
                // port first, the host second.
                if (netCode == "refused") {
                    if (tried != null) card(tr("err.refused", triedHostPort), FixAction.EDIT_ADDRESS, FixAction.EDIT_PORT, hint = addressHint)
                    else card(tr("err.refused", t.hostPort), FixAction.EDIT_PORT, FixAction.EDIT_ADDRESS)
                }
                else card(tr("err.unreachable", t.access ?: triedHostPort), FixAction.RECONNECT, FixAction.EDIT_ADDRESS, hint = addressHint)
            FailureCause.TIMEOUT -> card(tr("err.timeout", t.access ?: t.hostPort), FixAction.RECONNECT, FixAction.EDIT_ADDRESS, hint = addressHint)
            FailureCause.NETWORK_LOST -> card(tr("err.network_lost"), FixAction.RECONNECT)
            FailureCause.CONNECTION_DROPPED -> card(tr("err.dropped", where), FixAction.RECONNECT)
            FailureCause.ACCESS_DENIED ->
                if (t.tokenName != null) card(tr("err.access_token", t.tokenName, t.access ?: where), FixAction.CHANGE_TOKEN)
                else card(tr("err.access_denied", t.access ?: where), FixAction.SIGN_IN_AGAIN, FixAction.CHANGE_TOKEN)
            FailureCause.ACCESS_BAD_ORIGIN -> card(tr("err.access_origin", t.access ?: where), FixAction.EDIT_ACCESS_HOST)
            FailureCause.ACCESS_SIGN_IN_CANCELLED -> card(tr("err.access_cancelled", t.access ?: where), FixAction.SIGN_IN_AGAIN)
            FailureCause.AUTH_FAILED -> when (t.auth) {
                AuthKindLite.KEY -> card(tr("err.auth_key", t.host, keyLabel, t.user), FixAction.CHOOSE_KEY, FixAction.TRY_PASSWORD)
                else -> card(tr("err.auth_password", t.host, t.user), FixAction.TRY_PASSWORD, FixAction.EDIT_USER)
            }
            FailureCause.AUTH_NO_METHOD -> when (t.auth) {
                AuthKindLite.KEY -> card(tr("err.no_method_key", t.host, keyLabel, t.user), FixAction.TRY_PASSWORD, FixAction.CHOOSE_KEY)
                else -> card(tr("err.no_method", t.host, t.user), FixAction.CHOOSE_KEY)
            }
            FailureCause.AUTH_CANCELLED -> card(tr("err.auth_cancelled", t.user, t.host), FixAction.RECONNECT)
            FailureCause.KEY_UNUSABLE -> card(tr("err.key_unusable", keyLabel), FixAction.CHOOSE_KEY)
            FailureCause.HOST_KEY_REJECTED -> card(tr("err.hostkey_rejected", t.host), FixAction.RECONNECT)
            FailureCause.PROTOCOL -> card(tr("err.protocol", t.hostPort), FixAction.EDIT_PORT)
            // 0.1.21: a chain problem found before dialling says which one (loop, deleted hop, …) under the title
            FailureCause.JUMP_INVALID -> card(tr("fail.JUMP_INVALID"), FixAction.EDIT_ROUTES).let { c ->
                netCode?.let { k -> "fail.jump.$k" }?.takeIf { com.lulabs.consolu.desktop.i18n.I18n.has(it) }?.let { c.copy(hint = tr(it)) } ?: c
            }
            // the server stopped waiting while a sign-in prompt was open: try again; if it keeps asking for something you
            // don't have to hand, change how this host signs in (key / password / ask)
            FailureCause.AUTH_TIMED_OUT -> card(tr("uic.err.auth_timeout", t.host.ifBlank { where }), FixAction.RECONNECT, FixAction.EDIT_SIGN_IN)
            // nothing specific to edit: retry, and hand the raw error over for a support message
            null, FailureCause.UNKNOWN -> card(tr("fail.UNKNOWN"), FixAction.RECONNECT, FixAction.COPY_DETAILS)
            else -> card(failureText(cause, message), FixAction.RECONNECT, FixAction.COPY_DETAILS)
        }
    }

    /**
     * 0.1.17: the address [host] was dialled on, read from the engine message "host (addr):port refused ..." / "No route
     * to host (addr)." (Dialer.triedLabel; an optional "Jump host i/n: " prefix). null when the message names none.
     */
    fun triedAddress(message: String?, host: String): String? {
        if (message.isNullOrBlank() || host.isBlank()) return null
        val m = Regex("(?:^|: |No route to )" + Regex.escape(host) + " \\(([0-9A-Fa-f:.]{2,45})\\)").find(message) ?: return null
        return m.groupValues[1].takeUnless { it.equals(host, ignoreCase = true) }
    }

    /** IPv4 dotted quad or an IPv6 literal (with or without brackets). */
    fun isIpLiteral(h: String): Boolean {
        val s = h.trim().removePrefix("[").removeSuffix("]")
        if (s.isEmpty()) return false
        if (s.contains(':')) return s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' || it == '%' || it.isLetterOrDigit() }
        val parts = s.split('.')
        return parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) && p.toInt() <= 255 }
    }
}
