package com.lulabs.consolu.desktop.sftp

import com.lulabs.consolu.desktop.term.OscScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** 0.1.18 "Follow terminal folder": the shell's folder reports, the panel's target, the saved toggle. */
class FollowFolderTest {
    private fun scan(vararg chunks: String): List<OscScanner.Event> {
        val got = ArrayList<OscScanner.Event>()
        val sc = OscScanner { got += it }
        chunks.forEach { sc.feed(it) }
        return got
    }

    @Test fun osc7FileUrl() {
        assertEquals(listOf(OscScanner.Event.Cwd("/var/log", host = "web-1")), scan("\u001b]7;file://web-1/var/log\u0007"))
        // ST terminator, percent-encoding (UTF-8), trailing slash, split across reads
        assertEquals(listOf(OscScanner.Event.Cwd("/srv/my dir/資料", host = "h")), scan("x\u001b]7;file://h/srv/my%20dir/%E8%B3%87%E6%96%99/", "\u001b\\y"))
        assertEquals(listOf(OscScanner.Event.Cwd("/", host = "h")), scan("\u001b]7;file://h/\u0007"))
        // empty host (file:///tmp) works too
        assertEquals(listOf(OscScanner.Event.Cwd("/tmp")), scan("\u001b]7;file:///tmp\u0007"))
    }

    @Test fun conEmuAndITermForms() {
        assertEquals(listOf(OscScanner.Event.Cwd("/opt/app")), scan("\u001b]9;9;\"/opt/app\"\u0007"))
        assertEquals(listOf(OscScanner.Event.Cwd("/home/u")), scan("\u001b]1337;CurrentDir=/home/u\u0007"))
        // ConEmu's other sub-commands stay silent (no notification, no folder)
        assertTrue(scan("\u001b]9;4;1;50\u0007").isEmpty())
        // a Windows path (cmd under ConEmu) isn't a remote folder
        assertTrue(scan("\u001b]9;9;\"C:\\Users\\u\"\u0007").isEmpty())
    }

    @Test fun titleFallback() {
        assertEquals(listOf(OscScanner.Event.Cwd("~/src/app", fromTitle = true)), scan("\u001b]0;dev@web-1: ~/src/app\u0007"))
        assertEquals(listOf(OscScanner.Event.Cwd("/etc", fromTitle = true)), scan("\u001b]2;root@db.local:/etc/\u0007"))
        assertEquals(listOf(OscScanner.Event.Cwd("~", fromTitle = true)), scan("\u001b]0;u@h: ~\u0007"))
        // titles that aren't a prompt: no folder
        for (t in listOf("vim", "htop", "Windows PowerShell", "u@h: ~backup", "u@h: tmp", "make: /x", "ssh u@h")) assertTrue(t, scan("\u001b]0;$t\u0007").isEmpty())
        assertNull(OscScanner.titlePath("top - 10:00:01 up 3 days"))
    }

    @Test fun notificationsStillWork() {
        assertEquals(listOf(OscScanner.Event.Notify(null, "build done")), scan("\u001b]9;build done\u0007"))
    }

    @Test fun targetExpandsHomeAndSkipsNoOps() {
        assertEquals("/home/u/src", FollowFolder.target("~/src", "/home/u", "/"))
        assertEquals("/home/u", FollowFolder.target("~", "/home/u", "/"))
        assertEquals("/var/log", FollowFolder.target("/var/log/", "/home/u", "/home/u"))
        assertNull(FollowFolder.target("/var/log", "/home/u", "/var/log"))
        assertNull(FollowFolder.target(null, "/home/u", "/"))
        assertNull(FollowFolder.target("relative", "/home/u", "/"))
        assertEquals("/", FollowFolder.target("/", "/home/u", "/etc"))
        assertEquals("/src", FollowFolder.target("~/src", "/", "/etc"))
    }

    @Test fun followToggleIsSavedWithTheOrder() {
        val dir = Files.createTempDirectory("c18a-fp").toFile()
        try {
            val a = FilesPrefs(java.io.File(dir, "files_prefs.properties"))
            assertFalse(a.followTerminal)
            a.choose(FileSort.Order(FileSort.Key.SIZE, false))
            a.setFollow(true)
            val b = FilesPrefs(java.io.File(dir, "files_prefs.properties"))
            assertTrue(b.followTerminal)
            assertEquals(FileSort.Order(FileSort.Key.SIZE, false), b.order)
            b.setFollow(false)
            assertFalse(FilesPrefs(java.io.File(dir, "files_prefs.properties")).followTerminal)
            assertEquals(FileSort.Key.SIZE, FilesPrefs(java.io.File(dir, "files_prefs.properties")).order.key)
        } finally { dir.deleteRecursively() }
    }

    @Test fun osc7FromANestedSshToAnotherMachineIsIgnored() {
        // first report = the login shell's own machine
        assertTrue(OscScanner.cwdHostOk("web-1", null, "10.0.0.5"))
        assertTrue(OscScanner.cwdHostOk("web-1.example.com", "web-1", "10.0.0.5"))
        assertFalse(OscScanner.cwdHostOk("db-2", "web-1", "10.0.0.5"))
        // the saved name, localhost and no host always count
        assertTrue(OscScanner.cwdHostOk("web-1", "other", "web-1.example.com"))
        assertTrue(OscScanner.cwdHostOk("localhost", "web-1", "10.0.0.5"))
        assertTrue(OscScanner.cwdHostOk(null, "web-1", "10.0.0.5"))
        assertTrue(OscScanner.cwdHostOk("", "web-1", "10.0.0.5"))
        assertEquals(null, OscScanner.fileUrlHost("file:///tmp"))
        assertEquals("web-1", OscScanner.fileUrlHost("file://WEB-1/tmp"))
    }
}
