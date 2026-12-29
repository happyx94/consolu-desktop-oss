package com.lulabs.consolu.desktop.platform

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 0.1.9: the shipped app runs Compose opaque (no experimental interop blending). With blending on, a real Direct3D GPU
 * stopped presenting the Compose layer after the tab menu closed or the window was maximized / restored: the sidebar,
 * tab strip and toolbar went blank around a working terminal. Keeps the flag from coming back by accident.
 */
class InteropBlendingOffTest {
    @Test fun appRunsWithoutInteropBlending() {
        val f = listOf(File("build.gradle.kts"), File("desktop/build.gradle.kts")).first { it.isFile && it.readText().contains("compose.desktop") }
        val app = f.readText().substringAfter("compose.desktop {")
        assertTrue("app jvmArgs say blending=false", app.contains("-Dcompose.interop.blending=false"))
        assertFalse("never blending=true", f.readText().contains("-Dcompose.interop.blending=true"))
    }
}
