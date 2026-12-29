package com.lulabs.consolu.desktop.platform

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 0.1.18 crash log + diagnostics: the last-run marker, the report and its masking. */
class DiagnosticsTest {
    private lateinit var dir: File

    @Before fun setUp() { dir = Files.createTempDirectory("c18-diag").toFile(); LastRun.resetForTests(); AppLog.useDir(dir) }
    @After fun tearDown() { AppLog.useDir(null); LastRun.resetForTests(); dir.deleteRecursively() }

    @Test fun cleanExitLeavesNoNotice() {
        assertNull("first run ever", LastRun.begin("0.1.18", dir, now = 1_000))
        LastRun.end()
        assertFalse(File(dir, LastRun.MARKER).exists())
        assertNull(LastRun.begin("0.1.18", dir, now = 2_000))
    }

    @Test fun killedRunIsReportedOnce() {
        LastRun.begin("0.1.18", dir, now = 1_000)
        // no end(): killed / power cut
        val u = LastRun.begin("0.1.18", dir, now = 5_000)
        assertNotNull(LastRun.noticeFor(u, "0.1.18")); assertEquals("0.1.18", u!!.version); assertFalse(u.fatal); assertNull(u.crashFile)
        LastRun.end()
        assertNull("said once", LastRun.begin("0.1.18", dir, now = 9_000))
    }

    @Test fun fatalCrashKeepsTheMarkerAndPointsAtItsReport() {
        val start = System.currentTimeMillis()
        LastRun.begin("0.1.18", dir, now = start)
        val f = AppLog.crash("main window", IllegalStateException("boom"), "0.1.18")
        assertNotNull(f)
        LastRun.markFatal()
        LastRun.end() // the normal exit path still runs after a fatal crash
        assertTrue(File(dir, LastRun.MARKER).exists())
        val u = LastRun.begin("0.1.18", dir)!!
        assertTrue(u.fatal)
        assertEquals(f!!.name, u.crashFile!!.name)
        // the uncaught error also went to the rotating log
        assertTrue(File(dir, "consolu.log").readText().contains("crash in main window"))
    }

    @Test fun reportHasTheBasicsAndTheLastLogLines() {
        repeat(250) { AppLog.info("line $it") }
        val r = Diagnostics.report("0.1.18", 1.5, dir = dir)
        assertTrue(r.contains("Consolu for Windows 0.1.18"))
        assertTrue(r.contains("Display scale: 150%"))
        assertTrue(r.contains("Java: ")); assertTrue(r.contains("OS: "))
        assertTrue(r.contains("last 200 log lines"))
        assertTrue(r.contains("line 249")); assertFalse(r.contains("line 49\n"))
        assertEquals(200, Diagnostics.lastLines(dir, 200).size)
    }

    @Test fun hostsUsersAndAddressesAreMasked() {
        val log = """
            2026-12-28 01:40:12.345 INFO [connect] dev@build.example.com:22 via 10.1.2.3 and fd7a:115c:a1e0::1234 (also 2001:db8:0:0:0:0:0:1)
            2026-12-28 01:40:13.000 WARN [x] mynas refused; home C:\Users\alice\.ssh\config and /home/bob/.ssh
            	at com.jcraft.jsch.Session.connect(Session.java:519)
            	at com.lulabs.consolu.desktop.app.AppState.toast(AppState.kt:155)
            loopback 127.0.0.1 stays; version 1.2.3.4-beta? and 0.1.18 stays
        """.trimIndent()
        val out = Diagnostics.redactPersonal(log, names = listOf("mynas", "dev", "x"))
        for (gone in listOf("build.example.com", "10.1.2.3", "fd7a:115c:a1e0::1234", "2001:db8", "mynas", "alice", "bob", "dev@")) {
            assertFalse("$gone in:\n$out", out.contains(gone))
        }
        assertTrue(out.contains("01:40:12.345"))                 // times aren't addresses
        assertTrue(out.contains("com.jcraft.jsch.Session.connect(Session.java:519)"))
        assertTrue(out.contains("com.lulabs.consolu.desktop.app.AppState.toast(AppState.kt:155)"))
        assertTrue(out.contains("127.0.0.1"))
        assertTrue(out.contains("0.1.18"))
        assertTrue(out.contains("<user>@<host>:22"))
    }

    // 0.1.20 (review 3b): hosts that were never saved, so [names] can't catch them.
    @Test fun unsavedLocalHostsSingleLabelsAndMacsAreMasked() {
        val log = """
            INFO [connect] build01.lab:22 and git.corp, nas.box, wiki.intranet, pi.lan, tv.home, ci.internal
            INFO [connect] ops@jumpbox:22 then ssh fileserver -p 2200 and route_pick host=printer3 restart=network_changed
            INFO [disc] neighbour aa:bb:cc:dd:ee:0f and 00-1A-2B-3C-4D-5E answered
            INFO [route] route_pick host=0b9f6f8e-3c1a-4d2e-9a77-1234567890ab winner=r1 at 01:40:12
            INFO [ssh] ssh handshake ok; ssh config read; host=localhost stays
            at com.jcraft.jsch.Session.connect(Session.java:519)
        """.trimIndent()
        val out = Diagnostics.redactPersonal(log)
        for (gone in listOf("build01", "git.corp", "nas.box", "wiki.intranet", "pi.lan", "tv.home", "ci.internal", "jumpbox",
                "fileserver", "printer3", "aa:bb:cc", "dd:ee:0f", "00-1A-2B", "4D-5E", "ops@")) {
            assertFalse("$gone in:\n$out", out.contains(gone))
        }
        assertTrue(out, out.contains("<user>@<host>:22"))
        assertTrue(out, out.contains("ssh <host> -p 2200"))
        assertTrue(out, out.contains("host=<host> restart=network_changed"))
        assertTrue(out, out.contains("<mac> and <mac> answered"))
        // negative controls: host ids, times, the app's own words and stack frames stay readable
        assertTrue(out, out.contains("host=0b9f6f8e-3c1a-4d2e-9a77-1234567890ab"))
        assertTrue(out, out.contains("01:40:12"))
        assertTrue(out, out.contains("ssh handshake ok; ssh config read; host=localhost stays"))
        assertTrue(out, out.contains("com.jcraft.jsch.Session.connect(Session.java:519)"))
    }

    // 0.1.20 (c20b review): the app's own "SSH engine / route / private key" words stay; JSch's one-word host goes
    @Test fun sshWordsStayAndConnectingToAOneWordHostIsMasked() {
        val log = """
            INFO [jsch] Connecting to buildbox port 22
            INFO [jsch] Connecting to 10.9.8.7 port 22
            INFO [jsch] Connecting to localhost port 2222
            INFO [ssh] SSH engine ready; SSH route picked; SSH private key loaded
        """.trimIndent()
        val out = Diagnostics.redactPersonal(log)
        assertFalse(out, out.contains("buildbox")); assertFalse(out, out.contains("10.9.8.7"))
        assertTrue(out, out.contains("Connecting to <host> port 22"))
        assertTrue(out, out.contains("Connecting to localhost port 2222"))
        assertTrue(out, out.contains("SSH engine ready; SSH route picked; SSH private key loaded"))
    }

    // 0.1.20 (merge check): the reconnect / transfer log lines go through the same masking
    @Test fun reconnectAndTransferLinesAreMasked() {
        val log = """
            - resume away=25000ms
            s3-kq1 +61.2 attempt 4 failed reason=NETWORK net=ETIMEDOUT msg="connect to db1.example.lab:22 (10.0.0.9) timed out"
            s3-kq1 +0.4 auto-reconnect off for this host
            s3-kq1 +75.0 back after_drop=14.1s network=Wi-Fi
            WARN [sftp] upload ops@buildbox:/home/carol/big.iso.consolu-part failed: Size check failed: 3 of 9 bytes on the server
        """.trimIndent()
        val out = Diagnostics.redactPersonal(log)
        for (gone in listOf("db1", "example.lab", "10.0.0.9", "buildbox", "carol", "ops@")) assertFalse("$gone in:\n$out", out.contains(gone))
        assertTrue(out, out.contains("- resume away=25000ms"))
        assertTrue(out, out.contains("auto-reconnect off for this host"))
        assertTrue(out, out.contains("back after_drop=14.1s"))
        assertTrue(out, out.contains("Size check failed: 3 of 9 bytes on the server"))
    }

    // 0.1.20 (review 3c): an installer upgrade force-closes the old version; that's not "closed unexpectedly".
    @Test fun versionChangeSuppressesTheNoticeButNotACrash() {
        LastRun.begin("0.1.19", dir, now = 1_000)
        val killedByUpgrade = LastRun.begin("0.1.20", dir, now = 5_000)
        assertNotNull("the marker is still read (and logged)", killedByUpgrade)
        assertNull(LastRun.noticeFor(killedByUpgrade, "0.1.20"))
        // negative controls: same version killed → notice; old version with a window crash → notice; first run → none
        val sameVersion = LastRun.Unclean(1_000, "0.1.20", fatal = false, crashFile = null)
        assertEquals(sameVersion, LastRun.noticeFor(sameVersion, "0.1.20"))
        assertNotNull("stray spaces", LastRun.noticeFor(sameVersion.copy(version = " 0.1.20 "), "0.1.20"))
        val oldCrash = sameVersion.copy(version = "0.1.19", fatal = true)
        assertEquals(oldCrash, LastRun.noticeFor(oldCrash, "0.1.20"))
        assertNull(LastRun.noticeFor(null, "0.1.20"))
    }

    @Test fun windowsSessionEndClearsTheMarker() {
        LastRun.begin("0.1.20", dir, now = 1_000)
        var ended = 0
        assertEquals(1L, SessionEnd.handle(SessionEnd.WM_QUERYENDSESSION, 0, { ended++ }))
        assertEquals("a cancelled sign-out isn't an ending", 0L, SessionEnd.handle(SessionEnd.WM_ENDSESSION, 0, { ended++ }))
        assertEquals(0, ended)
        assertTrue(File(dir, LastRun.MARKER).exists())
        assertNull(SessionEnd.handle(0x0010 /* WM_CLOSE */, 0, { ended++ }))
        assertEquals(0L, SessionEnd.handle(SessionEnd.WM_ENDSESSION, 1, { ended++; LastRun.sessionEnding() }))
        assertEquals(1, ended)
        assertFalse(File(dir, LastRun.MARKER).exists())
        // killed right after (no shutdown hook): the next start has nothing to say
        assertNull(LastRun.begin("0.1.20", dir, now = 9_000))
    }

    @Test fun noticeForEdgeCases() {
        val dirCrash = File(dir, "crash-1.txt").also { it.writeText("x") }
        // a non-fatal crash report from the old version is not a notice after an upgrade (the file stays in the logs)
        assertNull(LastRun.noticeFor(LastRun.Unclean(1, "0.1.19", fatal = false, crashFile = dirCrash), "0.1.20"))
        // same version with a report → notice, report attached
        assertEquals(dirCrash, LastRun.noticeFor(LastRun.Unclean(1, "0.1.20", fatal = false, crashFile = dirCrash), "0.1.20")?.crashFile)
        // an unreadable marker's version ("?") counts as a different version
        assertNull(LastRun.noticeFor(LastRun.Unclean(1, "?", fatal = false, crashFile = null), "0.1.20"))
    }

    @Test fun sessionEndHandlerOnlyEndsOnARealEnd() {
        var ended = 0
        assertEquals("query never blocks", 1L, SessionEnd.handle(SessionEnd.WM_QUERYENDSESSION, 1, { ended++ }))
        assertEquals(0, ended)
        assertEquals(0L, SessionEnd.handle(SessionEnd.WM_ENDSESSION, 0xFFFF_FFFFL, { ended++ }))
        assertEquals("any non-zero wParam = ending", 1, ended)
        for (m in listOf(0x0001, 0x0002, 0x0010, 0x0012)) assertNull(SessionEnd.handle(m, 1, { ended++ }))
        assertEquals(1, ended)
    }

    @Test fun sessionEndKeepsACrashMarker() {
        LastRun.begin("0.1.20", dir, now = 1_000)
        LastRun.markFatal()
        LastRun.sessionEnding()
        assertTrue(File(dir, LastRun.MARKER).exists())
    }
}
