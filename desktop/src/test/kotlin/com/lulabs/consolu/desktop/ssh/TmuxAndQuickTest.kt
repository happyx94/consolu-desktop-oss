package com.lulabs.consolu.desktop.ssh

import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.desktop.session.TabRestore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TmuxAndQuickTest {
    @Test fun parsesFormattedTmuxLs() {
        val out = "main:1:3\nagents:0:2\r\n\nweird name x:0:1\n"
        val l = Tmux.parse(out)
        assertEquals(listOf("main", "agents", "weird name x"), l.map { it.name })
        assertEquals(Tmux.Session("main", 1, 3), l[0])
        // detached first (the ones worth attaching)
        assertEquals(listOf("agents", "weird name x", "main"), Tmux.order(l).map { it.name })
    }

    @Test fun parsesPlainTmuxLsAndJunk() {
        val out = "0: 1 windows (created Sat Dec 26 10:00:00 2026)\nwork: 2 windows (created Sat Dec 26 10:00:00 2026) (attached)\n" +
            "no server running on /tmp/tmux-1000/default\nerror connecting to /tmp/tmux\n"
        val l = Tmux.parse(out)
        assertEquals(listOf("0", "work"), l.map { it.name })
        assertEquals(1, l[1].attached)
        assertTrue(Tmux.parse("").isEmpty())
        assertTrue(Tmux.parse("sh: tmux: not found").isEmpty())
    }

    @Test fun attachCommandQuotesTheName() {
        assertEquals("tmux attach -t 'main'", Tmux.attachCommand("main"))
        assertEquals("tmux attach -t 'it'\\''s; rm -rf x'", Tmux.attachCommand("it's; rm -rf x"))
        assertTrue(Tmux.LIST_COMMAND.startsWith("sh -c 'command -v tmux"))
        // one single-quoted sh -c script (no other single quotes inside), so any login shell (fish too) hands it over as is
        assertEquals(2, Tmux.LIST_COMMAND.count { it == '\'' })
        if (java.io.File("/bin/sh").canExecute()) {
            val p = ProcessBuilder("sh", "-c", Tmux.LIST_COMMAND).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            assertEquals(0, p.waitFor())
            assertTrue(out, out.isEmpty() || out.trim() == Tmux.NO_TMUX || Tmux.parse(out).isNotEmpty() || out.isBlank())
        }
    }

    @Test fun quickConnectLabelsAndDefaults() {
        val prev = System.getProperty("user.name")
        try {
            System.setProperty("user.name", "CORP\\pat")
            assertEquals("pat", QuickDefaults.osUser())
            assertEquals("pat@box.example.org:22", QuickDefaults.label(QuickDefaults.parse("box.example.org")!!))
            assertEquals("me@box.example.org:2222", QuickDefaults.label(QuickDefaults.parse("me@box.example.org:2222")!!))
            assertEquals("me@[2001:db8::1]:22", QuickDefaults.label(QuickDefaults.parse("me@[2001:db8::1]")!!))
            assertEquals("me@box:2200", QuickDefaults.label(QuickDefaults.parse("ssh -p 2200 me@box")!!))
            assertEquals(null, QuickDefaults.parse("me@"))
            val dir = Files.createTempDirectory("k15-quick").toFile()
            try {
                val keys = KeyFixtures.stores(dir).keys
                val t = QuickDefaults.parse("box.example.org")!!
                val h0 = QuickDefaults.host(t, "q1", 1L, keys)
                assertEquals("pat", h0.username)
                assertEquals(HostAuth.AskEveryTime, h0.auth) // no key → Ask (tries the agent first)
                keys.add(SshKeys.generate(comment = "a"), "laptop", "generated", false)
                val ed = keys.add(SshKeys.generate(comment = "b"), "id_ed25519", "imported", false)
                assertEquals(HostAuth.Key(ed.id), QuickDefaults.host(t, "q2", 1L, keys).auth)
            } finally { dir.deleteRecursively() }
        } finally { System.setProperty("user.name", prev) }
    }

    @Test fun restoreStateRoundTripsWithoutSecrets() {
        val s = TabRestore.State(true, listOf(
            TabRestore.Entry("h1", routeId = "r2", title = "agents", tmuxSession = "work"),
            TabRestore.Entry("h1", duplicate = true),
            TabRestore.Entry("h2"),
        ), active = 2)
        val json = TabRestore.encode(s)
        assertEquals(s, TabRestore.decode(json))
        for (bad in listOf("password", "secret", "passphrase", "token")) assertFalse(json.lowercase().contains(bad))
        // damaged / odd files fall back safely
        assertEquals(TabRestore.State(), TabRestore.decode("{not json"))
        assertEquals(0, TabRestore.decode("""{"enabled":true,"active":9,"tabs":[{"host":"a"},{"nohost":1},{"host":""}]}""").let { it.tabs.size - 1 })
        assertEquals(0, TabRestore.decode("""{"enabled":true,"active":9,"tabs":[{"host":"a"}]}""").active)
        assertEquals(false, TabRestore.decode("""{"enabled":false}""").enabled)
        assertEquals(TabRestore.MAX_TABS, TabRestore.decode(TabRestore.encode(TabRestore.State(true, List(50) { TabRestore.Entry("h$it") }, 0))).tabs.size)
    }

    @Test fun restoreFileAndToggle() {
        val dir = Files.createTempDirectory("k15-tabs").toFile()
        try {
            assertEquals(TabRestore.State(), TabRestore.load(dir)) // on by default, nothing to reopen
            TabRestore.save(dir, TabRestore.State(true, listOf(TabRestore.Entry("h1")), 0))
            assertEquals(1, TabRestore.load(dir).tabs.size)
            TabRestore.setEnabled(dir, false)
            assertEquals(TabRestore.State(false), TabRestore.load(dir))
            TabRestore.setEnabled(dir, true)
            assertTrue(TabRestore.load(dir).enabled)
        } finally { dir.deleteRecursively() }
    }
}
