package com.lulabs.consolu.core.model

/**
 * Consolu's data model (pure Kotlin, no android.*): hosts, routes, auth references, keys, Cloudflare identities,
 * known hosts. Secrets are never stored in these objects, only references ("refs") to Vault items (data/Vault).
 * JSON codecs: [ModelJson]. Lane app-core.
 */

/** How the TCP stream to the SSH server is made. */
sealed class Route {
    /** Plain TCP to hostname:port (also covers Tailscale / WARP private IPs). */
    object Direct : Route() {
        override fun toString() = "Direct"
    }

    /**
     * SSH carried over a WebSocket to `wss://accessHostname` through Cloudflare Access (what `cloudflared access ssh`
     * does). The tunnel on the far side decides the real SSH server; [Host.hostname]/[Host.port] are informational
     * for this route (shown in the UI, used as the default known-hosts label is NOT them: see [KnownHost.idFor]).
     */
    data class CloudflareAccess(val accessHostname: String, val auth: AccessAuth) : Route()

    /**
     * ProxyJump chain (0.4, spec P-5): [via] = hops in order. Hop 1 uses its own route (Direct or Cloudflare
     * Access); hops 2..n and the target are reached with `direct-tcpip` from the previous hop to their `hostname:port`.
     * Desktop 0.1.21: an entry is a saved host's id or an inline hop `ssh://user@host:port` ([INLINE_PREFIX]); a saved hop
     * whose own route is Jump brings its chain along; at most [MAX_HOPS] once flattened, no loops ([JumpHops]).
     */
    data class Jump(val via: List<String>) : Route() {
        companion object {
            const val MAX_HOPS = 5
            const val INLINE_PREFIX = "ssh://"
        }
    }
}

/**
 * 1.3.0 (fix106, multi-route hosts): when a route of a multi-route host may be tried by Auto pick. Pure data; the rules
 * live in core/net/RouteRules. [ON_SUBNET] = the phone's own IPv4 is inside [RouteOption.subnet] (from LinkProperties:
 * no location permission). 1.3.2 [ON_WIFI_SSID]: the Wi-Fi name, read only after the user grants location for it.
 */
enum class RouteCondition(val key: String) {
    ALWAYS("always"), ON_WIFI_OR_ETHERNET("wifi_or_ethernet"), ON_VPN("vpn"), ON_SUBNET("subnet"),
    /**
     * 1.3.2 (C85-B, item 1b): the phone is on one of [RouteOption.ssids] (Wi-Fi name, read with the location permission
     * the user grants when picking this). Name unreadable (no permission, location off, not known yet) = treated as
     * [ON_WIFI_OR_ETHERNET]. A build before 1.3.2 reads the key as unknown = Automatic (a LAN address: Wi-Fi or Ethernet).
     */
    ON_WIFI_SSID("wifi_ssid");

    companion object {
        fun fromKey(k: String?): RouteCondition? = values().firstOrNull { it.key == k }
    }
}

/**
 * 1.3.0 (fix106): one way to reach a host. A host's routes are [Host.routes] in priority order: route 1 lives in the
 * host's own fields (hostname / port / route / routeId / routeLabel / routeCondition / routeSubnet, so every vc93 reader
 * of those fields keeps meaning "route 1"), routes 2..[MAX_ROUTES] in [Host.altRoutes]. [hostname]/[port] = this route's
 * own target (Direct: where TCP goes; Jump: the target as the last hop sees it; Cloudflare Access: informational).
 * [condition] null = inferred from the target ([com.lulabs.consolu.core.net.RouteRules.defaultCondition]).
 */
data class RouteOption(
    val id: String,
    val label: String = "",
    val route: Route = Route.Direct,
    val hostname: String,
    val port: Int = 22,
    val condition: RouteCondition? = null,
    /** ON_SUBNET only: an IPv4 CIDR such as "192.168.0.0/24". */
    val subnet: String = "",
    /** 1.3.2 (C85-B): ON_WIFI_SSID only: the Wi-Fi names (SSIDs) this route is for, as the phone reports them (no quotes). */
    val ssids: List<String> = emptyList(),
) {
    companion object {
        const val MAX_ROUTES = 4
        /** Id of route 1 when the host has none stored (every vc93 host). */
        const val PRIMARY_ID = "r1"
    }
}

/** Port-forward kinds (0.4, P-3/P-4). Remote forwarding (-R) is out of scope. */
enum class ForwardKind(val key: String) {
    /** `-L`: 127.0.0.1:bindPort on the phone → destHost:destPort as the server sees it. */
    LOCAL("local"),

    /** `-D`: SOCKS5 proxy on 127.0.0.1:bindPort; destinations resolved by the server. */
    DYNAMIC("dynamic");

    companion object {
        fun fromKey(k: String?): ForwardKind? = values().firstOrNull { it.key == k }
    }
}

/** One saved port forward of a host (0.4). Binds to loopback only (P-3). */
data class ForwardSpec(
    val id: String,
    val kind: ForwardKind,
    /** Phone side, 127.0.0.1 only, [MIN_BIND_PORT]..65535. */
    val bindPort: Int,
    /** LOCAL only: as the server sees it ("localhost" = the server itself). Ignored for DYNAMIC. */
    val destHost: String = "",
    /** LOCAL only: 1..65535. Ignored for DYNAMIC. */
    val destPort: Int = 0,
    val label: String = "",
    /** Start when this host's session connects (and after each automatic reconnect). */
    val autoStart: Boolean = false,
) {
    companion object {
        const val MIN_BIND_PORT = 1024
        const val MAX_PER_HOST = 16
    }

    /** Field-level problems; empty = valid. DYNAMIC ignores destHost/destPort. */
    fun validate(): List<ForwardFieldError> {
        val out = ArrayList<ForwardFieldError>()
        if (bindPort !in MIN_BIND_PORT..65535) {
            out.add(ForwardFieldError(ForwardField.BIND_PORT, ParseError(ParseErrorCode.FORWARD_PORT_RANGE, bindPort.toString())))
        }
        if (kind == ForwardKind.LOCAL) {
            if (destHost.isBlank()) {
                out.add(ForwardFieldError(ForwardField.DEST_HOST, ParseError(ParseErrorCode.MISSING_HOST)))
            } else {
                val r = QuickConnect.validateHostname(destHost)
                if (r is QuickConnect.Result.Err) out.add(ForwardFieldError(ForwardField.DEST_HOST, r.error))
            }
            if (destPort !in 1..65535) {
                out.add(ForwardFieldError(ForwardField.DEST_PORT, ParseError(ParseErrorCode.PORT_RANGE, destPort.toString())))
            }
        }
        return out
    }

    /** "127.0.0.1:8080 → localhost:80" / "127.0.0.1:1080 (SOCKS)" — plain text for logs/tests; the UI formats its own. */
    fun summary(): String = when (kind) {
        ForwardKind.LOCAL -> "127.0.0.1:$bindPort → ${if (destHost.contains(':')) "[$destHost]" else destHost}:$destPort"
        ForwardKind.DYNAMIC -> "127.0.0.1:$bindPort (SOCKS)"
    }
}

enum class ForwardField { BIND_PORT, DEST_HOST, DEST_PORT }
data class ForwardFieldError(val field: ForwardField, val error: ParseError)

sealed class AccessAuth {
    /** The user signs in in an in-app browser; the app token is cached per Access hostname ([CfIdentity]). */
    object BrowserSignIn : AccessAuth() {
        override fun toString() = "BrowserSignIn"
    }

    /** A Cloudflare service token; [tokenRef] = the [CfIdentity.id] of a [CfIdentityKind.SERVICE_TOKEN] identity. */
    data class ServiceToken(val tokenRef: String) : AccessAuth()
}

/** How the SSH user authenticates. */
sealed class HostAuth {
    /** Public key: [keyId] = [KeyEntry.id] (private key lives in the Vault). */
    data class Key(val keyId: String) : HostAuth()

    /** Saved password: [secretRef] = Vault item ref (kind PASSWORD). */
    data class Password(val secretRef: String) : HostAuth()

    /** Prompt for a password (or keyboard-interactive answers) on every connect; nothing saved. */
    object AskEveryTime : HostAuth() {
        override fun toString() = "AskEveryTime"
    }
}

/** Card accent colors (a fixed palette; the UI maps each to day/night tokens). */
enum class HostColor(val key: String) {
    AMBER("amber"), ORANGE("orange"), RED("red"), PINK("pink"), PURPLE("purple"),
    BLUE("blue"), TEAL("teal"), GREEN("green"), GRAY("gray");

    companion object {
        fun fromKey(k: String?): HostColor? = values().firstOrNull { it.key == k }
    }
}

data class Host(
    val id: String,
    /** Display name; [displayName] falls back to user@host[:port] when blank. */
    val name: String,
    /** Hostname or IP as the user typed it (IDN kept in Unicode; [QuickConnect.toAsciiHost] for DNS). */
    val hostname: String,
    val port: Int = 22,
    val username: String,
    val group: String? = null,
    val tags: List<String> = emptyList(),
    val color: HostColor? = null,
    val pinned: Boolean = false,
    val route: Route = Route.Direct,
    val auth: HostAuth = HostAuth.AskEveryTime,
    /** null = follow [Settings.tmuxDefault]. */
    val tmuxAutoAttach: Boolean? = null,
    /** Desktop: the tmux session auto-attach uses (attach or create); null / blank = "consolu". See [tmuxSessionName]. */
    val tmuxSession: String? = null,
    /**
     * Desktop 1.4.0 ("Run on connect"): one line typed into each new shell of this host (connect and reconnect), e.g.
     * `cd /srv/app` or `htop`; "" = none. Skipped while tmux auto-attach is on (tmux brings its own state back).
     * Stored cleaned ([cleanStartupCommand]).
     */
    val startupCommand: String = "",
    /** SSH keep-alive interval in seconds; null = [Settings.keepAliveSecDefault]; 0 = off. */
    val keepAliveSec: Int? = null,
    /**
     * Desktop 0.1.20: a session that drops (network, server restart, sleep) reconnects on its own with backoff. false =
     * the tab shows the drop and waits for Reconnect. Never applies after Disconnect, an auth failure or a changed host key.
     */
    val autoReconnect: Boolean = true,
    val lastConnectedAt: Long? = null,
    val notes: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    /** 0.4: saved port forwards (loopback-bound on the phone), started from the workspace or on connect ([ForwardSpec.autoStart]). */
    val forwards: List<ForwardSpec> = emptyList(),
    /** 1.3.0 (fix106): route 1's id / label / condition / subnet (see [RouteOption]); "" / null = vc93 defaults. */
    val routeId: String = "",
    val routeLabel: String = "",
    val routeCondition: RouteCondition? = null,
    val routeSubnet: String = "",
    /** 1.3.2 (C85-B): route 1's Wi-Fi names ([RouteOption.ssids]); empty = none. */
    val routeSsids: List<String> = emptyList(),
    /** 1.3.0 (fix106): routes 2..4 in priority order; empty = a single-route host (exactly the vc93 behaviour). */
    val altRoutes: List<RouteOption> = emptyList(),
    /** 1.3.0 (fix106): null = Auto pick; else the id of the route every connect uses. */
    val pinnedRouteId: String? = null,
    /**
     * 1.3.0 (fix106): NOT stored. Set only on the per-attempt copy made by [via] for a multi-route host, so
     * [KnownHost.idFor] of that copy stays the host-level identity ("host:<id>") everywhere the connect pipeline asks.
     */
    val keyIdentity: String? = null,
    /**
     * 1.3.0 (C83-C, rev-vc94 MUST-1): the known-hosts id this host used while it had ONE route (its vc93 identity, e.g.
     * "cf:<name>" or "host:port"), recorded when it went 1 → 2+ routes. Checked (while that route is still one of the
     * host's routes) when "host:<id>" has no entry, whichever route is route 1 now. Multi-route hosts only; "" = none.
     */
    val legacyKeyId: String = "",
) {
    /** 1.3.0 (fix106): route 1 as a [RouteOption]. */
    val primaryRoute: RouteOption
        get() = RouteOption(routeId.ifBlank { RouteOption.PRIMARY_ID }, routeLabel, route, hostname, port, routeCondition, routeSubnet, routeSsids)

    /** 1.3.0 (fix106): every route in priority order (size 1 for a single-route host). */
    val routes: List<RouteOption> get() = listOf(primaryRoute) + altRoutes

    val isMultiRoute: Boolean get() = altRoutes.isNotEmpty()

    fun routeById(id: String?): RouteOption? = if (id == null) null else routes.firstOrNull { it.id == id }

    /** 1.3.0 (fix106): the Cloudflare service-token identity ids every route of this host uses. */
    fun serviceTokenRefs(): List<String> = routes.mapNotNull { ((it.route as? Route.CloudflareAccess)?.auth as? AccessAuth.ServiceToken)?.tokenRef }.distinct()

    /** 1.3.0 (fix106): jump hop ids of every route of this host. */
    fun hopIds(): List<String> = routes.flatMap { (it.route as? Route.Jump)?.via.orEmpty() }.filterNot { JumpHops.isInline(it) }.distinct()

    /** 1.3.0 (fix106): every route's [Route] mapped by [f] (route 1 and routes 2..4 alike). */
    fun mapRoutes(f: (Route) -> Route): Host = copy(route = f(route), altRoutes = altRoutes.map { it.copy(route = f(it.route)) })

    /** 1.3.0 (fix106): this host with [list] as its routes (list[0] becomes route 1). [list] must not be empty. */
    fun withRoutes(list: List<RouteOption>): Host {
        require(list.isNotEmpty()) { "a host needs a route" }
        val p = list[0]
        val pin = pinnedRouteId?.takeIf { id -> list.size > 1 && list.any { it.id == id } }
        return copy(hostname = p.hostname, port = p.port, route = p.route, routeId = p.id, routeLabel = p.label,
            routeCondition = p.condition, routeSubnet = p.subnet, routeSsids = p.ssids, altRoutes = list.drop(1), pinnedRouteId = pin)
    }

    /**
     * 1.3.0 (fix106): the single-route copy the connect pipeline dials for route [opt] of this host. Its host key stays
     * bound to THIS host's identity ([keyIdentity]); the copy is never stored.
     */
    fun via(opt: RouteOption): Host = copy(hostname = opt.hostname, port = opt.port, route = opt.route, routeId = opt.id,
        routeLabel = opt.label, routeCondition = opt.condition, routeSubnet = opt.subnet, routeSsids = opt.ssids, altRoutes = emptyList(),
        pinnedRouteId = null, keyIdentity = KnownHost.idFor(this), legacyKeyId = "")

    val displayName: String get() = name.ifBlank { address }

    /** `user@host` / `user@host:port` / `user@[v6]:port` (port omitted when 22). */
    val address: String get() = QuickConnect.format(username.ifBlank { null }, hostname, port)

    fun effectiveTmux(settings: Settings): Boolean = tmuxAutoAttach ?: settings.tmuxDefault

    /** The tmux session name for auto-attach: [tmuxSession] cleaned to `[A-Za-z0-9._-]` (≤ 32), else "consolu". */
    val tmuxSessionName: String get() = cleanTmuxName(tmuxSession) ?: "consolu"
    fun effectiveKeepAliveSec(settings: Settings): Int = keepAliveSec ?: settings.keepAliveSecDefault

    /**
     * Field-level problems the editor should show before saving; empty = valid.
     * [hopLookup] (0.4, optional) resolves Jump hop ids to saved hosts: with it, a hop that no longer exists
     * (JUMP_UNKNOWN_HOP) or whose own route is Jump (JUMP_HOP_IS_JUMP, no recursion) is reported too.
     */
    fun validate(hopLookup: ((String) -> Host?)? = null): List<HostFieldError> {
        val out = ArrayList<HostFieldError>()
        val hn = QuickConnect.validateHostname(hostname)
        if (hn is QuickConnect.Result.Err) out.add(HostFieldError(HostField.HOSTNAME, hn.error))
        if (port !in 1..65535) out.add(HostFieldError(HostField.PORT, ParseError(ParseErrorCode.PORT_RANGE, port.toString())))
        val userErr = QuickConnect.validateUsername(username, required = true)
        if (userErr != null) out.add(HostFieldError(HostField.USERNAME, userErr))
        val r = route
        if (r is Route.CloudflareAccess) {
            val h = QuickConnect.validateHostname(r.accessHostname)
            if (h is QuickConnect.Result.Err) out.add(HostFieldError(HostField.ACCESS_HOSTNAME, h.error))
            else if (h is QuickConnect.Result.Ok && h.target.isIp) out.add(
                HostFieldError(HostField.ACCESS_HOSTNAME, ParseError(ParseErrorCode.ACCESS_NEEDS_NAME, r.accessHostname))
            )
            // 1.2 fix52 (sec-vc47 SHOULD-1): the Access wire name is strict ([a-z0-9.-], core/cf AccessHost.strict): '_'
            // (tolerated for Direct / Jump SSH names) can't be a Cloudflare public hostname.
            else if (h is QuickConnect.Result.Ok && h.target.asciiHostname.contains('_')) out.add(
                HostFieldError(HostField.ACCESS_HOSTNAME, ParseError(ParseErrorCode.BAD_HOSTNAME_CHAR, r.accessHostname))
            )
        }
        val ka = keepAliveSec
        if (ka != null && (ka < 0 || ka > 3600)) out.add(HostFieldError(HostField.KEEPALIVE, ParseError(ParseErrorCode.KEEPALIVE_RANGE, ka.toString())))
        if (r is Route.Jump) validateJump(r, hopLookup, out)
        validateForwards(out)
        validateRoutes(hopLookup, out)
        return out
    }

    /**
     * 1.3.0 (fix106): routes 2..4 (each like route 1: its own target, Access name or jump chain), ≤ [RouteOption.MAX_ROUTES]
     * routes, unique ids, an ON_SUBNET route's CIDR, a pinned route that exists. All reported under [HostField.ROUTES]
     * with detail "<route number>" first ("2", "3", …) so the editor can point at the row.
     */
    private fun validateRoutes(hopLookup: ((String) -> Host?)?, out: MutableList<HostFieldError>) {
        fun err(code: ParseErrorCode, detail: String) = out.add(HostFieldError(HostField.ROUTES, ParseError(code, detail)))
        if (routeCondition == RouteCondition.ON_SUBNET && Ipv4Cidr.parse(routeSubnet) == null) err(ParseErrorCode.ROUTE_BAD_SUBNET, "1")
        // 1.3.2 (C85-B, item 1b): an "On Wi-Fi network…" route names at least one Wi-Fi
        if (routeCondition == RouteCondition.ON_WIFI_SSID && routeSsids.none { it.isNotBlank() }) err(ParseErrorCode.ROUTE_NO_SSID, "1")
        if (altRoutes.isEmpty()) return
        val all = routes
        if (all.size > RouteOption.MAX_ROUTES) err(ParseErrorCode.ROUTE_TOO_MANY, all.size.toString())
        val ids = HashSet<String>()
        for ((i, o) in all.withIndex()) {
            val n = (i + 1).toString()
            if (o.id.isBlank() || !ids.add(o.id)) err(ParseErrorCode.ROUTE_DUP_ID, n)
            if (i == 0) continue
            val asHost = copy(hostname = o.hostname, port = o.port, route = o.route, altRoutes = emptyList(), forwards = emptyList(),
                routeCondition = o.condition, routeSubnet = o.subnet, routeSsids = o.ssids, pinnedRouteId = null)
            for (e in asHost.validate(hopLookup)) {
                if (e.field != HostField.HOSTNAME && e.field != HostField.PORT && e.field != HostField.ACCESS_HOSTNAME &&
                    e.field != HostField.ROUTE && e.field != HostField.ROUTES) continue
                err(e.error.code, if (e.error.detail.isEmpty()) n else "$n:${e.error.detail}")
            }
        }
        val pin = pinnedRouteId
        if (pin != null && all.none { it.id == pin }) err(ParseErrorCode.ROUTE_PIN_UNKNOWN, pin)
    }

    private fun validateJump(r: Route.Jump, hopLookup: ((String) -> Host?)?, out: MutableList<HostFieldError>) {
        fun err(code: ParseErrorCode, detail: String = "") = out.add(HostFieldError(HostField.ROUTE, ParseError(code, detail)))
        val mark = out.size
        val via = r.via
        if (via.isEmpty()) { err(ParseErrorCode.JUMP_NO_HOPS); return }
        if (via.size > Route.Jump.MAX_HOPS) err(ParseErrorCode.JUMP_TOO_MANY, via.size.toString())
        if (id in via) err(ParseErrorCode.JUMP_SELF, id)
        val seen = HashSet<String>()
        for (hop in via) if (!seen.add(hop.lowercase())) { err(ParseErrorCode.JUMP_DUPLICATE, hop); break }
        // 0.1.21: an inline hop must be one host (user@host:port)
        for (hop in via) if (JumpHops.isInline(hop) && JumpHops.parseInline(hop) == null) err(ParseErrorCode.JUMP_BAD_INLINE, hop)
        if (out.size > mark || hopLookup == null) return
        // 0.1.21: the chain as dialled: saved hops that use Jump themselves are flattened; loops, a deleted hop and a
        // chain longer than MAX_HOPS once flattened are refused here, before any connect
        val f = JumpHops.flatten(this, hopLookup, r) as? JumpHops.Result.Err ?: return
        err(when (f.problem) {
            JumpHops.Problem.NO_HOPS -> ParseErrorCode.JUMP_NO_HOPS
            JumpHops.Problem.TOO_MANY -> ParseErrorCode.JUMP_TOO_MANY
            JumpHops.Problem.SELF -> ParseErrorCode.JUMP_SELF
            JumpHops.Problem.LOOP -> ParseErrorCode.JUMP_LOOP
            JumpHops.Problem.DUPLICATE -> ParseErrorCode.JUMP_DUPLICATE
            JumpHops.Problem.UNKNOWN_HOP -> ParseErrorCode.JUMP_UNKNOWN_HOP
            JumpHops.Problem.BAD_INLINE -> ParseErrorCode.JUMP_BAD_INLINE
        }, if (f.problem == JumpHops.Problem.LOOP) f.name else f.detail)
    }

    private fun validateForwards(out: MutableList<HostFieldError>) {
        if (forwards.isEmpty()) return
        if (forwards.size > ForwardSpec.MAX_PER_HOST) {
            out.add(HostFieldError(HostField.FORWARDS, ParseError(ParseErrorCode.FORWARD_TOO_MANY, forwards.size.toString())))
        }
        val ports = HashSet<Int>()
        for (f in forwards) {
            f.validate().firstOrNull()?.let { out.add(HostFieldError(HostField.FORWARDS, it.error)) }
            if (!ports.add(f.bindPort)) {
                out.add(HostFieldError(HostField.FORWARDS, ParseError(ParseErrorCode.FORWARD_DUP_PORT, f.bindPort.toString())))
            }
        }
    }
}

enum class HostField { NAME, HOSTNAME, PORT, USERNAME, ACCESS_HOSTNAME, KEEPALIVE, ROUTE, FORWARDS, ROUTES }
data class HostFieldError(val field: HostField, val error: ParseError)

/** 1.3.0 (fix106): an IPv4 CIDR ("192.168.0.0/24"); a bare address = /32. Pure; no lookups. */
data class Ipv4Cidr(val network: Long, val prefix: Int) {
    fun contains(addr: Long): Boolean {
        if (prefix == 0) return true
        val mask = (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        return (addr and mask) == (network and mask)
    }

    override fun toString(): String = "${toDotted(network)}/$prefix"

    companion object {
        fun parse(text: String?): Ipv4Cidr? {
            val t = text?.trim() ?: return null
            if (t.isEmpty()) return null
            val slash = t.indexOf('/')
            val a = parseAddr(if (slash < 0) t else t.substring(0, slash)) ?: return null
            val p = if (slash < 0) 32 else t.substring(slash + 1).toIntOrNull() ?: return null
            if (p !in 0..32) return null
            return Ipv4Cidr(a, p)
        }

        /** "a.b.c.d" → unsigned 32-bit value, or null. Leading zeros / signs / spaces refused. */
        fun parseAddr(t: String): Long? {
            val parts = t.split('.')
            if (parts.size != 4) return null
            var v = 0L
            for (p in parts) {
                if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' } || (p.length > 1 && p[0] == '0')) return null
                val n = p.toInt()
                if (n > 255) return null
                v = (v shl 8) or n.toLong()
            }
            return v
        }

        fun toDotted(v: Long): String = "${(v shr 24) and 255}.${(v shr 16) and 255}.${(v shr 8) and 255}.${v and 255}"
    }
}

enum class KeyType(val sshName: String) {
    ED25519("ssh-ed25519"),
    ECDSA_P256("ecdsa-sha2-nistp256"),
    ECDSA_P384("ecdsa-sha2-nistp384"),
    ECDSA_P521("ecdsa-sha2-nistp521"),
    RSA("ssh-rsa");

    companion object {
        fun fromSshName(n: String): KeyType? = values().firstOrNull { it.sshName == n }
    }
}

data class KeyEntry(
    val id: String,
    val name: String,
    val type: KeyType,
    /** RSA modulus bits / EC curve bits / 256 for Ed25519. */
    val bits: Int,
    /** `ssh-ed25519 AAAA… comment` (one line, the authorized_keys format). */
    val publicKeyOpenSsh: String,
    /** `SHA256:…` exactly as `ssh-keygen -lf` prints it (unpadded base64). */
    val fingerprint: String,
    val createdAt: Long,
    /**
     * true = the key FILE was passphrase-protected when imported. The Vault copy is always the decrypted key,
     * encrypted at rest by the Keystore key (no passphrase prompt at connect); shown as an info badge only.
     */
    val hasPassphrase: Boolean = false,
    /** Vault item ref (kind PRIVATE_KEY) holding the private key (OpenSSH `openssh-key-v1`, unencrypted). */
    val vaultRef: String,
    /** "generated" or "imported". */
    val origin: String = "generated",
)

enum class CfIdentityKind(val key: String) {
    /** App token from the browser sign-in (Cf-Access-Token / CF_Authorization JWT), one per Access hostname. */
    BROWSER("browser"),

    /** Service token (Cf-Access-Client-Id + Cf-Access-Client-Secret), reusable by several hosts. */
    SERVICE_TOKEN("service_token");

    companion object {
        fun fromKey(k: String): CfIdentityKind? = values().firstOrNull { it.key == k }
    }
}

data class CfIdentity(
    val id: String,
    /** BROWSER: the Access hostname the token is for. SERVICE_TOKEN: the hostname it was added for (informational). */
    val accessHostname: String,
    val kind: CfIdentityKind,
    /** User-facing name (service tokens) — BROWSER identities show [email] or the hostname. */
    val label: String = "",
    /** Signed-in user's email (from the JWT `email` claim) when known. */
    val email: String? = null,
    /** SERVICE_TOKEN: first 8 chars of the Client ID + "…" for display (the full ID stays in the Vault). */
    val clientIdHint: String? = null,
    /** Token expiry (epoch millis) when known: JWT `exp` (BROWSER); null for service tokens (no expiry visible). */
    val expiresAt: Long? = null,
    /** Vault item ref: BROWSER = kind ACCESS_APP_TOKEN (the JWT); SERVICE_TOKEN = kind SERVICE_TOKEN (JSON id+secret). */
    val vaultRef: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    fun isExpired(nowMs: Long, skewMs: Long = 60_000L): Boolean = expiresAt != null && nowMs + skewMs >= expiresAt
}

/** A server host key the user trusted (TOFU). */
data class KnownHost(
    /** [idFor]: "host:port" (lowercase ASCII, IPv6 in brackets) for Direct, "cf:<accessHostname>" for Access. */
    val id: String,
    /** e.g. "ssh-ed25519", "ecdsa-sha2-nistp256", "rsa-sha2-512" key type name as the server sent it ("ssh-rsa"). */
    val keyType: String,
    /** "SHA256:…" (unpadded base64 of sha256(key blob)), same as ssh-keygen -l. */
    val fingerprint: String,
    /** Base64 of the public key blob (exact compare). */
    val publicKeyBase64: String,
    val firstSeen: Long,
    val lastSeen: Long = firstSeen,
    /** Host name shown in the Vault list (the host's display name when it was trusted). */
    val label: String = "",
) {
    companion object {
        /**
         * The known-hosts identity of a host: what the SSH server key is bound to. Route.Jump (0.4): the target is
         * reached by direct-tcpip to its own hostname:port, so it is bound like a Direct host (P-5).
         */
        fun idFor(host: Host): String {
            host.keyIdentity?.let { return it }
            if (host.isMultiRoute) return multiRouteId(host.id)
            return legacyIdFor(host)
        }

        /** The vc93 identity of [host]'s route 1 (what a single-route host has always used). */
        fun legacyIdFor(host: Host): String = when (val r = host.route) {
            is Route.Direct -> idForDirect(host.hostname, host.port)
            is Route.CloudflareAccess -> "cf:" + (QuickConnect.toAsciiHost(r.accessHostname) ?: r.accessHostname.lowercase())
            is Route.Jump -> idForDirect(host.hostname, host.port)
        }

        /** 1.3.0 (fix106): every route of a multi-route host is the same server → one key, bound to the host id. */
        fun multiRouteId(hostId: String): String = "host:$hostId"

        /**
         * 1.3.0 (fix106; C83-C): where else a key for [host] may already be trusted, checked in order when [idFor] has
         * none. A multi-route host: the identity it had as a single-route host ([Host.legacyKeyId], while that route is
         * still one of its routes — e.g. "cf:<name>" after a LAN route was added and placed first), then route 1's vc93
         * identity. Never another route's address that was never this host's identity (another saved host may own it).
         * A single-route host falls back to "host:<id>" (it went 2+ → 1). A per-attempt copy ([Host.via]) uses its
         * original host's rules (none here).
         */
        fun fallbackIdsFor(host: Host): List<String> {
            if (host.keyIdentity != null) return emptyList()
            if (!host.isMultiRoute) return listOf(multiRouteId(host.id))
            val out = ArrayList<String>(2)
            val leg = host.legacyKeyId
            if (leg.isNotEmpty() && host.routes.any { routeLegacyId(host, it) == leg }) out.add(leg)
            val r1 = legacyIdFor(host)
            if (r1 !in out) out.add(r1)
            return out
        }

        /** 1.3.0 (C83-C): the vc93 identity [opt] would have as the only route of [owner]. */
        fun routeLegacyId(owner: Host, opt: RouteOption): String =
            legacyIdFor(owner.copy(hostname = opt.hostname, port = opt.port, route = opt.route, altRoutes = emptyList(), keyIdentity = null))

        /**
         * 1.3.0 (C83-C, rev-vc94 MUST-1): the identity [orig] (the host BEFORE an edit) had that a save of [saved] carries
         * over to "host:<id>": [orig] single-route, [saved] multi-route, and [orig]'s route still one of [saved]'s routes —
         * wherever it sits now (Cloudflare-kept-last moves a new LAN route to route 1). Else null.
         */
        fun carryIdFor(orig: Host?, saved: Host): String? {
            if (orig == null || orig.isMultiRoute || !saved.isMultiRoute || orig.id != saved.id) return null
            val old = legacyIdFor(orig)
            return old.takeIf { saved.routes.any { routeLegacyId(saved, it) == old } }
        }

        /**
         * 1.3.0 (C83-C): [draft] as it will be saved: a multi-route host records [carryIdFor] in [Host.legacyKeyId] (an
         * already multi-route original keeps its own); a single-route host stores none (vc93-shaped JSON).
         */
        fun withCarry(orig: Host?, draft: Host): Host {
            if (!draft.isMultiRoute) return if (draft.legacyKeyId.isEmpty()) draft else draft.copy(legacyKeyId = "")
            val c = carryIdFor(orig, draft) ?: return draft
            return if (draft.legacyKeyId == c) draft else draft.copy(legacyKeyId = c)
        }

        /**
         * 1.3.1 (C84-B, rev-vc94b NIT-6): a host written by a backup restore keeps its legacy_key_id only when this phone
         * has a known-hosts entry under that id ([lookup] = the entries BEFORE the restore writes any); else it is dropped
         * (a backup can't point the fallback at an entry another saved host owns).
         */
        fun restoredLegacy(h: Host, lookup: (String) -> KnownHost?): Host =
            if (h.legacyKeyId.isNotEmpty() && lookup(h.legacyKeyId) == null) h.copy(legacyKeyId = "") else h

        /**
         * 1.3.0 (C83-C, rev-vc94 MUST-1/MUST-2): THE host-key verdict for [host]'s own identity [id] — used by the connect
         * path (SessionRegistry.checkKnown, [host] = the saved host) and the editor's Test route ([host] = the draft as
         * it will be saved, [lookup] = the known hosts as the save will leave them, see [lookupAfterSave]). [id] other
         * than idFor([host]) (a jump hop's own id): that id only.
         */
        fun verdictFor(lookup: (String) -> KnownHost?, host: Host, id: String, keyType: String, publicKeyBase64: String,
                       presentedFingerprint: String): Pair<HostKeyCheck, String?> {
            val fb = if (idFor(host) == id) fallbackIdsFor(host).filter { it != id } else emptyList()
            return checkWithFallback(lookup, id, fb, keyType, publicKeyBase64, presentedFingerprint)
        }

        /**
         * 1.3.0 (C83-C): the known hosts as saving [draft] over [orig] will leave them: "host:<id>" reads the carried-over
         * entry ([carryIdFor]) when that exists (the save copies it there, replacing a stale one).
         */
        fun lookupAfterSave(lookup: (String) -> KnownHost?, orig: Host?, draft: Host, others: List<Host> = emptyList()): (String) -> KnownHost? {
            // 1.3.1 (C84-C, rev-vc95 SHOULD-2): a 2+ → 1 draft is judged as the save will leave it: host:<id> is gone, and
            // its key sits under the remaining route's id only when that id was one of the original routes and had none.
            // 1.3.2 (C85-B, NIT-4): or held an OLDER different key no other saved host checks (collapseReplacesOlder).
            if (isCollapse(orig, draft)) {
                val hostId = multiRouteId(draft.id)
                val keep = collapseIdFor(orig, draft)
                return { k -> when {
                    k == hostId -> null
                    k == keep && lookup(k) == null -> lookup(hostId)?.copy(id = k)
                    k == keep && collapseReplacesOlder(draft, k, lookup(k), lookup(hostId), others) -> lookup(hostId)?.copy(id = k)
                    else -> lookup(k)
                } }
            }
            val carry = carryIdFor(orig, draft) ?: return lookup
            val newId = idFor(draft)
            return { k -> if (k == newId) (carriedEntry(lookup(k), lookup(carry), newId) ?: lookup(k)) else lookup(k) }
        }

        /**
         * 1.3.1 (C84-B, rev-vc94b NIT-1): what host:<id> ([newId]) holds after a 1 → 2+ save that carries [legacy] over:
         * the legacy entry, unless [cur] (an entry already there, e.g. left from an earlier 2 → 1 edit) holds a different
         * key seen MORE recently (lastSeen) than the legacy one — then [cur] stays. null = nothing to carry.
         */
        fun carriedEntry(cur: KnownHost?, legacy: KnownHost?, newId: String): KnownHost? {
            if (legacy == null) return cur
            if (cur != null && cur.publicKeyBase64 != legacy.publicKeyBase64 && cur.lastSeen > legacy.lastSeen) return cur
            if (cur != null && cur.publicKeyBase64 == legacy.publicKeyBase64) return cur
            return legacy.copy(id = newId)
        }

        /** 1.3.1 (C84-C): [saved] is [orig] (same host) going from 2+ routes to 1. host:<id> is forgotten by that save. */
        fun isCollapse(orig: Host?, saved: Host): Boolean =
            orig != null && orig.isMultiRoute && !saved.isMultiRoute && orig.id == saved.id

        /**
         * 1.3.1 (C84-B, rev-vc94b NIT-1; C84-C, rev-vc95 SHOULD-2): a 2+ → 1 save of the same host ([isCollapse]): the
         * identity its remaining route has from now on, where host:<id>'s key moves when that id has no entry — but only
         * when that id was one of [orig]'s OWN routes (same server). A remaining route readdressed in the same save is a
         * new server: null (host:<id> is just forgotten, its key goes nowhere, the new server is a New prompt).
         */
        fun collapseIdFor(orig: Host?, saved: Host): String? {
            if (orig == null || !isCollapse(orig, saved)) return null
            val id = legacyIdFor(saved)
            return id.takeIf { orig.routes.any { o -> routeLegacyId(orig, o) == id } }
        }

        /**
         * 1.3.1 (C84-B, rev-vc94b NIT-1): the known-hosts ids Replace key must forget for [host] when the changed key was
         * checked under [id]: [id] itself, and for the host's own identity the fallbacks that would decide next (a
         * single-route host's leftover host:<id>, a multi-route host's legacy / route-1 entries). Without them the retry
         * finds the old key under a fallback and shows Changed again. Forgetting only ever leads to a New prompt (TOFU),
         * never a silent accept. A jump hop's id: that id only. A fallback that already holds the presented key
         * ([presentedFingerprint]) stays (it can only Match).
         */
        fun replaceIdsFor(host: Host, id: String, lookup: (String) -> KnownHost? = { null }, presentedFingerprint: String? = null,
                          others: List<Host> = emptyList()): List<String> =
            if (host.keyIdentity == null && idFor(host) == id) (listOf(id) + fallbackIdsFor(host).filter { f ->
                val k = lookup(f)
                (k == null || presentedFingerprint == null || k.fingerprint != presentedFingerprint) && !usedByOther(f, host, others)
            }).distinct() else listOf(id)

        /**
         * 1.3.1 (C84-C, rev-vc95 SHOULD-1): another saved host in [others] (not [host]) checks [id] — as its own identity
         * or as one of its fallbacks. Replace key never forgets such an entry (that host would lose its trusted key and
         * turn a spoof into a New prompt); [host]'s retry is judged by its pending Replace instead (1.3.2: [pendingVerdict]).
         */
        fun usedByOther(id: String, host: Host, others: List<Host>): Boolean =
            others.any { it.id != host.id && (idFor(it) == id || id in fallbackIdsFor(it)) }

        /**
         * 1.3.2 (C85-B, user report 1.3.1 row 7): [p] decides [host]'s verdict while a confirmed Replace key is pending: [p] is
         * [host]'s own ([PendingReplace.hostId]), [id] is the host's own identity (not a jump hop's id), and [p]'s key id is
         * still one of the host's identities (its own id, "host:<id>", or one of its routes' ids — a 1 → 2+ or 2+ → 1 edit
         * while pending keeps it; a readdressed single route doesn't).
         */
        fun pendingApplies(p: PendingReplace, host: Host, id: String): Boolean {
            if (p.hostId != host.id) return false
            if (host.keyIdentity != null) { if (host.keyIdentity != id) return false }
            else if (idFor(host) != id) return false
            if (p.keyId == id || p.keyId == multiRouteId(host.id)) return true
            return host.routes.any { routeLegacyId(host, it) == p.keyId }
        }

        /**
         * 1.3.2 (C85-B): the verdict while [p] is pending (null = [p] doesn't apply, the normal rules decide). Exactly the
         * key the user approved on the changed-key screen = New (the normal prompt; accepting trusts it for this host and
         * ends [p]); ANY other key — the old one included, on every route — = Changed against the entry the host trusted
         * before ([PendingReplace.old]). After a declined prompt ([PendingReplace.approved] null) every key is Changed until
         * the user replaces again. Never Match, never silent.
         */
        fun pendingVerdict(p: PendingReplace?, host: Host, id: String, keyType: String, presentedFingerprint: String): HostKeyCheck? {
            if (p == null || !pendingApplies(p, host, id)) return null
            if (p.approved != null && presentedFingerprint == p.approved) return HostKeyCheck.New
            return HostKeyCheck.Changed(p.old, presentedFingerprint, keyType)
        }

        /**
         * 1.3.2 (C85-B): the ids a confirmed Replace for [host] (key checked under its own identity [id]) forgets: [id] and
         * its fallbacks, except any another saved host in [others] checks ([usedByOther]) — for a single-route host that
         * now includes its own address id (1.3.0/1.3.1 forgot it even when shared, so the other host lost its trust).
         * Forgetting is only clean-up: the pending record decides the verdict from now on.
         */
        fun replaceForgetIds(host: Host, id: String, others: List<Host>): List<String> =
            (listOf(id) + fallbackIdsFor(host)).distinct().filter { !usedByOther(it, host, others) }

        /**
         * 1.3.2 (C85-B): before [host]'s Replace, the entries to write under another saved host's OWN id so that host keeps
         * its own trust when [host] later trusts its new key under a shared [id] (a single-route host whose address another
         * host checks as a fallback): every other host whose own id has no entry and whose deciding entry is [id].
         * A host whose own id IS [id] (same address, both single-route) shares that one entry by design: not pinned.
         */
        fun replacePins(host: Host, id: String, lookup: (String) -> KnownHost?, others: List<Host>): List<KnownHost> {
            if (!usedByOther(id, host, others)) return emptyList()
            val out = ArrayList<KnownHost>()
            for (b in others) {
                if (b.id == host.id || b.keyIdentity != null) continue
                val bid = idFor(b)
                if (bid == id || lookup(bid) != null) continue
                val dec = fallbackIdsFor(b).firstOrNull { lookup(it) != null } ?: continue
                if (dec == id) out.add(lookup(dec)!!.copy(id = bid, label = b.displayName))
            }
            return out
        }

        /**
         * 1.3.2 (C85-B, rev-vc95 NIT-4): a 2+ → 1 save ([isCollapse]) where the remaining route's id [keep] already holds
         * [have] and host:<id> holds [hk]: host:<id>'s key replaces it when it is a different key seen MORE recently and no
         * other saved host in [others] checks [keep] (same guard as Replace); else the older entry stays (fail-safe).
         */
        fun collapseReplacesOlder(saved: Host, keep: String, have: KnownHost?, hk: KnownHost?, others: List<Host>): Boolean =
            have != null && hk != null && have.publicKeyBase64 != hk.publicKeyBase64 && hk.lastSeen > have.lastSeen &&
                others.isNotEmpty() && !usedByOther(keep, saved, others)

        /**
         * 1.3.2 (C85-B, item 2): the saved hosts that use known-hosts entry [id], for the Vault's Known hosts list:
         * "host:<id>" → that host; an address / "cf:<name>" id → the hosts whose own identity it is, then the hosts that
         * check it as a fallback. Empty = no saved host uses it. (The label stored in the entry is only the name at the
         * time it was written — a key carried into another host's id kept the first host's name.)
         */
        fun usersOf(id: String, hosts: List<Host>, deciding: ((Host) -> String?)? = null): List<Host> {
            if (id.startsWith("host:")) return hosts.filter { multiRouteId(it.id) == id }
            val own = hosts.filter { idFor(it) == id }
            val fb = hosts.filter { it !in own && id in fallbackIdsFor(it) }
            if (deciding == null) return own + fb
            // 1.3.3 (C86-D, user report 1.3.2 finding 2): only the hosts this address / cf: entry DECIDES for now ([decidingId]):
            // B on its own pinned host:<id> after A's Replace, or a host whose pending Replace decides, isn't listed.
            return (own + fb).filter { deciding(it) == id }
        }

        /** 1.3.3 (C86-D): the ids [host]'s key check reads, in order (SessionRegistry.checkKnown → KnownHostsStore.checkHost). */
        fun checkOrder(host: Host): List<String> = listOf(idFor(host)) + fallbackIdsFor(host)

        /**
         * 1.3.3 (C86-D): the known-hosts entry that decides [host]'s key now: null while a pending Replace applies to it
         * ([pending]: the record decides before any entry), else the first id of [checkOrder] that [exists]; null = none (New).
         */
        fun decidingId(host: Host, exists: (String) -> Boolean, pending: Boolean): String? =
            if (pending) null else checkOrder(host).firstOrNull(exists)

        /**
         * 1.3.0 (C83-C, rev-vc94 SHOULD-3): a backup's known host [k] that must NOT be written because this phone already
         * trusts a different key for the same server: for "host:<id>", the local entries of that host's identities
         * (the local host's and the backup host's route identities and their recorded [Host.legacyKeyId]). Returns the
         * conflicting local entry, else null. (The same-id case is the caller's existing secfix04 B-1 rule.)
         */
        fun restoreConflict(k: KnownHost, localHost: Host?, backupHost: Host?, lookup: (String) -> KnownHost?): KnownHost? {
            if (!k.id.startsWith("host:")) return null
            val ids = LinkedHashSet<String>()
            for (h in listOfNotNull(localHost, backupHost)) {
                if (h.id != k.id.removePrefix("host:")) continue
                h.routes.forEach { ids.add(routeLegacyId(h, it)) }
                if (h.legacyKeyId.isNotEmpty()) ids.add(h.legacyKeyId)
            }
            ids.remove(k.id)
            for (id in ids) {
                val local = lookup(id) ?: continue
                if (local.publicKeyBase64 != k.publicKeyBase64) return local
            }
            return null
        }

        /**
         * 1.3.0 (fix106): the host-key verdict for [primaryId] with [fallbacks] (pure; [lookup] reads the known-hosts
         * list). The first id that has an entry decides: same blob = Match, else Changed (the hard mismatch screen, on
         * ANY route). Returns the verdict and the id that decided (null = New).
         */
        fun checkWithFallback(lookup: (String) -> KnownHost?, primaryId: String, fallbacks: List<String>,
                              keyType: String, publicKeyBase64: String, presentedFingerprint: String): Pair<HostKeyCheck, String?> {
            for (id in listOf(primaryId) + fallbacks) {
                val k = lookup(id) ?: continue
                return (if (k.publicKeyBase64 == publicKeyBase64) HostKeyCheck.Match(k)
                else HostKeyCheck.Changed(k, presentedFingerprint, keyType)) to id
            }
            return HostKeyCheck.New to null
        }

        fun idForDirect(hostname: String, port: Int): String {
            val h = (QuickConnect.toAsciiHost(hostname) ?: hostname).lowercase()
            return if (h.contains(':')) "[$h]:$port" else "$h:$port"
        }
    }
}

/** Result of comparing a presented server key with the known-hosts list. */
sealed class HostKeyCheck {
    /** Never seen: ask the user (TOFU sheet with the fingerprint). */
    object New : HostKeyCheck() {
        override fun toString() = "New"
    }

    /** Same key as trusted before: continue silently. */
    data class Match(val known: KnownHost) : HostKeyCheck()

    /** DIFFERENT key for a known host: hard stop (mismatch screen), never auto-accept. */
    data class Changed(val known: KnownHost, val presentedFingerprint: String, val presentedType: String) : HostKeyCheck()
}

/**
 * 1.3.2 (C85-B, user report 1.3.1 row 7): a "Replace key" the user confirmed on the changed-key screen for saved host [hostId] that
 * hasn't ended in a trusted key yet. While it exists, [KnownHost.pendingVerdict] decides that host's verdict on every
 * route and path: [approved] = New, anything else (the old key included) = Changed against [old]. Persisted next to the
 * known hosts (KnownHostsStore's `known_hosts_replace.json`, not part of a backup) so a process death keeps it; ended by
 * a key trusted for that host, a new Replace replaces it, deleting the host drops it.
 */
data class PendingReplace(
    val hostId: String,
    /** The known-hosts id the changed key was checked under (the host's own identity at Replace time). */
    val keyId: String,
    /** The fingerprint approved on the changed-key screen; null after the user declined its New prompt (Cancel). */
    val approved: String?,
    /** The entry the host trusted before the Replace (its key is Changed from now on; shown as the old key). */
    val old: KnownHost,
    val since: Long,
)

enum class Theme(val key: String) {
    SYSTEM("system"), DARK("dark"), LIGHT("light");

    companion object {
        fun fromKey(k: String?): Theme = values().firstOrNull { it.key == k } ?: SYSTEM
    }
}

enum class Bell(val key: String) {
    OFF("off"), HAPTIC("haptic");

    companion object {
        fun fromKey(k: String?): Bell = values().firstOrNull { it.key == k } ?: OFF
    }
}

data class Settings(
    val theme: Theme = Theme.SYSTEM,
    /** Terminal font size in sp (pinch-zoom writes it back). */
    val terminalFontSizeSp: Float = 13f,
    /**
     * Key bar keys in order; ids are owned by lane term (term/ key bar). Empty = the term lane's default layout.
     */
    val keyBarLayout: List<String> = emptyList(),
    val bell: Bell = Bell.OFF,
    val keepAliveSecDefault: Int = 30,
    val tmuxDefault: Boolean = false,
    /** Ask before closing a live session (back from the terminal / swipe-close in Sessions). */
    val confirmOnExit: Boolean = true,
    /** Keep the screen on while a terminal with a connected session is visible (ui: FLAG_KEEP_SCREEN_ON). */
    val keepScreenOn: Boolean = true,
    /** 0.4 (P-9): biometric / device-credential app lock (UI gate only). */
    val appLock: Boolean = false,
    /** 0.4: lock again after this many seconds in the background: one of [LOCK_AFTER_CHOICES] (0 = immediately). */
    val lockAfterSec: Int = 60,
    /** 0.4: FLAG_SECURE ("Hide content in Recents"); default off (QA screenshots need it off). */
    val hideInRecents: Boolean = false,
) {
    companion object {
        const val FONT_MIN_SP = 8f
        const val FONT_MAX_SP = 32f
        /** Immediately / 1 min / 5 min / 15 min. */
        val LOCK_AFTER_CHOICES = listOf(0, 60, 300, 900)

        /** The allowed value nearest to [sec] (ties go to the shorter delay; negative = immediately). */
        fun snapLockAfter(sec: Int): Int = LOCK_AFTER_CHOICES.minByOrNull { Math.abs(it.toLong() - sec.toLong()) } ?: 60
    }

    fun normalized(): Settings = copy(
        terminalFontSizeSp = terminalFontSizeSp.coerceIn(FONT_MIN_SP, FONT_MAX_SP),
        keepAliveSecDefault = keepAliveSecDefault.coerceIn(0, 3600),
        lockAfterSec = if (lockAfterSec in LOCK_AFTER_CHOICES) lockAfterSec else snapLockAfter(lockAfterSec),
    )
}

/**
 * A saved command (0.4, P-6). [body] may hold `{{var}}` / `{{var:default}}` (core/power/SnippetTemplate) and several
 * lines. Never auto-run on insert: the picker's plain tap does Insert, or Run (insert + Enter) when [sendEnter].
 */
data class Snippet(
    val id: String,
    val name: String,
    /** ≤ [MAX_BODY_BYTES] UTF-8 bytes. */
    val body: String,
    /** Empty = every host. */
    val hostIds: List<String> = emptyList(),
    /** Default action of a plain tap in the picker: false = Insert, true = Run. */
    val sendEnter: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val lastUsedAt: Long? = null,
    val useCount: Int = 0,
) {
    companion object {
        const val MAX_BODY_BYTES = 16 * 1024
        const val MAX_NAME_CHARS = 80
    }

    val isGlobal: Boolean get() = hostIds.isEmpty()
    fun appliesTo(hostId: String?): Boolean = hostIds.isEmpty() || (hostId != null && hostId in hostIds)

    /** Problems the editor should show before saving; empty = valid. */
    fun validate(): List<SnippetProblem> {
        val out = ArrayList<SnippetProblem>()
        if (name.isBlank()) out.add(SnippetProblem.NAME_EMPTY)
        if (name.length > MAX_NAME_CHARS) out.add(SnippetProblem.NAME_TOO_LONG)
        if (body.isBlank()) out.add(SnippetProblem.BODY_EMPTY)
        if (body.toByteArray(Charsets.UTF_8).size > MAX_BODY_BYTES) out.add(SnippetProblem.BODY_TOO_LONG)
        return out
    }
}

enum class SnippetProblem(val en: String, val zhTW: String) {
    NAME_EMPTY("Give the snippet a name", "請為指令片段命名"),
    NAME_TOO_LONG("The name is too long (80 characters max)", "名稱太長（最多 80 個字元）"),
    BODY_EMPTY("Type the command", "請輸入指令"),
    BODY_TOO_LONG("The command is too long (16 KB max)", "指令太長（最多 16 KB）"),
}

/**
 * Desktop 1.4.0: several pasted lines as one "Run on connect" line, joined with "; " so they still run one after the
 * other (`cd /x` + `ls` → `cd /x; ls`); blank lines are dropped.
 */
fun joinStartupLines(raw: String): String {
    val parts = raw.split("\r\n", "\r", "\n")
    if (parts.size == 1) return raw
    return parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("; ")
}

/** Desktop 1.4.0: a "Run on connect" line as stored: one line, no control characters, trimmed, at most 500 chars; null = none. */
fun cleanStartupCommand(raw: String?): String? =
    raw?.let { joinStartupLines(it) }?.filter { !it.isISOControl() }?.trim()?.take(500)?.trim()?.ifEmpty { null }

/** A tmux session name safe inside a single-quoted shell word and for tmux targets; null when nothing usable is left. */
fun cleanTmuxName(raw: String?): String? =
    raw?.trim()?.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '_' || it == '-' }?.take(32)?.ifEmpty { null }
