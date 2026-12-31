package com.lulabs.consolu.desktop.sftp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.14.0: Open in default app: which files are never opened, and when a save counts as done. */
class OpenInAppTest {
    @Test fun scriptsAndProgramsAreNeverOpened() {
        for (n in listOf("setup.exe", "run.BAT", "deploy.ps1", "x.vbs", "app.jar", "tool.py", "a.lnk", "evil.bat.", "evil.bat  ", "go.cmd", "k.reg", "h.hta"))
            assertTrue(n, OpenInApp.runsWhenOpened(n))
        for (n in listOf("notes.txt", "nginx.conf", "app.log", "data.csv", "photo.JPG", "report.xlsx", "Makefile", ".bashrc", "bat", "exe.txt"))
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
}
