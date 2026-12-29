package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostKeyCheck
import com.lulabs.consolu.core.model.KnownHost
import com.lulabs.consolu.data.KnownHostsStore
import com.lulabs.consolu.desktop.ssh.Tmux
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 0.1.18 review fixes 4d (quick connect → Save host keeps the trusted key) and 4e (tmux probe cache). */
class ReviewFixesTest {
    private lateinit var dir: File

    @Before fun setUp() { dir = Files.createTempDirectory("c18-rev").toFile() }
    @After fun tearDown() { dir.deleteRecursively() }

    private fun store() = KnownHostsStore(File(dir, "known_hosts.json"), com.lulabs.consolu.data.Notifier { it.run() })

    private val blob = "server-key".toByteArray()
    private val other = "another-key".toByteArray()

    @Test fun savedQuickHostKeepsTheTrustedKey() {
        val known = store()
        val quick = Host(id = "quick-dev@box.example.test:22", name = "", hostname = "box.example.test", username = "dev")
        known.trust(KnownHost.idFor(quick), "ssh-ed25519", blob, quick.displayName, quick.id)
        val saved = quick.copy(id = "h-123", name = "box")
        assertTrue(carryTrust(known, quick, saved))
        assertTrue(known.check(KnownHost.idFor(saved), "ssh-ed25519", blob) is HostKeyCheck.Match)
        // a host with its own identity (e.g. "host:<id>" multi-route) gets the key under that id
        val multi = saved.copy(keyIdentity = KnownHost.multiRouteId("h-999"))
        assertTrue(carryTrust(known, quick, multi))
        assertEquals("box", known.get(KnownHost.multiRouteId("h-999"))!!.label)
        assertTrue(known.check(KnownHost.multiRouteId("h-999"), "ssh-ed25519", blob) is HostKeyCheck.Match)
    }

    @Test fun carryNeverOverwritesADifferentKeyOrInventsOne() {
        val known = store()
        val quick = Host(id = "quick-a", name = "", hostname = "a.example.test", username = "dev")
        val saved = quick.copy(id = "h-a", keyIdentity = "host:h-a")
        assertFalse("nothing trusted on the quick tab", carryTrust(known, quick, saved))
        assertNull(known.get("host:h-a"))
        known.trust(KnownHost.idFor(quick), "ssh-ed25519", blob, "q")
        known.trust("host:h-a", "ssh-ed25519", other, "saved")
        assertFalse(carryTrust(known, quick, saved))
        assertTrue(known.check("host:h-a", "ssh-ed25519", other) is HostKeyCheck.Match)
    }

    @Test fun tmuxProbeCacheSkipsHostsWithoutTmuxAndReusesFreshAnswers() {
        var now = 1_000_000L
        val c = Tmux.ProbeCache { now }
        val k = Tmux.hostKey("dev", "Box.example.test", 22)
        assertEquals("dev@box.example.test:22", k)
        assertNull("never probed", c.cached(k))
        c.record(k, "main:0:2\n", Tmux.parse("main:0:2\n"))
        assertEquals(listOf("main"), c.cached(k)!!.map { it.name })
        now += Tmux.REUSE_MS + 1
        assertNull("a minute later: probe again", c.cached(k))
        // no tmux on the server: never asked again this run
        val k2 = Tmux.hostKey("dev", "plain.example.test", 22)
        c.record(k2, Tmux.NO_TMUX + "\n", emptyList())
        now += 10 * Tmux.REUSE_MS
        assertEquals(emptyList<Tmux.Session>(), c.cached(k2))
        // a failed / timed-out probe isn't remembered
        val k3 = Tmux.hostKey("dev", "slow.example.test", 22)
        c.record(k3, null, emptyList())
        assertNull(c.cached(k3))
    }

    @Test fun noTmuxMarkerIsNeverASession() {
        assertTrue(Tmux.missing("@no-tmux\n"))
        assertFalse(Tmux.missing("main:1:3\n"))
        assertTrue(Tmux.parse("@no-tmux\n").isEmpty())
        assertTrue(Tmux.LIST_COMMAND.contains(Tmux.NO_TMUX))
    }
}
