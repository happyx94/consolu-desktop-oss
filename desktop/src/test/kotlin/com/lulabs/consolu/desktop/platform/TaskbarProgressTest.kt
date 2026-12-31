package com.lulabs.consolu.desktop.platform

import com.lulabs.consolu.desktop.platform.TaskbarProgress.Item
import com.lulabs.consolu.desktop.platform.TaskbarProgress.Mode
import com.lulabs.consolu.desktop.platform.TaskbarProgress.Shown
import com.lulabs.consolu.desktop.sftp.SftpSession.Status
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskbarProgressTest {
    @Test fun oneBarForEverythingThatMoves() {
        assertEquals(Shown(Mode.OFF, 0), TaskbarProgress.summarize(emptyList()))
        assertEquals(Shown(Mode.NORMAL, 25), TaskbarProgress.summarize(listOf(Item(50, 100, Status.RUNNING), Item(0, 100, Status.QUEUED))))
        // finished rows don't count
        assertEquals(Shown(Mode.NORMAL, 50), TaskbarProgress.summarize(listOf(Item(50, 100, Status.RUNNING), Item(100, 100, Status.DONE), Item(3, 9, Status.FAILED))))
        assertEquals(Shown(Mode.OFF, 0), TaskbarProgress.summarize(listOf(Item(100, 100, Status.DONE), Item(5, 10, Status.KEPT), Item(0, 1, Status.CANCELLED))))
    }

    @Test fun waitingForTheConnectionIsPaused() {
        assertEquals(Shown(Mode.PAUSED, 40), TaskbarProgress.summarize(listOf(Item(40, 100, Status.WAITING))))
        assertEquals(Mode.NORMAL, TaskbarProgress.summarize(listOf(Item(40, 100, Status.WAITING), Item(0, 10, Status.RUNNING))).mode)
    }

    @Test fun oddSizesStayInRange() {
        assertEquals(Shown(Mode.NORMAL, 0), TaskbarProgress.summarize(listOf(Item(0, 0, Status.RUNNING))))          // empty file
        assertEquals(Shown(Mode.NORMAL, 100), TaskbarProgress.summarize(listOf(Item(150, 100, Status.RUNNING))))    // grew while sending
        assertEquals(Shown(Mode.NORMAL, 0), TaskbarProgress.summarize(listOf(Item(0, -1, Status.QUEUED))))          // size unknown
    }
}

/** 1.10.0: the PC stays awake only while a transfer actually moves (1.11.0: queued rows don't count). */
class KeepAwakeTest {
    @Test fun onlyMovingTransfersHoldIt() {
        val R = Status.RUNNING; val W = Status.WAITING; val Q = Status.QUEUED; val D = Status.DONE
        org.junit.Assert.assertTrue(KeepAwake.wants(listOf(Item(1, 10, R), Item(0, 10, W))))
        org.junit.Assert.assertTrue(KeepAwake.wants(listOf(Item(0, 10, Q), Item(1, 10, R))))
        org.junit.Assert.assertFalse(KeepAwake.wants(listOf(Item(0, 10, W))))               // only waiting for a dropped connection
        org.junit.Assert.assertFalse(KeepAwake.wants(listOf(Item(0, 10, Q), Item(0, 5, Q)))) // queued, nothing moving yet
        org.junit.Assert.assertFalse(KeepAwake.wants(listOf(Item(10, 10, D))))
        org.junit.Assert.assertFalse(KeepAwake.wants(emptyList()))
        // the taskbar still shows queued rows as a normal bar; only the sleep hold is stricter
        assertEquals(Mode.NORMAL, TaskbarProgress.summarize(listOf(Item(0, 10, Q))).mode)
        val n = KeepAwake.holds
        KeepAwake.set(true); KeepAwake.set(true)
        org.junit.Assert.assertEquals(n + 1, KeepAwake.holds); org.junit.Assert.assertTrue(KeepAwake.held)
        KeepAwake.set(false); KeepAwake.set(false)
        org.junit.Assert.assertFalse(KeepAwake.held)
    }
}
