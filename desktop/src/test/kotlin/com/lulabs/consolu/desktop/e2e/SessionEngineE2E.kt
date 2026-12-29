package com.lulabs.consolu.desktop.e2e

import com.lulabs.consolu.core.edit.Block
import com.lulabs.consolu.core.edit.SaveResult
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.AccessAuth
import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Json
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.fwd.ForwardState
import com.lulabs.consolu.core.fwd.ForwardStatus
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.data.Sealed
import com.lulabs.consolu.data.VaultCipher
import com.lulabs.consolu.desktop.api.ShellCallbacks
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.edit.EditorDoc
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.sftp.SftpSession
import com.lulabs.consolu.desktop.term.SshTtyConnector
import com.lulabs.consolu.service.Prompt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Headless end-to-end run of the desktop session engine against the Consolu test bed (runs ON the build host only:
 * `CONSOLU_E2E=1 ./gradlew :desktop:test --tests '*SessionEngineE2E*'`). Credentials are read at run time from
 * `~/consolu-testbed/secrets` (or `CONSOLU_TESTBED_SECRETS`) and never printed. Each route: shell I/O through the
 * JediTerm TtyConnector, SFTP upload/download with sha256, editor save (+ conflict) with readback, bytes through a
 * local forward, then Disconnect and checks that the channel and the forward are gone.
 */
class SessionEngineE2E {
    private val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    private lateinit var dir: File
    private lateinit var stores: AppStores
    private lateinit var engine: SessionEngine
    private val notes = ArrayList<String>()
    private val shells = java.util.concurrent.LinkedBlockingQueue<Pair<Tab, SshTtyConnector>>()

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
        dir = Files.createTempDirectory("consolu-e2e").toFile()
        stores = AppStores(dir, Notifier { it.run() }, MemCipher(), "e2e")
        engine = SessionEngine(stores, object : ShellCallbacks {
            override fun openBrowser(url: String) { notes.add("openBrowser called") }
            override fun notify(message: String) { notes.add("notify: $message") }
        }, withUi = false)
        engine.prompts.auto = { p ->
            when (p) {
                is Prompt.HostKey -> { p.accept(); true }
                else -> false
            }
        }
        engine.onShell = { t, c -> shells.add(t to c) }
    }

    @After fun tearDown() {
        if (::engine.isInitialized) engine.shutdown()
        if (::dir.isInitialized) dir.deleteRecursively()
        notes.forEach { println("E2E note: $it") }
    }

    private fun keyId(): String {
        val raw = File(secrets, "id_ed25519").readBytes()
        try {
            val r = SshKeys.import(raw) as? KeyImportResult.Ok ?: throw AssertionError("bed key did not import")
            return stores.keys.add(r.material, "e2e", origin = "import", hadPassphrase = false).id
        } finally { raw.fill(0) }
    }

    private fun directHost() = stores.hosts.save(Host(id = "e2e-direct", name = "", hostname = "127.0.0.1", port = 2222,
        username = "consolu", auth = HostAuth.Key(keyId())))

    private fun accessHost(): Host {
        val o = Json.parseObject(File(secrets, "cf_service_token.json").readText())
        val id = (o["client_id"] as String).toCharArray()
        val secret = (o["client_secret"] as String).toCharArray()
        val tok = try { stores.cfIdentities.addServiceToken("e2e", CF_HOST, id, secret) } finally { id.fill(' '); secret.fill(' ') }
        return stores.hosts.save(Host(id = "e2e-cf", name = "", hostname = CF_HOST, port = 22, username = "consolu",
            auth = HostAuth.Key(keyId()), route = Route.CloudflareAccess(CF_HOST, AccessAuth.ServiceToken(tok.id))))
    }

    @Test fun direct() = runRoute("direct", directHost())

    /**
     * Multi-route Auto pick through DesktopRoutes: r1 = a LAN route for a subnet this machine isn't on (skipped by the
     * picker), r2 = a direct route nobody listens on (fails), r3 = the Cloudflare Access route (used).
     */
    @Test fun autoPickFallsThroughToAccess() {
        val cf = accessHost()
        val host = stores.hosts.save(cf.copy(id = "e2e-multi", hostname = "127.0.0.1", port = 2222, route = Route.Direct,
            routeId = "lan", routeLabel = "LAN", routeCondition = com.lulabs.consolu.core.model.RouteCondition.ON_SUBNET, routeSubnet = "10.254.254.0/24",
            altRoutes = listOf(
                com.lulabs.consolu.core.model.RouteOption("dead", "Dead", Route.Direct, "127.0.0.1", 1),
                com.lulabs.consolu.core.model.RouteOption("cf", "Access", cf.route, CF_HOST, 22),
            )))
        lateinit var tab: Tab
        step("multi", "auto pick connects via r3") {
            javax.swing.SwingUtilities.invokeAndWait { tab = engine.openTab(host) }
            val (_, c) = shells.poll(90, TimeUnit.SECONDS) ?: throw AssertionError("no shell; state=${tab.state} failure=${tab.info?.failure} lines=${tab.info?.routeFailures}")
            waitFor(10_000, "connected") { tab.state == TabState.CONNECTED }
            assertEquals("cf", tab.info?.routeId)
            val r = Reader(c); c.write("echo MULTI_\$((4*4))\r"); r.until("MULTI_16")
            println("E2E[multi] route lines: " + (tab.info?.routeFailures?.joinToString { it.routeId + "=" + (it.code ?: it.condition) } ?: "none"))
        }
        step("multi", "close tab") {
            javax.swing.SwingUtilities.invokeAndWait { engine.close(tab.id) }
        }
    }
    @Test fun cloudflareAccess() = runRoute("cf", accessHost())

    /**
     * Android backup → desktop: an encrypted `.consolu` backup (BackupIo export + BackupCodec, as the phone writes it)
     * holding a bed host + its key is imported through the shell's [BackupImporter] into this test's fresh stores; the
     * engine then connects with the IMPORTED host and key and runs a command.
     */
    @Test fun importedBackupConnects() {
        val srcDir = Files.createTempDirectory("consolu-e2e-src").toFile()
        val pass = java.util.UUID.randomUUID().toString()   // throwaway, generated per run
        var bytes: ByteArray? = null
        lateinit var tab: Tab
        try {
            step("import", "build encrypted backup (host + key)") {
                val src = AppStores(srcDir, Notifier { it.run() }, MemCipher(), "e2e-src")
                val raw = File(secrets, "id_ed25519").readBytes()
                val kid = try { src.keys.add((SshKeys.import(raw) as KeyImportResult.Ok).material, "Bed key", origin = "import", hadPassphrase = false).id } finally { raw.fill(0) }
                src.hosts.save(Host(id = "e2e-imported", name = "Imported bed", hostname = "127.0.0.1", port = 2222, username = "consolu", auth = HostAuth.Key(kid)))
                val payload = com.lulabs.consolu.data.BackupIo(src).export(includeSecrets = true)
                try { bytes = com.lulabs.consolu.core.power.BackupCodec.encrypt(payload, pass.toCharArray(), System.currentTimeMillis() / 1000, "1.4.0", SecureRandom()) }
                finally { payload.fill(0) }
                assertTrue(bytes!!.size > 64)
            }
            step("import", "BackupImporter pick/open/preview/apply") {
                assertTrue("fresh store set", stores.hosts.all().isEmpty() && stores.keys.all().isEmpty())
                val imp = com.lulabs.consolu.desktop.app.BackupImporter(stores)
                val picked = imp.pick("e2e.consolu", bytes!!)
                imp.open(picked, pass.toCharArray()).use { opened ->
                    imp.preview(opened)
                    imp.apply(opened, replaceExisting = false)
                }
                val h = stores.hosts.get("e2e-imported") ?: throw AssertionError("imported host missing")
                val auth = h.auth as? HostAuth.Key ?: throw AssertionError("imported host lost its key auth")
                assertTrue("imported key present", stores.keys.all().any { it.id == auth.keyId })
            }
            step("import", "connect with imported host + key, run command") {
                val h = stores.hosts.get("e2e-imported")!!
                javax.swing.SwingUtilities.invokeAndWait { tab = engine.openTab(h) }
                val (_, c) = shells.poll(60, TimeUnit.SECONDS) ?: throw AssertionError("no shell; state=${tab.state} failure=${tab.info?.failure}")
                waitFor(10_000, "connected") { tab.state == TabState.CONNECTED }
                val r = Reader(c); c.write("echo IMPORTED_\$((20+3))_OK\r"); r.until("IMPORTED_23_OK")
                javax.swing.SwingUtilities.invokeAndWait { engine.close(tab.id) }
                assertTrue(r.eof.await(15, TimeUnit.SECONDS))
            }
        } finally { srcDir.deleteRecursively(); bytes?.fill(0) }
    }

    private fun step(route: String, name: String, block: () -> Unit) {
        val t0 = System.nanoTime()
        try { block(); println("E2E[$route] PASS $name (${(System.nanoTime() - t0) / 1_000_000} ms)") }
        catch (e: Throwable) { println("E2E[$route] FAIL $name: ${e.message}"); throw e }
    }

    private fun waitFor(timeoutMs: Long, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(50) }
        throw AssertionError("timed out: $what")
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** Reads the connector (the JediTerm TtyConnector path) on a thread; [until] waits for text. */
    private class Reader(val c: SshTtyConnector) {
        val sb = StringBuilder()
        val eof = CountDownLatch(1)
        val t = Thread {
            val buf = CharArray(4096)
            try { while (true) { val n = c.read(buf, 0, buf.size); if (n < 0) break; synchronized(sb) { sb.append(buf, 0, n) } } } catch (_: Exception) { }
            eof.countDown()
        }.apply { isDaemon = true; start() }
        fun text() = synchronized(sb) { sb.toString() }
        fun until(token: String, timeoutMs: Long = 20_000): String {
            val end = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < end) { val s = text(); if (s.contains(token)) return s; Thread.sleep(30) }
            throw AssertionError("no '$token' in shell output (tail: ${text().takeLast(200).replace(Regex("[\\x00-\\x1f]"), ".")})")
        }
    }

    private fun runRoute(route: String, host: Host) {
        lateinit var tab: Tab
        lateinit var conn: SshTtyConnector
        lateinit var rd: Reader
        val runDir = "e2e-desktop-" + System.currentTimeMillis().toString(36)

        step(route, "connect + shell") {
            javax.swing.SwingUtilities.invokeAndWait { tab = engine.openTab(host) }
            val (t, c) = shells.poll(60, TimeUnit.SECONDS) ?: throw AssertionError("no shell; state=${tab.state} failure=${tab.info?.failure}")
            assertTrue(t === tab)
            conn = c
            waitFor(10_000, "tab CONNECTED") { tab.state == TabState.CONNECTED }
            conn.resize(com.jediterm.core.util.TermSize(120, 40))
            rd = Reader(conn)
        }
        step(route, "commands via TtyConnector") {
            conn.write("echo E2E_\$((6*7))_OK; stty size\r")
            val out = rd.until("E2E_42_OK")
            rd.until("40 120")
            assertTrue(out.contains("E2E_42_OK"))
            conn.write("mkdir -p ~/$runDir && echo MK_OK\r"); rd.until("MK_OK")
        }

        lateinit var s: SftpSession
        step(route, "sftp upload/download sha256") {
            javax.swing.SwingUtilities.invokeAndWait { s = engine.files(tab)!! }
            waitFor(30_000, "sftp ready") { s.phase == SftpSession.Phase.READY }
            val remoteDir = s.home.trimEnd('/') + "/" + runDir
            val data = ByteArray(3 * 1024 * 1024 + 123).also { SecureRandom().nextBytes(it) }
            val local = File(dir, "blob.bin").apply { writeBytes(data) }
            val done = CountDownLatch(1)
            s.upload(listOf(local), remoteDir) { done.countDown() }
            assertTrue("upload finished", done.await(120, TimeUnit.SECONDS))
            assertTrue("upload had no error: " + s.transfers.mapNotNull { it.error }, s.transfers.none { it.error != null })
            val entry = s.fs!!.stat("$remoteDir/blob.bin")
            assertEquals(data.size.toLong(), entry.size)
            val back = File(dir, "back.bin")
            assertTrue("download ok", s.downloadBlocking(entry, back))
            assertEquals(sha(data), sha(back.readBytes()))
            // and the server agrees (through the terminal)
            conn.write("sha256sum ~/$runDir/blob.bin | cut -c1-64 | sed 's/^/SUM=/'\r")
            rd.until("SUM=" + sha(data))
        }

        step(route, "editor save + conflict + readback") {
            val path = s.home.trimEnd('/') + "/" + runDir + "/app.conf"
            s.fs!!.upload("name=one\n".byteInputStream(), 9, path, com.lulabs.consolu.core.sftp.ConflictPolicy.REPLACE)
            val doc = EditorDoc(s, path, engine.worker, engine.notifier)
            val (o, canWrite) = doc.openBlocking(false)
            assertTrue(canWrite); assertEquals("name=one\n", o.text)
            val r = doc.saveBlocking(o, "name=two\n")
            assertTrue("saved: $r", r is SaveResult.Saved)
            val back = ByteArrayOutputStream(); s.fs!!.download(path, back)
            assertEquals("name=two\n", back.toString("UTF-8"))
            // someone else edits the file; saving the stale copy must be refused as a conflict
            conn.write("echo other=1 >> ~/$runDir/app.conf && echo ED_OK\r"); rd.until("ED_OK")
            val stale = (r as SaveResult.Saved).reopened
            val c = doc.saveBlocking(stale, "name=three\n")
            assertTrue("conflict: $c", c is SaveResult.Blocked && c.reason == Block.CONFLICT)
            val back2 = ByteArrayOutputStream(); s.fs!!.download(path, back2)
            assertEquals("name=two\nother=1\n", back2.toString("UTF-8"))
        }

        val sid = tab.sessionId!!
        var port = 0
        step(route, "local forward bytes") {
            port = ServerSocket(0).use { it.localPort }
            val spec = ForwardSpec("e2e-l", ForwardKind.LOCAL, port, ECHO, 7777)
            val st = AtomicReference<ForwardStatus>(); val l = CountDownLatch(1)
            engine.forwards.start(sid, spec) { st.set(it); l.countDown() }
            assertTrue(l.await(20, TimeUnit.SECONDS))
            assertEquals("forward listening: ${st.get().errorCode}", ForwardState.LISTENING, st.get().state)
            val payload = ByteArray(64 * 1024).also { SecureRandom().nextBytes(it) }
            Socket().use { so ->
                so.connect(InetSocketAddress("127.0.0.1", port), 5000); so.soTimeout = 20_000
                val w = Thread { so.getOutputStream().write(payload); so.getOutputStream().flush() }.apply { start() }
                val got = ByteArray(payload.size); var n = 0
                val ins = so.getInputStream()
                while (n < got.size) { val k = ins.read(got, n, got.size - n); if (k < 0) break; n += k }
                w.join(5000)
                assertEquals(payload.size, n); assertEquals(sha(payload), sha(got))
            }
            // Counters are bumped by the pump threads right after the bytes move: give them a moment.
            var now = engine.forwards.list(sid).first { it.spec.id == "e2e-l" }
            val until = System.currentTimeMillis() + 3000
            while ((now.bytesUp < payload.size || now.bytesDown < payload.size) && System.currentTimeMillis() < until) {
                Thread.sleep(50); now = engine.forwards.list(sid).first { it.spec.id == "e2e-l" }
            }
            assertTrue("byte counters moved", now.bytesUp >= payload.size && now.bytesDown >= payload.size)
        }

        step(route, "cleanup remote dir") {
            conn.write("rm -rf ~/$runDir && echo RM_OK\r"); rd.until("RM_OK")
        }

        step(route, "disconnect closes channel + forward") {
            javax.swing.SwingUtilities.invokeAndWait { engine.disconnect(tab.id) }
            assertTrue("reader saw EOF", rd.eof.await(15, TimeUnit.SECONDS))
            waitFor(10_000, "connector closed") { !conn.isConnected }
            assertEquals(null, engine.registry.session(sid))
            assertEquals(TabState.DISCONNECTED, tab.state)
            assertTrue("tab kept for Reconnect", engine.tabObjects.contains(tab))
            waitFor(10_000, "forward port closed") {
                try { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) }; false } catch (_: Exception) { true }
            }
            assertFalse(s.fs?.isOpen == true && s.phase == SftpSession.Phase.READY)
        }

        step(route, "reconnect") {
            javax.swing.SwingUtilities.invokeAndWait { engine.reconnect(tab.id) }
            val (t2, c2) = shells.poll(60, TimeUnit.SECONDS) ?: throw AssertionError("no shell after reconnect")
            assertTrue(t2 === tab)
            val r2 = Reader(c2)
            c2.write("echo AGAIN_\$((2+3))\r"); r2.until("AGAIN_5")

            // an editor still bound to the SFTP session Disconnect closed must save through the tab's new one
            val rel = "$runDir-after.conf"
            c2.write("printf 'k=1\\n' > ~/$rel && echo RC_\$((1+1))\r"); r2.until("RC_2")
            val path = s.home.trimEnd('/') + "/" + rel
            assertEquals(SftpSession.Phase.CLOSED, s.phase)
            val stale = EditorDoc(s, path, engine.worker, engine.notifier)
            stale.resolve = { var n: SftpSession? = null; javax.swing.SwingUtilities.invokeAndWait { n = engine.files(tab) }; n }
            val (o2, _) = stale.openBlocking(false)
            assertEquals("k=1\n", o2.text)
            assertTrue("rebound to the new session", stale.sftp !== s)
            val saved = stale.saveBlocking(o2, "k=2\n")
            assertTrue("saved after reconnect: $saved", saved is SaveResult.Saved)
            c2.write("cat ~/$rel | sed 's/^/GOT_/'\r"); r2.until("GOT_k=2")

            // closing the tab while its editor has unsaved changes keeps the tab
            javax.swing.SwingUtilities.invokeAndWait { engine.openEditor(tab, path) }
            val entry = engine.editors.open.first { it.doc.path == path }
            waitFor(30_000, "editor loaded") { entry.doc.phase == EditorDoc.Phase.READY && !entry.doc.busy }
            javax.swing.SwingUtilities.invokeAndWait { entry.doc.text = "k=300\n"; engine.close(tab.id) }
            assertTrue("tab kept while an editor is dirty", engine.tabObjects.contains(tab))
            assertTrue("told why", notes.any { it == "notify: " + com.lulabs.consolu.desktop.i18n.tr("session.unsavedEditor") })

            // 0.1.1 (Windows test PC): saving shows "Saving…", then clears the unsaved marker, and the Files panel listing the
            // file's folder picks up the new size (0.1.0 kept showing the old size until a manual refresh)
            val files = entry.doc.sftp
            val dir = com.lulabs.consolu.core.sftp.SftpPaths.parent(path)
            val name = path.substringAfterLast('/')
            waitFor(30_000, "files ready") { files.phase == SftpSession.Phase.READY && !files.busy }
            javax.swing.SwingUtilities.invokeAndWait { files.cd(dir) }
            waitFor(30_000, "listing") { !files.busy && files.cwd == dir && files.entries.any { it.name == name && it.size == 4L } }
            var saveOk: Boolean? = null
            var sawSaving = false
            javax.swing.SwingUtilities.invokeAndWait { entry.doc.save { saveOk = it }; sawSaving = entry.doc.saving }
            assertTrue("saving flag up while the save runs", sawSaving)
            waitFor(60_000, "saved") { saveOk != null && !entry.doc.saving && !entry.doc.busy }
            assertEquals(true, saveOk)
            assertFalse("no unsaved marker after a save", entry.doc.dirty)
            waitFor(30_000, "listing refreshed after save") { files.entries.firstOrNull { it.name == name }?.size == 6L }
            c2.write("cat ~/$rel | sed 's/^/GOT_/'\r"); r2.until("GOT_k=300")
            javax.swing.SwingUtilities.invokeAndWait { engine.editors.close(entry) }
            c2.write("rm -f ~/$rel && echo RM_\$((3+4))\r"); r2.until("RM_7")

            // 0.1.13: the Files panel's quiet refresh walks up when its folder is deleted from the shell
            val gone = "$runDir-gone"
            c2.write("mkdir -p ~/$gone && echo MK_\$((4+4))\r"); r2.until("MK_8")
            val goneDir = s.home.trimEnd('/') + "/" + gone
            javax.swing.SwingUtilities.invokeAndWait { files.cd(goneDir) }
            waitFor(30_000, "in gone dir") { !files.busy && files.cwd == goneDir }
            c2.write("rmdir ~/$gone && echo RD_\$((4+5))\r"); r2.until("RD_9")
            javax.swing.SwingUtilities.invokeAndWait { files.refreshQuiet() }
            waitFor(30_000, "quiet refresh walked up") { files.cwd == com.lulabs.consolu.core.sftp.SftpPaths.parent(goneDir) && files.error != null }

            // 0.1.13: Erase all data closes a tab even with unsaved editors (discardUnsaved), editors go with it
            c2.write("printf 'z=1\\n' > ~/$rel && echo RZ_\$((5+5))\r"); r2.until("RZ_10")
            javax.swing.SwingUtilities.invokeAndWait { engine.openEditor(tab, path) }
            val e3 = engine.editors.open.first { it.doc.path == path }
            waitFor(30_000, "editor 3 loaded") { e3.doc.phase == EditorDoc.Phase.READY && !e3.doc.busy }
            c2.write("rm -f ~/$rel && echo RX_\$((5+6))\r"); r2.until("RX_11")
            var keptIds: List<String>? = null
            javax.swing.SwingUtilities.invokeAndWait { e3.doc.text = "z=2\n"; keptIds = engine.closeTabs(listOf(tab.id), discardUnsaved = true) }
            assertEquals(emptyList<String>(), keptIds)
            assertTrue(r2.eof.await(15, TimeUnit.SECONDS))
            assertTrue(engine.tabObjects.isEmpty())
            assertTrue("editors closed with the tab", engine.editors.open.isEmpty())
        }
    }

    companion object {
        val CF_HOST: String = System.getenv("CONSOLU_IT_CF_HOST") ?: "ssh-test.example.com"
        const val ECHO = "consolu-testbed-echo"
    }
}
