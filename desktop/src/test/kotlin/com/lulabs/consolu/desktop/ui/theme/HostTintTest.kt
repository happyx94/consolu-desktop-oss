package com.lulabs.consolu.desktop.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostColor
import com.lulabs.consolu.core.model.ModelJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.1.20: per-host colours stay readable in both themes and survive the host JSON (backups, the hosts file). */
class HostTintTest {
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05; val lb = b.luminance() + 0.05
        return if (la > lb) la / lb else lb / la
    }

    @Test fun everyColourIsAtLeast3To1OnThePageCardsAndTabStrip() {
        for (dark in listOf(true, false)) {
            val t = if (dark) DarkTokens else LightTokens
            for (c in HostColor.values()) {
                val tint = hostTint(c, dark)!!
                for ((what, bg) in listOf("bg" to t.bg, "surface" to t.surface, "surface2" to t.surface2, "surface3" to t.surface3)) {
                    val r = contrast(tint, bg)
                    assertTrue("$c on $what (${if (dark) "dark" else "light"}) = $r", r >= 3.0)
                }
                // the icon on its own soft tile (tint at 14-18 % over the card)
                val a = if (dark) 0.18f else 0.14f
                val tile = Color(t.surface.red + (tint.red - t.surface.red) * a, t.surface.green + (tint.green - t.surface.green) * a,
                    t.surface.blue + (tint.blue - t.surface.blue) * a)
                assertTrue("$c icon on its tile", contrast(tint, tile) >= 3.0)
            }
        }
    }

    @Test fun eightSwatchesNoGrayAndNoneMeansNoTint() {
        assertEquals(8, HOST_SWATCHES.size)
        assertEquals(HOST_SWATCHES.size, HOST_SWATCHES.toSet().size)
        assertTrue(HostColor.GRAY !in HOST_SWATCHES)
        assertNull(hostTint(null, true)); assertNull(hostTint(null, false))
        // neighbouring swatches must not look alike
        for (dark in listOf(true, false)) for (i in 1 until HOST_SWATCHES.size) {
            val a = hostTint(HOST_SWATCHES[i - 1], dark)!!; val b = hostTint(HOST_SWATCHES[i], dark)!!
            val d = kotlin.math.abs(a.red - b.red) + kotlin.math.abs(a.green - b.green) + kotlin.math.abs(a.blue - b.blue)
            assertTrue("${HOST_SWATCHES[i - 1]} vs ${HOST_SWATCHES[i]}: $d", d > 0.2f)
        }
    }

    @Test fun colourRoundTripsThroughHostJson() {
        for (c in HostColor.values().toList() + listOf<HostColor?>(null)) {
            val h = Host(id = "h1", name = "web", hostname = "web.example.com", username = "dev", color = c)
            val back = ModelJson.decodeHosts(ModelJson.encodeHosts(listOf(h))).single()
            assertEquals(c, back.color)
        }
    }
}
