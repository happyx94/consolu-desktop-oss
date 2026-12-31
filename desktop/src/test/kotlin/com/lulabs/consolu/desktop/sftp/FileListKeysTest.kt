package com.lulabs.consolu.desktop.sftp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 1.9.0: the Files list from the keyboard. */
class FileListKeysTest {
    @Test fun moving() {
        assertNull(FileListKeys.move(-1, 0, 1))
        assertEquals(0, FileListKeys.move(-1, 5, 1))      // nothing picked: Down picks the first
        assertEquals(4, FileListKeys.move(-1, 5, -1))     // Up the last
        assertEquals(3, FileListKeys.move(2, 5, 1))
        assertEquals(0, FileListKeys.move(0, 5, -1))      // stays at the top
        assertEquals(4, FileListKeys.move(1, 5, 10))      // Page Down past the end
        assertEquals(0, FileListKeys.move(3, 5, Int.MIN_VALUE)) // Home
        assertEquals(4, FileListKeys.move(0, 5, Int.MAX_VALUE)) // End
        assertEquals(0, FileListKeys.move(-1, 5, Int.MIN_VALUE)) // Home with nothing picked: the top, not the bottom
        assertEquals(4, FileListKeys.move(-1, 5, Int.MAX_VALUE))
    }

    @Test fun typeAhead() {
        val n = listOf("bin", "etc", "src", "srv", "ssh", "Static", "tmp")
        assertEquals(2, FileListKeys.find(n, "s", -1))          // first s
        assertEquals(3, FileListKeys.find(n, "s", 2))           // again: the next s
        assertEquals(5, FileListKeys.find(n, "s", 4))           // case doesn't matter
        assertEquals(2, FileListKeys.find(n, "s", 5))           // wraps
        assertEquals(3, FileListKeys.find(n, "ss", 2))          // the same letter twice steps on, like Explorer
        assertEquals(3, FileListKeys.find(n, "srv", 2))         // a longer run looks from the pick itself
        assertEquals(2, FileListKeys.find(n, "sr", 2))          // still fits: stays put
        assertEquals(4, FileListKeys.find(n, "ssh", 0))
        assertEquals(5, FileListKeys.find(n, "st", 2))
        assertNull(FileListKeys.find(n, "zz", 0))
        assertNull(FileListKeys.find(n, "q", 0))
        assertNull(FileListKeys.find(emptyList(), "a", -1))
        assertEquals(0, FileListKeys.find(listOf("a"), "a", 0)) // the only fit is the pick itself
    }

    @Test fun prefixTiming() {
        assertEquals("s", FileListKeys.extend("", 's', 5))
        assertEquals("sr", FileListKeys.extend("s", 'r', 300))
        assertEquals("r", FileListKeys.extend("s", 'r', FileListKeys.TYPE_AHEAD_MS))
        assertEquals("r", FileListKeys.extend("s", 'r', -1))
    }
}
