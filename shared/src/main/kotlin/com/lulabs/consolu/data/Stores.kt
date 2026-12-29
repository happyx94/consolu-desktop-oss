package com.lulabs.consolu.data

import com.lulabs.consolu.core.model.CfIdentity
import com.lulabs.consolu.core.model.CfIdentityKind
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.HostKeyCheck
import com.lulabs.consolu.core.model.KeyEntry
import com.lulabs.consolu.core.model.KnownHost
import com.lulabs.consolu.core.model.Json
import com.lulabs.consolu.core.model.JsonObj
import com.lulabs.consolu.core.model.PendingReplace
import com.lulabs.consolu.core.model.ModelJson
import com.lulabs.consolu.core.model.QuickConnect
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.AccessAuth
import com.lulabs.consolu.core.model.Settings
import java.io.File
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/** Saved hosts (`hosts.json`). */
class HostStore(file: File, notifier: Notifier, private val clock: () -> Long = System::currentTimeMillis) :
    JsonListStore<Host>(file, notifier, ModelJson::encodeHosts, ModelJson::decodeHosts, { it.id }) {

    /** Pinned first, then most recently connected, then name. */
    fun sorted(): List<Host> = all().sortedWith(
        compareByDescending<Host> { it.pinned }.thenByDescending { it.lastConnectedAt ?: 0L }.thenBy { it.displayName.lowercase() }
    )

    /** Saves [host] (stamps updatedAt, and createdAt for new ones). Returns the stored copy. */
    fun save(host: Host): Host {
        val now = clock()
        val stored = host.copy(createdAt = if (host.createdAt == 0L) now else host.createdAt, updatedAt = now)
        upsert(stored)
        return stored
    }

    fun markConnected(id: String) {
        val now = clock()
        mutate { list ->
            val i = list.indexOfFirst { it.id == id }
            if (i < 0) false else { list[i] = list[i].copy(lastConnectedAt = now); true }
        }
    }

    fun setPinned(id: String, pinned: Boolean) {
        mutate { list ->
            val i = list.indexOfFirst { it.id == id }
            if (i < 0 || list[i].pinned == pinned) false else { list[i] = list[i].copy(pinned = pinned, updatedAt = clock()); true }
        }
    }

    /** Distinct group names in use (sorted). */
    fun groups(): List<String> = all().mapNotNull { it.group }.distinct().sortedBy { it.lowercase() }

    /** 0.4: distinct tags in use, sorted case-insensitively (first spelling seen wins for case variants). */
    fun tags(): List<String> {
        val byLower = LinkedHashMap<String, String>()
        for (h in all()) for (t in h.tags) { val k = t.trim(); if (k.isNotEmpty()) byLower.putIfAbsent(k.lowercase(), k) }
        return byLower.values.sortedBy { it.lowercase() }
    }

    /**
     * 0.4: renames group [old] (exact match) to [new] on every host in it; [new] null/blank = remove the group from
     * them (the hosts stay). One file write. Returns how many hosts changed.
     */
    fun renameGroup(old: String, new: String?): Int {
        val target = new?.trim()?.ifEmpty { null }
        var n = 0
        val now = clock()
        mutate { list ->
            for (i in list.indices) {
                val h = list[i]
                if (h.group == old && h.group != target) { list[i] = h.copy(group = target, updatedAt = now); n++ }
            }
            n > 0
        }
        return n
    }

    /** 0.4: hosts whose Jump route goes through [hostId] (the delete-host guard warns about them). */
    fun usingAsHop(hostId: String): List<Host> = all().filter { hostId in it.hopIds() } // 1.3.0: any route

    /**
     * 1.0.0: hosts that reach [hostId] only through another jump host's own chain (B jumps through [hostId], T jumps
     * through B, ...), nearest first; never [hostId] itself or a host already in [usingAsHop]. Any route, like it.
     */
    fun reachingThroughHop(hostId: String): List<Host> {
        val all = all()
        val direct = all.filter { hostId in it.hopIds() }.map { it.id }
        val seen = HashSet<String>(direct).apply { add(hostId) }
        val queue = ArrayDeque(direct)
        val out = ArrayList<Host>()
        while (queue.isNotEmpty()) {
            val via = queue.removeFirst()
            for (h in all) if (h.id !in seen && via in h.hopIds()) { seen += h.id; out += h; queue += h.id }
        }
        return out
    }

    /** 0.4: saves several hosts with one file write (config import, backup restore). Stamps like [save]. */
    fun saveAll(hosts: List<Host>): List<Host> {
        if (hosts.isEmpty()) return emptyList()
        val now = clock()
        val stored = hosts.map { it.copy(createdAt = if (it.createdAt == 0L) now else it.createdAt, updatedAt = now) }
        upsertAll(stored)
        return stored
    }

    /** 0.4: removes several hosts with one write (Undo of an import). Returns how many were removed. */
    fun removeAll(ids: Collection<String>): Int {
        if (ids.isEmpty()) return 0
        val set = ids.toHashSet()
        var n = 0
        mutate { list -> val before = list.size; list.removeAll { it.id in set }; n = before - list.size; n > 0 }
        return n
    }

    /** Hosts that use key [keyId] (for "this key is used by N hosts" before deleting a key). */
    fun usingKey(keyId: String): List<Host> = all().filter { (it.auth as? HostAuth.Key)?.keyId == keyId }

    /** Hosts that use the Cloudflare identity [cfId] as their service token. */
    fun usingServiceToken(cfId: String): List<Host> = all().filter { cfId in it.serviceTokenRefs() } // 1.3.0: any route

    /** A saved host with the same user/host/port (Direct) — quick-connect reuses it instead of adding a duplicate. */
    fun findSame(username: String?, hostname: String, port: Int): Host? {
        val h = QuickConnect.toAsciiHost(hostname) ?: hostname.lowercase()
        return all().firstOrNull {
            it.route is Route.Direct && it.port == port && (QuickConnect.toAsciiHost(it.hostname) ?: it.hostname.lowercase()) == h &&
                (username == null || it.username == username)
        }
    }
}

/** SSH key metadata (`keys.json`); the private keys are Vault items ([KeyEntry.vaultRef]). */
class SshKeyStore(file: File, notifier: Notifier, private val vault: Vault) :
    JsonListStore<KeyEntry>(file, notifier, ModelJson::encodeKeys, ModelJson::decodeKeys, { it.id }) {

    fun newest(): List<KeyEntry> = all().sortedByDescending { it.createdAt }

    /**
     * Stores a generated / imported key: private key → Vault (PRIVATE_KEY), metadata → keys.json. Wipes
     * [material]'s private bytes. A key with the same fingerprint is not added twice (the existing entry is returned).
     */
    fun add(material: com.lulabs.consolu.core.keys.KeyMaterial, name: String, origin: String, hadPassphrase: Boolean, nowMs: Long = System.currentTimeMillis()): KeyEntry {
        try {
            byFingerprint(material.fingerprint)?.let { return it }
            val ref = vault.put(VaultKind.PRIVATE_KEY, material.privateOpenSsh, label = name)
            val e = KeyEntry(
                id = newId(), name = name.ifBlank { material.type.sshName }, type = material.type, bits = material.bits,
                publicKeyOpenSsh = material.publicLine, fingerprint = material.fingerprint, createdAt = nowMs,
                hasPassphrase = hadPassphrase, vaultRef = ref, origin = origin,
            )
            try {
                upsert(e)
            } catch (ex: Exception) {
                vault.delete(ref)
                throw ex
            }
            return e
        } finally {
            material.wipe()
        }
    }

    fun rename(id: String, name: String) {
        val e = get(id) ?: return
        if (name.isNotBlank() && name != e.name) upsert(e.copy(name = name.trim()))
    }

    fun byFingerprint(fp: String): KeyEntry? = all().firstOrNull { it.fingerprint == fp }

    /** Removes the entry AND its private key from the Vault. */
    fun delete(id: String): Boolean {
        val e = get(id) ?: return false
        val removed = remove(id)
        vault.delete(e.vaultRef)
        return removed
    }
}

/** Trusted server host keys (`known_hosts.json`), TOFU. */
class KnownHostsStore(file: File, notifier: Notifier, private val clock: () -> Long = System::currentTimeMillis) :
    JsonListStore<KnownHost>(file, notifier, ModelJson::encodeKnownHosts, ModelJson::decodeKnownHosts, { it.id }) {

    companion object {
        /** `SHA256:` + unpadded base64 of sha256(blob) — identical to `ssh-keygen -l`. */
        fun fingerprintOf(publicKeyBlob: ByteArray): String {
            val d = java.security.MessageDigest.getInstance("SHA-256").digest(publicKeyBlob)
            return "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(d)
        }
    }

    /**
     * Compares the presented key with the stored one for [knownHostId] ([KnownHost.idFor]). Key type families are
     * compared by blob, so an RSA key negotiated as rsa-sha2-512 matches the same stored ssh-rsa key.
     */
    fun check(knownHostId: String, keyType: String, publicKeyBlob: ByteArray): HostKeyCheck {
        val known = get(knownHostId) ?: return HostKeyCheck.New
        val b64 = Base64.getEncoder().encodeToString(publicKeyBlob)
        return if (known.publicKeyBase64 == b64) HostKeyCheck.Match(known)
        else HostKeyCheck.Changed(known, fingerprintOf(publicKeyBlob), keyType)
    }

    /** User accepted the key on the TOFU sheet (or replaced a changed key from the Vault screen). */
    fun trust(knownHostId: String, keyType: String, publicKeyBlob: ByteArray, label: String, hostId: String? = null,
              forHost: Host? = null): KnownHost {
        val now = clock()
        val prev = get(knownHostId)
        val b64 = Base64.getEncoder().encodeToString(publicKeyBlob)
        val k = KnownHost(
            id = knownHostId, keyType = keyType, fingerprint = fingerprintOf(publicKeyBlob), publicKeyBase64 = b64,
            firstSeen = if (prev != null && prev.publicKeyBase64 == b64) prev.firstSeen else now, lastSeen = now, label = label,
        )
        upsert(k)
        // 1.3.2 (C85-B): a key trusted for the host ends its pending Replace ([hostId] = whose trust this is; without it,
        // the records checked under exactly this id). C85-C: only when the record applies to this id (see [endPending]);
        // [forHost] = the host as Test route checked it (an unsaved draft), else the saved host decides.
        endPending(hostId, knownHostId, k.fingerprint, forHost)
        return k
    }

    /** After a Match: refresh lastSeen (cheap; skipped when seen within the last hour to avoid a write per connect). */
    fun touch(knownHostId: String) {
        val now = clock()
        mutate { list ->
            val i = list.indexOfFirst { it.id == knownHostId }
            if (i < 0 || now - list[i].lastSeen < 3_600_000L) false else { list[i] = list[i].copy(lastSeen = now); true }
        }
    }

    fun forget(knownHostId: String): Boolean = remove(knownHostId)

    /**
     * 1.3.2 (C85-B, rev-vc95 NIT-4): every saved host, for the rules that must know whether another host uses an id when
     * the caller doesn't pass them (AppStores wires it to HostStore.all; unset = none known = the fail-safe rule).
     */
    @Volatile var savedHosts: () -> List<Host> = { emptyList() }

    /** 1.3.0 C83-C (rev-vc94 N5): a deleted host's own entry ("host:<id>"); shared address entries stay. */
    fun forgetHost(hostId: String): Boolean {
        removePending(hostId) // 1.3.2 (C85-B): a deleted host's pending Replace goes with it
        return remove(KnownHost.multiRouteId(hostId))
    }

    /**
     * 1.3.0 (C83-C, rev-vc94 MUST-1/MUST-2): the one host-key verdict the connect path and the editor's Test route share.
     * [host] = the saved host (connect) or the draft as it will be saved (Test: [orig] = the saved host before the edit,
     * so a 1 → 2+ edit is judged with the key the save carries over, wherever the old route sits now). [id] = where the
     * key is checked (idFor([host]); a jump hop's own id = that id only). Returns the verdict and the id that decided
     * (null = New). A different key under ANY id that decides = Changed (the hard mismatch, no Trust).
     * 1.3.2 (C85-B): a pending Replace of [host] decides first ([pendingCheck]); [others] = every saved host (Test route
     * of a 2+ → 1 draft, NIT-4), empty = the fail-safe rule.
     */
    fun checkHost(host: Host, id: String, keyType: String, publicKeyBlob: ByteArray, orig: Host? = null,
                  others: List<Host>? = null): Pair<HostKeyCheck, String?> {
        val b64 = Base64.getEncoder().encodeToString(publicKeyBlob)
        val fp = fingerprintOf(publicKeyBlob)
        KnownHost.pendingVerdict(pending(host.id), host, id, keyType, fp)?.let { return it to (if (it is HostKeyCheck.New) null else id) }
        val look: (String) -> KnownHost? = { k -> get(k) }
        val lookup = if (orig != null) KnownHost.lookupAfterSave(look, orig, host, others ?: savedHosts()) else look
        return KnownHost.verdictFor(lookup, host, id, keyType, b64, fp)
    }

    /**
     * 1.3.2 (C85-B): the verdict a pending Replace of [host] gives for a key presented under [id] (null = none pending /
     * it doesn't apply). SessionRegistry asks this BEFORE its direct check, so the connect path, the key check and Test
     * route all agree.
     */
    fun pendingCheck(host: Host, id: String, keyType: String, publicKeyBlob: ByteArray): HostKeyCheck? =
        KnownHost.pendingVerdict(pending(host.id), host, id, keyType, fingerprintOf(publicKeyBlob))

    /** 1.3.2 (C85-B): the entry [host] trusted before a pending Replace (the changed-key screen's "old key" box), else null. */
    fun pendingOld(host: Host, id: String): KnownHost? = pending(host.id)?.takeIf { KnownHost.pendingApplies(it, host, id) }?.old

    /**
     * 1.3.1 (C84-D, rev-vc95b NIT-1): the user declined the New prompt for [id] (their own Cancel).
     * 1.3.2 (C85-B, rev-vc95c NIT-1): the Replace stays in effect — the record is kept with nothing approved, so the old
     * key AND the declined key are Changed until the user replaces again (never restored, never silently accepted).
     * [hostId] = the host whose prompt it was (null = the records checked under exactly [id]).
     */
    fun dropApprovedReplace(id: String, hostId: String? = null) {
        mutatePending { m ->
            var changed = false
            for ((k, p) in m.entries.toList()) {
                val mine = if (hostId != null) k == hostId else p.keyId == id
                if (mine && p.approved != null) { m[k] = p.copy(approved = null); changed = true }
            }
            changed
        }
    }

    /** 1.3.2 (C85-B): [hostId]'s pending Replace (persisted; see [PendingReplace]). */
    fun pending(hostId: String): PendingReplace? = synchronized(pendingLock) { loadPending()[hostId] }

    /** 1.3.2 (C85-B): Erase all: no pending Replace survives the known hosts. */
    fun clearPending() { mutatePending { m -> val c = m.isNotEmpty(); m.clear(); c } }

    private fun removePending(hostId: String) { mutatePending { m -> m.remove(hostId) != null } }

    /**
     * 1.3.2 (C85-C, rev-vc96 SHOULD-2 / NIT-5): which pending records a trust of [fingerprint] under [knownHostId] ends.
     * [hostId] given: that host's record, only when it applies to [knownHostId] for the SAVED host and for [forHost] (Test
     * route's draft) — a Trust on an unsaved, readdressed draft no longer ends the saved host's Replace. No saved host and
     * no draft known: that host's record (1.3.2 C85-B behaviour). [hostId] null (a jump hop's / carried trust): only the
     * records checked under exactly [knownHostId] whose approved key is the one trusted (another host's trust of the old
     * key under a shared id no longer ends the Replace).
     */
    private fun endPending(hostId: String?, knownHostId: String, fingerprint: String, forHost: Host? = null) {
        val saved = if (hostId != null) try { savedHosts().firstOrNull { it.id == hostId } } catch (_: Exception) { null } else null
        mutatePending { m ->
            if (hostId != null) {
                val p = m[hostId] ?: return@mutatePending false
                val judges = listOfNotNull(saved, forHost?.takeIf { it.id == hostId })
                if (judges.all { KnownHost.pendingApplies(p, it, knownHostId) }) { m.remove(hostId); true } else false
            } else {
                val before = m.size
                m.entries.removeAll { it.value.keyId == knownHostId && it.value.approved == fingerprint }
                m.size != before
            }
        }
    }

    // 1.3.2 (C85-B): pending Replace records, one small JSON file next to known_hosts.json. Not in a backup (BackupIo
    // exports knownHosts.all() only), so restoring a backup can't bring one back or remove one; while a record exists it
    // decides before any entry, so a restored old entry can't resurrect the replaced key either.
    private val pendingFile = File(file.absoluteFile.parentFile, file.nameWithoutExtension + "_replace.json")
    private val pendingLock = Any()
    private var pendingMap: LinkedHashMap<String, PendingReplace>? = null

    private fun loadPending(): LinkedHashMap<String, PendingReplace> {
        pendingMap?.let { return it }
        val m = LinkedHashMap<String, PendingReplace>()
        val text = try { AtomicFiles.readText(pendingFile) } catch (_: Exception) { null }
        if (text != null) try {
            val items = Json.parseObject(text)["items"] as? List<*> ?: emptyList<Any?>()
            for (it in items) {
                @Suppress("UNCHECKED_CAST") val o = JsonObj(it as Map<String, Any?>, "replace")
                @Suppress("UNCHECKED_CAST") val old = ModelJson.knownFromJson(JsonObj(o.map["old"] as Map<String, Any?>, "replace.old"))
                val p = PendingReplace(o.str("host_id"), o.str("key_id"), o.strOrNull("approved"), old, o.longOrNull("since") ?: 0L)
                m[p.hostId] = p
            }
        } catch (_: Exception) {
            // unreadable: kept aside (like the other stores); starts empty
            pendingFile.renameTo(File(pendingFile.parentFile, pendingFile.name + ".corrupt-" + System.currentTimeMillis()))
            m.clear()
        }
        pendingMap = m
        return m
    }

    private fun mutatePending(block: (LinkedHashMap<String, PendingReplace>) -> Boolean) {
        synchronized(pendingLock) {
            val m = loadPending()
            val snapshot = LinkedHashMap(m)
            if (!block(m)) return
            try {
                if (m.isEmpty()) { if (pendingFile.exists()) pendingFile.delete() }
                else AtomicFiles.writeText(pendingFile, Json.write(linkedMapOf("kind" to "consolu.known_hosts_replace", "v" to 1L,
                    "items" to m.values.map { p -> linkedMapOf("host_id" to p.hostId, "key_id" to p.keyId, "approved" to p.approved,
                        "since" to p.since, "old" to ModelJson.knownToJson(p.old)) })))
            } catch (e: Exception) {
                m.clear(); m.putAll(snapshot); throw e
            }
        }
    }

    /**
     * 1.3.0 (C83-C, rev-vc94 MUST-1): saving [saved] over [orig] (1 → 2+ routes, the old route kept anywhere): the key
     * trusted under [orig]'s identity becomes the host's ("host:<id>"), replacing a stale one. True when something was
     * carried over (the caller keeps the host's last results then).
     */
    fun carryOverOnSave(orig: Host?, saved: Host): Boolean {
        val oldId = KnownHost.carryIdFor(orig, saved) ?: return false
        val prev = get(oldId) ?: return false
        val newId = KnownHost.idFor(saved)
        val cur = get(newId)
        // 1.3.1 (C84-B, rev-vc94b NIT-1): an entry already under host:<id> with a different key seen more recently than the
        // legacy one stays (KnownHost.carriedEntry); else the legacy key is copied there.
        val next = KnownHost.carriedEntry(cur, prev, newId)
        if (next != null && next !== cur) upsert(next.copy(label = next.label.ifBlank { saved.displayName }))
        return true
    }

    /**
     * 1.3.1 (C84-B, rev-vc94b NIT-1): saving [saved] over [orig] (2+ → 1 routes): host:<id>'s key moves to the remaining
     * route's identity when that id has no entry, then host:<id> is forgotten (no stale host-level key is left to turn a
     * later server change into a false Changed, or to be carried back on a 1 → 2 edit). True when a key moved or was
     * already there (the caller keeps the host's last results then).
     */
    fun collapseOnSave(orig: Host?, saved: Host, others: List<Host>? = null): Boolean {
        if (!KnownHost.isCollapse(orig, saved)) return false
        // 1.3.1 (C84-C, rev-vc95 SHOULD-2): the key moves only into one of the host's ORIGINAL route ids (same server); a
        // remaining route readdressed in the same save gets nothing (new server = New prompt), host:<id> is forgotten.
        val keep = KnownHost.collapseIdFor(orig, saved)
        val hk = get(KnownHost.multiRouteId(saved.id))
        val have = keep?.let { get(it) }
        // 1.3.2 (C85-B, rev-vc95 NIT-4): also over an OLDER different entry there when no other saved host checks that id.
        if (keep != null && hk != null && (have == null || KnownHost.collapseReplacesOlder(saved, keep, have, hk, others ?: savedHosts())))
            upsert(hk.copy(id = keep, label = hk.label.ifBlank { saved.displayName }))
        remove(KnownHost.multiRouteId(saved.id)) // not forgetHost: the host stays, and so does a pending Replace of it
        return keep != null && (hk != null || have != null)
    }

    /**
     * 1.3.1 (C84-B, rev-vc94b NIT-1; C84-C, rev-vc95 SHOULD-1): the changed-key screen's Replace for [host] (the key was
     * checked under [id]).
     * 1.3.2 (C85-B, user report 1.3.1 row 7): for the host's own identity with a presented key, the Replace is recorded FIRST as a
     * persisted [PendingReplace] (approved = [presentedFingerprint], old = the entry the host trusted), so from now until
     * the host trusts a key: the approved key = New, every other key (the old one too) = Changed, on every route and path.
     * Then the host's ids no other saved host in [others] checks are forgotten (a single-route host's shared address id is
     * now kept, so the other host keeps its trust; such a host whose own id has no entry first gets its deciding entry
     * pinned under its own id, so this host's later trust of the new key under the shared id can't change it).
     * A jump hop's id, or no presented key: 1.3.1 behaviour (the id and its unshared fallbacks are forgotten; TOFU).
     */
    fun forgetForReplace(host: Host, id: String, presentedFingerprint: String?, others: List<Host> = emptyList()): List<String> {
        val own = host.keyIdentity == null && KnownHost.idFor(host) == id
        val prev = if (own) pending(host.id)?.takeIf { KnownHost.pendingApplies(it, host, id) } else null
        val old = if (!own || presentedFingerprint == null) null
            else prev?.old ?: (listOf(id) + KnownHost.fallbackIdsFor(host)).firstNotNullOfOrNull { get(it) }
        if (old == null) {
            val ids = KnownHost.replaceIdsFor(host, id, { k -> get(k) }, presentedFingerprint, others)
            for (k in ids) remove(k)
            return ids
        }
        mutatePending { m -> m[host.id] = PendingReplace(host.id, id, presentedFingerprint, old, clock()); true }
        val pins = KnownHost.replacePins(host, id, { k -> get(k) }, others)
        if (pins.isNotEmpty()) upsertAll(pins)
        val ids = KnownHost.replaceForgetIds(host, id, others)
        for (k in ids) remove(k)
        return ids
    }
}

/** App settings (`settings.json`). */
class SettingsStore(val file: File, private val notifier: Notifier) {
    private val lock = Any()
    private var value: Settings? = null
    private val listeners = CopyOnWriteArrayList<StoreListener>()

    @Volatile var lastLoadProblem: String? = null
        private set

    fun get(): Settings = synchronized(lock) {
        value ?: run {
            val text = AtomicFiles.readText(file)
            val s = if (text == null) Settings() else try {
                ModelJson.decodeSettings(text)
            } catch (e: Exception) {
                // secfix04 L-2: fail closed — an unreadable settings.json must never switch App lock off. Without a
                // screen lock the lock screen still offers "Turn off and open" (AppLock.turnOff → update below rewrites
                // the file), so nobody is locked out.
                lastLoadProblem = "settings.json couldn't be read (${e.javaClass.simpleName}); defaults used, App lock kept on"
                Settings().copy(appLock = true)
            }
            value = s
            s
        }
    }

    /** `settings.update { it.copy(theme = Theme.DARK) }` */
    fun update(change: (Settings) -> Settings): Settings {
        val next: Settings
        synchronized(lock) {
            val cur = get()
            next = change(cur).normalized()
            if (next == cur) return cur
            AtomicFiles.writeText(file, ModelJson.encodeSettings(next))
            value = next
        }
        if (listeners.isNotEmpty()) notifier.post(Runnable { for (l in listeners) l.onStoreChanged() })
        return next
    }

    fun addListener(l: StoreListener) { listeners.addIfAbsent(l) }
    fun removeListener(l: StoreListener) { listeners.remove(l) }
}

/**
 * Cloudflare Access identities (`cf_identities.json`): one BROWSER identity per Access hostname (the app token from
 * the in-app sign-in) and any number of SERVICE_TOKEN identities. Secrets are Vault items.
 */
class CfIdentityStore(file: File, notifier: Notifier, private val vault: Vault, private val clock: () -> Long = System::currentTimeMillis) :
    JsonListStore<CfIdentity>(file, notifier, ModelJson::encodeCfIdentities, ModelJson::decodeCfIdentities, { it.id }) {

    /** The browser sign-in identity for [accessHostname] (case-insensitive), if any. */
    fun browserFor(accessHostname: String): CfIdentity? {
        val h = norm(accessHostname)
        return all().firstOrNull { it.kind == CfIdentityKind.BROWSER && norm(it.accessHostname) == h }
    }

    fun serviceTokens(): List<CfIdentity> = all().filter { it.kind == CfIdentityKind.SERVICE_TOKEN }

    /**
     * Saves (or refreshes) the app token from a browser sign-in. [jwt] = UTF-8 bytes of the CF_Authorization JWT;
     * zeroed afterwards. [expiresAt] / [email] come from the JWT payload (see [JwtClaims]).
     */
    fun saveBrowserToken(accessHostname: String, jwt: ByteArray, email: String?, expiresAt: Long?): CfIdentity {
        try {
            val now = clock()
            val existing = browserFor(accessHostname)
            val ref = if (existing != null && vault.contains(existing.vaultRef)) {
                vault.replace(existing.vaultRef, jwt); existing.vaultRef
            } else vault.put(com.lulabs.consolu.data.VaultKind.ACCESS_APP_TOKEN, jwt, label = norm(accessHostname))
            val id = existing?.id ?: newId()
            val c = CfIdentity(
                id = id, accessHostname = norm(accessHostname), kind = CfIdentityKind.BROWSER, label = existing?.label ?: "",
                email = email ?: existing?.email, expiresAt = expiresAt, vaultRef = ref,
                createdAt = existing?.createdAt ?: now, updatedAt = now,
            )
            upsert(c)
            return c
        } finally {
            Vault.zero(jwt)
        }
    }

    /** Adds a service token. [clientId]/[clientSecret] are zeroed afterwards. */
    fun addServiceToken(label: String, accessHostname: String, clientId: CharArray, clientSecret: CharArray): CfIdentity {
        val json = buildServiceTokenJson(clientId, clientSecret)
        try {
            val now = clock()
            val ref = vault.put(com.lulabs.consolu.data.VaultKind.SERVICE_TOKEN, json, label = label)
            val hint = hintOf(clientId)
            val c = CfIdentity(
                id = newId(), accessHostname = norm(accessHostname), kind = CfIdentityKind.SERVICE_TOKEN, label = label,
                clientIdHint = hint, vaultRef = ref, createdAt = now, updatedAt = now,
            )
            upsert(c)
            return c
        } finally {
            Vault.zero(json)
            Vault.zero(clientId)
            Vault.zero(clientSecret)
        }
    }

    /**
     * Saves the service token a host uses (lane polish: BUG-07 + NIT-12; lane sec-fix: SHOULD-D1). A null/blank
     * [clientId] or [clientSecret] means "leave empty to keep": that half is taken from [keep] (the host's current
     * token); without [keep] both are required. The identity is found by Client ID, so the same token isn't stored twice:
     *  - an identity with that Client ID already holds the typed secret (constant-time compare) → it is REUSED, and
     *    nothing is written (no Vault replace);
     *  - the typed secret differs → [otherHosts] names the hosts (other than the one being saved) on that identity.
     *    None → its secret is replaced in place (rotation). Some → [choice] decides: [SharedSecretChoice.ASK] writes
     *    nothing and returns [ServiceTokenSave.NeedsChoice] (the caller asks, then calls again);
     *    [SharedSecretChoice.UPDATE_ALL] replaces it for every host on it; [SharedSecretChoice.SEPARATE] adds a new
     *    identity for this host and leaves the shared one untouched;
     *  - no identity has that Client ID → a new identity is added (with the kept half, if any).
     * Typed arrays are zeroed afterwards. Blocking (Vault reads/writes): call off the main thread.
     */
    fun saveServiceToken(label: String, accessHostname: String, clientId: CharArray?, clientSecret: CharArray?, keep: CfIdentity?,
                         otherHosts: (CfIdentity) -> List<String>, choice: SharedSecretChoice = SharedSecretChoice.ASK): ServiceTokenSave {
        var id: CharArray? = null
        var secret: CharArray? = null
        var keptId: CharArray? = null
        var keptSecret: CharArray? = null
        try {
            id = clientId?.let { trimmedCopy(it) }?.takeIf { it.isNotEmpty() }
            secret = clientSecret?.let { trimmedCopy(it) }?.takeIf { it.isNotEmpty() }
            val secretTyped = secret != null
            if (id == null || secret == null) {
                val k = keep?.takeIf { it.kind == CfIdentityKind.SERVICE_TOKEN && vault.contains(it.vaultRef) }
                requireNotNull(k) { if (id == null) "Client ID is required" else "Client Secret is required" }
                if (id == null && secret == null) return ServiceTokenSave.Saved(k)
                vault.use(k.vaultRef) { b ->
                    keptId = tokenField(b, "client_id")
                    keptSecret = tokenField(b, "client_secret")
                }
                // NIT-D1 (conn-fix 0.2): "leave empty to keep" covers the secret only while the Client ID stays the same. A
                // NEW Client ID with no secret would pair it with the old token's secret (case 1) or quietly link another
                // identity whose secret the route test never used (case 2) — so a changed ID needs its secret typed.
                if (id != null && secret == null && !sameChars(id!!, requireNotNull(keptId) { "saved token unreadable" })) throw SecretRequired()
                if (id == null) id = requireNotNull(keptId) { "saved token unreadable" }.copyOf()
                if (secret == null) secret = requireNotNull(keptSecret) { "saved token unreadable" }.copyOf()
            }
            val matches = findServiceTokens(id!!)
            if (matches.isNotEmpty()) {
                // The host's own identity first (it may share a Client ID with a separate copy made by SEPARATE).
                val own = matches.firstOrNull { it.id == keep?.id }
                val ordered = if (own != null) listOf(own) + matches.filter { it.id != own.id } else matches
                if (!secretTyped) return ServiceTokenSave.Saved(ordered.first())
                // SHOULD-D1: the same secret is already saved → reuse it, write nothing.
                ordered.firstOrNull { secretEquals(it, secret!!) }?.let { return ServiceTokenSave.Saved(it) }
                val target = ordered.first()
                val others = otherHosts(target)
                if (others.isEmpty() || choice == SharedSecretChoice.UPDATE_ALL) {
                    val json = buildServiceTokenJson(id!!, secret!!)
                    try { vault.replace(target.vaultRef, json) } finally { Vault.zero(json) }
                    val c = target.copy(clientIdHint = hintOf(id!!), updatedAt = clock())
                    upsert(c)
                    return ServiceTokenSave.Saved(c)
                }
                if (choice == SharedSecretChoice.ASK) return ServiceTokenSave.NeedsChoice(target, others)
                // SEPARATE: fall through to a new identity; the shared one keeps its secret.
            }
            return ServiceTokenSave.Saved(addServiceToken(label, accessHostname, id!!.copyOf(), secret!!.copyOf()))
        } finally {
            Vault.zero(id); Vault.zero(secret); Vault.zero(keptId); Vault.zero(keptSecret)
            Vault.zero(clientId); Vault.zero(clientSecret)
        }
    }

    /**
     * NIT-D1: thrown by [saveServiceToken] (nothing written) when a new Client ID is typed with the secret left empty.
     * The editor asks for the secret first (UI REQUEST); this keeps the store honest if a caller doesn't.
     */
    class SecretRequired : IllegalArgumentException("Client Secret is required for a new Client ID")

    /**
     * NIT-D1: true when [typedClientId] (trimmed) is [identity]'s saved Client ID (constant-time). Blocking (Vault read).
     * Unreadable item → false. Lets a caller tell "re-typed the same ID" from "a new ID" without seeing the saved one.
     */
    fun isSameClientId(identity: CfIdentity, typedClientId: CharArray): Boolean {
        val t = trimmedCopy(typedClientId)
        val want = Vault.utf8(t)
        try { return fieldEquals(identity, "client_id", want) } finally { Vault.zero(t); Vault.zero(want) }
    }

    /** The saved service-token identity whose Client ID equals [clientId] (constant-time compare), if any. */
    fun findServiceToken(clientId: CharArray): CfIdentity? = findServiceTokens(clientId).firstOrNull()

    /** Every saved service-token identity whose Client ID equals [clientId] (constant-time compare), in store order. */
    fun findServiceTokens(clientId: CharArray): List<CfIdentity> {
        val want = Vault.utf8(clientId)
        try {
            val hint = hintOf(clientId)
            val out = ArrayList<CfIdentity>()
            // The 8-char hint narrows it down; only same-hint tokens are opened (older ones without a hint too).
            for (c in serviceTokens().filter { it.clientIdHint == null || it.clientIdHint == hint }) {
                if (fieldEquals(c, "client_id", want)) out.add(c)
            }
            return out
        } finally {
            Vault.zero(want)
        }
    }

    /** True when [c]'s stored Client Secret equals [secret] (constant-time compare; nothing becomes a String). */
    private fun secretEquals(c: CfIdentity, secret: CharArray): Boolean {
        val want = Vault.utf8(secret)
        try { return fieldEquals(c, "client_secret", want) } finally { Vault.zero(want) }
    }

    private fun fieldEquals(c: CfIdentity, name: String, want: ByteArray): Boolean = try {
        vault.use(c.vaultRef) { b ->
            val f = tokenField(b, name)
            if (f == null) false else {
                val fb = Vault.utf8(f)
                try { java.security.MessageDigest.isEqual(fb, want) } finally { Vault.zero(f); Vault.zero(fb) }
            }
        }
    } catch (_: Exception) {
        false // unreadable item: never matched (and never overwritten)
    }

    private fun sameChars(a: CharArray, b: CharArray): Boolean {
        val x = Vault.utf8(a); val y = Vault.utf8(b)
        try { return java.security.MessageDigest.isEqual(x, y) } finally { Vault.zero(x); Vault.zero(y) }
    }

    private fun hintOf(clientId: CharArray) = String(clientId, 0, minOf(8, clientId.size)) + "…"

    /** One string field of the service-token JSON (as [buildServiceTokenJson] writes it), without making a String. */
    private fun tokenField(json: ByteArray, name: String): CharArray? {
        val key = ("\"" + name + "\":\"").toByteArray()
        var i = 0
        outer@ while (i <= json.size - key.size) {
            for (j in key.indices) if (json[i + j] != key[j]) { i++; continue@outer }
            val start = i + key.size
            var end = start
            while (end < json.size && json[end] != '"'.code.toByte()) {
                if (json[end] == '\\'.code.toByte()) return null // never written by buildServiceTokenJson
                end++
            }
            if (end >= json.size) return null
            val out = CharArray(end - start)
            for (k in out.indices) out[k] = (json[start + k].toInt() and 0xff).toChar() // token chars are ASCII (validated on save)
            return out
        }
        return null
    }

    private fun trimmedCopy(c: CharArray): CharArray {
        var start = 0
        var end = c.size
        while (start < end && c[start].isWhitespace()) start++
        while (end > start && c[end - 1].isWhitespace()) end--
        return c.copyOfRange(start, end)
    }

    /** Runs [block] with the identity's secret bytes (JWT, or the service-token JSON), zeroed afterwards. */
    fun <R> useSecret(identity: CfIdentity, block: (ByteArray) -> R): R = vault.use(identity.vaultRef, block)

    /** Signs out / deletes: removes the identity and its Vault item. */
    fun delete(id: String): Boolean {
        val c = get(id) ?: return false
        val r = remove(id)
        vault.delete(c.vaultRef)
        return r
    }

    private fun norm(h: String) = QuickConnect.toAsciiHost(h) ?: h.trim().lowercase()

    /**
     * NIT-D2 (security delta review): ASCII `[A-Za-z0-9._\-=+/]` only. [tokenField] reads the JSON back byte by byte as
     * ASCII, so a non-ASCII letter (é, 中, a full-width digit — all `isLetterOrDigit`) would come back as mojibake and
     * never match on dedupe. Cloudflare Client IDs and secrets are hex / base64url.
     */
    private fun isTokenChar(ch: Char) = ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' ||
        ch == '.' || ch == '-' || ch == '_' || ch == '=' || ch == '+' || ch == '/'

    private fun buildServiceTokenJson(id: CharArray, secret: CharArray): ByteArray {
        // {"client_id":"…","client_secret":"…"} without making Strings of the values. Values are validated to be
        // plain token characters (Cloudflare ids/secrets are hex / base64url-ish), so no escaping is needed.
        fun ok(c: CharArray) = c.isNotEmpty() && c.all { isTokenChar(it) }
        require(ok(id)) { "Client ID has unexpected characters" }
        require(ok(secret)) { "Client Secret has unexpected characters" }
        val a = "{\"client_id\":\"".toByteArray()
        val b = "\",\"client_secret\":\"".toByteArray()
        val c = "\"}".toByteArray()
        val idB = Vault.utf8(id)
        val sB = Vault.utf8(secret)
        val out = ByteArray(a.size + idB.size + b.size + sB.size + c.size)
        var p = 0
        for (part in listOf(a, idB, b, sB, c)) { System.arraycopy(part, 0, out, p, part.size); p += part.size }
        Vault.zero(idB)
        Vault.zero(sB)
        return out
    }
}

/** What [CfIdentityStore.saveServiceToken] does when a typed secret differs from the one saved for a shared Client ID. */
enum class SharedSecretChoice {
    /** Write nothing; return [ServiceTokenSave.NeedsChoice] so the screen can ask. */
    ASK,
    /** Replace the secret of the shared identity (every host on it gets the new one). */
    UPDATE_ALL,
    /** Save a separate identity for this host; the shared one and its hosts are untouched. */
    SEPARATE,
}

/** Result of [CfIdentityStore.saveServiceToken]. */
sealed class ServiceTokenSave {
    /** Saved (or reused): the identity the host should use. */
    class Saved(val identity: CfIdentity) : ServiceTokenSave()

    /**
     * Nothing was written: [identity] has the typed Client ID with a different secret, and [otherHosts] (display names,
     * the host being saved excluded) use it. Ask, then call again with [SharedSecretChoice.UPDATE_ALL] or SEPARATE.
     */
    class NeedsChoice(val identity: CfIdentity, val otherHosts: List<String>) : ServiceTokenSave()
}

/** Reads the unverified payload claims Consolu displays (email, exp) from a CF_Authorization JWT. Display only. */
object JwtClaims {
    data class Claims(val email: String?, val expiresAtMs: Long?)

    fun read(jwt: String): Claims? = try {
        val parts = jwt.split('.')
        if (parts.size != 3) null else {
            val payload = String(Base64.getUrlDecoder().decode(parts[1].padEnd((parts[1].length + 3) / 4 * 4, '=')), Charsets.UTF_8)
            val o = com.lulabs.consolu.core.model.JsonObj(com.lulabs.consolu.core.model.Json.parseObject(payload))
            Claims(o.strOrNull("email"), o.longOrNull("exp")?.let { it * 1000L })
        }
    } catch (e: Exception) {
        null
    }
}
