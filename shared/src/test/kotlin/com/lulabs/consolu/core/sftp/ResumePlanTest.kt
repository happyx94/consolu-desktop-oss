package com.lulabs.consolu.core.sftp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 0.1.20: when a ".part" is trusted, and from where a transfer continues. */
class ResumePlanTest {
    private val yes: (Long, Int) -> Boolean = { _, _ -> true }
    private val no: (Long, Int) -> Boolean = { _, _ -> false }

    @Test fun partName() = assertEquals("/srv/big.iso.consolu-part", ResumePlan.partName("/srv/big.iso"))

    @Test fun continuesFromAMatchingPart() {
        assertEquals(700L, ResumePlan.offset(700, 2000, yes))
        assertEquals("a complete part is only renamed", 2000L, ResumePlan.offset(2000, 2000, yes))
    }

    @Test fun startsOverWhenThePartCantBeTrusted() {
        assertEquals("missing", 0L, ResumePlan.offset(null, 2000, yes))
        assertEquals("empty", 0L, ResumePlan.offset(0, 2000, yes))
        assertEquals("longer than the source (source changed)", 0L, ResumePlan.offset(2001, 2000, yes))
        assertEquals("tail differs", 0L, ResumePlan.offset(700, 2000, no))
        assertEquals("empty source", 0L, ResumePlan.offset(5, 0, yes))
        assertEquals("a check that fails for another reason starts over", 0L,
            ResumePlan.offset(700, 2000) { _, _ -> throw FsException(FsError.PERMISSION_DENIED, "/x", "denied") })
    }

    @Test fun aLostConnectionDuringTheCheckIsNotAStartOver() {
        try {
            ResumePlan.offset(700, 2000) { _, _ -> throw FsException(FsError.CONNECTION_LOST, "/x", "lost") }
            fail("should throw")
        } catch (e: FsException) { assertEquals(FsError.CONNECTION_LOST, e.error) }
    }

    @Test fun checksTheLastMegabyte() {
        val mb = 1L shl 20
        assertEquals((5 * mb - mb) to mb.toInt(), ResumePlan.tailRange(5 * mb))
        assertEquals("a small part is checked whole", 0L to 300, ResumePlan.tailRange(300))
        var asked: Pair<Long, Int>? = null
        ResumePlan.offset(3 * mb + 17, 10 * mb) { o, l -> asked = o to l; true }
        assertEquals((2 * mb + 17) to mb.toInt(), asked)
    }

    // review B1: a new transfer never trusts a part; a resumed one only while the source is unchanged
    @Test fun aSourceEditedInPlaceWithTheSameSizeStartsOverFromZero() {
        val started = ResumePlan.Fingerprint(2000, 1_700_000_000_000)
        // same size, earlier bytes changed: the tail still matches, only the mtime tells
        val edited = ResumePlan.Fingerprint(2000, 1_700_000_005_000)
        assertTrue(!ResumePlan.mayResume(true, started, edited))
        val start = if (ResumePlan.mayResume(true, started, edited)) ResumePlan.offset(700, 2000, yes) else 0L
        assertEquals("tail matches, but the source changed → from 0", 0L, start)
        // unchanged → the usual tail-checked offset
        assertTrue(ResumePlan.mayResume(true, started, started.copy()))
        assertEquals(700L, if (ResumePlan.mayResume(true, started, started.copy())) ResumePlan.offset(700, 2000, yes) else 0L)
    }

    @Test fun aNewTransferNeverResumesAStalePart() {
        val fp = ResumePlan.Fingerprint(2000, 5)
        assertTrue("not asked (a new row)", !ResumePlan.mayResume(false, fp, fp))
        assertTrue("nothing recorded (part from an earlier run)", !ResumePlan.mayResume(true, null, fp))
        assertTrue("size changed", !ResumePlan.mayResume(true, fp, ResumePlan.Fingerprint(2001, 5)))
    }

    // review B2: a file that grew between the stat and the read is complete; a short read is not
    @Test fun downloadOfAGrowingFileIsComplete() {
        assertTrue("grew from 100 to 150 while read", ResumePlan.downloadComplete(150, 0, 150, 100))
        assertTrue("resumed at 40, grew", ResumePlan.downloadComplete(150, 40, 110, 100))
        assertTrue("exact", ResumePlan.downloadComplete(100, 0, 100, 100))
        assertTrue("short read", !ResumePlan.downloadComplete(60, 0, 60, 100))
        assertTrue("part has more than this run wrote", !ResumePlan.downloadComplete(160, 0, 150, 100))
    }

    @Test fun messagesReadBack() {
        assertEquals(3L to 9L, ResumePlan.parseSize(ResumePlan.sizeMessage(3, 9)))
        assertEquals(null, ResumePlan.parseSize("Permission denied"))
        assertEquals(null, ResumePlan.parseSize(null))
    }

    @Test fun sameTail() {
        assertTrue(ResumePlan.sameTail(byteArrayOf(1, 2), byteArrayOf(1, 2)))
        assertTrue(!ResumePlan.sameTail(byteArrayOf(1, 2), byteArrayOf(1, 3)))
        assertTrue(!ResumePlan.sameTail(byteArrayOf(1, 2), byteArrayOf(1)))
    }
}
