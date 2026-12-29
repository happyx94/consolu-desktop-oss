package com.lulabs.consolu.service

import com.jcraft.jsch.IdentityRepository
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth

/**
 * SSH agent as a sign-in source (desktop). The platform layer sets [source] (Windows OpenSSH agent pipe, Pageant,
 * `SSH_AUTH_SOCK`); the model stays as it is: a host that should use the agent saves `HostAuth.Key(KEY_ID)`, so the
 * stored JSON / backups keep their shape (a build without agent support sees a missing key and asks instead).
 *
 *  - `HostAuth.Key(KEY_ID)` → the agent's identities only (plus keyboard-interactive, like any key host).
 *  - `HostAuth.AskEveryTime` with an agent that holds identities → those are tried, then the usual prompts.
 *
 * 0.1.18 (review of 0.1.15): an "ask" host whose ~/.ssh/config entry names an IdentityFile that is a saved key
 * ([Hint]) offers that key FIRST, then at most [MAX_ASK_KEYS] public keys in all (configured + agent), so a full agent
 * doesn't spend the server's MaxAuthTries (OpenSSH default 6) before the password prompt ("Too many authentication
 * failures"). An "ask" host with no hint offers up to [MAX_AGENT_KEYS] agent keys, as OpenSSH does (key #5 / #6 may
 * be the one that works). `IdentitiesOnly yes` → only the configured key(s), agent copies of them included, never the rest.
 */
object AgentAuth {
    /** The pseudo key id meaning "use the SSH agent". */
    const val KEY_ID = "@ssh-agent"

    fun interface Source {
        /** The running agent with at least one identity, or null (none running / empty). Never throws. */
        fun repository(): IdentityRepository?
    }

    @Volatile var source: Source? = null

    /** Public keys an "ask" host with a config hint offers in all (configured key + agent keys): leaves room for the password. */
    const val MAX_ASK_KEYS = 4
    /** Agent keys an agent-only host offers: OpenSSH's default server MaxAuthTries. */
    const val MAX_AGENT_KEYS = 6

    /**
     * What the user's ssh config says about an "ask" host: [keyId] = the saved key its IdentityFile names (tried
     * first), [blobs] = public key blobs of the configured key(s) (agent copies of them go first / are the only ones
     * with [identitiesOnly]).
     */
    class Hint(val keyId: String?, val identitiesOnly: Boolean, val blobs: List<ByteArray> = emptyList())

    fun interface Hints {
        /** Never throws; null = the config says nothing about this host. */
        fun forHost(host: Host): Hint?
    }

    @Volatile var hints: Hints? = null

    fun usesAgent(host: Host): Boolean = (host.auth as? HostAuth.Key)?.keyId == KEY_ID

    /** The config hint for an "ask" host (null for every other auth kind, or none). */
    fun hintFor(host: Host): Hint? =
        if (host.auth !is HostAuth.AskEveryTime) null else try { hints?.forHost(host) } catch (_: Throwable) { null }

    /**
     * The agent repository to offer for [host] (null = don't offer one), ordered and capped: [hint]'s keys first,
     * [localKeys] = how many keys the connect already offers itself (the configured key loaded from the Vault).
     */
    fun forHost(host: Host, hint: Hint? = null, localKeys: Int = 0, skip: Set<String> = emptySet()): IdentityRepository? {
        val ask = host.auth is HostAuth.AskEveryTime
        if (!usesAgent(host) && !ask) return null
        val raw = try { source?.repository() } catch (_: Throwable) { null } ?: return null
        if (!ask) return CappedAgent(raw, emptyList(), only = false, cap = MAX_AGENT_KEYS, skip = skip)
        // the 4-key room-for-the-password cap only when the config names this host's key; otherwise OpenSSH parity (6)
        val cap = ((if (hint != null) MAX_ASK_KEYS else MAX_AGENT_KEYS) - localKeys).coerceAtLeast(0)
        val only = hint?.identitiesOnly == true
        if (cap == 0 || (only && hint!!.blobs.isEmpty())) return null
        return CappedAgent(raw, hint?.blobs.orEmpty(), only, cap, skip)
    }

    /**
     * The agent as JSch sees it: [preferred] blobs first, then the rest in agent order (none when [only]), the keys in
     * [skip] left out (0.1.21: [keyOf] of keys the server already saw on an attempt it cut off), at most [cap]. Read-only
     * like [com.lulabs.consolu.core.ssh.AgentBackedIdentities]: never adds to / removes from the agent.
     *
     * 0.1.21 (review): [tried] counts the keys the SSH client actually sent (a publickey request each), not the window it
     * was handed: a server with MaxAuthTries below the window (3 on a hardened bastion) cuts the attempt off part-way,
     * and the keys after that point must still be offered on the retry.
     */
    class CappedAgent(
        private val agent: IdentityRepository,
        private val preferred: List<ByteArray>,
        private val only: Boolean,
        private val cap: Int,
        val skip: Set<String> = emptySet(),
    ) : IdentityRepository {
        /** How many keys the last [getIdentities] handed out (this attempt's window). */
        @Volatile var offered: Int = 0
            private set
        @Volatile private var listed: Int = 0
        private val sent: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** Keys of this attempt the client sent to the server (each one costs the server an auth try). */
        val tried: Int get() = sent.size
        /** [keyOf] of the keys this attempt sent: the next attempt's [skip] (together with the earlier skips). */
        fun triedKeys(): Set<String> = HashSet(sent)
        /** Keys (after [skip]) this attempt didn't get to send: a reconnect could offer them. */
        val remaining: Int get() = (listed - sent.size).coerceAtLeast(0)

        private fun ordered(): List<com.jcraft.jsch.Identity> {
            val all = try { agent.identities.toList() } catch (_: Exception) { emptyList() }
            fun pref(i: com.jcraft.jsch.Identity) = try { preferred.any { it.contentEquals(i.publicKeyBlob) } } catch (_: Exception) { false }
            val first = all.filter(::pref)
            val rest = if (only) emptyList() else all.filterNot(::pref)
            return first + rest
        }

        override fun getName(): String = agent.name
        override fun getStatus(): Int = agent.status
        override fun getIdentities(): java.util.Vector<com.jcraft.jsch.Identity> {
            val list = ordered().filter { i -> val k = keyOf(i); k == null || k !in skip }
            val window = list.take(cap)
            offered = window.size
            listed = list.size
            return java.util.Vector<com.jcraft.jsch.Identity>(window.map { Tracked(it) })
        }
        override fun add(identity: ByteArray?): Boolean = false
        override fun remove(blob: ByteArray?): Boolean = false
        override fun removeAll() { }

        /**
         * One agent key as handed to JSch. JSch's publickey loop reads a key's algorithm name, then its public blob to
         * send the request; nothing else here reads the algorithm name (the merge and the ordering read blobs only), so a
         * blob read after the name = the key was sent. A signature = sent too.
         */
        private inner class Tracked(private val id: com.jcraft.jsch.Identity) : com.jcraft.jsch.Identity {
            @Volatile private var algRead = false
            private fun mark(blob: ByteArray?) { keyOf(blob)?.let { sent += it } }
            override fun setPassphrase(passphrase: ByteArray?): Boolean = id.setPassphrase(passphrase)
            override fun getPublicKeyBlob(): ByteArray? = id.publicKeyBlob.also { if (algRead) mark(it) }
            override fun getSignature(data: ByteArray?): ByteArray? { mark(id.publicKeyBlob); return id.getSignature(data) }
            override fun getSignature(data: ByteArray?, alg: String?): ByteArray? { mark(id.publicKeyBlob); return id.getSignature(data, alg) }
            @Deprecated("JSch") override fun decrypt(): Boolean = @Suppress("DEPRECATION") id.decrypt()
            override fun getAlgName(): String? = id.algName.also { algRead = true }
            override fun getName(): String? = id.name
            override fun isEncrypted(): Boolean = id.isEncrypted
            override fun clear() = id.clear()
        }
    }

    /** A key's identity for [CappedAgent.skip]: its public blob, Base64. */
    fun keyOf(i: com.jcraft.jsch.Identity): String? = try { keyOf(i.publicKeyBlob) } catch (_: Exception) { null }
    fun keyOf(blob: ByteArray?): String? = blob?.takeIf { it.isNotEmpty() }?.let { java.util.Base64.getEncoder().encodeToString(it) }

    /** The binary blob of an `ssh-ed25519 AAAA… comment` line, or null. */
    fun blobOf(openSshLine: String): ByteArray? = try {
        openSshLine.trim().split(Regex("\\s+")).getOrNull(1)?.let { java.util.Base64.getDecoder().decode(it) }
    } catch (_: Exception) { null }
}
