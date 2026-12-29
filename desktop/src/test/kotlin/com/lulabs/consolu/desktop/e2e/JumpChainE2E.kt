package com.lulabs.consolu.desktop.e2e

import com.lulabs.consolu.core.fwd.ForwardState
import com.lulabs.consolu.core.fwd.ForwardStatus
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.data.Sealed
import com.lulabs.consolu.data.VaultCipher
import com.lulabs.consolu.desktop.api.ShellCallbacks
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.cardFor
import com.lulabs.consolu.desktop.term.SshTtyConnector
import com.lulabs.consolu.service.AgentAuth
import com.lulabs.consolu.service.FailureCause
import com.lulabs.consolu.service.Prompt
import com.lulabs.consolu.service.SessionState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 0.1.21 jump chains and the agent-key retry against the test bed: bed sshd (127.0.0.1:2222, through a relay this test
 * can cut) → the hop container (hopper) → the bed again by its network name. Shell, a forward, SFTP and reconnect go
 * through the chain; a broken hop is named; a loop never dials. `CONSOLU_E2E=1 ./gradlew :desktop:test --tests '*JumpChainE2E*'`
 */
class JumpChainE2E {
    private val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    private lateinit var dir: File
    private lateinit var stores: AppStores
    private lateinit var engine: SessionEngine
    private lateinit var proxy: ReconnectE2E.CutProxy
    private val shells = LinkedBlockingQueue<Pair<Tab, SshTtyConnector>>()
    private val passwordPrompts = LinkedBlockingQueue<String>()
    /** hop label → whether its password sheet offered Remember */
    private val rememberOffered = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private class MemCipher : VaultCipher {
        override val keyAlias = "e2e_memory_key"
        private var key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        override fun seal(plain: ByteArray, aad: ByteArray): Sealed {
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv)); c.updateAAD(aad)
            return Sealed(iv, c.doFinal(plain))
        }
        override fun open(sealed: Sealed, aad: ByteArray): ByteArray {
            val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed.iv)); c.updateAAD(aad)
            return c.doFinal(sealed.ciphertext)
        }
        override fun destroyKey() { key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() }
    }

    @Before fun setUp() {
        assumeTrue("set CONSOLU_E2E=1 on the test-bed host", System.getenv("CONSOLU_E2E") == "1")
        assumeTrue("test-bed secrets missing", File(secrets, "id_ed25519").isFile && File(secrets, "id_ed25519_hop").isFile)
        dir = Files.createTempDirectory("consolu-e2e-jump").toFile()
        stores = AppStores(dir, Notifier { it.run() }, MemCipher(), "e2e")
        engine = SessionEngine(stores, object : ShellCallbacks {
            override fun openBrowser(url: String) {}
            override fun notify(message: String) {}
        }, withUi = false)
        engine.prompts.auto = { p ->
            when (p) {
                is Prompt.HostKey -> { p.accept(); true }
                is Prompt.Password -> {
                    passwordPrompts.add(p.hop?.label ?: "target")
                    rememberOffered[p.hop?.label ?: "target"] = p.canRemember
                    val f = File(secrets, "consolupw.pass")
                    if (p.hop != null && f.isFile) { val pw = f.readText().trim().toCharArray(); p.submit(pw, save = false); pw.fill(' '); true }
                    else { p.cancel(); true }
                }
                else -> false
            }
        }
        engine.onShell = { t, c -> shells.add(t to c) }
        proxy = ReconnectE2E.CutProxy(2222)
    }

    @After fun tearDown() {
        AgentAuth.source = null
        if (::engine.isInitialized) engine.shutdown()
        if (::proxy.isInitialized) proxy.close()
        if (::dir.isInitialized) dir.deleteRecursively()
    }

    private fun keyId(file: String, name: String): String {
        val raw = File(secrets, file).readBytes()
        try {
            val r = SshKeys.import(raw) as? KeyImportResult.Ok ?: throw AssertionError("$file did not import")
            return stores.keys.add(r.material, name, origin = "import", hadPassphrase = false).id
        } finally { raw.fill(0) }
    }

    private fun step(name: String, block: () -> Unit) {
        val t0 = System.nanoTime()
        try { block(); println("E2E[jump] PASS $name (${(System.nanoTime() - t0) / 1_000_000} ms)") }
        catch (e: Throwable) { println("E2E[jump] FAIL $name: ${e.message}"); throw e }
    }

    private fun waitFor(timeoutMs: Long, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(50) }
        throw AssertionError("timed out: $what")
    }

    private fun ui(r: () -> Unit) = javax.swing.SwingUtilities.invokeAndWait(r)

    private class Reader(val c: SshTtyConnector) {
        val sb = StringBuilder()
        init {
            Thread {
                val buf = CharArray(4096)
                try { while (true) { val n = c.read(buf, 0, buf.size); if (n < 0) break; synchronized(sb) { sb.append(buf, 0, n) } } } catch (_: Exception) { }
            }.apply { isDaemon = true; start() }
        }
        fun until(token: String, timeoutMs: Long = 20_000) {
            val end = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < end) { if (synchronized(sb) { sb.contains(token) }) return; Thread.sleep(30) }
            throw AssertionError("no '$token' in shell output: ${synchronized(sb) { sb.takeLast(300) }}")
        }
    }

    private fun open(h: Host): Pair<Tab, Reader> {
        lateinit var tab: Tab
        ui { tab = engine.openTab(h) }
        val (_, c) = shells.poll(60, TimeUnit.SECONDS) ?: throw AssertionError("no shell; state=${tab.state} failure=${tab.info?.failure} ${tab.info?.netCode} hop=${tab.info?.hop?.index}")
        waitFor(10_000, "connected") { tab.state == TabState.CONNECTED }
        return tab to Reader(c)
    }

    private fun openFailing(h: Host): Tab {
        lateinit var tab: Tab
        ui { tab = engine.openTab(h) }
        waitFor(60_000, "failed") { tab.state == TabState.FAILED && tab.info?.state == SessionState.FAILED }
        return tab
    }

    private fun nextShell(tab: Tab, timeoutMs: Long = 60_000): Reader {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val (t, c) = shells.poll(500, TimeUnit.MILLISECONDS) ?: continue
            if (t === tab) return Reader(c)
        }
        throw AssertionError("no new shell; state=${tab.info?.state} failure=${tab.info?.failure}")
    }

    private fun bed(id: String = "jb-bed", name: String = "bed") = stores.hosts.save(Host(id = id, name = name, hostname = "127.0.0.1",
        port = proxy.port, username = "consolu", auth = HostAuth.Key(keyId("id_ed25519", "bed")), tmuxAutoAttach = false))

    private fun hop(id: String = "jb-hop", name: String = "hop", hostname: String = HOP) = stores.hosts.save(Host(id = id, name = name,
        hostname = hostname, port = 22, username = "hopper", auth = HostAuth.Key(keyId("id_ed25519_hop", "hop")), tmuxAutoAttach = false,
        keepAliveSec = 15))

    private fun target(via: List<String>, id: String = "jb-target", name: String = "inner") = stores.hosts.save(Host(id = id, name = name,
        hostname = BED_NAME, port = 22, username = "consolu", auth = HostAuth.Key(keyId("id_ed25519", "target")), tmuxAutoAttach = false,
        autoReconnect = true, route = Route.Jump(via)))

    private fun echo(port: Int) {
        val payload = ByteArray(32 * 1024).also { SecureRandom().nextBytes(it) }
        Socket().use { so ->
            so.connect(InetSocketAddress("127.0.0.1", port), 5000); so.soTimeout = 10_000
            val w = Thread { so.getOutputStream().write(payload); so.getOutputStream().flush() }.apply { start() }
            val got = ByteArray(payload.size); var n = 0
            while (n < got.size) { val k = so.getInputStream().read(got, n, got.size - n); if (k < 0) break; n += k }
            w.join(5000)
            assertEquals(payload.size, n); assertTrue(payload.contentEquals(got))
        }
    }

    @Test fun twoHopSavedChainCarriesShellForwardSftpAndReconnects() {
        val b = bed(); val hp = hop()
        val t = target(listOf(b.id, hp.id))
        lateinit var tab: Tab
        step("2-hop chain connects: shell on the target, through both hops") {
            val (tb, r) = open(t); tab = tb
            r.until("$")
            r.c.write("echo WHO_\$(id -un)_\$(hostname)_\$((6*7))\r"); r.until("WHO_consolu_")
            r.until("_42")
            assertTrue("one TCP link to hop 1 (${proxy.accepted.get()})", proxy.accepted.get() == 1)
        }
        val port = ServerSocket(0).use { it.localPort }
        step("a local forward through the chain carries bytes") {
            val st = AtomicReference<ForwardStatus>(); val l = CountDownLatch(1)
            engine.forwards.start(tab.sessionId!!, ForwardSpec("e2e-j-l", ForwardKind.LOCAL, port, SessionEngineE2E.ECHO, 7777)) { st.set(it); l.countDown() }
            assertTrue(l.await(20, TimeUnit.SECONDS)); assertEquals(ForwardState.LISTENING, st.get().state)
            echo(port)
        }
        step("SFTP through the chain lists the target's home") {
            lateinit var s: com.lulabs.consolu.desktop.sftp.SftpSession
            ui { s = engine.files(tab)!! }
            waitFor(30_000, "sftp open") { s.fs != null }
            val name = "e2e-jump-" + System.currentTimeMillis().toString(36)
            s.fs!!.mkdir(name)
            assertTrue("made through the chain", s.fs!!.list(".").any { it.name == name })
            s.fs!!.rmdir(name)
            assertTrue(s.fs!!.list(".").none { it.name == name })
        }
        step("hop 1 drops → the whole chain reconnects on its own, forward comes back") {
            proxy.cut()
            waitFor(15_000, "reconnecting") { tab.info?.state != SessionState.CONNECTED }
            val r2 = nextShell(tab)
            waitFor(30_000, "connected again") { tab.state == TabState.CONNECTED }
            r2.until("$"); r2.c.write("echo BACK_\$((40+2))\r"); r2.until("BACK_42")
            waitFor(20_000, "forward listening") { engine.forwards.list(tab.sessionId!!).any { it.spec.id == "e2e-j-l" && it.state == ForwardState.LISTENING } }
            var ok = false
            val end = System.currentTimeMillis() + 15_000
            while (!ok && System.currentTimeMillis() < end) { ok = try { echo(port); true } catch (_: Throwable) { Thread.sleep(300); false } }
            assertTrue("bytes through the forward after reconnect", ok)
        }
    }

    @Test fun inlineHopAsksForItsOwnPassword() {
        val hp = hop()
        // hop 1 typed inline (a password user on the bed, not saved anywhere), hop 2 a saved host with its own key
        val t = target(listOf("ssh://consolupw@127.0.0.1:${proxy.port}", hp.id))
        assumeTrue("bed password missing", File(secrets, "consolupw.pass").isFile)
        step("inline hop 1 + saved hop 2 (password asked for the inline hop, not the target)") {
            val (_, r) = open(t)
            r.until("$"); r.c.write("echo INL_\$(id -un)\r"); r.until("INL_consolu")
            val asked = passwordPrompts.toList()
            assertTrue("password asked for the inline hop: $asked", asked.any { it.contains("consolupw") })
            assertTrue("never for the target: $asked", "target" !in asked)
            // nothing is saved for an inline hop, so its sheet doesn't offer Remember
            val inl = rememberOffered.entries.filter { it.key.contains("consolupw") }
            assertTrue("inline hop sheet seen: $rememberOffered", inl.isNotEmpty())
            assertTrue("no Remember on the inline hop's sheet: $rememberOffered", inl.none { it.value })
        }
    }

    @Test fun aFailingHopIsNamedWithItsPlace() {
        val b = bed()
        val bad = hop(id = "jb-bad", name = "gateway-b", hostname = "consolu-testbed-nohost")
        val t = target(listOf(b.id, bad.id))
        step("hop 2 can't be reached → FAILED on hop 2 of 2, card says so") {
            val tab = openFailing(t)
            val h = tab.info?.hop
            assertNotNull("failure attributed to a hop (${tab.info?.failure} ${tab.info?.netCode})", h)
            assertEquals(2, h!!.index); assertEquals(2, h.count); assertEquals("jb-bad", h.host.id)
            val card = cardFor(engine, tab)!!
            val prefix = tr("session.hop_failed", "gateway-b", 2, 2, "").trimEnd()
            assertTrue("card title: ${card.title}", card.title.startsWith(prefix))
        }
        step("negative control: the same chain with the good hop connects, no hop on the info") {
            val good = hop()
            val (tab, r) = open(target(listOf(b.id, good.id), id = "jb-target2"))
            r.until("$")
            assertEquals(null, tab.info?.failure)
        }
    }

    @Test fun aLoopNeverDials() {
        val b = bed()
        val x = stores.hosts.save(Host(id = "jl-x", name = "x", hostname = "x.invalid", username = "u", route = Route.Jump(listOf("jl-y"))))
        val y = stores.hosts.save(Host(id = "jl-y", name = "y", hostname = "y.invalid", username = "u", route = Route.Jump(listOf(b.id, "jl-x"))))
        step("x → y → x: refused with jump_loop before any connection") {
            val before = proxy.accepted.get()
            val tab = openFailing(x)
            assertEquals(FailureCause.JUMP_INVALID, tab.info?.failure)
            assertEquals("jump_loop", tab.info?.netCode)
            Thread.sleep(500)
            assertEquals("nothing dialled", before, proxy.accepted.get())
            assertTrue(y.id.isNotEmpty())
        }
    }

    /** OpenSSH ends sign-in after MaxAuthTries (bed: 6); the good agent key sits 8th. One reconnect offers the rest. */
    @Test fun agentKeysPastMaxAuthTriesGetOneMoreTry() {
        val tmp = Files.createTempDirectory(dir.toPath(), "agent").toFile()
        fun agentWith(bad: Int): com.jcraft.jsch.IdentityRepository {
            val j = com.jcraft.jsch.JSch()
            repeat(bad) { i ->
                val f = File(tmp, "bad$i")
                if (!f.isFile) {
                    val p = ProcessBuilder("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-C", "e2e-bad", "-f", f.path).redirectErrorStream(true).start()
                    assertTrue(p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0)
                }
                j.addIdentity(f.path)
            }
            j.addIdentity(File(secrets, "id_ed25519").path)
            return j.identityRepository
        }
        fun agentHost(id: String) = stores.hosts.save(Host(id = id, name = id, hostname = "127.0.0.1", port = proxy.port,
            username = "consolu", auth = HostAuth.Key(AgentAuth.KEY_ID), tmuxAutoAttach = false, autoReconnect = false))
        step("7 unauthorised agent keys, then the good one: connects after exactly one retry") {
            val repo = agentWith(7)
            AgentAuth.source = AgentAuth.Source { repo }
            val before = proxy.accepted.get()
            val (_, r) = open(agentHost("ag-ok"))
            r.until("$")
            assertEquals("two TCP connections (first window, then the rest)", 2, proxy.accepted.get() - before)
        }
        step("negative control: the good key 13th (past both windows) still fails, after one retry only") {
            val repo = agentWith(12)
            AgentAuth.source = AgentAuth.Source { repo }
            val before = proxy.accepted.get()
            val tab = openFailing(agentHost("ag-far"))
            assertTrue("auth failure (${tab.info?.failure})", tab.info?.failure?.name?.startsWith("AUTH") == true)
            Thread.sleep(1_000)
            assertEquals("one retry, no loop", 2, proxy.accepted.get() - before)
        }
        step("negative control: 5 keys (one window) never needs a retry") {
            val repo = agentWith(4)
            AgentAuth.source = AgentAuth.Source { repo }
            val before = proxy.accepted.get()
            open(agentHost("ag-small")).second.until("$")
            assertEquals(1, proxy.accepted.get() - before)
        }
    }

    companion object {
        const val HOP = "consolu-testbed-hop"
        /** The bed's sshd by its name on the test-bed network (what the hop container dials). */
        const val BED_NAME = "consolu-testbed"
    }
}
