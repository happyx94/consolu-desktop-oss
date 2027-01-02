package com.lulabs.consolu.desktop.e2e

import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.AccessAuth
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.data.Sealed
import com.lulabs.consolu.data.VaultCipher
import com.lulabs.consolu.desktop.api.ShellCallbacks
import com.lulabs.consolu.desktop.api.TabState
import com.lulabs.consolu.desktop.session.SessionEngine
import com.lulabs.consolu.desktop.session.Tab
import com.lulabs.consolu.desktop.session.TabMenu
import com.lulabs.consolu.desktop.sftp.DropFiles
import com.lulabs.consolu.desktop.sftp.SftpSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File
import java.nio.file.Files
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.swing.SwingUtilities

/**
 * 0.1.7 engine features against the test bed (CONSOLU_E2E=1 on the build host): duplicate tab = a second live SSH
 * session on the same host, rename / reorder / Ctrl+digit jump / close others; a multi-file drop uploads with one row
 * per file up front and a queued file can be cancelled before it starts. [signInAgainDropsTheCachedToken] needs no bed.
 */
class UiCE2E {
    private val secrets = File(System.getenv("CONSOLU_TESTBED_SECRETS") ?: (System.getProperty("user.home") + "/consolu-testbed/secrets"))
    private lateinit var dir: File
    private lateinit var stores: AppStores
    private lateinit var engine: SessionEngine
    private val notes = ArrayList<String>()

    private class MemCipher : VaultCipher {
        override val keyAlias = "uic_memory_key"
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

    private fun start() {
        dir = Files.createTempDirectory("consolu-uic").toFile()
        stores = AppStores(dir, Notifier { it.run() }, MemCipher(), "uic")
        engine = SessionEngine(stores, object : ShellCallbacks {
            override fun openBrowser(url: String) { synchronized(notes) { notes.add("openBrowser") } }
            override fun notify(message: String) { synchronized(notes) { notes.add("notify: $message") } }
        }, withUi = false)
        engine.prompts.auto = { p -> if (p is com.lulabs.consolu.service.Prompt.HostKey) { p.accept(); true } else false }
    }

    private fun bed() {
        assumeTrue("set CONSOLU_E2E=1 on the test-bed host", System.getenv("CONSOLU_E2E") == "1")
        assumeTrue("test-bed secrets missing", File(secrets, "id_ed25519").isFile)
        start()
    }

    @After fun tearDown() {
        if (::engine.isInitialized) engine.shutdown()
        if (::dir.isInitialized) dir.deleteRecursively()
    }

    private fun host(): Host {
        val raw = File(secrets, "id_ed25519").readBytes()
        val keyId = try {
            val r = SshKeys.import(raw) as? KeyImportResult.Ok ?: throw AssertionError("bed key did not import")
            stores.keys.add(r.material, "uic", origin = "import", hadPassphrase = false).id
        } finally { raw.fill(0) }
        return stores.hosts.save(Host(id = "uic-direct", name = "bed", hostname = "127.0.0.1", port = 2222, username = "consolu", auth = HostAuth.Key(keyId)))
    }

    private fun waitFor(ms: Long, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(50) }
        throw AssertionError("timed out: $what")
    }
    private fun <T> edt(f: () -> T): T { var r: T? = null; SwingUtilities.invokeAndWait { r = f() }; @Suppress("UNCHECKED_CAST") return r as T }

    @Test fun duplicateRenameReorderJumpCloseOthers() {
        bed()
        val h = host()
        val a = edt { engine.openTab(h) }
        waitFor(60_000, "first tab connected (${a.info?.failure})") { a.state == TabState.CONNECTED }
        assertEquals(listOf("uic.tab.rename", "uic.tab.duplicate", "pane.split_right", "pane.split_down", "log.start", "watch.menu", "quiet.menu", "bcast.menu.start", "uic.tab.close_others", "session.tab.close"), TabMenu.entries(engine, a).map { it.first })
        assertEquals("close others is off with one tab", false, TabMenu.entries(engine, a).first { it.first == "uic.tab.close_others" }.second)
        // 0.1.20: Type into all tabs needs a second connected session
        assertEquals("type into all tabs is off with one session", false, TabMenu.entries(engine, a).first { it.first == "bcast.menu.start" }.second)

        val b = edt { TabMenu.run(engine, a, "uic.tab.duplicate"); engine.tabObjects.first { it.id != a.id } }
        waitFor(60_000, "duplicate connected (${b.info?.failure} ${b.info?.failureMessage})") { b.state == TabState.CONNECTED }
        assertEquals("a second live session", 2, engine.tabObjects.count { it.state == TabState.CONNECTED })
        assertTrue("own session", a.sessionId != null && b.sessionId != null && a.sessionId != b.sessionId)
        assertEquals("edits / results go to the saved host", "uic-direct", b.hostId)
        assertEquals("bed (2)", b.title)
        assertEquals(listOf(a.id, b.id), engine.tabObjects.map { it.id })
        assertEquals("opening the saved host again goes to its own tab", a.id, edt { engine.open(h); engine.activeId })

        // review fix: a saved forward added in the duplicate goes to the saved host, never a new "quick-dup:…" host
        val spec = com.lulabs.consolu.core.model.ForwardSpec(id = "fwd-uic", kind = com.lulabs.consolu.core.model.ForwardKind.LOCAL,
            bindPort = 18_088, destHost = "localhost", destPort = 80)
        edt { engine.saveHostChange(b) { it.copy(forwards = it.forwards + spec) } }
        assertEquals("hosts list unchanged", listOf("uic-direct"), stores.hosts.all().map { it.id })
        assertEquals(listOf("fwd-uic"), stores.hosts.get("uic-direct")!!.forwards.map { it.id })
        assertTrue("the duplicate keeps its private copy", b.host.id.startsWith("quick-dup:") && b.host.forwards.any { it.id == "fwd-uic" })
        assertEquals("saved host still edited from the duplicate", "uic-direct", b.hostId)
        edt { engine.saveHostChange(b) { it.copy(forwards = it.forwards.filterNot { f -> f.id == "fwd-uic" }) } }
        assertTrue(stores.hosts.get("uic-direct")!!.forwards.isEmpty())
        assertEquals(listOf("uic-direct"), stores.hosts.all().map { it.id })

        edt { engine.renameTab(b.id, "  logs  ") }
        assertEquals("logs", b.title)
        edt { engine.renameTab(b.id, "") }
        assertEquals("bed (2)", b.title)

        val c = edt { engine.duplicate(a.id)!! }
        waitFor(60_000, "third connected") { c.state == TabState.CONNECTED }
        assertEquals(listOf(a.id, c.id, b.id), engine.tabObjects.map { it.id })
        edt { engine.moveTab(a.id, 2) }
        assertEquals(listOf(c.id, b.id, a.id), engine.tabObjects.map { it.id })
        edt { engine.moveTab(a.id, -5) }
        assertEquals(listOf(a.id, c.id, b.id), engine.tabObjects.map { it.id })

        edt { engine.jumpTo(2) }; assertEquals(c.id, engine.activeId)
        edt { engine.jumpTo(9) }; assertEquals("Ctrl+9 = last", b.id, engine.activeId)
        edt { engine.jumpTo(7) }; assertEquals("no 7th tab: stay", b.id, engine.activeId)

        // 0.1.9: the menu's Rename selects the tab without handing the keyboard to its terminal, and asks the chip for its field
        edt { TabMenu.run(engine, a, "uic.tab.rename") }
        assertEquals(a.id, engine.activeId)
        assertEquals(a.id, engine.renameRequest)
        edt { engine.renameRequest = null }

        // 0.1.9: closing a connected tab (×, middle-click, Ctrl+Shift+W, menu) asks first, like Disconnect
        com.lulabs.consolu.desktop.session.DisconnectConfirm.set(true)
        edt { TabMenu.run(engine, b, "session.tab.close") }
        assertEquals("asks, keeps the tab", listOf(b.id), engine.closeAsk)
        assertEquals(3, engine.tabObjects.size)
        edt { engine.closeAsk = null }
        edt { TabMenu.run(engine, c, "uic.tab.close_others") }
        assertEquals("close others asks once for both", listOf(a.id, b.id), engine.closeAsk)
        assertEquals(3, engine.tabObjects.size)
        edt { engine.closeAsk = null }

        edt { engine.closeOthers(c.id) }
        waitFor(10_000, "others closed") { engine.tabObjects.map { it.id } == listOf(c.id) }
        assertEquals(TabState.CONNECTED, c.state)

        // a disconnected tab closes at once; "Don't ask again" (switch off) closes a connected one at once too
        edt { engine.disconnect(c.id) }
        waitFor(10_000, "disconnected") { c.state != TabState.CONNECTED }
        val d = edt { engine.duplicate(c.id)!! }
        edt { engine.requestClose(listOf(c.id)) }
        assertNull(engine.closeAsk)
        assertEquals(listOf(d.id), engine.tabObjects.map { it.id })
        waitFor(60_000, "dup connected") { d.state == TabState.CONNECTED }
        com.lulabs.consolu.desktop.session.DisconnectConfirm.set(false)
        try {
            edt { engine.requestClose(listOf(d.id)) }
            assertNull(engine.closeAsk)
            assertTrue(engine.tabObjects.isEmpty())
        } finally { com.lulabs.consolu.desktop.session.DisconnectConfirm.set(true) }
    }

    @Test fun multiFileDropUploadsWithRowsUpFrontAndQueuedCancel() {
        bed()
        val h = host()
        val tab: Tab = edt { engine.openTab(h) }
        waitFor(60_000, "connected") { tab.state == TabState.CONNECTED }
        val s: SftpSession = edt { engine.files(tab)!! }
        waitFor(30_000, "sftp ready") { s.phase == SftpSession.Phase.READY }
        val remoteDir = s.home.trimEnd('/') + "/uic-" + System.currentTimeMillis().toString(36)
        s.fs!!.mkdir(remoteDir)
        val big = File(dir, "big.bin").apply { writeBytes(ByteArray(24 * 1024 * 1024).also { SecureRandom().nextBytes(it) }) }
        val small = File(dir, "small.txt").apply { writeText("hello\n") }
        val skipped = File(dir, "skipped.bin").apply { writeBytes(ByteArray(1024)) }
        val drop = object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
            override fun isDataFlavorSupported(f: DataFlavor) = f == DataFlavor.javaFileListFlavor
            override fun getTransferData(f: DataFlavor): Any = listOf(big, small, skipped)
        }
        val files = DropFiles.extract(drop)!!
        val done = CountDownLatch(1)
        s.upload(files, remoteDir) { done.countDown() }
        waitFor(10_000, "three rows up front") { s.transfers.size == 3 }
        val rows = s.transfers.associateBy { it.name }
        rows.getValue("skipped.bin").cancel.cancel()   // queued behind 24 MB: cancelled before it starts
        assertTrue("upload finished", done.await(180, TimeUnit.SECONDS))
        waitFor(5_000, "rows finished") { s.transfers.all { it.finished } }
        assertNull(rows.getValue("big.bin").error); assertNull(rows.getValue("small.txt").error)
        assertNotNull("queued file skipped", rows.getValue("skipped.bin").error)
        val names = s.fs!!.list(remoteDir).map { it.name }.toSet()
        assertTrue(names.toString(), "big.bin" in names && "small.txt" in names && "skipped.bin" !in names)
        assertEquals(24L * 1024 * 1024, s.fs!!.list(remoteDir).first { it.name == "big.bin" }.size)
        s.fs!!.removeTree(remoteDir)
    }

    /** 0.1.11: Refresh after the current folder was deleted (from the shell) moves up instead of keeping stale rows. */
    @Test fun refreshAfterCurrentFolderDeletedMovesUp() {
        bed()
        val h = host()
        val tab: Tab = edt { engine.openTab(h) }
        waitFor(60_000, "connected") { tab.state == TabState.CONNECTED }
        val s: SftpSession = edt { engine.files(tab)!! }
        waitFor(30_000, "sftp ready") { s.phase == SftpSession.Phase.READY }
        val parent = s.home.trimEnd('/') + "/uic-gone-" + System.currentTimeMillis().toString(36)
        val deep = "$parent/inner"
        s.fs!!.mkdir(parent); s.fs!!.mkdir(deep)
        try {
            s.fs!!.upload("x\n".byteInputStream(), 2, "$deep/stale.txt", com.lulabs.consolu.core.sftp.ConflictPolicy.REPLACE)
            edt { s.cd(deep) }
            waitFor(10_000, "listed") { s.cwd == deep && s.existingNames() == setOf("stale.txt") }
            s.fs!!.removeTree(deep)
            edt { s.refresh() }
            waitFor(10_000, "moved up") { s.cwd == parent }
            assertTrue("stale rows gone", s.entries.none { it.name == "stale.txt" })
            assertNotNull("says why it moved", s.error)
        } finally { try { s.fs!!.removeTree(parent) } catch (_: Exception) { } }
    }

    /**
     * 0.1.10: a drop of two same-named files ("notes.txt" from two folders) into a folder that already has notes.txt.
     * Skip adds nothing (not even "notes (1).txt" for the twin); Keep both adds both under free names and the transfer
     * rows show the names the server really used.
     */
    @Test fun uploadSkipVersusKeepBothWithSameNamedFiles() {
        bed()
        val h = host()
        val tab: Tab = edt { engine.openTab(h) }
        waitFor(60_000, "connected") { tab.state == TabState.CONNECTED }
        val s: SftpSession = edt { engine.files(tab)!! }
        waitFor(30_000, "sftp ready") { s.phase == SftpSession.Phase.READY }
        val remoteDir = s.home.trimEnd('/') + "/uic-dup-" + System.currentTimeMillis().toString(36)
        s.fs!!.mkdir(remoteDir)
        try {
            s.fs!!.upload("server copy\n".byteInputStream(), 12, "$remoteDir/notes.txt", com.lulabs.consolu.core.sftp.ConflictPolicy.REPLACE)
            edt { s.cd(remoteDir) }
            waitFor(10_000, "listed") { s.cwd == remoteDir && s.existingNames() == setOf("notes.txt") }
            val a = File(dir, "a").apply { mkdirs() }.let { File(it, "notes.txt").apply { writeText("from a\n") } }
            val b = File(dir, "b").apply { mkdirs() }.let { File(it, "notes.txt").apply { writeText("from b, longer\n") } }

            val skipDone = CountDownLatch(1)
            edt { s.upload(listOf(a, b), remoteDir, com.lulabs.consolu.desktop.sftp.UploadConflicts.Choice.SKIP) { skipDone.countDown() } }
            assertTrue("skip finished", skipDone.await(60, TimeUnit.SECONDS))
            val afterSkip = s.fs!!.list(remoteDir).map { it.name }.toSet()
            assertEquals("Skip adds nothing", setOf("notes.txt"), afterSkip)
            assertEquals("server copy untouched", 12L, s.fs!!.list(remoteDir).first { it.name == "notes.txt" }.size)
            assertTrue("no rows for skipped files", s.transfers.isEmpty())

            edt { s.refresh() }
            waitFor(10_000, "relisted") { s.existingNames() == setOf("notes.txt") }
            val keepDone = CountDownLatch(1)
            edt { s.upload(listOf(a, b), remoteDir, com.lulabs.consolu.desktop.sftp.UploadConflicts.Choice.KEEP_BOTH) { keepDone.countDown() } }
            assertTrue("keep both finished", keepDone.await(60, TimeUnit.SECONDS))
            waitFor(5_000, "rows finished") { s.transfers.size == 2 && s.transfers.all { it.finished } }
            val entries = s.fs!!.list(remoteDir).associateBy { it.name }
            assertEquals("Keep both adds both", setOf("notes.txt", "notes (1).txt", "notes (2).txt"), entries.keys)
            assertEquals("original kept", 12L, entries.getValue("notes.txt").size)
            assertEquals("both uploads landed", setOf(7L, 15L), setOf(entries.getValue("notes (1).txt").size, entries.getValue("notes (2).txt").size))
            assertTrue("rows carry no error: " + s.transfers.map { it.error }, s.transfers.none { it.error != null })
            assertEquals("rows show the real names", setOf("notes (1).txt", "notes (2).txt"), s.transfers.map { it.name }.toSet())
        } finally { try { s.fs!!.removeTree(remoteDir) } catch (_: Exception) { } }
    }

    /** "Sign in again" on a browser-sign-in Access route drops the cached (refused) app token before redialling. */
    @Test fun signInAgainDropsTheCachedToken() {
        start()
        val access = "ssh.uic-test.invalid"
        stores.cfIdentities.saveBrowserToken(access, "header.payload.sig".toByteArray(), "someone@example.com", System.currentTimeMillis() + 3_600_000)
        assertNotNull(stores.cfIdentities.browserFor(access))
        val h = stores.hosts.save(Host(id = "uic-cf", name = "cf", hostname = access, port = 22, username = "u",
            auth = HostAuth.AskEveryTime, route = Route.CloudflareAccess(access, AccessAuth.BrowserSignIn)))
        val tab = edt { engine.openTab(h) }
        waitFor(60_000, "first attempt over") { tab.state == TabState.FAILED || tab.state == TabState.DISCONNECTED || synchronized(notes) { "openBrowser" in notes } }
        edt { engine.signInAgain(tab.id) }
        assertNull("cached sign-in dropped", stores.cfIdentities.browserFor(access))
    }
}
