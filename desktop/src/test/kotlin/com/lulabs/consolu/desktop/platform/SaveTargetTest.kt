package com.lulabs.consolu.desktop.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SaveTargetTest {
    @Test fun extensions() {
        assertEquals("sh", SaveTarget.extensionOf("colors.sh"))
        assertEquals("gz", SaveTarget.extensionOf("archive.tar.gz"))
        assertNull(SaveTarget.extensionOf(".bashrc"))
        assertNull(SaveTarget.extensionOf("no-ext"))
        assertNull(SaveTarget.extensionOf("trailing."))
    }

    @Test fun filters() {
        assertEquals(listOf("SH file (*.sh)", "*.sh", "All files (*.*)", "*.*"), SaveTarget.filterFor("colors.sh"))
        assertEquals(listOf("GZ file (*.gz)", "*.gz", "All files (*.*)", "*.*"), SaveTarget.filterFor("archive.tar.gz"))
        assertEquals(listOf("All files (*.*)", "*.*"), SaveTarget.filterFor(".bashrc"))
        assertEquals(listOf("All files (*.*)", "*.*"), SaveTarget.filterFor("no-ext"))
    }

    @Test fun strippedExtensionIsRestored() {
        val d = File("C:/Users/me/Downloads")
        assertEquals("colors.sh", SaveTarget.fixChosen(File(d, "colors"), "colors.sh").name)
        assertEquals("archive.tar.gz", SaveTarget.fixChosen(File(d, "archive.tar"), "archive.tar.gz").name)
        assertEquals("colors.sh", SaveTarget.fixChosen(File(d, "colors.sh"), "colors.sh").name)
        assertEquals(".bashrc", SaveTarget.fixChosen(File(d, ".bashrc"), ".bashrc").name)
        assertEquals("no-ext", SaveTarget.fixChosen(File(d, "no-ext"), "no-ext").name)
        // a name the user changed stays as typed
        assertEquals("palette.txt", SaveTarget.fixChosen(File(d, "palette.txt"), "colors.sh").name)
        assertEquals("other", SaveTarget.fixChosen(File(d, "other"), "colors.sh").name)
        assertEquals(d, SaveTarget.fixChosen(File(d, "colors"), "colors.sh").parentFile)
        // old 3-character default-extension rule
        assertEquals("config.yaml", SaveTarget.fixChosen(File(d, "config.yam"), "config.yaml").name)
        assertEquals("config.yaml", SaveTarget.fixChosen(File(d, "config"), "config.yaml").name)
        assertEquals("config.yml", SaveTarget.fixChosen(File(d, "config.yml"), "config.yaml").name)
    }

    @Test fun startFolderOrderAndMemory() {
        val tmp = Files.createTempDirectory("st").toFile()
        val home = File(tmp, "home").apply { mkdirs() }
        val dl = File(home, "Downloads").apply { mkdirs() }
        val known = File(tmp, "KnownDl").apply { mkdirs() }
        val last = File(tmp, "last").apply { mkdirs() }
        assertEquals(last, SaveTarget.pickStart(last, known, home))
        assertEquals(known, SaveTarget.pickStart(null, known, home))
        assertEquals(known, SaveTarget.pickStart(File(tmp, "gone"), known, home))
        assertEquals(dl, SaveTarget.pickStart(null, null, home))
        dl.delete()
        assertEquals(home, SaveTarget.pickStart(null, null, home))
        SaveTarget.init(tmp)
        SaveTarget.remember(last)
        assertEquals(last.absolutePath, SaveTarget.lastUsed()?.absolutePath)
        tmp.deleteRecursively()
    }
}
