package com.lulabs.consolu.desktop.platform

import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class AttentionTest {
    @Test fun oneBellFlashesOnce() {
        val w = Any()
        assertTrue(Attention.shouldFlash(w, 10_000))
        assertFalse("visual bell + bell notice for the same bell", Attention.shouldFlash(w, 10_300))
        assertTrue("a later bell flashes again", Attention.shouldFlash(w, 10_000 + Attention.DEDUPE_MS))
        assertTrue("another window is separate", Attention.shouldFlash(Any(), 10_300))
    }
}
