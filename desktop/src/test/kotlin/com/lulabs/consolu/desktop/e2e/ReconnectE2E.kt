package com.lulabs.consolu.desktop.e2e

import com.lulabs.consolu.core.fwd.ForwardState
import com.lulabs.consolu.core.fwd.ForwardStatus
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.ForwardKind
import com.lulabs.consolu.core.model.ForwardSpec
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.sftp.ResumePlan
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.data.Sealed
import com.lulabs.consolu.data.VaultCipher
import com.lulabs.consolu.desktop.api.ShellCallbacks
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.sftp.SftpSession
import com.lulabs.consolu.desktop.term.SshTtyConnector
import com.lulabs.consolu.service.FailureCause
import com.lulabs.consolu.service.Prompt
import com.lulabs.consolu.service.SessionState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 0.1.20 auto-reconnect and large / resumable transfers against the test bed, through a TCP proxy this test controls
 * (cut every link = a network drop; refuse = the server is down; throttle = a slow line so a cut lands mid-transfer).
 * `CONSOLU_E2E=1 ./gradlew :desktop:test --tests '*ReconnectE2E*'`; the big-file test uses C20A_BIG_MB (default 2048).
 */
class ReconnectE2E {
    private val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    private lateinit var dir: File
    private lateinit var stores: AppStores
    private lateinit var engine: SessionEngine
    private lateinit var proxy: CutProxy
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

    /** A TCP relay to the bed's sshd that the test can cut, refuse or throttle. */
    class CutProxy(private val target: Int) : Closeable {
        private val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = ss.localPort
        val accepted = AtomicInteger()
        @Volatile var refuse = false
        /** Bytes per second per direction (0 = full speed). */
        @Volatile var bytesPerSec = 0L
        private val live = CopyOnWriteArrayList<Socket>()
        private val acceptor = Thread({
            while (!ss.isClosed) {
                val c = try { ss.accept() } catch (_: Exception) { break }
                accepted.incrementAndGet()
                if (refuse) { hardClose(c); continue }
                val u = try { Socket("127.0.0.1", target) } catch (_: Exception) { hardClose(c); continue }
                live.add(c); live.add(u)
                pump(c, u); pump(u, c)
            }
        }, "e2e-cut-proxy").apply { isDaemon = true; start() }

        private fun pump(a: Socket, b: Socket) = Thread({
            val buf = ByteArray(16 * 1024)
            try {
                val i = a.getInputStream(); val o = b.getOutputStream()
                while (true) {
                    val n = i.read(buf); if (n < 0) break
                    o.write(buf, 0, n)
                    val bps = bytesPerSec
                    if (bps > 0) Thread.sleep(maxOf(1L, n * 1000L / bps))
                }
            } catch (_: Exception) { }
            hardClose(a); hardClose(b)
        }, "e2e-cut-pump").apply { isDaemon = true; start() }

        /** Every open link dies at once with a reset (no SSH goodbye): what a dropped network or a killed sshd looks like. */
        fun cut() { for (s in live) hardClose(s); live.clear() }

        private fun hardClose(s: Socket) { try { s.setSoLinger(true, 0) } catch (_: Exception) { }; try { s.close() } catch (_: Exception) { } }
        override fun close() { try { ss.close() } catch (_: Exception) { }; cut() }
    }

    @Before fun setUp() {
        assumeTrue("set CONSOLU_E2E=1 on the test-bed host", System.getenv("CONSOLU_E2E") == "1")
        assumeTrue("test-bed secrets missing", File(secrets, "id_ed25519").isFile)
        dir = Files.createTempDirectory("consolu-e2e-rc").toFile()
        stores = AppStores(dir, Notifier { it.run() }, MemCipher(), "e2e")
        engine = SessionEngine(stores, object : ShellCallbacks {
            override fun openBrowser(url: String) {}
            override fun notify(message: String) {}
        }, withUi = false)
        engine.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
        engine.onShell = { t, c -> shells.add(t to c) }
        proxy = CutProxy(2222)
    }

    @After fun tearDown() {
        if (::engine.isInitialized) engine.shutdown()
        if (::proxy.isInitialized) proxy.close()
        if (::dir.isInitialized) dir.deleteRecursively()
    }

    private fun keyId(): String {
        val raw = File(secrets, "id_ed25519").readBytes()
        try {
            val r = SshKeys.import(raw) as? KeyImportResult.Ok ?: throw AssertionError("bed key did not import")
            return stores.keys.add(r.material, "e2e", origin = "import", hadPassphrase = false).id
        } finally { raw.fill(0) }
    }

    private fun host(id: String = "e2e-rc", auto: Boolean = true) = stores.hosts.save(Host(id = id, name = "", hostname = "127.0.0.1",
        port = proxy.port, username = "consolu", auth = HostAuth.Key(keyId()), autoReconnect = auto))

    private fun step(name: String, block: () -> Unit) {
        val t0 = System.nanoTime()
        try { block(); println("E2E[rc] PASS $name (${(System.nanoTime() - t0) / 1_000_000} ms)") }
        catch (e: Throwable) { println("E2E[rc] FAIL $name: ${e.message}"); throw e }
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
            throw AssertionError("no '$token' in shell output")
        }
    }

    private fun open(h: Host): Pair<Tab, Reader> {
        lateinit var tab: Tab
        ui { tab = engine.openTab(h) }
        val (_, c) = shells.poll(60, TimeUnit.SECONDS) ?: throw AssertionError("no shell; state=${tab.state} failure=${tab.info?.failure}")
        waitFor(10_000, "connected") { tab.state == TabState.CONNECTED }
        return tab to Reader(c)
    }

    /** The next shell for [tab] after a reconnect. */
    private fun nextShell(tab: Tab, timeoutMs: Long = 60_000): Reader {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val (t, c) = shells.poll(500, TimeUnit.MILLISECONDS) ?: continue
            if (t === tab) return Reader(c)
        }
        throw AssertionError("no new shell; state=${tab.info?.state} attempt=${tab.info?.attempt} failure=${tab.info?.failure}")
    }

    private fun sha(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered(1 shl 20).use { i -> val b = ByteArray(1 shl 20); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun remoteSha(s: SftpSession, path: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        s.fs!!.openRead(path, 0).use { i -> val b = ByteArray(1 shl 20); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    @Test fun dropReconnectsSameTabWithBackoffAndShellComesBack() {
        val h = host()
        val (tab, r) = open(h)
        r.until("$").let { }
        step("cut → RECONNECTING with attempt + next retry") {
            val before = proxy.accepted.get()
            proxy.refuse = true
            proxy.cut()
            waitFor(10_000, "reconnecting") { tab.info?.state == SessionState.RECONNECTING }
            waitFor(10_000, "a retry is scheduled") { (tab.info?.attempt ?: 0) >= 1 }
            // server "down" for ~5 s: attempts keep coming with backoff (1, 2, 4 s …), the tab stays
            Thread.sleep(5_000)
            val tries = proxy.accepted.get() - before
            assertTrue("a few backoff attempts in 5 s, not a storm ($tries)", tries in 2..6)
            assertEquals(SessionState.RECONNECTING, tab.info?.state)
            proxy.refuse = false
        }
        step("server back → reconnected on its own, same tab, new shell works") {
            val r2 = nextShell(tab)
            waitFor(20_000, "connected again") { tab.state == TabState.CONNECTED }
            r2.until("$")
            r2.c.write("echo BACK_\$((40+2))\r"); r2.until("BACK_42")
        }
        step("Cancel while reconnecting stops it for good") {
            proxy.refuse = true
            proxy.cut()
            waitFor(10_000, "reconnecting") { tab.info?.state == SessionState.RECONNECTING }
            ui { engine.disconnect(tab.id) }
            val n = proxy.accepted.get()
            proxy.refuse = false
            Thread.sleep(6_000)
            assertEquals("no attempts after Cancel", n, proxy.accepted.get())
            assertTrue(tab.state != TabState.CONNECTED)
        }
    }

    @Test fun noAutoReconnectAfterUserDisconnect() {
        val (tab, _) = open(host())
        step("user Disconnect → no reconnect") {
            val n = proxy.accepted.get()
            ui { engine.disconnect(tab.id) }
            Thread.sleep(6_000)
            assertEquals(n, proxy.accepted.get())
            assertEquals(TabState.DISCONNECTED, tab.state)
        }
    }

    @Test fun noAutoReconnectWhenTheHostTurnedItOff() {
        val (tab, _) = open(host(auto = false))
        step("per-host off → a drop ends the session (FAILED), no attempts") {
            val n = proxy.accepted.get()
            proxy.cut()
            waitFor(10_000, "failed") { tab.info?.state == SessionState.FAILED || tab.state == TabState.FAILED }
            Thread.sleep(5_000)
            assertEquals(n, proxy.accepted.get())
        }
        step("per-host off: a manual Reconnect that fails is not revived by a network change or a wake from sleep") {
            proxy.refuse = true
            val before = proxy.accepted.get()
            ui { engine.reconnect(tab.id) }
            waitFor(20_000, "attempted") { proxy.accepted.get() > before }
            waitFor(30_000, "failed again") { tab.state == TabState.FAILED && tab.info?.state == SessionState.FAILED }
            Thread.sleep(1_500)
            proxy.refuse = false
            val n = proxy.accepted.get()
            engine.registry.onNetworkAvailable()
            engine.registry.onResumed("sleep", 30_000)
            Thread.sleep(5_000)
            assertEquals("no attempts on their own", n, proxy.accepted.get())
            assertEquals(TabState.FAILED, tab.state)
        }
    }

    @Test fun noRetryLoopAfterAuthFailure() {
        val h = host()
        val (tab, _) = open(h)
        step("key no longer accepted → one attempt fails sign-in, then it stops") {
            val bad = stores.keys.add(SshKeys.generate(comment = "e2e-unauthorized"), "unauth", origin = "generate", hadPassphrase = false).id
            stores.hosts.save(stores.hosts.get(h.id)!!.copy(auth = HostAuth.Key(bad)))
            val n = proxy.accepted.get()
            proxy.cut()
            waitFor(30_000, "failed on sign-in") { tab.info?.state == SessionState.FAILED }
            val f = tab.info?.failure
            assertTrue("auth failure ($f)", f != null && f.name.startsWith("AUTH"))
            val tries = proxy.accepted.get() - n
            Thread.sleep(6_000)
            assertEquals("no more attempts after the auth failure", tries, proxy.accepted.get() - n)
            assertTrue("one try, not a loop ($tries)", tries in 1..2)
        }
    }

    @Test fun splitPanesReconnectIndependentlyAndForwardsComeBack() {
        val (tab, _) = open(host())
        lateinit var pane: Tab
        step("split → second pane connects") {
            ui { pane = engine.split(tab.id, com.lulabs.consolu.desktop.session.SplitDir.RIGHT)!! }
            nextShell(pane)
            waitFor(20_000, "pane connected") { pane.state == TabState.CONNECTED }
        }
        val port = ServerSocket(0).use { it.localPort }
        step("forward on pane 1") {
            val st = AtomicReference<ForwardStatus>(); val l = CountDownLatch(1)
            engine.forwards.start(tab.sessionId!!, ForwardSpec("e2e-rc-l", ForwardKind.LOCAL, port, SessionEngineE2E.ECHO, 7777)) { st.set(it); l.countDown() }
            assertTrue(l.await(20, TimeUnit.SECONDS)); assertEquals(ForwardState.LISTENING, st.get().state)
            echo(port)
        }
        step("drop both → both reconnect on their own") {
            proxy.cut()
            waitFor(10_000, "both reconnecting") { tab.info?.state != SessionState.CONNECTED && pane.info?.state != SessionState.CONNECTED }
            nextShell(tab, 60_000)
            waitFor(60_000, "both connected") { tab.state == TabState.CONNECTED && pane.state == TabState.CONNECTED }
        }
        step("the forward still listens and carries bytes after reconnect") {
            waitFor(20_000, "forward listening") { engine.forwards.list(tab.sessionId!!).any { it.spec.id == "e2e-rc-l" && it.state == ForwardState.LISTENING } }
            var ok = false
            val end = System.currentTimeMillis() + 15_000
            while (!ok && System.currentTimeMillis() < end) { ok = try { echo(port); true } catch (_: Throwable) { Thread.sleep(300); false } }
            assertTrue("bytes through the forward after reconnect", ok)
        }
        step("drop only one pane's link → the other is untouched") {
            // reconnect pane alone: Reconnect now on a connected pane is a no-op; disconnect pane, other keeps working
            ui { engine.disconnect(pane.id) }
            Thread.sleep(1_000)
            assertEquals(TabState.CONNECTED, tab.state)
        }
    }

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

    @Test fun filesAndTransferSurviveReconnectAndResume() {
        val (tab, _) = open(host())
        lateinit var s: SftpSession
        val remoteDir = "e2e-rc-" + System.currentTimeMillis().toString(36)
        val src = File(dir, "resume.bin")
        step("files open") {
            ui { s = engine.files(tab)!! }
            waitFor(30_000, "sftp ready") { s.phase == SftpSession.Phase.READY }
            s.fs!!.mkdir(s.home.trimEnd('/') + "/" + remoteDir)
            val rnd = SecureRandom()
            src.outputStream().buffered().use { o -> val b = ByteArray(1 shl 20); repeat(24) { rnd.nextBytes(b); o.write(b) } }
        }
        val rd = s.home.trimEnd('/') + "/" + remoteDir
        step("upload on a slow line, cut at ~30%: waits, resumes from the .part after auto-reconnect, sha256 matches") {
            proxy.bytesPerSec = 3L shl 20
            val done = CountDownLatch(1)
            ui { s.upload(listOf(src), rd) { done.countDown() } }
            waitFor(30_000, "a third sent") { s.transfers.firstOrNull()?.let { it.done > src.length() / 3 } == true }
            proxy.cut()
            waitFor(15_000, "waiting for the connection") { s.transfers.first().status == SftpSession.Status.WAITING || tab.info?.state == SessionState.RECONNECTING }
            proxy.bytesPerSec = 0
            assertTrue("upload finished after reconnect", done.await(120, TimeUnit.SECONDS))
            waitFor(60_000, "done") { s.transfers.first().status == SftpSession.Status.DONE }
            val t = s.transfers.first()
            assertTrue("continued from the part (${t.resumedFrom})", t.resumedFrom > 0)
            assertEquals(sha(src), remoteSha(s, "$rd/resume.bin"))
            assertTrue("no .part left", s.fs!!.list(rd).none { it.name.endsWith(ResumePlan.SUFFIX) })
            assertEquals("Files is back on the new connection", SftpSession.Phase.READY, s.phase)
        }
        step("Keep partial → .part stays; Resume finishes it; sha256 matches") {
            proxy.bytesPerSec = 3L shl 20
            ui { s.clearFinished(); s.upload(listOf(src), rd, com.lulabs.consolu.desktop.sftp.UploadConflicts.Choice.REPLACE) }
            waitFor(30_000, "running") { s.transfers.firstOrNull()?.let { it.status == SftpSession.Status.RUNNING && it.done > src.length() / 4 } == true }
            val t = s.transfers.first()
            ui { s.cancel(t, keepPart = true) }
            waitFor(15_000, "kept") { t.status == SftpSession.Status.KEPT }
            assertTrue(".part kept", s.fs!!.list(rd).any { it.name == "resume.bin" + ResumePlan.SUFFIX })
            proxy.bytesPerSec = 0
            ui { s.resume(t) }
            waitFor(60_000, "done") { t.status == SftpSession.Status.DONE }
            assertTrue("resumed (${t.resumedFrom})", t.resumedFrom > 0)
            assertEquals(sha(src), remoteSha(s, "$rd/resume.bin"))
        }
        step("review B1: a stale part from an earlier run (tail still matches) is not used by a new upload") {
            proxy.bytesPerSec = 0
            val head = 12 shl 20
            src.inputStream().use { inp -> val b = ByteArray(head); var n = 0; while (n < head) { val k = inp.read(b, n, head - n); if (k < 0) break; n += k }
                s.fs!!.upload(java.io.ByteArrayInputStream(b), head.toLong(), "$rd/resume.bin" + ResumePlan.SUFFIX, com.lulabs.consolu.core.sftp.ConflictPolicy.REPLACE) }
            // the user's file changes early on, same size: the old part's last MB still matches the new file
            RandomAccessFile(src, "rw").use { it.seek(100); it.write(ByteArray(64) { 0x5A }) }
            s.fs!!.remove("$rd/resume.bin") // a folder other than cwd: the planner can't see it, so it would land as "resume (1).bin"
            ui { s.clearFinished(); s.upload(listOf(src), rd, com.lulabs.consolu.desktop.sftp.UploadConflicts.Choice.REPLACE) }
            waitFor(60_000, "done") { s.transfers.firstOrNull()?.status == SftpSession.Status.DONE }
            assertEquals("a new transfer starts from 0", 0L, s.transfers.first().resumedFrom)
            assertEquals(sha(src), remoteSha(s, "$rd/resume.bin"))
        }
        step("review B1: Keep partial, file edited in place (same size, early bytes), Resume starts over from 0") {
            proxy.bytesPerSec = 3L shl 20
            s.fs!!.remove("$rd/resume.bin")
            ui { s.clearFinished(); s.upload(listOf(src), rd, com.lulabs.consolu.desktop.sftp.UploadConflicts.Choice.REPLACE) }
            waitFor(30_000, "running") { s.transfers.firstOrNull()?.let { it.status == SftpSession.Status.RUNNING && it.done > src.length() / 3 } == true }
            val t = s.transfers.first()
            ui { s.cancel(t, keepPart = true) }
            waitFor(15_000, "kept") { t.status == SftpSession.Status.KEPT }
            val before = src.lastModified()
            RandomAccessFile(src, "rw").use { it.seek(10); it.write(ByteArray(32) { 0x33 }) }
            src.setLastModified(before + 5_000)
            assertEquals(24L shl 20, src.length())
            proxy.bytesPerSec = 0
            ui { s.resume(t) }
            waitFor(60_000, "done") { t.status == SftpSession.Status.DONE }
            assertEquals("changed source → from 0", 0L, t.resumedFrom)
            assertEquals(sha(src), remoteSha(s, "$rd/resume.bin"))
        }
        step("Discard drops a kept partial: row and part gone") {
            proxy.bytesPerSec = 3L shl 20
            ui { s.clearFinished(); s.upload(listOf(src), rd, com.lulabs.consolu.desktop.sftp.UploadConflicts.Choice.REPLACE) }
            waitFor(30_000, "running") { s.transfers.firstOrNull()?.let { it.status == SftpSession.Status.RUNNING && it.done > 0 } == true }
            val t = s.transfers.first()
            ui { s.cancel(t, keepPart = true) }
            waitFor(15_000, "kept") { t.status == SftpSession.Status.KEPT }
            proxy.bytesPerSec = 0
            ui { s.discard(t) }
            assertTrue("row gone", s.transfers.none { it === t })
            waitFor(5_000, "no part") { s.fs!!.list(rd).none { it.name.endsWith(ResumePlan.SUFFIX) } }
        }
        step("plain Cancel removes the partial") {
            proxy.bytesPerSec = 3L shl 20
            ui { s.clearFinished(); s.upload(listOf(src), rd, com.lulabs.consolu.desktop.sftp.UploadConflicts.Choice.REPLACE) }
            waitFor(30_000, "running") { s.transfers.firstOrNull()?.let { it.status == SftpSession.Status.RUNNING && it.done > 0 } == true }
            val t = s.transfers.first()
            ui { s.cancel(t) }
            waitFor(15_000, "cancelled") { t.status == SftpSession.Status.CANCELLED }
            proxy.bytesPerSec = 0
            waitFor(5_000, "no .part") { s.fs!!.list(rd).none { it.name.endsWith(ResumePlan.SUFFIX) } }
        }
        step("download on a slow line, cut mid-way: resumes into the local .part and matches") {
            proxy.bytesPerSec = 3L shl 20
            val dest = File(dir, "down.bin")
            val e = s.fs!!.stat("$rd/resume.bin")
            val ok = AtomicReference<Boolean>()
            ui { s.clearFinished(); s.download(e, dest) { ok.set(it) } }
            waitFor(30_000, "a third received") { s.transfers.firstOrNull()?.let { it.dir == SftpSession.Dir.DOWN && it.done > e.size / 3 } == true }
            proxy.cut()
            proxy.bytesPerSec = 0
            waitFor(120_000, "download done") { ok.get() != null }
            assertEquals(true, ok.get())
            assertTrue("resumed (${s.transfers.first().resumedFrom})", s.transfers.first().resumedFrom > 0)
            assertEquals(sha(src), sha(dest))
            assertTrue("no local .part", !File(dest.path + ResumePlan.SUFFIX).exists())
        }
        step("cleanup") { s.fs!!.removeTree(rd) }
    }

    private fun waitOk(ms: Long, c: () -> Boolean) = try { waitFor(ms, "x", c); true } catch (_: AssertionError) { false }

    /** Multi-GB both ways with the heap flat (streaming): a sparse local source up, a sparse remote file down. */
    @Test fun bigTransferKeepsHeapFlat() {
        val mb = (System.getenv("C20A_BIG_MB") ?: "2048").toLong()
        val (tab, _) = open(host())
        lateinit var s: SftpSession
        ui { s = engine.files(tab)!! }
        waitFor(30_000, "sftp ready") { s.phase == SftpSession.Phase.READY }
        val rd = s.home.trimEnd('/') + "/e2e-big-" + System.currentTimeMillis().toString(36)
        s.fs!!.mkdir(rd)
        val src = File(dir, "big.bin")
        val rt = Runtime.getRuntime()
        fun usedAfterGc(): Long { System.gc(); Thread.sleep(100); System.gc(); return rt.totalMemory() - rt.freeMemory() }
        try {
            RandomAccessFile(src, "rw").use { it.setLength(mb shl 20); it.seek((mb shl 20) - 8); it.writeLong(0x436f6e736f6c7521L) }
            val base = usedAfterGc()
            val samples = ArrayList<Long>()
            step("upload ${mb} MB: progress, speed, heap") {
                val done = CountDownLatch(1)
                val t0 = System.nanoTime()
                ui { s.upload(listOf(src), rd) { done.countDown() } }
                var sawSpeed = false
                while (!done.await(2, TimeUnit.SECONDS)) {
                    samples.add(usedAfterGc())
                    if ((s.transfers.firstOrNull()?.speed ?: 0) > 0 && s.transfers.first().etaSec != null) sawSpeed = true
                }
                val secs = (System.nanoTime() - t0) / 1e9
                val t = s.transfers.first()
                assertEquals("done: ${t.error}", SftpSession.Status.DONE, t.status)
                assertTrue("speed + ETA shown while running", sawSpeed || secs < 4)
                assertEquals(mb shl 20, s.fs!!.stat("$rd/big.bin").size)
                println("E2E[rc] big upload ${mb} MB in ${"%.1f".format(secs)} s = ${"%.0f".format(mb / secs)} MB/s; heap base ${base shr 20} MB, max during ${(samples.maxOrNull() ?: base) shr 20} MB")
            }
            step("remote tail is the marker (bytes really landed)") {
                val b = ByteArray(8)
                s.fs!!.openRead("$rd/big.bin", (mb shl 20) - 8).use { var n = 0; while (n < 8) { val k = it.read(b, n, 8 - n); if (k < 0) break; n += k } }
                assertEquals(0x436f6e736f6c7521L, java.nio.ByteBuffer.wrap(b).long)
            }
            s.fs!!.remove("$rd/big.bin") // free the bed's disk before the download half
            src.delete()
            step("download ${mb} MB (sparse on the server): heap") {
                engine.registry.let { }
                val made = CountDownLatch(1)
                engine.registry.exec(tab.sessionId!!, "truncate -s ${mb}M $rd/sparse.bin", 20_000, 4096) { _, _ -> made.countDown() }
                assertTrue(made.await(30, TimeUnit.SECONDS))
                val e = s.fs!!.stat("$rd/sparse.bin")
                assertEquals(mb shl 20, e.size)
                val dest = File(dir, "big-down.bin")
                val ok = AtomicReference<Boolean>()
                val t0 = System.nanoTime()
                ui { s.download(e, dest) { ok.set(it) } }
                while (ok.get() == null) { Thread.sleep(2000); samples.add(usedAfterGc()) }
                val secs = (System.nanoTime() - t0) / 1e9
                assertEquals(true, ok.get())
                assertEquals(mb shl 20, dest.length())
                dest.delete()
                println("E2E[rc] big download ${mb} MB in ${"%.1f".format(secs)} s; heap max during ${(samples.maxOrNull() ?: base) shr 20} MB")
            }
            val grow = (samples.maxOrNull() ?: base) - base
            println("E2E[rc] heap growth during ${mb} MB each way: ${grow shr 20} MB (samples=${samples.size})")
            assertTrue("heap stays flat: grew ${grow shr 20} MB", grow < (64L shl 20))
        } finally {
            src.delete()
            File(dir, "big-down.bin").delete(); File(dir, "big-down.bin" + ResumePlan.SUFFIX).delete()
            try { s.fs?.removeTree(rd) } catch (_: Exception) { }
        }
    }
}
