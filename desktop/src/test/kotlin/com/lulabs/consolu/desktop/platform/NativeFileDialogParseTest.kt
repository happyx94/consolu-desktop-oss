package com.lulabs.consolu.desktop.platform

import com.sun.jna.Memory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class NativeFileDialogParseTest {
    private fun buf(s: String, cap: Int = 256): Memory {
        val m = Memory(cap * 2L); m.clear(); val b = s.toByteArray(Charsets.UTF_16LE); m.write(0, b, 0, b.size); return m
    }

    @Test fun singlePath() {
        assertEquals(listOf(File("C:\\Users\\me\\Downloads\\a.txt")), NativeFileDialog.parse(buf("C:\\Users\\me\\Downloads\\a.txt"), 256, false))
    }

    @Test fun multiOneFileIsFullPath() {
        assertEquals(listOf(File("C:\\d\\a.txt")), NativeFileDialog.parse(buf("C:\\d\\a.txt\u0000"), 256, true))
    }

    @Test fun multiDirPlusNames() {
        assertEquals(listOf(File("C:\\d", "a.txt"), File("C:\\d", "b c.log")), NativeFileDialog.parse(buf("C:\\d\u0000a.txt\u0000b c.log\u0000"), 256, true))
    }

    @Test fun emptyIsNull() { assertNull(NativeFileDialog.parse(buf(""), 256, true)) }

    @Test fun safeFileNameReplacesWindowsInvalidChars() {
        assertEquals("a_b_c_.log", NativeFileDialog.safeFileName("a:b?c*.log"))
        assertEquals("x_y_z_t", NativeFileDialog.safeFileName("x<y>z\u0001t"))
        assertEquals("report", NativeFileDialog.safeFileName("report. "))
        assertEquals("download", NativeFileDialog.safeFileName("..."))
        assertEquals("日本語 file.txt", NativeFileDialog.safeFileName("日本語 file.txt"))
    }
}
