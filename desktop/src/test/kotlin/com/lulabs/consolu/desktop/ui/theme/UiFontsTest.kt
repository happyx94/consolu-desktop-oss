package com.lulabs.consolu.desktop.ui.theme

import com.lulabs.consolu.desktop.platform.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class UiFontsTest {
    @Test fun pickFollowsTheChain() {
        assertEquals("Cascadia Mono", UiFonts.pick(setOf("consolas", "cascadia mono")))
        assertEquals("Consolas", UiFonts.pick(setOf("Consolas", "Arial")))
        assertEquals(null, UiFonts.pick(setOf("Arial")))
    }

    /** Windows: bold fingerprints / chips use a real bold face of the UI mono family, not a smeared regular. */
    @Test fun boldMonoIsARealFaceOnWindows() {
        assumeTrue(Platform.isWindows)
        val real = UiFonts.boldIsReal()
        println("UI mono ${UiFonts.familyName}: real bold = $real")
        assertTrue("UI mono family ${UiFonts.familyName} has no real bold face", real == true)
    }
}
