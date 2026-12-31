package com.lulabs.consolu.desktop.ui.hosts

import com.lulabs.consolu.desktop.ui.common.ProbeShown
import com.lulabs.consolu.desktop.ui.common.probe
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.lulabs.consolu.desktop.ui.common.UiProbe
import com.lulabs.consolu.desktop.ui.common.focusRing
import androidx.compose.ui.semantics.selected
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Check
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import com.lulabs.consolu.desktop.i18n.trn
import com.lulabs.consolu.desktop.session.HostFocus
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import com.lulabs.consolu.desktop.ui.common.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.core.model.AccessAuth
import com.lulabs.consolu.core.model.CfIdentity
import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.HostField
import com.lulabs.consolu.core.model.HostFieldError
import com.lulabs.consolu.core.model.KnownHost
import com.lulabs.consolu.core.model.ParseError
import com.lulabs.consolu.core.model.ParseErrorCode
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.RouteCondition
import com.lulabs.consolu.core.model.RouteOption
import com.lulabs.consolu.core.route.RouteRules
import com.lulabs.consolu.data.CfIdentityStore
import com.lulabs.consolu.data.HostSave
import com.lulabs.consolu.data.ServiceTokenSave
import com.lulabs.consolu.data.SharedSecretChoice
import com.lulabs.consolu.data.Vault
import com.lulabs.consolu.data.VaultKind
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.ui.common.DialogCard
import com.lulabs.consolu.desktop.ui.common.Field
import com.lulabs.consolu.desktop.ui.common.MutedText
import com.lulabs.consolu.desktop.ui.common.PrimaryButton
import com.lulabs.consolu.desktop.ui.common.QuietButton
import com.lulabs.consolu.desktop.ui.common.SecondaryButton
import com.lulabs.consolu.desktop.ui.common.SectionLabel
import com.lulabs.consolu.desktop.ui.common.Segmented
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [prefill] fills a new host's form (Hosts → Found on your network → Add). */
fun openHostEditor(app: AppState, hostId: String?, focus: HostFocus? = null, prefill: ((HostDraft) -> Unit)? = null) {
    app.push(dismissOnEsc = true) { close -> HostEditor(app, hostId, close, focus, prefill) }
}

/** `https://ssh.example.com/x` → `ssh.example.com` (people paste the Access URL). */
fun accessHostOf(text: String): String = text.trim().substringAfter("://").substringBefore('/').substringBefore('?').trim()

enum class RouteKind { DIRECT, CLOUDFLARE, JUMP }
enum class AuthKind { KEY, PASSWORD, ASK }

/** Sentinel token choice: "type a new service token". */
const val NEW_TOKEN = "__new__"

/** One route row of the editor (route 1 = the host's own fields). Compose state. */
class RouteDraft(opt: RouteOption?) {
    var id by mutableStateOf(opt?.id ?: "")
    var label by mutableStateOf(opt?.label ?: "")
    var kind by mutableStateOf(when (opt?.route) { is Route.CloudflareAccess -> RouteKind.CLOUDFLARE; is Route.Jump -> RouteKind.JUMP; else -> RouteKind.DIRECT })
    var hostname by mutableStateOf(opt?.hostname ?: "")
    var port by mutableStateOf((opt?.port ?: 22).toString())
    var accessHostname by mutableStateOf((opt?.route as? Route.CloudflareAccess)?.accessHostname ?: "")
    var tokenAuth by mutableStateOf((opt?.route as? Route.CloudflareAccess)?.auth is AccessAuth.ServiceToken)
    /** Existing service-token identity id, or [NEW_TOKEN]. */
    var tokenRef by mutableStateOf(((opt?.route as? Route.CloudflareAccess)?.auth as? AccessAuth.ServiceToken)?.tokenRef ?: NEW_TOKEN)
    var clientId by mutableStateOf("")
    var clientSecret by mutableStateOf("")
    val hops = mutableStateListOf<String>().apply { addAll((opt?.route as? Route.Jump)?.via.orEmpty()) }
    /** 0.1.21: the "type user@host:port" box under the hop list, and its own error. */
    var hopText by mutableStateOf("")
    var hopError by mutableStateOf<String?>(null)

    /** Adds [entry] (a saved host id or an inline `ssh://…` entry) at the end; false (+ [hopError]) when it can't go in. */
    fun addHop(entry: String): Boolean {
        if (hops.size >= Route.Jump.MAX_HOPS) { hopError = tr("route.jump.max", Route.Jump.MAX_HOPS); return false }
        if (hops.any { it.equals(entry, ignoreCase = true) }) { hopError = tr("route.jump.dup"); return false }
        hops.add(entry); hopError = null; error = null
        return true
    }

    /** Adds what's typed in [hopText] as an inline hop. */
    fun addTypedHop(): Boolean {
        val e = com.lulabs.consolu.core.model.JumpHops.inlineEntry(hopText) ?: run { hopError = tr("route.jump.bad_typed"); return false }
        return addHop(e).also { if (it) hopText = "" }
    }

    fun moveHop(from: Int, to: Int) {
        if (from !in hops.indices || to !in hops.indices || from == to) return
        val e = hops.removeAt(from); hops.add(to, e); error = null
    }
    var condition by mutableStateOf(opt?.condition)
    var subnet by mutableStateOf(opt?.subnet ?: "")
    val ssids: List<String> = opt?.ssids.orEmpty()
    var error by mutableStateOf<String?>(null)
    var hostError by mutableStateOf<String?>(null)
    var portError by mutableStateOf<String?>(null)
    var accessError by mutableStateOf<String?>(null)
    var tokenError by mutableStateOf<String?>(null)

    fun route(): Route = when (kind) {
        RouteKind.DIRECT -> Route.Direct
        RouteKind.CLOUDFLARE -> Route.CloudflareAccess(accessHostname.trim(), if (tokenAuth) AccessAuth.ServiceToken(tokenRef) else AccessAuth.BrowserSignIn)
        RouteKind.JUMP -> Route.Jump(hops.toList())
    }

    /** Host and port before [pickKind] put localhost:22 behind Access (switching back restores them). */
    private var beforeCf: Pair<String, String>? = null

    /** Switches the kind; a new Cloudflare route defaults to localhost:22 behind Access. */
    fun pickKind(k: RouteKind) {
        if (k == RouteKind.CLOUDFLARE && kind != RouteKind.CLOUDFLARE && accessHostname.isBlank()) {
            beforeCf = hostname to port
            if (hostname.isNotBlank() && hostname != "localhost") accessHostname = hostname
            hostname = "localhost"; port = "22"
        } else if (k != RouteKind.CLOUDFLARE && kind == RouteKind.CLOUDFLARE) {
            val b = beforeCf
            if (hostname == "localhost" && accessHostname.isNotBlank()) hostname = accessHostname
            if (b != null && port == "22") port = b.second
            // the Access hostname was only the old address copied over: drop it so the next switch starts fresh
            if (b != null && accessHostname == b.first && hostname == b.first) accessHostname = ""
            beforeCf = null
        }
        kind = k; error = null
    }

    fun option(): RouteOption = RouteOption(id = id, label = label.trim(), route = route(),
        hostname = hostname.trim().ifEmpty { if (kind == RouteKind.CLOUDFLARE) "localhost" else "" },
        port = port.trim().toIntOrNull() ?: -1, condition = condition, subnet = if (condition == RouteCondition.ON_SUBNET) subnet.trim() else "",
        ssids = if (condition == RouteCondition.ON_WIFI_SSID) ssids else emptyList())

    fun clearErrors() { error = null; hostError = null; portError = null; accessError = null; tokenError = null }
    fun wipeToken() { clientId = ""; clientSecret = "" }
}

class ForwardDraft(f: ForwardSpec?) {
    val id: String = f?.id ?: newId()
    var kind by mutableStateOf(f?.kind ?: ForwardKind.LOCAL)
    var bindPort by mutableStateOf(f?.bindPort?.toString() ?: "")
    var destHost by mutableStateOf(f?.destHost ?: "localhost")
    var destPort by mutableStateOf(f?.destPort?.takeIf { it > 0 }?.toString() ?: "")
    var label by mutableStateOf(f?.label ?: "")
    var autoStart by mutableStateOf(f?.autoStart ?: false)
    fun spec() = ForwardSpec(id, kind, bindPort.trim().toIntOrNull() ?: 0, if (kind == ForwardKind.LOCAL) destHost.trim() else "",
        if (kind == ForwardKind.LOCAL) destPort.trim().toIntOrNull() ?: 0 else 0, label.trim(), autoStart)
}

/** All editor state, built from the saved host (or empty for Add host). */
class HostDraft(val orig: Host?) {
    var name by mutableStateOf(orig?.name ?: "")
    var group by mutableStateOf(orig?.group ?: "")
    var tags by mutableStateOf(orig?.tags?.joinToString(", ") ?: "")
    var username by mutableStateOf(orig?.username ?: "")
    var authKind by mutableStateOf(when (orig?.auth) { is HostAuth.Key -> AuthKind.KEY; is HostAuth.Password -> AuthKind.PASSWORD; else -> AuthKind.ASK })
    var keyId by mutableStateOf((orig?.auth as? HostAuth.Key)?.keyId)
    var password by mutableStateOf("")
    var keepAlive by mutableStateOf(orig?.keepAliveSec?.toString() ?: "")
    var tmux by mutableStateOf(orig?.tmuxAutoAttach)
    /** 0.1.20: reconnect on its own after a drop. */
    var autoReconnect by mutableStateOf(orig?.autoReconnect ?: true)
    /** tmux auto-attach session name ("" = consolu). */
    var tmuxSession by mutableStateOf(orig?.tmuxSession ?: "")
    /** 1.4.0: Run on connect. */
    var startup by mutableStateOf(orig?.startupCommand ?: "")
    var notes by mutableStateOf(orig?.notes ?: "")
    /** 0.1.20: the host's colour (tab underline, pane outline, host-list icon); null = none. */
    var color by mutableStateOf(orig?.color)
    var pinnedRouteId by mutableStateOf(orig?.pinnedRouteId)
    val routes = mutableStateListOf<RouteDraft>().apply {
        if (orig == null) add(RouteDraft(null).also { it.id = RouteOption.PRIMARY_ID }) else orig.routes.forEach { add(RouteDraft(it)) }
    }
    val forwards = mutableStateListOf<ForwardDraft>().apply { orig?.forwards?.forEach { add(ForwardDraft(it)) } }

    /** The Address field as typed (route 1's host; `user@host:port` fills User and Port live). */
    var addressText by mutableStateOf(addressText(routes[0].hostname))
    /** False until the user types a name: until then Name follows the address. */
    var nameTouched by mutableStateOf(orig?.name?.isNotBlank() == true)

    /** User / port as they were before the Address text named one (put back once it no longer does). */
    private var userBeforeAddress: String? = null
    private var portBeforeAddress: String? = null

    fun setAddress(text: String) {
        addressText = text
        val r1 = routes[0]
        val p = AddressParse.of(text)
        r1.hostname = if (p.error == null) p.host else text.trim()
        // Editing a saved host: once the text is valid again, a user / port it no longer names goes back to the saved
        // value (typing "host:8" then deleting ":8" must not save port 8). A new host keeps what the address gave it
        // (paste user@host:port, then trim the address to the host). While half-typed (an error) nothing changes.
        val restore = orig != null && p.error == null
        if (p.user != null) { if (userBeforeAddress == null) userBeforeAddress = username; username = p.user; userError = null }
        else if (restore) userBeforeAddress?.let { username = it; userBeforeAddress = null }
        if (p.port != null) { if (portBeforeAddress == null) portBeforeAddress = r1.port; r1.port = p.port.toString(); r1.portError = null }
        else if (restore) portBeforeAddress?.let { r1.port = it; portBeforeAddress = null }
        r1.hostError = null
        autoName()
    }

    /** The User field typed directly (the address no longer owns it). */
    fun typeUser(text: String) { username = text; userError = null; userBeforeAddress = null }

    /** Route 1's Port field typed directly (the address no longer owns it). */
    fun typePort(text: String) { routes[0].port = text.filter { it.isDigit() }.take(5); routes[0].portError = null; portBeforeAddress = null }

    fun setAccessHost(text: String) {
        val r1 = routes[0]
        r1.accessHostname = text; r1.accessError = null
        autoName()
    }

    fun typeName(text: String) { name = text; nameTouched = text.isNotBlank(); nameError = null }

    private fun autoName() {
        if (nameTouched) return
        val r1 = routes[0]
        name = if (r1.kind == RouteKind.CLOUDFLARE) accessHostOf(r1.accessHostname) else r1.hostname
    }

    var nameError by mutableStateOf<String?>(null)
    var userError by mutableStateOf<String?>(null)
    var authError by mutableStateOf<String?>(null)
    var keepAliveError by mutableStateOf<String?>(null)
    var forwardsError by mutableStateOf<String?>(null)
    var routesError by mutableStateOf<String?>(null)

    val hasSavedPassword: Boolean get() = orig?.auth is HostAuth.Password

    fun clearErrors() { nameError = null; userError = null; authError = null; keepAliveError = null; forwardsError = null; routesError = null; routes.forEach { it.clearErrors() } }

    /** The host as it will be stored (secrets not yet written; a new service token carries [NEW_TOKEN] until saved). */
    fun build(): Host {
        val base = orig ?: Host(id = newId(), name = "", hostname = "", username = "")
        val auth = when (authKind) {
            AuthKind.KEY -> HostAuth.Key(keyId ?: "")
            AuthKind.PASSWORD -> (orig?.auth as? HostAuth.Password) ?: HostAuth.Password("")
            AuthKind.ASK -> HostAuth.AskEveryTime
        }
        val opts = routes.mapIndexed { i, r -> if (r.id.isBlank()) r.id = if (i == 0) RouteOption.PRIMARY_ID else RouteRules.newRouteId(routes.take(i).map { it.option() }); r.option() }
        val h = base.copy(
            name = name.trim(), group = group.trim().ifEmpty { null }, tags = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            username = username.trim(), auth = auth, keepAliveSec = keepAlive.trim().ifEmpty { null }?.let { it.toIntOrNull() ?: -1 },
            autoReconnect = autoReconnect, tmuxAutoAttach = tmux, tmuxSession = if (tmux == false) null else com.lulabs.consolu.core.model.cleanTmuxName(tmuxSession), startupCommand = com.lulabs.consolu.core.model.cleanStartupCommand(startup) ?: "", notes = notes, forwards = forwards.map { it.spec() }, pinnedRouteId = pinnedRouteId, color = color,
        ).withRoutes(opts)
        return HostSave.draft(orig, h)
    }
}

private fun msg(e: ParseError, app: AppState): String = e.message(app.zh)

/** Validates [d] and puts each problem next to its field. True = OK to save. */
fun validateDraft(app: AppState, d: HostDraft): Boolean {
    d.clearErrors()
    var ok = true
    // The Address field (route 1 on a direct / jump route).
    if (d.routes[0].kind != RouteKind.CLOUDFLARE) AddressParse.of(d.addressText).error?.let { d.routes[0].hostError = msg(it, app); ok = false }
    d.routes.forEach { r -> if (r.kind == RouteKind.CLOUDFLARE) r.accessHostname = accessHostOf(r.accessHostname) }
    // Number fields the model can't represent.
    d.routes.forEachIndexed { i, r ->
        if (r.port.trim().toIntOrNull() == null) { r.portError = msg(ParseError(ParseErrorCode.PORT_NOT_NUMBER), app); ok = false }
        if (r.kind == RouteKind.CLOUDFLARE && r.tokenAuth && r.tokenRef == NEW_TOKEN && (r.clientId.isBlank() || r.clientSecret.isBlank())) {
            r.tokenError = tr("editor.err.token_fields"); ok = false
        }
    }
    if (d.keepAlive.isNotBlank() && d.keepAlive.trim().toIntOrNull() == null) { d.keepAliveError = msg(ParseError(ParseErrorCode.KEEPALIVE_RANGE), app); ok = false }
    when (d.authKind) {
        AuthKind.KEY -> if (d.keyId != com.lulabs.consolu.service.AgentAuth.KEY_ID && (d.keyId == null || app.stores.keys.get(d.keyId!!) == null)) { d.authError = tr("editor.err.pick_key"); ok = false }
        AuthKind.PASSWORD -> if (!d.hasSavedPassword && d.password.isEmpty()) { d.authError = tr("editor.err.password"); ok = false }
        AuthKind.ASK -> {}
    }
    val h = d.build()
    val errs: List<HostFieldError> = h.validate { id -> app.stores.hosts.get(id) }
    for (e in errs) {
        ok = false
        val m = msg(e.error, app)
        val r1 = d.routes[0]
        when (e.field) {
            HostField.NAME -> d.nameError = m
            HostField.USERNAME -> d.userError = m
            HostField.HOSTNAME -> r1.hostError = r1.hostError ?: m
            HostField.PORT -> r1.portError = r1.portError ?: m
            HostField.ACCESS_HOSTNAME -> r1.accessError = m
            HostField.ROUTE -> r1.error = m
            HostField.KEEPALIVE -> d.keepAliveError = m
            HostField.FORWARDS -> d.forwardsError = m
            HostField.ROUTES -> {
                val n = e.error.detail.substringBefore(':').toIntOrNull()
                val r = n?.let { d.routes.getOrNull(it - 1) }
                if (r != null) r.error = r.error ?: m else d.routesError = m
            }
        }
    }
    return ok
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HostEditor(app: AppState, hostId: String?, close: () -> Unit, focus: HostFocus? = null, prefill: ((HostDraft) -> Unit)? = null) {
    val t = LocalTokens.current
    val orig = remember(hostId) { hostId?.let { app.stores.hosts.get(it) } }
    // 0.1.15: a new host signs in with id_ed25519 (from .ssh) when it's saved, like ssh does; a prefill
    // (Found on your network -> Add) runs after it and sets its own key (id_ed25519 first, else the newest).
    val d = remember(hostId) {
        HostDraft(orig).also { n ->
            if (orig == null) {
                com.lulabs.consolu.desktop.ssh.DotSsh.defaultKeyId(app.stores.keys)?.let { n.authKind = AuthKind.KEY; n.keyId = it }
                prefill?.invoke(n)
            }
        }
    }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    app.keysRev; app.cfRev; app.hostsRev
    val keys = app.stores.keys.newest()
    val tokens = app.stores.cfIdentities.serviceTokens()

    var showOptions by remember { mutableStateOf(focus == HostFocus.PORT) }
    var showForwards by remember { mutableStateOf(false) }
    var showRoutes by remember { mutableStateOf(d.routes.size > 1 || focus == HostFocus.ROUTES) }
    var showCfAdvanced by remember { mutableStateOf(false) }
    val fAddress = remember { FocusRequester() }; val fUser = remember { FocusRequester() }; val fPort = remember { FocusRequester() }
    val fAuth = remember { FocusRequester() }; val fAccess = remember { FocusRequester() }; val fToken = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (focus == null) return@LaunchedEffect
        if (focus == HostFocus.PORT && d.routes[0].kind == RouteKind.CLOUDFLARE) showCfAdvanced = true
        if (focus == HostFocus.ACCESS_TOKEN) d.routes.firstOrNull { it.kind == RouteKind.CLOUDFLARE }?.tokenAuth = true
        delay(180)
        try {
            when (focus) {
                HostFocus.ADDRESS -> fAddress; HostFocus.USER -> fUser; HostFocus.PORT -> fPort; HostFocus.AUTH -> fAuth
                HostFocus.ACCESS_HOST -> fAccess; HostFocus.ACCESS_TOKEN -> fToken; HostFocus.ROUTES -> null
            }?.requestFocus()
        } catch (_: IllegalStateException) { }
    }

    // route 1 moved / removed in "More ways": the Address field follows the new first route
    val first = d.routes.firstOrNull()
    LaunchedEffect(first) { if (first != null && AddressParse.of(d.addressText).host != first.hostname) d.addressText = addressText(first.hostname) }

    /** Opens every collapsed section that now holds an error. */
    fun revealErrors() {
        val r1 = d.routes[0]
        if (d.keepAliveError != null || (r1.kind != RouteKind.CLOUDFLARE && r1.portError != null)) showOptions = true
        if (r1.kind == RouteKind.CLOUDFLARE && (r1.portError != null || r1.hostError != null)) showCfAdvanced = true
        if (d.forwardsError != null) showForwards = true
        if (d.routesError != null || r1.error != null || d.routes.drop(1).any { it.error != null || it.hostError != null || it.portError != null || it.accessError != null || it.tokenError != null }) showRoutes = true
    }

    fun closeAndWipe() { d.password = ""; d.routes.forEach { it.wipeToken() }; close() }

    fun save(connect: Boolean, choice: SharedSecretChoice = SharedSecretChoice.ASK) {
        if (saving || !validateDraft(app, d)) { if (!saving) { revealErrors(); app.toast(tr("editor.err.fix")) }; return }
        saving = true
        val draft = d.build()
        val pw: CharArray? = if (d.authKind == AuthKind.PASSWORD && d.password.isNotEmpty()) d.password.toCharArray() else null
        val newTokens: Map<Int, Pair<CharArray, CharArray>> = d.routes.withIndex()
            .filter { (_, r) -> r.kind == RouteKind.CLOUDFLARE && r.tokenAuth && r.tokenRef == NEW_TOKEN }
            .associate { (i, r) -> i to (r.clientId.trim().toCharArray() to r.clientSecret.trim().toCharArray()) }
        val stores = app.stores
        scope.launch {
            val result: Any = withContext(Dispatchers.IO) {
                try {
                    var routes = draft.routes
                    for ((i, tok) in newTokens) {
                        val opt = routes[i]
                        val cf = opt.route as Route.CloudflareAccess
                        val users = { c: CfIdentity -> stores.hosts.usingServiceToken(c.id).filter { it.id != draft.id }.map { it.displayName } }
                        val res = try {
                            stores.cfIdentities.saveServiceToken(draft.displayName, cf.accessHostname, tok.first.copyOf(), tok.second.copyOf(), keep = null, otherHosts = users, choice = choice)
                        } catch (_: CfIdentityStore.SecretRequired) {
                            return@withContext "secret:$i"
                        } catch (e: IllegalArgumentException) {
                            return@withContext "token:$i:" + (e.message ?: "")
                        }
                        when (res) {
                            is ServiceTokenSave.NeedsChoice -> return@withContext res
                            is ServiceTokenSave.Saved -> routes = routes.toMutableList().also { it[i] = opt.copy(route = cf.copy(auth = AccessAuth.ServiceToken(res.identity.id))) }
                        }
                    }
                    var finalAuth = draft.auth
                    val a = draft.auth
                    if (pw != null && a is HostAuth.Password) {
                        finalAuth = if (a.secretRef.isNotEmpty() && stores.vault.contains(a.secretRef)) { stores.vault.replace(a.secretRef, Vault.utf8(pw), zeroInput = true); a }
                        else HostAuth.Password(stores.vault.putChars(VaultKind.PASSWORD, pw, label = draft.displayName))
                    }
                    val oldPw = (orig?.auth as? HostAuth.Password)?.secretRef
                    if (oldPw != null && (finalAuth as? HostAuth.Password)?.secretRef != oldPw) stores.vault.delete(oldPw)
                    val toSave = HostSave.draft(orig, draft.copy(auth = finalAuth).withRoutes(routes))
                    val saved = stores.hosts.save(toSave)
                    if (orig != null && KnownHost.idFor(orig) != KnownHost.idFor(saved)) {
                        if (!HostSave.apply(stores.knownHosts, orig, saved)) app.updatePrefs { p -> p.copy(lastResults = p.lastResults - saved.id) }
                    }
                    saved
                } catch (e: Exception) {
                    "failed:" + e.javaClass.simpleName
                } finally {
                    Vault.zero(pw)
                    newTokens.values.forEach { Vault.zero(it.first); Vault.zero(it.second) }
                }
            }
            saving = false
            when (result) {
                is Host -> {
                    closeAndWipe()
                    app.toast(tr(if (orig == null) "editor.added" else "editor.saved", result.displayName))
                    if (connect) app.connect(result)
                }
                is ServiceTokenSave.NeedsChoice -> askSharedSecret(app, result.otherHosts) { c -> save(connect, c) }
                is String -> when {
                    result.startsWith("secret:") || result.startsWith("token:") -> {
                        val i = result.split(':')[1].toInt()
                        d.routes.getOrNull(i)?.tokenError = if (result.startsWith("secret:")) tr("editor.err.secret_needed") else tr("editor.err.token_chars")
                        app.toast(tr("editor.err.fix"))
                    }
                    else -> app.toast(tr("editor.err.save_failed"))
                }
            }
        }
    }

    DialogCard(
        title = if (orig == null) tr("editor.title.add") else tr("editor.title.edit", orig.displayName), width = 780.dp,
        buttons = {
            if (orig != null) QuietButton(tr("common.delete"), color = t.err) { deleteHost(app, orig) { closeAndWipe() } }
            Spacer(Modifier.weight(1f))
            QuietButton(tr("common.cancel"), color = t.muted) { closeAndWipe() }
            Box(Modifier.probe("editor-save")) { SecondaryButton(tr("editor.save"), enabled = !saving) { save(connect = false) } }
            PrimaryButton(if (saving) tr("editor.saving") else tr("editor.save_connect"), enabled = !saving) { save(connect = true) }
        },
    ) {
        val r1 = d.routes[0]
        // ---- Address (+ how to reach it)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            if (r1.kind == RouteKind.CLOUDFLARE) {
                Field(r1.accessHostname, { d.setAccessHost(it) }, tr("route.access_host"), Modifier.weight(1f), placeholder = "ssh.example.com",
                    error = r1.accessError, helper = tr("route.access_helper"), mono = true, inputModifier = Modifier.focusRequester(fAccess))
            } else {
                val parsed = AddressParse.of(d.addressText)
                val hint = listOfNotNull(parsed.user?.let { tr("editor.address.user", it) }, parsed.port?.let { tr("editor.address.port", it) })
                Field(d.addressText, { d.setAddress(it) }, tr("editor.address"), Modifier.weight(1f), placeholder = "server.example.com",
                    error = r1.hostError, helper = if (hint.isEmpty()) tr("editor.address_helper") else hint.joinToString(" · "), mono = true,
                    inputModifier = Modifier.focusRequester(fAddress))
            }
            // 14 dp = the 44 dp control centred on the field's 56 dp box (which starts 8 dp down, under its floating label)
            Column(Modifier.padding(top = 14.dp)) {
                Segmented(listOf(RouteKind.DIRECT to tr("route.kind.direct"), RouteKind.CLOUDFLARE to tr("route.kind.cf"), RouteKind.JUMP to tr("route.kind.jump")),
                    r1.kind, { r1.pickKind(it); if (it != RouteKind.CLOUDFLARE) d.addressText = addressText(r1.hostname) }, Modifier.probe("route-kind"))
            }
        }
        when (r1.kind) {
            RouteKind.CLOUDFLARE -> CfFields(r1, tokens, fToken, showCfAdvanced, { showCfAdvanced = !showCfAdvanced }, fPort, withAccessField = false)
            RouteKind.JUMP -> JumpFields(app, d, r1)
            RouteKind.DIRECT -> {}
        }
        r1.error?.takeIf { d.routes.size == 1 }?.let { Text(it, color = t.err, fontSize = 12.sp) }

        // ---- User + sign-in
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Field(d.username, { d.typeUser(it) }, tr("editor.user"), Modifier.weight(1f), placeholder = "ubuntu", error = d.userError, mono = true,
                inputModifier = Modifier.focusRequester(fUser))
            Column(Modifier.weight(1f).padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // full width, so it lines up with the key picker under it
                Segmented(listOf(AuthKind.KEY to tr("editor.auth.key"), AuthKind.PASSWORD to tr("editor.auth.password"), AuthKind.ASK to tr("editor.auth.ask_short")),
                    d.authKind, { d.authKind = it; d.authError = null }, Modifier.fillMaxWidth(), fill = true)
                when (d.authKind) {
                    AuthKind.KEY -> {
                        // the last row = the SSH agent (Windows OpenSSH agent / Pageant / SSH_AUTH_SOCK)
                        val agentId = com.lulabs.consolu.service.AgentAuth.KEY_ID
                        val names = keys.map { "${it.name} · ${it.type.sshName}" } + tr("ssh.agent.option")
                        val cur = if (d.keyId == agentId) keys.size else keys.indexOfFirst { it.id == d.keyId }
                        Dropdown(if (cur >= 0) names[cur] else tr("editor.auth.pick_key"), names, Modifier.fillMaxWidth(), focus = fAuth) {
                            d.keyId = if (it >= keys.size) agentId else keys[it].id; d.authError = null
                        }
                        if (keys.isEmpty() && d.keyId != agentId) MutedText(tr("editor.auth.no_keys"))
                        if (d.keyId == agentId) MutedText(tr("ssh.agent.desc"))
                    }
                    AuthKind.PASSWORD -> Field(d.password, { d.password = it; d.authError = null }, tr("editor.password"), secret = true,
                        helper = if (d.hasSavedPassword) tr("editor.password_keep") else tr("editor.password_helper"), inputModifier = Modifier.focusRequester(fAuth))
                    AuthKind.ASK -> MutedText(tr("editor.auth.ask_desc"))
                }
                d.authError?.let { Text(it, color = t.err, fontSize = 12.sp) }
            }
        }

        // ---- Name
        Field(d.name, { d.typeName(it) }, tr("editor.name"), placeholder = tr("editor.name_hint"), error = d.nameError,
            helper = if (!d.nameTouched) tr("editor.name_auto") else null)

        // ---- Connection options
        val optSummary = listOfNotNull(
            tr("editor.sum.port", r1.port.ifBlank { "22" }).takeIf { r1.kind != RouteKind.CLOUDFLARE },
            d.group.trim().ifEmpty { null },
            d.tags.split(',').count { it.isNotBlank() }.takeIf { it > 0 }?.let { trn("editor.sum.tags", it) },
            d.color?.let { tr("color." + it.key) },
        ).joinToString(" · ")
        Collapsible(tr("editor.sec.options"), optSummary, showOptions, { showOptions = !showOptions }) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (r1.kind != RouteKind.CLOUDFLARE) {
                    Field(r1.port, { d.typePort(it) }, tr("route.port"), Modifier.weight(0.6f),
                        error = r1.portError, number = true, mono = true, inputModifier = Modifier.focusRequester(fPort))
                }
                Field(d.group, { d.group = it }, tr("editor.group"), Modifier.weight(1f), placeholder = tr("editor.group_hint"))
                Field(d.tags, { d.tags = it }, tr("editor.tags"), Modifier.weight(1.2f), placeholder = tr("editor.tags_hint"))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Field(d.keepAlive, { d.keepAlive = it }, tr("editor.keepalive"), Modifier.weight(1f), placeholder = tr("editor.keepalive_default", app.stores.settings.get().keepAliveSecDefault),
                    error = d.keepAliveError, number = true)
                Column(Modifier.weight(1f)) {
                    Text(tr("editor.tmux"), color = t.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.size(4.dp))
                    Segmented(listOf<Pair<Boolean?, String>>(null to tr("editor.tmux.default"), true to tr("common.on"), false to tr("common.off")), d.tmux, { d.tmux = it })
                }
            }
            com.lulabs.consolu.desktop.session.TmuxSessionField(d.tmux, d.tmuxSession) { d.tmuxSession = it }
            // 1.4.0: Run on connect
            val tmuxOn = d.tmux ?: app.stores.settings.get().tmuxDefault
            Field(d.startup, { v -> d.startup = com.lulabs.consolu.core.model.joinStartupLines(v).take(500) }, tr("editor.startup"),
                placeholder = tr("editor.startup_hint"), mono = true,
                helper = tr(if (tmuxOn) "editor.startup_tmux" else "editor.startup_help"), inputModifier = Modifier.probe("editor-startup"))
            // 0.1.20: auto-reconnect after a drop (on by default)
            Column(Modifier.probe("editor-autoreconnect")) {
                CheckRow(tr("editor.auto_reconnect"), d.autoReconnect) { d.autoReconnect = it }
                Text(tr("editor.auto_reconnect_hint"), color = t.muted, fontSize = 12.sp)
            }
            HostColorPicker(d.color) { d.color = it }
            HostKeyBox(app, orig)
            Field(d.notes, { d.notes = it }, tr("editor.notes"), singleLine = false, minLines = 2)
        }

        // ---- Port forwards
        Collapsible(tr("editor.sec.forwards"), if (d.forwards.isEmpty()) tr("fwd.none_short") else trn("editor.sum.forwards", d.forwards.size), showForwards, { showForwards = !showForwards }) {
            if (d.forwards.isEmpty()) MutedText(tr("fwd.none"))
            for (f in d.forwards.toList()) ForwardRow(f) { d.forwards.remove(f) }
            d.forwardsError?.let { Text(it, color = t.err, fontSize = 12.sp) }
            if (d.forwards.size < ForwardSpec.MAX_PER_HOST) Row { SecondaryButton(tr("fwd.add"), icon = Icons.Outlined.Add) { d.forwards.add(ForwardDraft(null)) } }
        }

        // ---- More ways to reach this server (routes 2+)
        val extra = d.routes.size - 1
        Collapsible(tr("editor.sec.more_routes"), if (extra == 0) tr("route.more_none") else trn("route.more_count", extra), showRoutes, { showRoutes = !showRoutes }) {
            MutedText(tr("route.section_desc"))
            if (d.routes.size > 1) d.routes.forEachIndexed { i, r -> RouteCard(app, d, i, r, tokens) }
            d.routesError?.let { Text(it, color = t.err, fontSize = 12.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (d.routes.size < RouteOption.MAX_ROUTES) {
                    SecondaryButton(tr("route.add"), icon = Icons.Outlined.Add) {
                        val nr = RouteDraft(null)
                        nr.id = RouteRules.newRouteId(d.routes.map { it.option() })
                        nr.port = d.routes.first().port
                        d.routes.add(nr)
                    }
                } else MutedText(tr("route.max"))
            }
            if (d.routes.size > 1) {
                Text(tr("route.use"), color = t.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                val opts = listOf<Pair<String?, String>>(null to tr("route.auto")) + d.routes.mapIndexed { i, r -> r.id to "${i + 1} · ${routeName(r.option())}" }
                Dropdown(opts.firstOrNull { it.first == d.pinnedRouteId }?.second ?: tr("route.auto"), opts.map { it.second }) { idx -> d.pinnedRouteId = opts[idx].first }
                MutedText(if (d.pinnedRouteId == null) tr("route.auto_desc") else tr("route.pin_desc"))
            }
        }
    }
}

/** A titled section that folds away; the summary says what's inside while it's closed. */
@Composable
fun Collapsible(title: String, summary: String, open: Boolean, onToggle: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val t = LocalTokens.current
    Column(Modifier.fillMaxWidth().border(1.dp, t.line, RoundedCornerShape(8.dp))) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onToggle)
            .semantics(mergeDescendants = true) { role = androidx.compose.ui.semantics.Role.Button; stateDescription = tr(if (open) "ui.a11y.expanded" else "ui.a11y.collapsed") }
            .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(if (open) Icons.Outlined.ExpandMore else Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(18.dp), tint = t.muted)
            Spacer(Modifier.width(8.dp))
            Text(title, color = t.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Spacer(Modifier.width(12.dp))
            if (!open && summary.isNotBlank()) Text(summary, color = t.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        AnimatedVisibility(open, enter = expandVertically(tween(120)) + fadeIn(tween(120)), exit = shrinkVertically(tween(120)) + fadeOut(tween(120))) {
            Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        }
    }
}

/**
 * The Cloudflare Access fields: Access hostname first (with help), then how to sign in (browser or a service token),
 * then "Advanced" with the address behind Access (default localhost:22).
 */
@Composable
private fun CfFields(r: RouteDraft, tokens: List<CfIdentity>, fToken: FocusRequester?, advanced: Boolean, toggleAdvanced: () -> Unit,
                     fPort: FocusRequester?, withAccessField: Boolean) {
    val t = LocalTokens.current
    if (withAccessField) Field(r.accessHostname, { r.accessHostname = it; r.accessError = null }, tr("route.access_host"), placeholder = "ssh.example.com",
        error = r.accessError, helper = tr("route.access_helper"), mono = true)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Segmented(listOf(false to tr("route.cf.browser"), true to tr("route.cf.token")), r.tokenAuth, { r.tokenAuth = it; r.tokenError = null })
        if (r.tokenAuth) {
            val names = tokens.map { (it.label.ifBlank { it.accessHostname }) + (it.clientIdHint?.let { h -> " · $h" } ?: "") } + tr("route.cf.new_token")
            val cur = tokens.indexOfFirst { it.id == r.tokenRef }
            Dropdown(if (cur >= 0) names[cur] else tr("route.cf.new_token"), names, Modifier.weight(1f), focus = fToken) { idx ->
                r.tokenRef = tokens.getOrNull(idx)?.id ?: NEW_TOKEN; r.tokenError = null
            }
        }
    }
    if (r.tokenAuth) {
        val cur = tokens.indexOfFirst { it.id == r.tokenRef }
        if (r.tokenRef == NEW_TOKEN || cur < 0) {
            if (r.tokenRef != NEW_TOKEN) r.tokenRef = NEW_TOKEN
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Field(r.clientId, { r.clientId = it; r.tokenError = null }, tr("route.cf.client_id"), Modifier.weight(1f), mono = true)
                Field(r.clientSecret, { r.clientSecret = it; r.tokenError = null }, tr("route.cf.client_secret"), Modifier.weight(1f), secret = true)
            }
        }
        r.tokenError?.let { Text(it, color = t.err, fontSize = 12.sp) }
    } else MutedText(tr("route.cf.browser_desc"))
    val behind = "${r.hostname.ifBlank { "localhost" }}:${r.port.ifBlank { "22" }}"
    Row(Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = toggleAdvanced).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (advanced) Icons.Outlined.ExpandMore else Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(16.dp), tint = t.muted)
        Spacer(Modifier.width(4.dp))
        Text(tr("route.cf.advanced"), color = t.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        if (!advanced) { Spacer(Modifier.width(8.dp))
            // only the address in mono: the label stays in the UI font (zh-TW in a mono fallback reads wide and uneven)
            val full = tr("route.cf.behind_summary", behind); val at = full.lastIndexOf(behind)
            val text = androidx.compose.ui.text.buildAnnotatedString {
                append(full)
                if (at >= 0) addStyle(androidx.compose.ui.text.SpanStyle(fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono), at, at + behind.length)
            }
            Text(text, color = t.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
    if (advanced || r.hostError != null || r.portError != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field(r.hostname, { r.hostname = it; r.hostError = null }, tr("route.host_info"), Modifier.weight(2.2f), placeholder = "localhost", error = r.hostError, mono = true,
                helper = tr("route.host_info_helper"))
            Field(r.port, { r.port = it.filter { c -> c.isDigit() }.take(5); r.portError = null }, tr("route.port"), Modifier.weight(0.8f), error = r.portError, number = true, mono = true,
                inputModifier = if (fPort != null) Modifier.focusRequester(fPort) else Modifier)
        }
    }
}

/**
 * 0.1.21: the Jump segment. The chain as an ordered list (hop 1 at the top, this host last) with move up / down / remove
 * on every row; add a saved host from the menu or type `user@host:port`. A saved hop that uses jump hosts itself shows
 * what it brings along; the path line under the list is the chain as dialled, and a loop is named there before Save.
 */
@Composable
private fun JumpFields(app: AppState, d: HostDraft, r: RouteDraft) {
    val t = LocalTokens.current
    val lookup: (String) -> Host? = { id -> app.stores.hosts.get(id) }
    val selfId = d.orig?.id
    Text(tr("route.jump.title"), color = t.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    if (r.hops.isEmpty()) MutedText(tr("route.jump.empty"))
    val names = ArrayList<String>()
    Column(Modifier.fillMaxWidth().probe("jump-hops"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        r.hops.toList().forEachIndexed { i, entry ->
            val inline = com.lulabs.consolu.core.model.JumpHops.isInline(entry)
            val saved = if (inline) null else lookup(entry)
            val name = when {
                inline -> com.lulabs.consolu.core.model.JumpHops.label(entry)
                saved != null -> saved.displayName
                else -> tr("route.jump.missing")
            }
            names += name
            val sub = when {
                inline -> tr("route.jump.typed")
                saved == null -> null
                saved.route is Route.Jump -> tr("route.jump.nested",
                    com.lulabs.consolu.core.model.JumpHops.hopsOrEmpty(saved, lookup).joinToString(" → ") { it.host.displayName }.ifEmpty { "…" })
                else -> saved.address.takeIf { it != name }
            }
            Row(
                Modifier.fillMaxWidth().background(t.surface2, RoundedCornerShape(8.dp)).border(1.dp, if (saved == null && !inline) t.err else t.line, RoundedCornerShape(8.dp))
                    .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp).probe("jump-hop:$i"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(22.dp).background(t.accentSoft, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", color = t.accentText, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                    Text(name, color = if (saved == null && !inline) t.err else t.text, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontFamily = if (inline) com.lulabs.consolu.desktop.ui.theme.UiFonts.mono else null)
                    sub?.let { Text(it, color = t.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                Box(Modifier.probe("jump-hop-up:$i")) {
                    IconButton(onClick = { r.moveHop(i, i - 1) }, enabled = i > 0) { Icon(Icons.Outlined.ArrowUpward, tr("route.jump.up"), Modifier.size(18.dp), tint = if (i > 0) t.muted else t.faint) }
                }
                Box(Modifier.probe("jump-hop-down:$i")) {
                    IconButton(onClick = { r.moveHop(i, i + 1) }, enabled = i < r.hops.size - 1) { Icon(Icons.Outlined.ArrowDownward, tr("route.jump.down"), Modifier.size(18.dp), tint = if (i < r.hops.size - 1) t.muted else t.faint) }
                }
                Box(Modifier.probe("jump-hop-remove:$i")) {
                    IconButton(onClick = { r.hops.removeAt(i); r.error = null; r.hopError = null }) { Icon(Icons.Outlined.Close, tr("route.jump.remove"), Modifier.size(18.dp), tint = t.muted) }
                }
            }
        }
    }
    if (UiProbe.enabled) UiProbe.texts["jump-hops"] = names.joinToString(" | ")
    // add: a saved host from the menu, or a typed address
    val candidates = app.stores.hosts.sorted().filter { it.id != selfId && it.id !in r.hops }
    val full = r.hops.size >= Route.Jump.MAX_HOPS
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.weight(1f).padding(top = 8.dp).probe("jump-add-saved")) {
            if (candidates.isEmpty() || full) Text(tr(if (full) "route.jump.max" else "route.jump.add_saved_none", Route.Jump.MAX_HOPS), color = t.muted, fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().border(1.dp, t.line, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp))
            else Dropdown(tr("route.jump.add_saved"), candidates.map { c -> c.displayName + (if (c.route is Route.Jump) " · " + tr("route.lbl.jump") else "") }, probePrefix = "jump-add-saved-item") { idx ->
                candidates.getOrNull(idx)?.let { r.addHop(it.id) }
            }
        }
        Field(r.hopText, { r.hopText = it; r.hopError = null }, tr("route.jump.add_typed"), Modifier.weight(1f), placeholder = "user@host:port", mono = true,
            error = r.hopError, enabled = !full,
            inputModifier = Modifier.probe("jump-add-text").onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { r.addTypedHop(); true } else false
            })
        Box(Modifier.padding(top = 8.dp).probe("jump-add-btn")) {
            SecondaryButton(tr("route.jump.add"), enabled = !full && r.hopText.isNotBlank(), icon = Icons.Outlined.Add) { r.addTypedHop() }
        }
    }
    if (r.hops.isNotEmpty()) {
        // the chain as dialled (nested hops flattened); a loop / too long chain is named here before Save
        val probeHost = Host(id = selfId ?: "editor-new-host", name = d.name, hostname = r.hostname.ifBlank { "…" }, username = d.username, route = Route.Jump(r.hops.toList()))
        when (val f = com.lulabs.consolu.core.model.JumpHops.flatten(probeHost, lookup)) {
            is com.lulabs.consolu.core.model.JumpHops.Result.Ok -> {
                val path = (f.hops.map { it.host.displayName } + d.name.ifBlank { r.hostname.ifBlank { tr("route.jump.this_host") } }).joinToString(" → ")
                if (UiProbe.enabled) UiProbe.texts["jump-chain"] = path
                MutedText(tr("route.jump.chain", path), Modifier.probe("jump-chain"))
            }
            is com.lulabs.consolu.core.model.JumpHops.Result.Err -> {
                val m = when (f.problem) {
                    com.lulabs.consolu.core.model.JumpHops.Problem.LOOP -> tr("route.jump.loop", f.name)
                    com.lulabs.consolu.core.model.JumpHops.Problem.TOO_MANY -> tr("route.jump.too_long", f.detail, Route.Jump.MAX_HOPS)
                    com.lulabs.consolu.core.model.JumpHops.Problem.DUPLICATE -> tr("route.jump.twice", f.name)
                    else -> null
                }
                if (UiProbe.enabled) UiProbe.texts["jump-chain"] = "ERR " + f.problem.name
                if (m != null) { ProbeShown("jump-chain-err"); Text(m, color = t.err, fontSize = 12.sp, modifier = Modifier.probe("jump-chain-err")) }
            }
        }
    }
}

@Composable
private fun HostKeyBox(app: AppState, orig: Host?) {
    val t = LocalTokens.current
    app.knownRev
    Column(Modifier.fillMaxWidth().background(t.surface2, RoundedCornerShape(12.dp)).padding(14.dp)) {
        Text(tr("editor.hostkey"), color = t.text, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
        Spacer(Modifier.size(4.dp))
        if (orig == null) { MutedText(tr("editor.hostkey.new")); return@Column }
        val kh = app.stores.knownHosts
        val pending = kh.pending(orig.id) != null
        val id = KnownHost.decidingId(orig, { kh.get(it) != null }, pending)
        val entry = id?.let { kh.get(it) }
        when {
            pending -> MutedText(tr("editor.hostkey.pending"))
            entry == null -> MutedText(tr("editor.hostkey.none"))
            else -> {
                MutedText(tr("editor.hostkey.trusted", entry.keyType))
                Text(entry.fingerprint, color = t.text, fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono, fontSize = 12.5.sp)
                Spacer(Modifier.size(6.dp))
                MutedText(tr("editor.hostkey.policy"))
                Row { QuietButton(tr("editor.hostkey.forget"), color = t.err) { confirmForget(app, entry.id, orig.displayName) } }
            }
        }
    }
}

fun confirmForget(app: AppState, id: String, name: String) {
    app.push { close ->
        DialogCard(tr("known.forget.title"), width = 460.dp, buttons = {
            QuietButton(tr("common.cancel"), color = LocalTokens.current.muted) { close() }
            com.lulabs.consolu.desktop.ui.common.DangerButton(tr("known.forget")) { app.stores.knownHosts.forget(id); close(); app.toast(tr("known.forgotten", name)) }
        }) { MutedText(tr("known.forget.body", name)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RouteCard(app: AppState, d: HostDraft, i: Int, r: RouteDraft, tokens: List<CfIdentity>) {
    val t = LocalTokens.current
    val opt = r.option()
    Column(Modifier.fillMaxWidth().background(t.surface2, RoundedCornerShape(14.dp)).border(1.dp, if (r.error != null) t.err else t.line, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val (fg, bg) = routeColors(opt, t)
            Box(Modifier.background(bg, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp)) { Text("${i + 1}", color = fg, fontWeight = FontWeight.Bold, fontSize = 12.sp) }
            Spacer(Modifier.width(10.dp))
            Text(tr("route.title", i + 1, routeName(opt)), color = t.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (d.routes.size > 1) {
                IconButton(onClick = { if (i > 0) { d.routes.removeAt(i); d.routes.add(i - 1, r) } }, enabled = i > 0) { Icon(Icons.Outlined.ArrowUpward, tr("route.up"), tint = t.muted) }
                IconButton(onClick = { if (i < d.routes.size - 1) { d.routes.removeAt(i); d.routes.add(i + 1, r) } }, enabled = i < d.routes.size - 1) { Icon(Icons.Outlined.ArrowDownward, tr("route.down"), tint = t.muted) }
                IconButton(onClick = { if (d.pinnedRouteId == r.id) d.pinnedRouteId = null; d.routes.removeAt(i) }) { Icon(Icons.Outlined.Close, tr("route.remove"), tint = t.muted) }
            }
        }
        if (i > 0) {
            var adv by remember(r) { mutableStateOf(false) }
            Segmented(listOf(RouteKind.DIRECT to tr("route.kind.direct"), RouteKind.CLOUDFLARE to tr("route.kind.cf"), RouteKind.JUMP to tr("route.kind.jump")), r.kind, { r.pickKind(it) })
            when (r.kind) {
                RouteKind.CLOUDFLARE -> CfFields(r, tokens, null, adv, { adv = !adv }, null, withAccessField = true)
                else -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Field(r.hostname, { r.hostname = it; r.hostError = null }, tr("route.host"), Modifier.weight(2.2f), placeholder = "server.example.com", error = r.hostError, mono = true)
                        Field(r.port, { r.port = it.filter { c -> c.isDigit() }.take(5); r.portError = null }, tr("route.port"), Modifier.weight(0.8f), error = r.portError, number = true, mono = true)
                    }
                    if (r.kind == RouteKind.JUMP) JumpFields(app, d, r)
                }
            }
        } else MutedText(tr("route.first_desc"))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Field(r.label, { r.label = it }, tr("route.label"), Modifier.weight(1f), placeholder = routeKindName(opt))
            Column(Modifier.weight(1f)) {
                val auto = tr("route.cond.auto", condName(RouteRules.defaultCondition(opt.copy(condition = null)), opt))
                val choices = listOf<Pair<RouteCondition?, String>>(null to auto, RouteCondition.ALWAYS to tr("route.cond.always"),
                    RouteCondition.ON_WIFI_OR_ETHERNET to tr("route.cond.wifi"), RouteCondition.ON_VPN to tr("route.cond.vpn"), RouteCondition.ON_SUBNET to tr("route.cond.subnet")) +
                    (if (r.condition == RouteCondition.ON_WIFI_SSID) listOf(RouteCondition.ON_WIFI_SSID to tr("route.cond.ssid", r.ssids.joinToString(", "))) else emptyList())
                Text(tr("route.cond"), color = t.muted, fontSize = 12.sp)
                Dropdown(choices.firstOrNull { it.first == r.condition }?.second ?: auto, choices.map { it.second }) { r.condition = choices[it].first }
            }
        }
        if (r.condition == RouteCondition.ON_SUBNET) Field(r.subnet, { r.subnet = it }, tr("route.cond.subnet_field"), helper = tr("route.cond.subnet_helper"), mono = true, placeholder = "192.168.1.0/24")
        r.error?.let { Text(it, color = t.err, fontSize = 12.sp) }
    }
}

private fun condName(c: RouteCondition, opt: RouteOption): String = when (c) {
    RouteCondition.ALWAYS -> tr("route.cond.always")
    RouteCondition.ON_WIFI_OR_ETHERNET -> tr("route.cond.wifi")
    RouteCondition.ON_VPN -> tr("route.cond.vpn")
    RouteCondition.ON_SUBNET -> tr("route.cond.subnet_short", opt.subnet)
    RouteCondition.ON_WIFI_SSID -> tr("route.cond.ssid", opt.ssids.joinToString(", "))
}

@Composable
private fun ForwardRow(f: ForwardDraft, onRemove: () -> Unit) {
    val t = LocalTokens.current
    Column(Modifier.fillMaxWidth().background(t.surface2, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Segmented(listOf(ForwardKind.LOCAL to tr("fwd.local"), ForwardKind.DYNAMIC to tr("fwd.dynamic")), f.kind, { f.kind = it }, Modifier.weight(1f, fill = false))
            Spacer(Modifier.weight(1f))
            Text(tr("fwd.auto"), color = t.muted, fontSize = 12.5.sp)
            Spacer(Modifier.width(6.dp))
            Switch(f.autoStart, { f.autoStart = it }, colors = SwitchDefaults.colors(checkedTrackColor = t.accent, checkedThumbColor = t.onAccent, uncheckedThumbColor = t.muted, uncheckedBorderColor = t.muted))
            IconButton(onClick = onRemove) { Icon(Icons.Outlined.Close, tr("fwd.remove"), tint = t.muted) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Field(f.bindPort, { f.bindPort = it.filter { c -> c.isDigit() }.take(5) }, tr("fwd.bind"), Modifier.weight(1f), number = true, mono = true, placeholder = "8080")
            if (f.kind == ForwardKind.LOCAL) {
                Field(f.destHost, { f.destHost = it }, tr("fwd.dest_host"), Modifier.weight(1.6f), mono = true)
                Field(f.destPort, { f.destPort = it.filter { c -> c.isDigit() }.take(5) }, tr("fwd.dest_port"), Modifier.weight(1f), number = true, mono = true, placeholder = "80")
            }
            Field(f.label, { f.label = it }, tr("fwd.label"), Modifier.weight(1.4f))
        }
    }
}

/** A compact dropdown selector. */
@Composable
fun Dropdown(current: String, options: List<String>, modifier: Modifier = Modifier, focus: FocusRequester? = null, probePrefix: String? = null, onPick: (Int) -> Unit) {
    val t = LocalTokens.current
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            // one Tab stop: the clickable row itself takes focus (error-card fixes focus it through [focus])
            Modifier.fillMaxWidth().background(t.surface, RoundedCornerShape(10.dp)).border(1.dp, t.line, RoundedCornerShape(10.dp))
                .let { m -> if (focus != null) m.focusRequester(focus) else m }.clickable { open = true }
                .semantics { role = androidx.compose.ui.semantics.Role.DropdownList; contentDescription = current; stateDescription = tr(if (open) "ui.a11y.expanded" else "ui.a11y.collapsed") }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(current, color = t.text, fontSize = 13.5.sp, modifier = Modifier.weight(1f), maxLines = 1)
            Icon(Icons.Outlined.ExpandMore, null, tint = t.muted, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            options.forEachIndexed { i, o ->
                DropdownMenuItem(text = { Text(o) }, onClick = { open = false; onPick(i) }, modifier = if (probePrefix != null) Modifier.probe("$probePrefix:$i") else Modifier)
            }
        }
    }
}

/** SHOULD-D1 parity: a typed secret differs from the one saved for a Client ID other hosts share. */
fun askSharedSecret(app: AppState, others: List<String>, onPick: (SharedSecretChoice) -> Unit) {
    app.push { close ->
        DialogCard(tr("token.shared.title"), width = 500.dp, buttons = {
            QuietButton(tr("common.cancel"), color = LocalTokens.current.muted) { close() }
            SecondaryButton(tr("token.shared.separate")) { close(); onPick(SharedSecretChoice.SEPARATE) }
            PrimaryButton(tr("token.shared.update", others.size)) { close(); onPick(SharedSecretChoice.UPDATE_ALL) }
        }) { MutedText(tr("token.shared.body", others.joinToString(", "))) }
    }
}

@Composable
fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val t = LocalTokens.current
    // one Tab stop, announced as a checkbox with its label and state (the bare Checkbox was a second, unlabelled stop)
    Row(Modifier.toggleable(value = checked, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = onChange).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Checkbox(checked, null, colors = CheckboxDefaults.colors(checkedColor = t.accent, checkmarkColor = t.onAccent))
        }
        Text(text, color = t.text, fontSize = 13.5.sp)
    }
}

/**
 * 0.1.20: "Colour": none + eight swatches in one row. Click or Space / Enter picks; the picked one carries a check and a
 * ring. Each swatch says its name to screen readers and on hover.
 */
@Composable
internal fun HostColorPicker(current: com.lulabs.consolu.core.model.HostColor?, onPick: (com.lulabs.consolu.core.model.HostColor?) -> Unit) {
    val t = LocalTokens.current
    Column {
        Text(tr("editor.color"), color = t.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.size(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val shown = com.lulabs.consolu.desktop.ui.theme.HOST_SWATCHES.let { if (current != null && current !in it) it + current else it }
            Swatch(null, current == null, tr("color.none")) { onPick(null) }
            for (c in shown) Swatch(c, current == c, tr("color." + c.key)) { onPick(c) }
        }
    }
}

@Composable
private fun Swatch(c: com.lulabs.consolu.core.model.HostColor?, selected: Boolean, name: String, onClick: () -> Unit) {
    val t = LocalTokens.current
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val fill = com.lulabs.consolu.desktop.ui.theme.hostTint(c, t.dark)
    com.lulabs.consolu.desktop.ui.common.Tip(name) {
        Box(Modifier.size(28.dp).probe("host-color:" + (c?.key ?: "none"))
            .focusRing(src, 14.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .border(if (selected) 2.dp else 1.dp, if (selected) t.text else t.line, androidx.compose.foundation.shape.CircleShape)
            .padding(if (selected) 4.dp else 3.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(fill ?: t.surface2)
            .clickable(interactionSource = src, indication = null, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name; this.selected = selected },
            contentAlignment = Alignment.Center) {
            when {
                fill == null -> Icon(androidx.compose.material.icons.Icons.Outlined.Block, null, Modifier.size(14.dp), tint = t.muted)
                selected -> Icon(androidx.compose.material.icons.Icons.Outlined.Check, null, Modifier.size(14.dp),
                    tint = if (fill.luminance() > 0.4f) Color(0xFF111111) else Color.White)
            }
        }
    }
}
