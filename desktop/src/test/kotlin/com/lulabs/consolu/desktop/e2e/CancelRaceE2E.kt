package com.lulabs.consolu.desktop.e2e

import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.AccessAuth
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Json
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.data.Sealed
import com.lulabs.consolu.data.VaultCipher
import com.lulabs.consolu.desktop.api.ShellCallbacks
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.term.SshTtyConnector
import com.lulabs.consolu.service.Prompt
import com.lulabs.consolu.service.SessionState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.swing.SwingUtilities

/**
 * 0.1.4 Cancel (the chrome row's Cancel / Ctrl+Shift+D while connecting) racing the connect itself, on the test bed:
 * cancel at many points of a Direct and an Access connect, then check the tab stays disconnected, no shell turns up
 * later, the registry holds no session and the process holds no extra sockets. Also: a just-opened tab never reads
 * DISCONNECTED on its way to CONNECTED (the stale-snapshot fix). Runs only with CONSOLU_E2E=1 on the test-bed host.
 */
class CancelRaceE2E {
    private val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    private lateinit var dir: File
    private lateinit var stores: AppStores
    private lateinit var engine: SessionEngine
    private val shells = LinkedBlockingQueue<Pair<Tab, SshTtyConnector>>()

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
        assumeTrue("test-bed secrets missing", File(secrets, "id_ed25519").isFile)
        dir = Files.createTempDirectory("consolu-e2e-cancel").toFile()
        stores = AppStores(dir, Notifier { it.run() }, MemCipher(), "e2e")
        engine = SessionEngine(stores, object : ShellCallbacks {
            override fun openBrowser(url: String) {}
            override fun notify(message: String) {}
        }, withUi = false)
        engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
        engine.onShell = { t, c -> shells.add(t to c) }
    }

    @After fun tearDown() {
        if (::engine.isInitialized) engine.shutdown()
        if (::dir.isInitialized) dir.deleteRecursively()
    }

    private fun keyId(): String {
        val raw = File(secrets, "id_ed25519").readBytes()
        try {
            val r = SshKeys.import(raw) as? KeyImportResult.Ok ?: throw AssertionError("bed key did not import")
            return stores.keys.add(r.material, "e2e", origin = "import", hadPassphrase = false).id
        } finally { raw.fill(0) }
    }

    private fun directHost() = stores.hosts.save(Host(id = "e2e-cancel-direct", name = "", hostname = "127.0.0.1", port = 2222,
        username = "consolu", auth = HostAuth.Key(keyId())))

    private fun accessHost(): Host {
        val o = Json.parseObject(File(secrets, "cf_service_token.json").readText())
        val cfHost = CF_HOST
        val id = (o["client_id"] as String).toCharArray()
        val secret = (o["client_secret"] as String).toCharArray()
        val tok = try { stores.cfIdentities.addServiceToken("e2e", cfHost, id, secret) } finally { id.fill(' '); secret.fill(' ') }
        return stores.hosts.save(Host(id = "e2e-cancel-cf", name = "", hostname = cfHost, port = 22, username = "consolu",
            auth = HostAuth.Key(keyId()), route = Route.CloudflareAccess(cfHost, AccessAuth.ServiceToken(tok.id))))
    }

    private fun sockets(): Int = File("/proc/self/fd").listFiles().orEmpty().count { f ->
        try { Files.readSymbolicLink(f.toPath()).toString().startsWith("socket:") } catch (_: Exception) { false }
    }

    private fun waitFor(timeoutMs: Long, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(25) }
        throw AssertionError("timed out: $what")
    }

    /** Opens [host], cancels after [delayMs], then checks nothing comes back to life. */
    private fun cancelAt(host: Host, delayMs: Long, settleMs: Long) {
        lateinit var tab: Tab
        SwingUtilities.invokeAndWait { tab = engine.openTab(host) }
        Thread.sleep(delayMs)
        val stateAtCancel = tab.state
        SwingUtilities.invokeAndWait { engine.disconnect(tab.id) }
        Thread.sleep(settleMs)
        // a shell that won the race must be closed, never handed on as live
        shells.poll()?.let { (_, c) ->
            // drain what arrived before the cancel (banner, prompt); the stream must then end
            val eof = java.util.concurrent.CountDownLatch(1)
            Thread {
                val buf = CharArray(4096)
                try { while (c.read(buf, 0, buf.size) >= 0) { } } catch (_: Exception) { }
                eof.countDown()
            }.apply { isDaemon = true; start() }
            assertTrue("shell stream did not end after cancel at $delayMs ms (was $stateAtCancel)", eof.await(5, TimeUnit.SECONDS))
        }
        SwingUtilities.invokeAndWait {
            assertEquals("tab state after cancel at $delayMs ms (was $stateAtCancel)", TabState.DISCONNECTED, tab.state)
            assertNull(tab.sessionId)
        }
        val live = engine.registry.sessions().filter { it.state != SessionState.DISCONNECTED && it.state != SessionState.FAILED }
        assertTrue("registry still has live sessions after cancel at $delayMs ms: ${live.map { it.state }}", live.isEmpty())
        println("E2E[cancel] PASS ${host.id} cancel at $delayMs ms (state then: $stateAtCancel)")
        SwingUtilities.invokeAndWait { engine.close(tab.id) }
    }

    @Test fun cancelDirectAtManyPoints() {
        val h = directHost()
        // warm up (host key trusted, classes loaded) so the race windows below are the real ones
        lateinit var warm: Tab
        SwingUtilities.invokeAndWait { warm = engine.openTab(h) }
        shells.poll(60, TimeUnit.SECONDS) ?: throw AssertionError("warm-up: no shell")
        SwingUtilities.invokeAndWait { engine.close(warm.id) }
        Thread.sleep(500)
        val base = sockets()
        for (d in listOf(0L, 5L, 20L, 50L, 100L, 150L, 250L, 400L, 700L)) cancelAt(h, d, settleMs = 1500)
        waitFor(10_000, "sockets back to baseline ($base, now ${sockets()})") { sockets() <= base }
    }

    @Test fun cancelAccessAtManyPoints() {
        val h = accessHost()
        lateinit var warm: Tab
        SwingUtilities.invokeAndWait { warm = engine.openTab(h) }
        shells.poll(90, TimeUnit.SECONDS) ?: throw AssertionError("warm-up: no shell; state=${warm.state} failure=${warm.info?.failure}")
        SwingUtilities.invokeAndWait { engine.close(warm.id) }
        Thread.sleep(1000)
        val base = sockets()
        for (d in listOf(0L, 100L, 400L, 900L, 1600L, 2500L)) cancelAt(h, d, settleMs = 4000)
        waitFor(20_000, "sockets back to baseline ($base, now ${sockets()})") { sockets() <= base }
    }

    @Test fun justOpenedTabNeverReadsDisconnected() {
        val h = directHost()
        lateinit var tab: Tab
        val seen = LinkedHashSet<TabState>()
        SwingUtilities.invokeAndWait { tab = engine.openTab(h) }
        val end = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < end) {
            SwingUtilities.invokeAndWait { seen += tab.state }
            if (tab.state == TabState.CONNECTED) break
            Thread.sleep(5)
        }
        assertTrue("states seen: $seen", TabState.CONNECTED in seen && TabState.DISCONNECTED !in seen)
        println("E2E[stale] PASS states on the way up: $seen")
        SwingUtilities.invokeAndWait { engine.close(tab.id) }
    }

    private companion object { val CF_HOST: String = System.getenv("CONSOLU_IT_CF_HOST") ?: "ssh-test.example.com" }
}
