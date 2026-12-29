package com.lulabs.consolu.desktop.sftp

import com.lulabs.consolu.core.sftp.EntryType
import com.lulabs.consolu.core.sftp.FsException
import com.lulabs.consolu.core.sftp.RemoteEntry
import com.lulabs.consolu.core.sftp.RemoteFs
import com.lulabs.consolu.core.sftp.ResumePlan
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.OutputStream
import java.lang.reflect.Proxy
import java.nio.file.Files

/** 0.1.20 review B2: a download whose source grows between the stat and the read (a live log). */
class PartDownloadTest {
    private val dir: File = Files.createTempDirectory("c20-part").toFile()
    @After fun cleanup() { dir.deleteRecursively() }

    /** A server whose stat says [statSize] but whose read returns [content] (the file grew / shrank in between). */
    private fun fs(statSize: Long, content: ByteArray): RemoteFs = Proxy.newProxyInstance(RemoteFs::class.java.classLoader, arrayOf(RemoteFs::class.java)) { _, m, args ->
        when (m.name) {
            "stat" -> RemoteEntry("app.log", args[0] as String, EntryType.FILE, statSize, 1, 0x81A4, 0, 0)
            "download" -> {
                val out = args[1] as OutputStream; val off = (args[2] as Long).toInt()
                out.write(content, off, content.size - off); (content.size - off).toLong()
            }
            "close" -> Unit
            "toString" -> "fake"
            "hashCode" -> 1
            "equals" -> false
            else -> throw UnsupportedOperationException(m.name)
        }
    } as RemoteFs

    @Test fun aFileThatGrewWhileReadIsSavedWhole() {
        val bytes = ByteArray(150) { it.toByte() }
        val dest = File(dir, "app.log")
        val from = PartDownload.run(fs(100, bytes), "/var/log/app.log", dest, null, null, false) { false }
        assertEquals(0L, from)
        assertArrayEquals(bytes, dest.readBytes())
        assertFalse("no part left", PartDownload.part(dest).exists())
        assertTrue(PartDownload.part(dest).name.endsWith(ResumePlan.SUFFIX))
    }

    @Test fun aShortReadStillFailsAndDropsThePart() {
        val dest = File(dir, "short.log")
        try {
            PartDownload.run(fs(100, ByteArray(60)), "/var/log/short.log", dest, null, null, false) { false }
            fail("should fail the size check")
        } catch (_: FsException) { }
        assertFalse(dest.exists())
        assertFalse(PartDownload.part(dest).exists())
    }

    @Test fun aNewDownloadIgnoresAStaleLocalPart() {
        val dest = File(dir, "big.bin")
        PartDownload.part(dest).writeBytes(ByteArray(40) { 9 })
        val bytes = ByteArray(100) { (it * 3).toByte() }
        assertEquals(0L, PartDownload.run(fs(100, bytes), "/srv/big.bin", dest, null, null, false) { false })
        assertArrayEquals(bytes, dest.readBytes())
    }
}
