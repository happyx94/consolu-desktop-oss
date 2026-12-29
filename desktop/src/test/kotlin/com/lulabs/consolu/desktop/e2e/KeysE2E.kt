package com.lulabs.consolu.desktop.e2e

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.desktop.api.ShellCallbacks
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.SessionExtras
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.TabRestore
import com.lulabs.consolu.desktop.ssh.DotSsh
import com.lulabs.consolu.desktop.ssh.KeyFixtures
import com.lulabs.consolu.desktop.ssh.SshAgents
import com.lulabs.consolu.desktop.ssh.Tmux
import com.lulabs.consolu.desktop.term.SshTtyConnector
import com.lulabs.consolu.service.AgentAuth
import com.lulabs.consolu.service.Prompt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities

/**
 * 0.1.15 keys / sessions lane against the test bed (CONSOLU_E2E=1 on the build host): a key imported from a temp
 * HOME/.ssh signs in; a passphrase-protected copy imports with its passphrase; the SSH agent signs in (and keeps its
 * keys); tmux sessions are found and attached; per-host tmux auto-attach; quick connect + Save host; tabs reopen after
 * a restart. The bed key is only ever copied into temp folders and never printed.
 */
class KeysE2E {
    private val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    private lateinit var root: File
    private lateinit var ssh: File
    private lateinit var stores: AppStores
    private val engines = ArrayList<SessionEngine>()
    private val shells = LinkedBlockingQueue<Pair<Tab, SshTtyConnector>>()
    private val notes = ArrayList<String>()
    private var agent: Process? = null

    @Before fun setUp() {
        assumeTrue("set CONSOLU_E2E=1 on the test-bed host", System.getenv("CONSOLU_E2E") == "1")
        assumeTrue("test-bed secrets missing", File(secrets, "id_ed25519").isFile)
        assumeTrue("ssh-keygen needed", KeyFixtures.hasKeygen)
        root = Files.createTempDirectory("k15-e2e").toFile()
        ssh = File(root, ".ssh").apply { mkdirs() }
        stores = KeyFixtures.stores(File(root, "data").apply { mkdirs() })
    }

    @After fun tearDown() {
        engines.forEach { try { it.shutdown() } catch (_: Exception) { } }
        AgentAuth.source = null
        SshAgents.socketOverride = null
        agent?.let { it.destroy(); it.waitFor(5, TimeUnit.SECONDS); if (it.isAlive) it.destroyForcibly() }
        if (::root.isInitialized) root.deleteRecursively()
        notes.forEach { println("E2E note: $it") }
    }

    private fun engine(): SessionEngine = SessionEngine(stores, object : ShellCallbacks {
        override fun openBrowser(url: String) {}
        override fun notify(message: String) { synchronized(notes) { notes.add("notify: $message") } }
    }, withUi = false).also { e ->
        e.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
        e.onShell = { t, c -> shells.add(t to c) }
        engines.add(e)
    }

    /** The bed key copied to [f] (0600) with its .pub; [pass] re-encrypts the copy. */
    private fun bedKeyAt(f: File, pass: String = "") {
        File(secrets, "id_ed25519").copyTo(f, overwrite = true)
        try { Files.setPosixFilePermissions(f.toPath(), setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)) } catch (_: Exception) { }
        val (rc, out) = KeyFixtures.run("ssh-keygen", "-y", "-f", f.path)
        check(rc == 0) { "ssh-keygen -y failed" }
        File(f.path + ".pub").writeText(out.trim() + " bed@test\n")
        if (pass.isNotEmpty()) check(KeyFixtures.run("ssh-keygen", "-q", "-p", "-N", pass, "-P", "", "-f", f.path).first == 0)
    }

    private fun bedHost(id: String, auth: HostAuth, tmux: Boolean? = null, session: String? = null) =
        stores.hosts.save(Host(id = id, name = "", hostname = "127.0.0.1", port = 2222, username = "consolu", auth = auth, tmuxAutoAttach = tmux, tmuxSession = session))

    private fun step(name: String, block: () -> Unit) {
        val t0 = System.nanoTime()
        try { block(); println("E2E[keys] PASS $name (${(System.nanoTime() - t0) / 1_000_000} ms)") }
        catch (e: Throwable) { println("E2E[keys] FAIL $name: ${e.message}"); throw e }
    }

    private fun waitFor(ms: Long, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(50) }
        throw AssertionError("timed out: $what")
    }

    private class Reader(val c: SshTtyConnector) {
        val sb = StringBuilder()
        init {
            Thread {
                val buf = CharArray(4096)
                try { while (true) { val n = c.read(buf, 0, buf.size); if (n < 0) break; synchronized(sb) { sb.append(buf, 0, n) } } } catch (_: Exception) { }
            }.apply { isDaemon = true; start() }
        }
        fun text() = synchronized(sb) { sb.toString() }
        fun until(token: String, ms: Long = 20_000): String {
            val end = System.currentTimeMillis() + ms
            while (System.currentTimeMillis() < end) { val s = text(); if (s.contains(token)) return s; Thread.sleep(30) }
            throw AssertionError("no '$token' in shell output (tail: ${text().takeLast(160).replace(Regex("[\\x00-\\x1f]"), ".")})")
        }
    }

    /** Opens [host] in [e] and returns its tab + a reader on its shell (after an echo round trip). */
    private fun connect(e: SessionEngine, host: Host): Triple<Tab, SshTtyConnector, Reader> {
        lateinit var tab: Tab
        SwingUtilities.invokeAndWait { tab = e.openTab(host) }
        val (t, c) = shells.poll(60, TimeUnit.SECONDS) ?: throw AssertionError("no shell; state=${tab.state} failure=${tab.info?.failure}")
        assertTrue(t === tab)
        waitFor(10_000, "CONNECTED") { tab.state == TabState.CONNECTED }
        val rd = Reader(c)
        c.write("echo K15_\$((20+22))_OK\r")
        rd.until("K15_42_OK")
        return Triple(tab, c, rd)
    }

    @Test fun importFromDotSshThenConnect() {
        bedKeyAt(File(ssh, "id_ed25519"))
        File(ssh, "known_hosts").writeText("junk\n")
        val prev = System.getProperty("consolu.sshDir")
        try {
            System.setProperty("consolu.sshDir", ssh.path)
            lateinit var report: DotSsh.Report
            step("scan + import from temp .ssh") {
                report = DotSsh.importInto(stores.keys, DotSsh.scan())
                assertEquals(listOf("id_ed25519"), report.added)
                assertEquals(stores.keys.all().single().id, DotSsh.defaultKeyId(stores.keys))
                assertTrue(DotSsh.importInto(stores.keys, DotSsh.scan()).added.isEmpty())
            }
            step("connect with the imported key") {
                val (tab, _, _) = connect(engine(), bedHost("k15-imp", HostAuth.Key(DotSsh.defaultKeyId(stores.keys)!!)))
                assertEquals(TabState.CONNECTED, tab.state)
            }
        } finally { if (prev == null) System.clearProperty("consolu.sshDir") else System.setProperty("consolu.sshDir", prev) }
    }

    @Test fun encryptedKeyAsksPassphraseOnceThenConnects() {
        bedKeyAt(File(ssh, "id_ed25519"), pass = KeyFixtures.PASS)
        lateinit var keyId: String
        step("encrypted key: locked, wrong passphrase, right passphrase") {
            val r = DotSsh.importInto(stores.keys, DotSsh.scan(ssh))
            assertTrue(r.added.isEmpty())
            val c = r.locked.single()
            assertEquals(DotSsh.Kind.ENCRYPTED, c.kind)
            assertTrue(DotSsh.importOne(stores.keys, c, "wrong".toCharArray()) is DotSsh.One.WrongPassphrase)
            val ok = DotSsh.importOne(stores.keys, c, KeyFixtures.PASS.toCharArray()) as DotSsh.One.Added
            val e = stores.keys.all().single()
            assertTrue(e.hasPassphrase)
            assertEquals(c.publicFingerprint, ok.fingerprint)
            keyId = e.id
            // the store keeps the decrypted key only (no passphrase anywhere in the data folder)
            File(root, "data").walkTopDown().filter { it.isFile }.forEach { f -> assertTrue(f.name, !f.readText(Charsets.ISO_8859_1).contains(KeyFixtures.PASS)) }
        }
        step("connect without any prompt") {
            connect(engine(), bedHost("k15-enc", HostAuth.Key(keyId)))
        }
    }

    private fun startAgent(): String {
        val sock = File(root, "agent.sock").path
        agent = ProcessBuilder("ssh-agent", "-D", "-a", sock).redirectErrorStream(true).redirectOutput(File(root, "agent.log")).start()
        waitFor(5_000, "agent socket") { File(sock).exists() }
        val key = File(root, "agentkey").also { bedKeyAt(it) }
        val pb = ProcessBuilder("ssh-add", key.path).redirectErrorStream(true)
        pb.environment()["SSH_AUTH_SOCK"] = sock
        val p = pb.start(); p.inputStream.readBytes(); assertTrue(p.waitFor(10, TimeUnit.SECONDS)); assertEquals(0, p.exitValue())
        key.delete(); File(key.path + ".pub").delete()
        return sock
    }

    private fun agentKeyCount(sock: String): Int {
        val pb = ProcessBuilder("ssh-add", "-l").redirectErrorStream(true)
        pb.environment()["SSH_AUTH_SOCK"] = sock
        val p = pb.start(); val out = p.inputStream.bufferedReader().readText(); p.waitFor(10, TimeUnit.SECONDS)
        return out.lines().count { it.contains("SHA256:") }
    }

    @Test fun sshAgentSignsInAndKeepsItsKeys() {
        assumeTrue("ssh-agent needed", KeyFixtures.run("sh", "-c", "command -v ssh-agent && command -v ssh-add").first == 0)
        val sock = startAgent()
        SshAgents.socketOverride = sock
        SshAgents.install()
        step("agent detected") {
            val st = SshAgents.status()
            assertNotNull(st); assertEquals(1, st!!.keys)
            assertNotNull(SshAgents.repository())
        }
        step("host set to Use SSH agent connects (no key in Consolu)") {
            assertTrue(stores.keys.all().isEmpty())
            connect(engine(), bedHost("k15-agent", HostAuth.Key(AgentAuth.KEY_ID)))
        }
        step("host with no key set tries the agent first") {
            connect(engine(), bedHost("k15-ask", HostAuth.AskEveryTime))
        }
        step("the agent still holds its key") { assertEquals(1, agentKeyCount(sock)) }
        step("no agent → a clear key failure, not a hang") {
            SshAgents.socketOverride = File(root, "missing.sock").path
            val e = engine()
            lateinit var tab: Tab
            SwingUtilities.invokeAndWait { tab = e.openTab(bedHost("k15-noagent", HostAuth.Key(AgentAuth.KEY_ID))) }
            waitFor(30_000, "FAILED") { tab.state == TabState.FAILED }
            assertEquals(com.lulabs.consolu.service.FailureCause.KEY_UNUSABLE, tab.info?.failure)
        }
    }

    @Test fun tmuxSessionsFoundAttachedAndAutoAttach() {
        bedKeyAt(File(ssh, "id_ed25519"))
        DotSsh.importInto(stores.keys, DotSsh.scan(ssh))
        val keyId = stores.keys.all().single().id
        val e = engine()
        val name = "k15e2e" + System.currentTimeMillis().toString(36)
        val (tab, c, rd) = connect(e, bedHost("k15-tmux", HostAuth.Key(keyId)))
        try {
            step("tmux present in the bed") {
                c.write("command -v tmux >/dev/null && echo HAS_TMUX_\$((3*3))\r"); rd.until("HAS_TMUX_9")
                c.write("tmux new -d -s $name && echo TMUX_NEW_\$((4*4))\r"); rd.until("TMUX_NEW_16")
            }
            step("quiet probe on a separate exec channel lists it") {
                val got = LinkedBlockingQueue<List<Tmux.Session>>()
                SwingUtilities.invokeAndWait { SessionExtras.probeTmux(e, tab.sessionId!!) { got.add(it) } }
                val list = got.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("no probe result")
                assertTrue("sessions=$list", list.any { it.name == name })
            }
            step("attach types tmux attach -t into the shell") {
                c.write(Tmux.attachCommand(name) + "\r")
                Thread.sleep(1500)
                c.write("tmux display-message -p 'IN_#{session_name}_END'\r")
                rd.until("IN_${name}_END")
                c.write("tmux detach\r")
                Thread.sleep(800)
            }
        } finally {
            c.write("tmux kill-session -t $name 2>/dev/null; echo KILLED_\$((5*5))\r")
            try { rd.until("KILLED_25", 5_000) } catch (_: Throwable) { }
        }
        val auto = "k15auto" + System.currentTimeMillis().toString(36)
        step("per-host: on connect tmux new -A -s <name>") {
            val e2 = engine()
            val (_, c2, rd2) = connect(e2, bedHost("k15-tmux-auto", HostAuth.Key(keyId), tmux = true, session = auto))
            c2.write("tmux display-message -p 'AUTO_#{session_name}_END'\r")
            rd2.until("AUTO_${auto}_END")
            c2.write("tmux kill-session -t $auto\r")
        }
    }

    @Test fun quickConnectThenSaveHost() {
        bedKeyAt(File(ssh, "id_ed25519"))
        DotSsh.importInto(stores.keys, DotSsh.scan(ssh))
        val e = engine()
        step("quick connect uses id_ed25519 by default") {
            SwingUtilities.invokeAndWait { e.openQuick("consolu@127.0.0.1:2222") }
            val (t, _) = shells.poll(60, TimeUnit.SECONDS) ?: throw AssertionError("no shell")
            waitFor(10_000, "CONNECTED") { t.state == TabState.CONNECTED }
            assertEquals(HostAuth.Key(stores.keys.all().single().id), t.host.auth)
            assertEquals("consolu@127.0.0.1:2222", t.quickSpec)
            assertTrue(stores.hosts.all().isEmpty())
            SwingUtilities.invokeAndWait { assertTrue(SessionExtras.saveQuick(e, t)) }
            val saved = stores.hosts.all().single()
            assertEquals("127.0.0.1", saved.hostname); assertEquals(2222, saved.port); assertEquals("consolu", saved.username)
            assertNull(t.quickSpec)
        }
    }

    @Test fun tabsReopenAfterRestart() {
        bedKeyAt(File(ssh, "id_ed25519"))
        DotSsh.importInto(stores.keys, DotSsh.scan(ssh))
        val keyId = stores.keys.all().single().id
        val a = bedHost("k15-a", HostAuth.Key(keyId))
        val b = bedHost("k15-b", HostAuth.Key(keyId))
        val gone = bedHost("k15-gone", HostAuth.Key(keyId))
        val e1 = engine()
        lateinit var state: TabRestore.State
        step("run 1: three tabs, one renamed, one duplicated, b active") {
            connect(e1, a); connect(e1, gone); val (tb, _, _) = connect(e1, b)
            SwingUtilities.invokeAndWait {
                e1.renameTab(tb.id, "build box")
                e1.duplicate(tb.id)
                e1.activate(tb.id)
            }
            shells.poll(60, TimeUnit.SECONDS) ?: throw AssertionError("duplicate gave no shell")
            state = TabRestore.capture(e1, enabled = true)
            TabRestore.save(File(root, "data"), state)
            assertEquals(listOf("k15-a", "k15-gone", "k15-b", "k15-b"), state.tabs.map { it.hostId })
            assertEquals(2, state.active)
            e1.shutdown(); engines.remove(e1)
        }
        stores.hosts.remove(gone.id)
        step("run 2: hosts deleted meanwhile are skipped; only the active tab dials") {
            val e2 = engine()
            shells.clear()
            var n = 0
            SwingUtilities.invokeAndWait { n = e2.restore(TabRestore.load(File(root, "data"))) }
            assertEquals(3, n)
            val tabs = e2.tabObjects
            assertEquals(listOf("k15-a", "k15-b", "k15-b"), tabs.map { it.hostId })
            val active = tabs.single { it.id == e2.activeId }
            assertEquals("build box", active.title)
            assertEquals(2, tabs.count { it.pending })
            assertTrue(tabs.first().pending)
            val (t, _) = shells.poll(60, TimeUnit.SECONDS) ?: throw AssertionError("active tab didn't connect")
            assertTrue(t === active)
            waitFor(10_000, "active CONNECTED") { active.state == TabState.CONNECTED }
            assertTrue(tabs[2].dupNo > 0)
            SwingUtilities.invokeAndWait { e2.select(tabs.first().id) }
            val (t2, _) = shells.poll(60, TimeUnit.SECONDS) ?: throw AssertionError("selected tab didn't connect")
            assertTrue(t2 === tabs.first())
            assertTrue(tabs.none { it.pending && it === tabs.first() })
        }
    }
}
