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

    /** 1.21.0 (review N1): no nproc (BusyBox, CentOS 6) and no MemAvailable (kernels before 3.14). */
    @Test fun olderBoxesStillShowCoresAndMemory() {
        val g = ServerGlance.parse("@L\n3.10 2.00 1.00 1/50 99\n@M\nMemTotal: 1000 kB\nMemFree: 100 kB\nBuffers: 50 kB\nCached: 250 kB\n" +
            "@C\nsh: nproc: not found\n@P\n2\n@D\n")!!
        assertEquals(2, g.cpus)
        assertEquals(60, g.memPct)          // 1000 - (100 + 50 + 250) used
        assertTrue(g.loadHigh)               // 3.1 on 2 cores
        // nproc wins when both answer (it honours the cpuset)
        assertEquals(4, ServerGlance.parse(linux.replace("@D", "@P\n16\n@D"))!!.cpus)
        // MemAvailable wins when it's there; SwapCached isn't Cached
        assertEquals(41, ServerGlance.parse(linux.replace("MemAvailable:", "SwapCached: 9 kB\nCached: 7000000 kB\nMemAvailable:"))!!.memPct)
    }

    /** 1.21.0 (review N3): df read from the right, so a device name with a space still reads; only "/" counts. */
    @Test fun dfIsReadFromTheRight() {
        val g = ServerGlance.parse("@L\n0.1 0 0 1/1 1\n@D\nFilesystem 1024-blocks Used Available Capacity Mounted on\nmy fuse disk 100 40 60 40% /\n")!!
        assertEquals(40, g.diskPct)
        assertEquals(60L, g.diskFreeKb)
        // "/" wins over another line in shape
        assertEquals(40, ServerGlance.parse("@L\n0.1 0 0 1/1 1\n@D\n/dev/sdb1 100 95 5 95% /data\n/dev/sda1 100 40 60 40% /\n")!!.diskPct)
    }

    /** 1.22.0 (1.21 review N7): in a chroot or an OpenVZ/LXC box, df / names the mount as the host sees it. */
    @Test fun aChrootStillShowsItsDisk() {
        val g = ServerGlance.parse("@L\n0.1 0 0 1/1 1\n@D\nFilesystem 1024-blocks Used Available Capacity Mounted on\n/dev/ploop1p1 200 50 150 25% /srv/chroot/x\n")!!
        assertEquals(25, g.diskPct)
        assertEquals(150L, g.diskFreeKb)
        assertNull("the header alone isn't a disk", ServerGlance.parse("@L\n0.1 0 0 1/1 1\n@D\nFilesystem 1024-blocks Used Available Capacity Mounted on\n")!!.diskPct)
    }

    /** 1.22.0 (1.21 review N8): on old kernels tmpfs (Shmem) in the page cache isn't counted as free. */
    @Test fun tmpfsIsNotFreeMemory() {
        val base = "@L\n0.1 0 0 1/1 1\n@M\nMemTotal: 1000 kB\nMemFree: 100 kB\nBuffers: 50 kB\nCached: 250 kB\n"
        assertEquals(60, ServerGlance.parse(base)!!.memPct)
        assertEquals(80, ServerGlance.parse(base + "Shmem: 200 kB\n")!!.memPct)   // 1000 - (100 + 50 + 50)
        assertEquals(85, ServerGlance.parse(base + "Shmem: 900 kB\n")!!.memPct)   // never below free + buffers
        assertEquals(41, ServerGlance.parse(linux.replace("MemAvailable:", "Shmem: 3000000 kB\nMemAvailable:"))!!.memPct)
        assertTrue(ServerGlance.COMMAND.contains("|Shmem):"))
    }

    /** 1.21.0 (review N4): the hint says why it's amber, in both languages. */
    @Test fun theHintSaysWhyItIsAmber() {
        val prev = I18n.lang
        try {
            I18n.lang = I18n.Lang.EN
            val g = ServerGlance.Glance(load = 9.0, cpus = 4, memTotalKb = 100, memUsedKb = 95, diskPct = 97, diskFreeKb = 1024 * 1024)
            assertEquals(listOf("Disk almost full", "Memory almost full", "Load above core count"), ServerGlance.reasons(g))
            assertTrue(ServerGlance.hint(g).startsWith("Disk almost full · Memory almost full · Load above core count · Server now: load 9.00 on 4 cores"))
            assertEquals(listOf("Disk almost full"), ServerGlance.reasons(ServerGlance.Glance(diskPct = 90)))
            assertTrue(ServerGlance.reasons(ServerGlance.parse(linux)!!).isEmpty())
            assertTrue(ServerGlance.hint(ServerGlance.parse(linux)!!).startsWith("Server now:"))
            I18n.lang = I18n.Lang.ZH_TW
            assertTrue(ServerGlance.hint(g).startsWith("磁碟快滿了 · 記憶體快用完了 · 負載超過核心數 · 伺服器目前："))
        } finally { I18n.lang = prev }
    }

    /** 1.21.0 (review S4): inside a nested ssh the figures are named after the tab's own server. */
    @Test fun insideANestedSshTheTabsServerIsNamed() {
        val prev = I18n.lang
        try {
            I18n.lang = I18n.Lang.EN
            val g = ServerGlance.parse(linux)!!
            assertEquals("web1: load 0.42 · mem 41% · disk 61%", ServerGlance.text(g, "web1"))
            assertTrue(ServerGlance.hint(g, "web1", "db2").startsWith("Figures for web1 (this tab's server), not db2 where the shell is now · Server now:"))
            assertTrue("no lead when home", ServerGlance.hint(g, "web1", null).startsWith("Server now:"))
            // 1.22.0 (1.21 review N5): ssh back into the tab's own server says nothing odd
            assertTrue(ServerGlance.hint(g, "web1", "WEB1.").startsWith("Server now:"))
            I18n.lang = I18n.Lang.ZH_TW
            assertEquals("web1：負載 0.42 · 記憶體 41% · 磁碟 61%", ServerGlance.text(g, "web1"))
            assertTrue(ServerGlance.hint(g, "web1", "db2").startsWith("這是 web1（這個分頁的伺服器）的數字，不是 shell 目前所在的 db2"))
        } finally { I18n.lang = prev }
    }

    /** 1.22.0 (1.21 review N3): a long saved name is cut so the figures still fit. */
    @Test fun aLongNameIsCutShort() {
        assertEquals("web1", ServerGlance.prefix("web1"))
        assertEquals("Production API…", ServerGlance.prefix("Production API (eu-west)"))
        assertTrue(ServerGlance.prefix("a-very-long-host-name.example").length <= ServerGlance.PREFIX_MAX)
        assertEquals("exactly16chars!!", ServerGlance.prefix("exactly16chars!!"))
        // 1.23.0 (review N7): an emoji across the cut isn't split in half
        val emoji = "Build box 12345\uD83D\uDE80 eu"
        val cut = ServerGlance.prefix(emoji)
        assertFalse("no lone half of an emoji: $cut", cut.dropLast(1).lastOrNull()?.let { Character.isHighSurrogate(it) } == true)
        assertEquals("Build box 12345…", cut)
        assertEquals("Build box 1234…", ServerGlance.prefix("Build box 1234\uD83D\uDE80 eu-west"))
        // 1.24.0 (1.23 review N7): a joined emoji or a flag across the cut goes whole
        assertEquals("Ops team 12…", ServerGlance.prefix("Ops team 12\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67 eu"))
        assertEquals("Taipei box 12…", ServerGlance.prefix("Taipei box 12\uD83C\uDDF9\uD83C\uDDFC x"))
        assertTrue(ServerGlance.sameHost("db2", "DB2."))
        assertFalse(ServerGlance.sameHost("db2", "db20"))
    }

    /** 1.22.0 (1.21 review N6): an answer from before a reconnect isn't counted against the new connection. */
    @Test fun anAnswerFromTheOldConnectionIsDropped() {
        ServerGlance.clear()
        try {
            repeat(2) { ServerGlance.record("e1", null, now = 1) }
            val ep = ServerGlance.epochOf("e1")
            ServerGlance.reconnecting("e1")
            assertNull(ServerGlance.record("e1", null, now = 2, epoch = ep))    // late refusal from the dropped link
            repeat(2) { ServerGlance.record("e1", null, now = 3, epoch = ServerGlance.epochOf("e1")) }
            assertFalse("only 2 misses on the new link", ServerGlance.gaveUp("e1"))
            ServerGlance.record("e1", null, now = 4, epoch = ServerGlance.epochOf("e1"))
            assertTrue(ServerGlance.gaveUp("e1"))
            val g = ServerGlance.parse(linux)
            ServerGlance.reconnecting("e1")
            assertEquals(g, ServerGlance.record("e1", g, epoch = ServerGlance.epochOf("e1")))
            assertEquals("a stale answer leaves the last one", g, ServerGlance.record("e1", null, epoch = ep))
        } finally { ServerGlance.clear() }
    }

    /** 1.21.0: after giving up, one try every few minutes; a reconnect starts counting again. */
    @Test fun aServerThatGaveUpIsAskedAgainNowAndThen() {
        ServerGlance.clear()
        val every = ServerGlance.retryMs
        try {
            ServerGlance.retryMs = 1_000
            repeat(3) { ServerGlance.record("r1", null, now = 10_000) }
            assertTrue(ServerGlance.gaveUp("r1"))
            assertTrue(ServerGlance.resting("r1", now = 10_500))
            assertFalse("the slow retry is due", ServerGlance.resting("r1", now = 11_000))
            ServerGlance.record("r1", null, now = 11_000)                 // still out of shape: rest again
            assertTrue(ServerGlance.resting("r1", now = 11_900))
            assertNull(ServerGlance.lastOf("r1"))
            val g = ServerGlance.parse(linux)
            assertEquals(g, ServerGlance.record("r1", g, now = 12_000))    // fixed: shows again
            assertFalse(ServerGlance.gaveUp("r1"))
            repeat(3) { ServerGlance.record("r2", null, now = 1) }
            ServerGlance.reconnecting("r2")
            assertFalse(ServerGlance.resting("r2", now = 2))
            ServerGlance.forget("r1")
            assertNull(ServerGlance.lastOf("r1"))
        } finally { ServerGlance.retryMs = every; ServerGlance.clear() }
    }

    @Test fun anAnswerAfterTheTabClosedIsDropped() {
        ServerGlance.clear()
        try {
            val g = ServerGlance.parse("@L\n0.1 0.1 0.1 1/1 1\n@M\nMemTotal: 1000 kB\nMemAvailable: 500 kB\n@C\n2\n@D\nFilesystem 1024-blocks Used Available Capacity Mounted on\n/dev/sda 100 50 50 50% /\n")
            org.junit.Assert.assertNotNull(g)
            ServerGlance.record("closed-1", g)
            ServerGlance.forget("closed-1")
            org.junit.Assert.assertNull(ServerGlance.record("closed-1", g))
            org.junit.Assert.assertNull(ServerGlance.lastOf("closed-1"))
        } finally { ServerGlance.clear() }
    }

    /** 1.23.0 (review N9): a mount point with a space in it still shows its disk. */
    @Test fun aMountPointWithASpace() {
        val g = ServerGlance.parse("@L\n0.1 0 0 1/1 1\n@D\nFilesystem 1024-blocks Used Available Capacity Mounted on\n/dev/ploop1p1 200 50 150 25% /srv/my chroot\n")!!
        assertEquals(25, g.diskPct)
        assertEquals(150L, g.diskFreeKb)
        // "/" is still found by its mount point when another line has a space in its own
        val two = ServerGlance.parse("@L\n0.1 0 0 1/1 1\n@D\n/dev/sda1 100 40 60 40% /\n/dev/sdb1 100 95 5 95% /mnt/my disk\n")!!
        assertEquals(40, two.diskPct)
        // a device name and a mount point both with spaces
        assertEquals(70, ServerGlance.parse("@L\n0.1 0 0 1/1 1\n@D\nmy fuse disk 100 70 30 70% /media/usb stick\n")!!.diskPct)
    }
}
