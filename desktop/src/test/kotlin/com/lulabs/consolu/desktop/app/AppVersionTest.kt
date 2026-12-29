package com.lulabs.consolu.desktop.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** APP_VERSION (smoke line, About) must match the MSI version in build.gradle.kts. */
class AppVersionTest {
    @Test fun matchesGradleVersion() {
        val gradle = File("build.gradle.kts").takeIf { it.exists() } ?: File("desktop/build.gradle.kts")
        val v = Regex("val appVersion = \"([^\"]+)\"").find(gradle.readText())!!.groupValues[1]
        assertEquals(v, APP_VERSION)
    }
}
