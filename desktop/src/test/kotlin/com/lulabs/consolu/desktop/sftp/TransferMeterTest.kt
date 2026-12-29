package com.lulabs.consolu.desktop.sftp

import com.lulabs.consolu.desktop.i18n.I18n
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.1.20: transfer rows repaint at most 10×/s, with a smoothed speed and time left. */
class TransferMeterTest {
    @Test fun throttlesToTenPerSecondButAlwaysShowsTheEnd() {
        val m = TransferMeter()
        var shown = 0
        val total = 2L shl 30
        var t = 0L
        var done = 0L
        while (done < total) { done = minOf(total, done + 32 * 1024); t += 1; if (m.sample(done, total, t)) shown++ }
        // 65536 chunks over ~65 s of fake time: ~655 repaints, not 65536
        assertTrue("repaints $shown", shown in 600..700)
        assertEquals(0L, m.etaSec)
    }

    @Test fun steadySpeedAndEta() {
        val m = TransferMeter()
        val total = 1000L * 1000 * 1000
        assertTrue(m.sample(0, total, 0))
        assertFalse("inside 100 ms", m.sample(1000, total, 50))
        for (i in 1..50) m.sample(i * 10_000_000L, total, i * 1000L) // 10 MB/s
        assertEquals(10_000_000L, m.speed)
        assertEquals(50L, m.etaSec) // 500 MB left at 10 MB/s
    }

    @Test fun speedIsSmoothed() {
        val m = TransferMeter()
        m.sample(0, 1L shl 40, 0)
        for (i in 1..30) m.sample(i * 1_000_000L, 1L shl 40, i * 1000L) // 1 MB/s
        val before = m.speed
        m.sample(31 * 1_000_000L + 50_000_000L, 1L shl 40, 31_000L) // a burst of 51 MB in 1 s
        assertTrue("one burst moves the number, but not all the way (${m.speed})", m.speed in (before + 1) until 51_000_000L)
    }

    @Test fun unknownSpeedHasNoEta() {
        val m = TransferMeter()
        m.sample(0, 100, 0)
        m.sample(0, 100, 500)
        assertNull(m.etaSec)
    }

    @Test fun formatting() {
        val was = I18n.lang
        try {
            I18n.lang = I18n.Lang.EN
            assertEquals("2.00 GB", TransferMeter.size(2L shl 30))
            assertEquals("12 s", TransferMeter.eta(12))
            assertEquals("4:07", TransferMeter.eta(247))
            assertEquals("1:05:09", TransferMeter.eta(3909))
            assertEquals("1.0 MB / 2.00 GB  ·  48.0 MB/s  ·  43 s left", TransferMeter.line(1L shl 20, 2L shl 30, 48L shl 20, 43))
            I18n.lang = I18n.Lang.ZH_TW
            assertTrue(TransferMeter.line(1, 2, 1024, 5).contains("剩餘 5 秒"))
        } finally { I18n.lang = was }
    }
}
