package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PasteUploadTest {
    @Test fun asksForFoldersManyOrBigFiles() {
        val d = kotlin.io.path.createTempDirectory("pu").toFile()
        try {
            val small = (1..5).map { File(d, "f$it.txt").apply { writeText("x") } }
            assertFalse(PasteUpload.needsAsk(small))
            assertTrue(PasteUpload.needsAsk(small + File(d, "f6.txt").apply { writeText("x") }))
            assertTrue(PasteUpload.needsAsk(listOf(File(d, "sub").apply { mkdirs() })))
            val big = File(d, "big.bin"); java.io.RandomAccessFile(big, "rw").use { it.setLength(PasteUpload.MAX_BYTES + 1) }
            assertTrue(PasteUpload.needsAsk(listOf(big)))
        } finally { d.deleteRecursively() }
    }
}
