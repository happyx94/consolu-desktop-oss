package com.lulabs.consolu.desktop.e2e

import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.KeyEntry
import com.lulabs.consolu.core.model.KeyType
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.VaultKind
import com.lulabs.consolu.desktop.api.ShellCallbacks
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.ssh.DotSsh
import com.lulabs.consolu.desktop.ssh.KeyFixtures
import com.lulabs.consolu.desktop.ssh.KeyInstall
import com.lulabs.consolu.service.ExecOutput
import com.lulabs.consolu.service.FailureCause
import com.lulabs.consolu.service.Prompt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities

/**
 * 0.1.18 Keys → "Install on host…" against the test bed (CONSOLU_E2E=1 on the build host): a key Consolu just generated
 * is refused (negative control), gets installed over a NEW connection that signs in with the bed key, then signs in
 * by itself; a second install over the OPEN connection finds it and adds no second line; a missing ~/.ssh is created
 * 700 with a 600 file; the host can switch to the new key. The added line is removed again at the end (and the key is
 * refused once more). Switching needs a key-only login first: a refused key leaves the saved password. The bed key is only ever copied into temp folders and never printed.
 */
class KeyInstallE2E {
    private val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    private lateinit var root: File
    private lateinit var stores: AppStores
    private val engines = ArrayList<SessionEngine>()
    private val notes = ArrayList<String>()

    @Before fun setUp() {
        assumeTrue("set CONSOLU_E2E=1 on the test-bed host", System.getenv("CONSOLU_E2E") == "1")
        assumeTrue("test-bed secrets missing", File(secrets, "id_ed25519").isFile)
        assumeTrue("ssh-keygen needed", KeyFixtures.hasKeygen)
        root = Files.createTempDirectory("c18a-e2e").toFile()
        stores = KeyFixtures.stores(File(root, "data").apply { mkdirs() })
    }

    @After fun tearDown() {
        engines.forEach { try { it.shutdown() } catch (_: Exception) { } }
        if (::root.isInitialized) root.deleteRecursively()
        notes.forEach { println("E2E note: $it") }
    }

    private fun engine(): SessionEngine = SessionEngine(stores, object : ShellCallbacks {
        override fun openBrowser(url: String) {}
        override fun notify(message: String) { synchronized(notes) { notes.add("notify: $message") } }
    }, withUi = false).also { e ->
        e.prompts.auto = { p -> if (p is Prompt.HostKey) { p.accept(); true } else false }
        engines.add(e)
    }

    /** The bed key, imported the way Keys → Import from .ssh does it. */
    private fun importBedKey(): KeyEntry {
        val ssh = File(root, ".ssh").apply { mkdirs() }
        val f = File(ssh, "id_ed25519")
        File(secrets, "id_ed25519").copyTo(f, overwrite = true)
        try { Files.setPosixFilePermissions(f.toPath(), setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)) } catch (_: Exception) { }
        val (rc, out) = KeyFixtures.run("ssh-keygen", "-y", "-f", f.path)
        check(rc == 0) { "ssh-keygen -y failed" }
        File(f.path + ".pub").writeText(out.trim() + " bed@test\n")
        val r = DotSsh.importInto(stores.keys, DotSsh.scan(ssh))
        check(r.added.size == 1)
        return stores.keys.all().single()
    }

    private fun bedHost(id: String, auth: HostAuth) =
        stores.hosts.save(Host(id = id, name = id, hostname = "127.0.0.1", port = 2222, username = "consolu", auth = auth))

    private fun step(name: String, block: () -> Unit) {
        val t0 = System.nanoTime()
        try { block(); println("E2E[keyinstall] PASS $name (${(System.nanoTime() - t0) / 1_000_000} ms)") }
        catch (e: Throwable) { println("E2E[keyinstall] FAIL $name: ${e.message}"); throw e }
    }

    private fun waitFor(ms: Long, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(50) }
        throw AssertionError("timed out: $what")
    }

    private fun open(e: SessionEngine, h: Host): Tab {
        lateinit var tab: Tab
        SwingUtilities.invokeAndWait { tab = e.openTab(h) }
        waitFor(60_000, "connect result for ${h.id}") { tab.state == TabState.CONNECTED || tab.state == TabState.FAILED }
        return tab
    }

    private fun install(e: SessionEngine, h: Host, k: KeyEntry): KeyInstall.Outcome {
        val got = AtomicReference<KeyInstall.Outcome>()
        val latch = CountDownLatch(1)
        SwingUtilities.invokeAndWait { KeyInstall.install(e, h, k) { o -> got.set(o); latch.countDown() } }
        assertTrue("install finished", latch.await(90, TimeUnit.SECONDS))
        return got.get()
    }

    private fun verify(e: SessionEngine, h: Host, k: KeyEntry): Boolean {
        val got = AtomicReference<Boolean>()
        val latch = CountDownLatch(1)
        SwingUtilities.invokeAndWait { KeyInstall.verifyThenUse(e, stores, h, k) { ok -> got.set(ok); latch.countDown() } }
        assertTrue("key check finished", latch.await(60, TimeUnit.SECONDS))
        return got.get()
    }

    private fun exec(e: SessionEngine, tab: Tab, cmd: String): ExecOutput {
        val got = AtomicReference<ExecOutput?>()
        val latch = CountDownLatch(1)
        SwingUtilities.invokeAndWait { e.registry.exec(tab.sessionId!!, cmd, 20_000) { o, _ -> got.set(o); latch.countDown() } }
        assertTrue(latch.await(30, TimeUnit.SECONDS))
        return got.get() ?: throw AssertionError("exec failed")
    }

    @Test fun installOnHostThenKeySignsIn() {
        val bed = importBedKey()
        val fresh = stores.keys.add(SshKeys.generate(KeyType.ED25519, "c18a@test", null), "c18a fresh", "generated", hadPassphrase = false)
        val b64 = Base64.getEncoder().encodeToString(SshKeys.parsePublicLine(fresh.publicKeyOpenSsh)!!.second)
        val bedHost = bedHost("c18a-bed", HostAuth.Key(bed.id))
        val freshHost = bedHost("c18a-fresh", HostAuth.Key(fresh.id))
        var cleanupEngine: SessionEngine? = null
        var cleanupTab: Tab? = null
        try {
            step("negative control: the fresh key is refused before the install") {
                val t = open(engine(), freshHost)
                assertEquals(TabState.FAILED, t.state)
                assertTrue("auth refused: ${t.info?.failure}", t.info?.failure in setOf(FailureCause.AUTH_FAILED, FailureCause.AUTH_NO_METHOD))
            }
            val e1 = engine()
            step("install over a NEW connection (no tab open: one is opened, signs in with the bed key)") {
                assertEquals(null, KeyInstall.connectedTab(e1, bedHost.id))
                val o = install(e1, bedHost, fresh)
                assertEquals(KeyInstall.Outcome.Added, o)
                assertTrue(KeyInstall.connectedTab(e1, bedHost.id) != null)
            }
            val tab = KeyInstall.connectedTab(e1, bedHost.id)!!
            cleanupEngine = e1; cleanupTab = tab
            step("authorized_keys: 700 / 600, the key once") {
                val out = exec(e1, tab, "stat -c %a ~/.ssh ~/.ssh/authorized_keys; grep -cF '$b64' ~/.ssh/authorized_keys").stdoutText().trim().lines()
                assertEquals(listOf("700", "600", "1"), out)
            }
            step("the fresh key now signs in by itself") {
                val t = open(engine(), freshHost)
                assertEquals(TabState.CONNECTED, t.state)
            }
            step("install again over the OPEN connection: already there, still one line") {
                assertEquals(KeyInstall.Outcome.AlreadyThere, install(e1, bedHost, fresh))
                assertEquals("1", exec(e1, tab, "grep -cF '$b64' ~/.ssh/authorized_keys").stdoutText().trim())
            }
            step("a missing ~/.ssh is created 700 with a 600 authorized_keys") {
                val cmd = KeyInstall.command(fresh)!!
                val out = exec(e1, tab, "T=\$(mktemp -d); HOME=\$T $cmd; stat -c %a \$T/.ssh \$T/.ssh/authorized_keys; grep -cF '$b64' \$T/.ssh/authorized_keys; rm -rf \$T")
                val lines = out.stdoutText().trim().lines()
                assertEquals(listOf(KeyInstall.INSTALLED_MARK, "700", "600", "1"), lines)
            }
            step("a key the server refuses (added, but not accepted): the host keeps its saved password") {
                val ref = stores.vault.putChars(VaultKind.PASSWORD, "unused-pw".toCharArray(), label = "c18a")
                val pwHost = bedHost("c18a-pw-refused", HostAuth.Password(ref))
                val never = stores.keys.add(SshKeys.generate(KeyType.ED25519, "c18a-never@test", null), "c18a never installed", "generated", hadPassphrase = false)
                assertFalse(verify(e1, pwHost, never))
                assertEquals(HostAuth.Password(ref), stores.hosts.get(pwHost.id)!!.auth)
                assertTrue("password kept", stores.vault.contains(ref))
            }
            step("the installed key signs in by itself: the host switches to it, its password goes, it connects") {
                val ref = stores.vault.putChars(VaultKind.PASSWORD, "unused-pw".toCharArray(), label = "c18a")
                val pwHost = bedHost("c18a-pw-ok", HostAuth.Password(ref))
                assertTrue(verify(e1, pwHost, fresh))
                assertEquals(HostAuth.Key(fresh.id), stores.hosts.get(pwHost.id)!!.auth)
                assertFalse("password dropped", stores.vault.contains(ref))
                assertEquals(TabState.CONNECTED, open(engine(), stores.hosts.get(pwHost.id)!!).state)
            }
        } finally {
            // put the bed back: drop the fresh key's line (cat > keeps the file's mode)
            val e = cleanupEngine
            val t = cleanupTab
            if (e != null && t != null && t.state == TabState.CONNECTED) {
                val r = exec(e, t, "f=~/.ssh/authorized_keys; grep -vF '$b64' \"\$f\" > \"\$f.c18a\"; cat \"\$f.c18a\" > \"\$f\"; rm -f \"\$f.c18a\"; grep -cF '$b64' \"\$f\"; stat -c %a \"\$f\"")
                notes.add("cleanup: " + r.stdoutText().trim().replace("\n", " "))
            }
        }
        step("after cleanup the fresh key is refused again") {
            val t = open(engine(), stores.hosts.save(freshHost.copy(id = "c18a-fresh2")))
            assertEquals(TabState.FAILED, t.state)
        }
    }
}
