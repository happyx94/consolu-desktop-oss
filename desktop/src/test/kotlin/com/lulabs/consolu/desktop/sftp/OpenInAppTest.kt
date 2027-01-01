package com.lulabs.consolu.desktop.sftp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.14.0: Open in default app: which files are never opened, and when a save counts as done. */
class OpenInAppTest {
    @Test fun scriptsAndProgramsAreNeverOpened() {
        for (n in listOf("setup.exe", "run.BAT", "deploy.ps1", "x.vbs", "app.jar", "tool.py", "a.lnk", "evil.bat.", "evil.bat  ", "go.cmd", "k.reg", "h.hta",
                          "budget.XLSM", "letter.docm", "deck.pptm", "notes.one", "db.accdb.mdb", "server.rdp", "disk.iso", "vm.vhdx",
                          "dark.theme", "q.search-ms", "x.appinstaller", "app.jnlp", "kb5034.msu", "drivers.cab", "lib.DLL", "old.hlp"))
            assertTrue(n, OpenInApp.runsWhenOpened(n))
        for (n in listOf("notes.txt", "nginx.conf", "app.log", "data.csv", "photo.JPG", "report.xlsx", "Makefile", ".bashrc", "bat", "exe.txt",
                          "budget.xlsx", "letter.docx", "deck.pptx", "image.png"))
            assertFalse(n, OpenInApp.runsWhenOpened(n))
    }

    @Test fun aSaveIsDoneOnceTheFileStopsMoving() {
        val base = OpenInApp.Stamp(10, 1000)
        val mid = OpenInApp.Stamp(4, 2000)
        val end = OpenInApp.Stamp(12, 2100)
        assertFalse("unchanged", OpenInApp.saveDone(base, base, base))
        assertFalse("changed this tick: maybe still writing", OpenInApp.saveDone(base, base, mid))
        assertFalse("still moving", OpenInApp.saveDone(base, mid, end))
        assertTrue("changed and then still for a tick", OpenInApp.saveDone(base, end, end))
        assertFalse("file gone", OpenInApp.saveDone(base, end, null))
        assertFalse("already sent", OpenInApp.saveDone(end, end, end))
    }

    @Test fun eachOpenedFileGetsItsOwnFolder() {
        val a = OpenInApp.newFolder(); val b = OpenInApp.newFolder()
        try {
            assertTrue(a.isDirectory && b.isDirectory)
            assertTrue(a != b)
            assertEquals(a.parentFile, b.parentFile)
        } finally { a.delete(); b.delete() }
    }

    @Test fun aSaveOnlyOverwritesWhatWasFetched() {
        val a = com.lulabs.consolu.core.sftp.ResumePlan.Fingerprint(10, 100)
        val b = com.lulabs.consolu.core.sftp.ResumePlan.Fingerprint(11, 101)
        assertEquals(OpenInApp.Send.UPLOAD, OpenInApp.decide(false, a, a))
        assertEquals("changed on the server", OpenInApp.Send.CONFLICT, OpenInApp.decide(false, a, b))
        assertEquals("no fingerprint from the fetch: can't vouch, ask", OpenInApp.Send.CONFLICT, OpenInApp.decide(false, null, a))
        assertEquals("gone or unreadable now: ask", OpenInApp.Send.CONFLICT, OpenInApp.decide(false, a, null))
        assertEquals("Upload anyway", OpenInApp.Send.UPLOAD, OpenInApp.decide(true, a, b))
        assertEquals(OpenInApp.Send.UPLOAD, OpenInApp.decide(true, null, null))
    }

    @Test fun anUnsentSaveIsSentAfterAReconnect() {
        val dir = OpenInApp.newFolder()
        try {
            val f = java.io.File(dir, "a.conf").apply { writeText("v1") }
            val o = SftpSession.OpenedFile("/etc/a.conf", f, false, "h1")
            assertFalse("fresh copy: nothing to send", o.pending())
            val clean = o.carried()
            assertFalse(clean.unsent)
            assertEquals(o.base, clean.base)
            // saved while the session was down: the next session sends it once it has looked twice
            f.writeText("v2 edited"); f.setLastModified(f.lastModified() + 5_000)
            assertTrue(o.pending())
            val c = o.carried()
            assertTrue(c.unsent)
            val now = OpenInApp.Stamp.of(f)
            assertFalse("first look after the reconnect: still settling", OpenInApp.saveDone(c.base!!, c.seen, now))
            assertTrue("second look: sent", OpenInApp.saveDone(c.base!!, now, now))
            // an upload that was running when the session ended counts as not sent too
            val o2 = SftpSession.OpenedFile("/etc/b.conf", f, false, "h1")
            o2.sending.set(true)
            assertTrue(o2.carried().unsent)
        } finally { dir.deleteRecursively() }
    }

    @Test fun aClosedDisconnectedTabNamesItsUnsentSavesAndClearsTheRest() {
        val d1 = OpenInApp.newFolder(); val d2 = OpenInApp.newFolder()
        try {
            val clean = SftpSession.OpenedFile("/a.conf", java.io.File(d1, "a.conf").apply { writeText("v1") }, false, "h1").carried()
            val f2 = java.io.File(d2, "b.conf").apply { writeText("v1") }
            val held = SftpSession.OpenedFile("/b.conf", f2, false, "h1").carried()
            // saved in the app after the tab was disconnected
            f2.writeText("v2 edited"); f2.setLastModified(f2.lastModified() + 5_000)
            var said: Pair<String, String>? = null
            val named = SftpSession.dropCarried(listOf(clean, held)) { m, label, _ -> said = m to label }
            assertEquals(listOf(held), named)
            assertEquals(com.lulabs.consolu.desktop.i18n.tr("sftp.open_app.unsent_one", "b.conf"), said?.first)
            assertEquals(com.lulabs.consolu.desktop.i18n.tr("sftp.show_in_folder"), said?.second)
            assertTrue("the unsent copy stays", f2.readText() == "v2 edited")
            assertFalse("the clean copy's folder goes", d1.exists())
            // nothing unsent: nothing said
            said = null
            assertTrue(SftpSession.dropCarried(emptyList()) { m, l, _ -> said = m to l }.isEmpty())
            assertEquals(null, said)
        } finally { d1.deleteRecursively(); d2.deleteRecursively() }
    }

    @Test fun longNamesKeepTheirExtension() {
        assertEquals("short.txt", OpenInApp.shortName("short.txt"))
        val long = "x".repeat(300) + ".conf"
        val s = OpenInApp.shortName(long)
        assertEquals(120, s.length)
        assertTrue(s.endsWith(".conf"))
        assertEquals(120, OpenInApp.shortName("y".repeat(300)).length)
    }

    @Test fun freeSpaceAndSize() {
        assertTrue(OpenInApp.fits(10, 1L shl 30))
        assertFalse(OpenInApp.fits(1L shl 30, 1L shl 30))
        assertTrue("unknown free space doesn't block", OpenInApp.fits(1L shl 40, 0))
        assertTrue(OpenInApp.LARGE_BYTES == 200L * 1024 * 1024)
    }

    @Test fun oldTempFoldersAreSweptNewOnesStay() {
        val root = java.nio.file.Files.createTempDirectory("open-sweep").toFile()
        try {
            val old = java.io.File(root, "old1").apply { mkdirs() }
            java.io.File(old, "a.txt").apply { writeText("x"); setLastModified(1_000) }
            old.setLastModified(1_000)
            val fresh = java.io.File(root, "new1").apply { mkdirs() }
            java.io.File(fresh, "b.txt").writeText("y")
            assertEquals(1, OpenInApp.sweep(root, System.currentTimeMillis()))
            assertFalse(old.exists())
            assertTrue(fresh.exists())
        } finally { root.deleteRecursively() }
    }

    @Test fun zoneMarkIsWindowsOnly() {
        val dir = OpenInApp.newFolder()
        try {
            val f = java.io.File(dir, "a.docx").apply { writeText("x") }
            assertFalse(OpenInApp.markFromInternet(f, windows = false))
            assertEquals("[ZoneTransfer]\r\nZoneId=3\r\n", OpenInApp.ZONE_IDENTIFIER)
            assertEquals(null, OpenInApp.Stamp.of(java.io.File(dir, "missing")))
            assertEquals(null, OpenInApp.Stamp.of(dir))
        } finally { dir.deleteRecursively() }
    }

    // ------------------------------------------------------------------------------------------------ 1.16.0

    @Test fun aSameSizeSameTimeSaveIsStillSeen() {
        val dir = java.nio.file.Files.createTempDirectory("oia116").toFile()
        try {
            val f = java.io.File(dir, "a.conf")
            f.writeText("port=8080\n")
            val t = f.lastModified()
            val base = OpenInApp.Stamp.of(f)!!
            f.writeText("port=9090\n") // same length
            f.setLastModified(t)          // and the same time (a save within the file system's time step)
            val now = OpenInApp.Stamp.of(f, base)!!
            assertEquals(base.size, now.size); assertEquals(base.mtime, now.mtime)
            assertFalse("content differs", now.same(base))
            assertTrue("done once it stays put", OpenInApp.saveDone(base, now, OpenInApp.Stamp.of(f, now)))
            assertFalse("nothing new: not a save", OpenInApp.saveDone(base, base, OpenInApp.Stamp.of(f.also { it.writeText("port=8080\n"); it.setLastModified(t) }, now)))
        } finally { dir.deleteRecursively() }
    }

    @Test fun aLookThatCouldNotReadTheContentIsNotASave() {
        val a = OpenInApp.Stamp(10, 1000, 42L)
        assertTrue(OpenInApp.Stamp(10, 1000, null).same(a))
        assertTrue(a.same(OpenInApp.Stamp(10, 1000, null)))
        assertFalse(a.same(OpenInApp.Stamp(10, 1000, 43L)))
        assertFalse(a.same(OpenInApp.Stamp(11, 1000, 42L)))
        assertFalse(a.same(null))
        assertFalse(OpenInApp.saveDone(a, OpenInApp.Stamp(10, 1000, null), OpenInApp.Stamp(10, 1000, null)))
    }

    @Test fun bigFilesGoBySizeAndTime() {
        val dir = java.nio.file.Files.createTempDirectory("oia116b").toFile()
        try {
            val f = java.io.File(dir, "big.bin")
            java.io.RandomAccessFile(f, "rw").use { it.setLength(OpenInApp.HASH_CAP + 1) }
            assertEquals(null, OpenInApp.Stamp.of(f)!!.crc)
        } finally { dir.deleteRecursively() }
    }

    @Test fun ourOwnUploadIsNotAServerChange() {
        val fetched = com.lulabs.consolu.core.sftp.ResumePlan.Fingerprint(10, 100)
        val now = com.lulabs.consolu.core.sftp.ResumePlan.Fingerprint(12, 200)
        var reads = 0
        fun remote(h: String?): () -> String? = { reads++; h }
        fun s(h: String, size: Long = 12) = OpenInApp.Sent(size, h)
        assertEquals("unchanged: no read", OpenInApp.Send.UPLOAD, OpenInApp.decide(false, fetched, fetched, s("L"), listOf(), remote("X")))
        assertEquals(0, reads)
        assertEquals("the server already holds this save", OpenInApp.Send.ALREADY_THERE, OpenInApp.decide(false, fetched, now, s("L"), listOf(), remote("L")))
        assertEquals("it holds an earlier upload of ours", OpenInApp.Send.UPLOAD, OpenInApp.decide(false, fetched, now, s("L", 5), listOf(s("O1", 7), s("O2")), remote("O2")))
        assertEquals("someone else's change", OpenInApp.Send.CONFLICT, OpenInApp.decide(false, fetched, now, s("L"), listOf(s("O1")), remote("X")))
        assertEquals("can't read it: ask", OpenInApp.Send.CONFLICT, OpenInApp.decide(false, fetched, now, s("L"), listOf(s("O1")), remote(null)))
        assertEquals("gone: ask", OpenInApp.Send.CONFLICT, OpenInApp.decide(false, fetched, null, s("L"), listOf(s("L")), remote("L")))
        assertEquals("Upload anyway", OpenInApp.Send.UPLOAD, OpenInApp.decide(true, fetched, now, null, listOf(), remote("X")))
        assertEquals("nothing to compare: ask", OpenInApp.Send.CONFLICT, OpenInApp.decide(false, fetched, now, null, listOf(), remote("X")))
        // 1.16.0 review: a server size that matches neither this save nor any of ours can't be either: no read
        reads = 0
        assertEquals("other size: ask without reading", OpenInApp.Send.CONFLICT, OpenInApp.decide(false, fetched, now, s("L", 5), listOf(s("O1", 7)), remote("L")))
        assertEquals(0, reads)
        assertEquals("a size one of ours had: read", OpenInApp.Send.UPLOAD, OpenInApp.decide(false, fetched, now, s("L", 5), listOf(s("O1", 12)), remote("O1")))
        assertEquals(1, reads)
    }

    @Test fun sizeAndHashInOnePass() {
        val dir = java.nio.file.Files.createTempDirectory("oia116s").toFile()
        try {
            val f = java.io.File(dir, "a.txt").apply { writeText("hello\n") }
            val got = OpenInApp.sent(f)!!
            assertEquals(6L, got.size)
            assertEquals(OpenInApp.sha256(f), got.sha)
            assertEquals(null, OpenInApp.sent(java.io.File(dir, "missing")))
        } finally { dir.deleteRecursively() }
    }

    @Test fun contentHashes() {
        val dir = java.nio.file.Files.createTempDirectory("oia116c").toFile()
        try {
            val f = java.io.File(dir, "x.txt"); f.writeText("abc")
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", OpenInApp.sha256(f))
            assertEquals(OpenInApp.sha256(f), "abc".byteInputStream().use { OpenInApp.sha256(it) })
            assertEquals(null, "abcd".byteInputStream().use { OpenInApp.sha256(it, cap = 3) })
            assertEquals(0x352441c2L, OpenInApp.crc32(f))
        } finally { dir.deleteRecursively() }
    }
}
