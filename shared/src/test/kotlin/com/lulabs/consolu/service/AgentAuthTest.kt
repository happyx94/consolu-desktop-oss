package com.lulabs.consolu.service

import com.jcraft.jsch.Identity
import com.jcraft.jsch.IdentityRepository
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.ModelJson
import com.lulabs.consolu.core.model.cleanTmuxName
import com.lulabs.consolu.core.ssh.AgentBackedIdentities
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Vector

class AgentAuthTest {
    private class FakeRepo(val n: String, ids: Int) : IdentityRepository {
        val list = Vector<Identity>()
        var removeAllCalls = 0
        var addCalls = 0
        init { repeat(ids) { i -> list.add(FakeId("$n-$i")) } }
        override fun getName() = n
        override fun getStatus() = IdentityRepository.RUNNING
        override fun getIdentities(): Vector<Identity> = Vector(list)
        override fun add(identity: ByteArray?): Boolean { addCalls++; return true }
        override fun remove(blob: ByteArray?): Boolean = list.removeIf { true }
        override fun removeAll() { removeAllCalls++; list.clear() }
    }

    private class FakeId(val n: String) : Identity {
        override fun setPassphrase(passphrase: ByteArray?) = true
        override fun getPublicKeyBlob(): ByteArray = n.toByteArray()
        override fun getSignature(data: ByteArray?): ByteArray = ByteArray(0)
        @Deprecated("") override fun decrypt() = true
        override fun getAlgName() = "ssh-ed25519"
        override fun getName() = n
        override fun isEncrypted() = false
        override fun clear() {}
    }

    /** What JSch's publickey loop does per key it sends: reads the algorithm name, then the blob for the request. */
    private fun jschSends(ids: List<Identity>, n: Int = ids.size) = ids.take(n).forEach { it.algName; it.publicKeyBlob }

    private fun host(auth: HostAuth) = Host(id = "h", name = "", hostname = "example.test", username = "u", auth = auth)

    @After fun reset() { AgentAuth.source = null }

    @Test fun sentinelAndAskUseTheAgentKeyAndPasswordDoNot() {
        val repo = FakeRepo("agent", 2)
        AgentAuth.source = AgentAuth.Source { repo }
        assertTrue(AgentAuth.usesAgent(host(HostAuth.Key(AgentAuth.KEY_ID))))
        assertFalse(AgentAuth.usesAgent(host(HostAuth.Key("k1"))))
        // 0.1.18: a capped, read-only view of the agent (same keys here: 2 < the caps)
        assertEquals(listOf("agent-0", "agent-1"), AgentAuth.forHost(host(HostAuth.Key(AgentAuth.KEY_ID)))!!.identities.map { it.name })
        assertEquals(listOf("agent-0", "agent-1"), AgentAuth.forHost(host(HostAuth.AskEveryTime))!!.identities.map { it.name })
        assertNull(AgentAuth.forHost(host(HostAuth.Key("k1"))))
        assertNull(AgentAuth.forHost(host(HostAuth.Password("ref"))))
    }

    @Test fun noSourceOrThrowingSourceMeansNoAgent() {
        assertNull(AgentAuth.forHost(host(HostAuth.AskEveryTime)))
        AgentAuth.source = AgentAuth.Source { throw IllegalStateException("pipe gone") }
        assertNull(AgentAuth.forHost(host(HostAuth.Key(AgentAuth.KEY_ID))))
    }

    /** The post-auth identity wipe must never reach the user's agent. */
    @Test fun mergedRepositoryNeverChangesTheAgent() {
        val local = FakeRepo("local", 1)
        val agent = FakeRepo("agent", 2)
        val merged = AgentBackedIdentities(local, agent)
        assertEquals(3, merged.identities.size)
        assertEquals(listOf("local-0", "agent-0", "agent-1"), merged.identities.map { it.name })
        merged.add(ByteArray(1))
        merged.removeAll()
        assertEquals(1, local.addCalls)
        assertEquals(1, local.removeAllCalls)
        assertEquals(0, agent.removeAllCalls)
        assertEquals(0, agent.addCalls)
        assertEquals(2, agent.identities.size)
        assertEquals(2, merged.identities.size)
    }

    /** 0.1.18: a full agent on an "ask" host is capped (room for the password), the configured key goes first. */
    @Test fun askHostCapsAgentKeysAndPutsTheConfiguredKeyFirst() {
        val repo = FakeRepo("agent", 9)
        AgentAuth.source = AgentAuth.Source { repo }
        val ask = host(HostAuth.AskEveryTime)
        // no config hint: OpenSSH parity (6 agent keys)
        assertEquals(AgentAuth.MAX_AGENT_KEYS, AgentAuth.forHost(ask)!!.identities.size)
        val hint = AgentAuth.Hint(null, identitiesOnly = false, blobs = listOf("agent-7".toByteArray()))
        assertEquals(listOf("agent-7", "agent-0", "agent-1", "agent-2"), AgentAuth.forHost(ask, hint)!!.identities.map { it.name })
        // the Vault copy of the configured key is already offered: one fewer agent key
        assertEquals(3, AgentAuth.forHost(ask, hint, localKeys = 1)!!.identities.size)
        // agent-only host: OpenSSH's MaxAuthTries default
        assertEquals(AgentAuth.MAX_AGENT_KEYS, AgentAuth.forHost(host(HostAuth.Key(AgentAuth.KEY_ID)))!!.identities.size)
        // read-only view
        val capped = AgentAuth.forHost(ask, hint)!!
        capped.removeAll(); assertFalse(capped.add(ByteArray(1)))
        assertEquals(0, repo.removeAllCalls); assertEquals(9, repo.identities.size)
    }

    /** 0.1.17 / OpenSSH: an "ask" host with 6 agent keys and no config hint still reaches the one that works (#6). */
    @Test fun askHostWithoutHintOffersTheSixthAgentKey() {
        AgentAuth.source = AgentAuth.Source { FakeRepo("agent", 6) }
        val names = AgentAuth.forHost(host(HostAuth.AskEveryTime))!!.identities.map { it.name }
        assertEquals(6, names.size)
        assertEquals("agent-5", names.last())
        // with a hint the room-for-the-password cap still applies
        val hint = AgentAuth.Hint(null, identitiesOnly = false, blobs = listOf("agent-2".toByteArray()))
        assertEquals(AgentAuth.MAX_ASK_KEYS, AgentAuth.forHost(host(HostAuth.AskEveryTime), hint)!!.identities.size)
    }

    /** 0.1.21 agent-key fallback: the reconnect after MaxAuthTries offers the keys after the first window, never the same ones. */
    @Test fun skipWindowOffersTheRemainingKeys() {
        AgentAuth.source = AgentAuth.Source { FakeRepo("agent", 9) }
        val ask = host(HostAuth.AskEveryTime)
        val hint = AgentAuth.Hint(null, identitiesOnly = false, blobs = listOf("agent-7".toByteArray()))
        val first = AgentAuth.forHost(ask, hint) as AgentAuth.CappedAgent
        val w1 = first.identities
        assertEquals(listOf("agent-7", "agent-0", "agent-1", "agent-2"), w1.map { it.name })
        jschSends(w1)
        assertEquals(4, first.offered); assertEquals(4, first.tried); assertEquals(5, first.remaining)
        val second = AgentAuth.forHost(ask, hint, skip = first.triedKeys()) as AgentAuth.CappedAgent
        val w2 = second.identities
        assertEquals(listOf("agent-3", "agent-4", "agent-5", "agent-6"), w2.map { it.name })
        jschSends(w2)
        assertEquals(1, second.remaining)
        // agent-only host: 6, then the last 3
        val agent = host(HostAuth.Key(AgentAuth.KEY_ID))
        val a1 = AgentAuth.forHost(agent) as AgentAuth.CappedAgent
        val aw1 = a1.identities
        assertEquals(6, aw1.size)
        jschSends(aw1)
        val a2 = AgentAuth.forHost(agent, skip = a1.triedKeys()) as AgentAuth.CappedAgent
        val aw2 = a2.identities
        assertEquals(listOf("agent-6", "agent-7", "agent-8"), aw2.map { it.name })
        jschSends(aw2)
        assertEquals(0, a2.remaining)
    }

    @Test fun fallbackOnlyAfterMaxAuthTriesWithKeysLeft() {
        AgentAuth.source = AgentAuth.Source { FakeRepo("agent", 9) }
        val agent = host(HostAuth.Key(AgentAuth.KEY_ID))
        val tooMany = com.lulabs.consolu.core.ssh.SshError.ServerClosed(com.lulabs.consolu.core.net.RouteStep.AUTH, "Too many authentication failures")
        val repo = AgentAuth.forHost(agent) as AgentAuth.CappedAgent
        assertFalse("nothing offered yet", NetSshConnector.agentFallback(tooMany, repo, retried = false))
        val w = repo.identities
        assertFalse("handed out but not sent", NetSshConnector.agentFallback(tooMany, repo, retried = false))
        jschSends(w)
        assertTrue(tooMany.message, NetSshConnector.agentFallback(tooMany, repo, retried = false))
        // negative controls: only once, only for MaxAuthTries, only with keys left, only for the agent
        assertFalse(NetSshConnector.agentFallback(tooMany, repo, retried = true))
        val denied = com.lulabs.consolu.core.ssh.SshError.AuthFailed("u", listOf("publickey"), listOf("publickey"))
        assertFalse(NetSshConnector.agentFallback(denied, repo, retried = false))
        val last = AgentAuth.forHost(agent, skip = (0..5).mapNotNull { AgentAuth.keyOf("agent-$it".toByteArray()) }.toSet()) as AgentAuth.CappedAgent
        jschSends(last.identities)
        assertFalse("no keys after the last window", NetSshConnector.agentFallback(tooMany, last, retried = false))
        assertFalse(NetSshConnector.agentFallback(tooMany, null, retried = false))
    }

    /**
     * 0.1.21 review: a server with MaxAuthTries 3 (below the 6-key window) cuts the attempt off after 3 keys. The retry
     * skips only those 3 (what the client actually sent), and it happens with 6 or fewer agent keys too.
     */
    @Test fun maxAuthTries3RetriesWithTheKeysNotSent() {
        AgentAuth.source = AgentAuth.Source { FakeRepo("agent", 5) }
        val agent = host(HostAuth.Key(AgentAuth.KEY_ID))
        val tooMany = com.lulabs.consolu.core.ssh.SshError.ServerClosed(com.lulabs.consolu.core.net.RouteStep.AUTH, "Too many authentication failures")
        val first = AgentAuth.forHost(agent) as AgentAuth.CappedAgent
        // as SshSession hands it to JSch: merged with the session's own keys (the merge reads blobs: not a send)
        val merged = AgentBackedIdentities(FakeRepo("local", 0), first)
        val w = merged.identities
        assertEquals(5, w.size); assertEquals(0, first.tried)
        w.forEach { it.publicKeyBlob } // reading blobs alone never counts
        assertEquals(0, first.tried)
        jschSends(w, 3) // the server hangs up after the 3rd key
        assertEquals(3, first.tried); assertEquals(2, first.remaining)
        assertTrue("retry with 5 keys (<= 6) when 2 weren't sent", NetSshConnector.agentFallback(tooMany, first, retried = false))
        val second = AgentAuth.forHost(agent, skip = first.triedKeys()) as AgentAuth.CappedAgent
        assertEquals(listOf("agent-3", "agent-4"), second.identities.map { it.name })
        // ask host with a hint, 9 keys, window of 4, server stops after 3: the 4th key of the window comes back
        AgentAuth.source = AgentAuth.Source { FakeRepo("agent", 9) }
        val ask = host(HostAuth.AskEveryTime)
        val hint = AgentAuth.Hint(null, identitiesOnly = false, blobs = listOf("agent-7".toByteArray()))
        val h1 = AgentAuth.forHost(ask, hint) as AgentAuth.CappedAgent
        jschSends(h1.identities, 3)
        assertTrue(NetSshConnector.agentFallback(tooMany, h1, retried = false))
        val h2 = AgentAuth.forHost(ask, hint, skip = h1.triedKeys()) as AgentAuth.CappedAgent
        assertEquals(listOf("agent-2", "agent-3", "agent-4", "agent-5"), h2.identities.map { it.name })
        // a signature also means the key was sent
        val s1 = AgentAuth.forHost(agent) as AgentAuth.CappedAgent
        s1.identities.first().getSignature(ByteArray(1), "ssh-ed25519")
        assertEquals(1, s1.tried)
        // negative control: every key sent, none left -> no retry
        AgentAuth.source = AgentAuth.Source { FakeRepo("agent", 3) }
        val all = AgentAuth.forHost(agent) as AgentAuth.CappedAgent
        jschSends(all.identities)
        assertFalse(NetSshConnector.agentFallback(tooMany, all, retried = false))
    }

    @Test fun identitiesOnlyOffersJustTheConfiguredKeys() {
        AgentAuth.source = AgentAuth.Source { FakeRepo("agent", 6) }
        val ask = host(HostAuth.AskEveryTime)
        val only = AgentAuth.Hint("k1", identitiesOnly = true, blobs = listOf("agent-4".toByteArray()))
        assertEquals(listOf("agent-4"), AgentAuth.forHost(ask, only)!!.identities.map { it.name })
        // IdentitiesOnly with no configured key in the agent: no agent at all
        assertNull(AgentAuth.forHost(ask, AgentAuth.Hint("k1", identitiesOnly = true, blobs = emptyList())))
        // the hint only applies to ask hosts
        AgentAuth.hints = AgentAuth.Hints { only }
        try {
            assertSame(only, AgentAuth.hintFor(ask))
            assertNull(AgentAuth.hintFor(host(HostAuth.Key("k1"))))
            AgentAuth.hints = AgentAuth.Hints { throw IllegalStateException("bad config") }
            assertNull(AgentAuth.hintFor(ask))
        } finally { AgentAuth.hints = null }
        assertEquals("ed", String(AgentAuth.blobOf("ssh-ed25519 ZWQ= me@pc")!!))
        assertNull(AgentAuth.blobOf("garbage"))
    }

    @Test fun agentCopyOfAVaultKeyIsNotOfferedTwice() {
        val local = FakeRepo("x", 0).apply { list.add(FakeId("agent-1")) }
        val merged = AgentBackedIdentities(local, FakeRepo("agent", 3))
        assertEquals(listOf("agent-1", "agent-0", "agent-2"), merged.identities.map { it.name })
    }

    @Test fun tmuxSessionNameIsCleanedAndRoundTrips() {
        assertEquals("work", cleanTmuxName(" work "))
        assertEquals("ab.c_d-1", cleanTmuxName("a'b;.c_d-1 \$(x)").let { it?.replace("x", "") })
        assertNull(cleanTmuxName("  "))
        assertNull(cleanTmuxName("';"))
        assertEquals(32, cleanTmuxName("x".repeat(80))!!.length)
        val h = Host(id = "h1", name = "", hostname = "example.test", username = "u", tmuxAutoAttach = true, tmuxSession = "agents")
        assertEquals("agents", h.tmuxSessionName)
        assertEquals("consolu", h.copy(tmuxSession = null).tmuxSessionName)
        val back = ModelJson.decodeHosts(ModelJson.encodeHosts(listOf(h))).single()
        assertEquals("agents", back.tmuxSession)
        assertTrue(ModelJson.encodeHosts(listOf(h)).contains("\"tmux_session\""))
        assertFalse(ModelJson.encodeHosts(listOf(h.copy(tmuxSession = null))).contains("tmux_session"))
    }
}
