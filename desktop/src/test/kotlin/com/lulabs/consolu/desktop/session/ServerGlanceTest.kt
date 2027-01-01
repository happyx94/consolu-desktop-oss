package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.i18n.I18n
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.20.0: the server at a glance: reading the command's output and the text it shows. */
class ServerGlanceTest {
    private val linux = """@L
0.42 0.30 0.25 1/123 4567
@M
MemTotal:        8000000 kB
MemAvailable:    4720000 kB
@C
4
@D
Filesystem     1024-blocks     Used Available Capacity Mounted on
/dev/sda1         41152736 25102168  16050568      61% /
"""

    @Test fun readsALinuxServer() {
        val g = ServerGlance.parse(linux)!!
        assertEquals(0.42, g.load!!, 1e-9)
        assertEquals(4, g.cpus)
        assertEquals(41, g.memPct)
        assertEquals(61, g.diskPct)
        assertEquals(16050568L, g.diskFreeKb)
        assertFalse(g.busy)
    }

    @Test fun textAndHintInBothLanguages() {
        val prev = I18n.lang
        try {
            I18n.lang = I18n.Lang.EN
            val g = ServerGlance.parse(linux)!!
            assertEquals("load 0.42 · mem 41% · disk 61%", ServerGlance.text(g))
            assertEquals("Server now: load 0.42 on 4 cores · memory 3.1 of 7.6 GB used (41%) · / is 61% full, 15.3 GB free · updates every 15 s while this tab is in front", ServerGlance.hint(g))
            I18n.lang = I18n.Lang.ZH_TW
            assertEquals("負載 0.42 · 記憶體 41% · 磁碟 61%", ServerGlance.text(g))
            assertTrue(ServerGlance.hint(g).startsWith("伺服器目前：負載 0.42（4 核心）"))
        } finally { I18n.lang = prev }
    }

    @Test fun aLoginMessageOrAMissingPartDoesNotShiftTheRest() {
        val g = ServerGlance.parse("Welcome!\n12% of quota\n@L\ncat: /proc/loadavg: No such file or directory\n@M\nMemTotal: 100 kB\nMemAvailable: 5 kB\n@C\n2\n@D\nFilesystem 1024-blocks Used Available Capacity Mounted on\n/dev/mapper/a-very-long-volume-name 100 93 7 93% /\n")!!
        assertNull(g.load)
        assertEquals(95, g.memPct)
        assertEquals(93, g.diskPct)
        assertTrue(g.busy)
    }

    /** 1.20.0 review M1: macOS / BSD answer df but have no /proc: not a Linux answer, nothing to show. */
    @Test fun dfAloneIsNotAnAnswer() {
        assertNull(ServerGlance.parse("@L\ncat: /proc/loadavg: No such file or directory\n@M\ngrep: /proc/meminfo: No such file or directory\n@C\nsh: nproc: command not found\n@D\nFilesystem 1024-blocks Used Available Capacity Mounted on\n/dev/disk3s1s1 971350180 10184004 612346180 2% /\n"))
    }

    @Test fun aTimeoutIsNotAMiss() {
        ServerGlance.clear()
        repeat(5) { ServerGlance.record("t1", null, timedOut = true) }
        assertFalse(ServerGlance.gaveUp("t1"))
        assertTrue(ServerGlance.begin("t1")); assertFalse(ServerGlance.begin("t1")); ServerGlance.end("t1"); assertTrue(ServerGlance.begin("t1"))
        ServerGlance.clear()
    }

    @Test fun nothingUsefulIsNull() {
        assertNull(ServerGlance.parse(""))
        assertNull(ServerGlance.parse("sh: nproc: not found\n@L\n@M\n@C\n@D\n"))
        assertNull(ServerGlance.parse("'echo' is not recognized as an internal or external command"))
    }

    @Test fun busyWhenMemoryOrLoadIsHigh() {
        assertTrue(ServerGlance.Glance(memTotalKb = 100, memUsedKb = 95).busy)
        assertTrue(ServerGlance.Glance(load = 6.5, cpus = 4).busy)
        assertFalse(ServerGlance.Glance(load = 5.0, cpus = 4).busy)
        assertFalse(ServerGlance.Glance(load = 50.0).busy)   // cores unknown: no guess
    }

    @Test fun stopsAskingAfterThreeMisses() {
        ServerGlance.clear()
        val g = ServerGlance.parse(linux)
        assertEquals(g, ServerGlance.record("s1", g))
        assertEquals(g, ServerGlance.record("s1", null))   // one miss keeps the last answer
        assertFalse(ServerGlance.gaveUp("s1"))
        ServerGlance.record("s1", null); ServerGlance.record("s1", null)
        assertTrue(ServerGlance.gaveUp("s1"))
        assertFalse(ServerGlance.gaveUp("s2"))
        ServerGlance.clear()
    }
}
