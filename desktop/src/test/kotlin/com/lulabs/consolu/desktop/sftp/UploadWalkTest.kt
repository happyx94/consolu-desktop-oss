package com.lulabs.consolu.desktop.sftp

import com.lulabs.consolu.core.sftp.ConflictPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 0.1.7 release review: dropped folders are walked off the UI thread, links / junctions inside are not followed, a cap. */
class UploadWalkTest {
    private fun tree(): File {
        val root = Files.createTempDirectory("uw").toFile()
        File(root, "proj/src/deep").mkdirs()
        File(root, "proj/a.txt").writeText("a")
        File(root, "proj/src/b.kt").writeText("b")
        File(root, "proj/src/deep/c.bin").writeBytes(ByteArray(3))
        File(root, "one.txt").writeText("1")
        return root
    }

    @Test fun walksFoldersInOrderWithRemotePaths() {
        val root = tree()
        try {
            val r = UploadWalk.walk(listOf(Triple(File(root, "proj"), "proj", ConflictPolicy.KEEP_BOTH), Triple(File(root, "one.txt"), "one (1).txt", ConflictPolicy.REPLACE)), "/home/u")
            assertFalse(r.tooMany)
            assertEquals(listOf("/home/u/proj", "/home/u/proj/src", "/home/u/proj/src/deep"), r.dirs)
            assertEquals(listOf("/home/u/proj/a.txt", "/home/u/proj/src/b.kt", "/home/u/proj/src/deep/c.bin", "/home/u/one (1).txt"), r.jobs.map { it.second })
            assertEquals(ConflictPolicy.REPLACE, r.jobs.last().third)
            assertEquals(ConflictPolicy.KEEP_BOTH, r.jobs.first().third)
        } finally { root.deleteRecursively() }
    }

    /** A link back up inside a dropped folder (a junction like "Application Data" on Windows) used to recurse forever. */
    @Test fun linksInsideAFolderAreSkippedNotFollowed() {
        val root = tree()
        try {
            val loop = File(root, "proj/src/deep/up").toPath()
            val made = try { Files.createSymbolicLink(loop, File(root, "proj").toPath()); true } catch (_: Exception) { false }
            org.junit.Assume.assumeTrue("symlinks not allowed here", made)
            Files.createSymbolicLink(File(root, "proj/link.txt").toPath(), File(root, "one.txt").toPath())
            val r = UploadWalk.walk(listOf(Triple(File(root, "proj"), "proj", ConflictPolicy.FAIL)), "/r")
            assertEquals(3, r.jobs.size)
            assertTrue(r.jobs.none { it.second.contains("/up") || it.second.endsWith("link.txt") })
            // a link the user dropped itself is taken as picked
            val top = UploadWalk.walk(listOf(Triple(loop.toFile(), "up", ConflictPolicy.FAIL)), "/r")
            assertEquals(3, top.jobs.size)
        } finally { root.deleteRecursively() }
    }

    @Test fun tooManyFilesSendsNothing() {
        val root = Files.createTempDirectory("uw-many").toFile()
        try {
            repeat(12) { File(root, "f$it").writeText("x") }
            val r = UploadWalk.walk(listOf(Triple(root, "many", ConflictPolicy.FAIL)), "/r", max = 10)
            assertTrue(r.tooMany); assertTrue(r.jobs.isEmpty()); assertTrue(r.dirs.isEmpty())
            assertFalse(UploadWalk.walk(listOf(Triple(root, "many", ConflictPolicy.FAIL)), "/r", max = 12).tooMany)
        } finally { root.deleteRecursively() }
    }

    @Test fun deepTreeDoesNotOverflow() {
        val root = Files.createTempDirectory("uw-deep").toFile()
        try {
            var d = root
            repeat(300) { d = File(d, "d"); }
            d.mkdirs(); File(d, "leaf.txt").writeText("x")
            val r = UploadWalk.walk(listOf(Triple(File(root, "d"), "d", ConflictPolicy.FAIL)), "/r")
            assertEquals(1, r.jobs.size); assertEquals(300, r.dirs.size)
        } finally { root.deleteRecursively() }
    }

    /** Windows: a junction back up inside a dropped folder is skipped; a dropped junction itself is taken as picked. */
    @Test fun junctionsInsideAFolderAreSkippedOnWindows() {
        org.junit.Assume.assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val root = tree()
        try {
            val j = File(root, "proj/src/deep/up")
            val p = ProcessBuilder("cmd", "/c", "mklink", "/J", j.absolutePath, File(root, "proj").absolutePath).redirectErrorStream(true).start()
            p.inputStream.readBytes(); org.junit.Assume.assumeTrue("mklink /J failed", p.waitFor() == 0 && j.isDirectory)
            val r = UploadWalk.walk(listOf(Triple(File(root, "proj"), "proj", ConflictPolicy.FAIL)), "/r")
            assertEquals(listOf("/r/proj/a.txt", "/r/proj/src/b.kt", "/r/proj/src/deep/c.bin"), r.jobs.map { it.second })
            val top = UploadWalk.walk(listOf(Triple(j, "up", ConflictPolicy.FAIL)), "/r")
            assertEquals(3, top.jobs.size)
            Files.delete(j.toPath())
        } finally { root.deleteRecursively() }
    }

    /** Linux: a fifo inside a dropped folder is neither a file to send nor a folder (and never opened). */
    @Test fun specialFilesInsideAFolderAreSkipped() {
        org.junit.Assume.assumeTrue(File("/usr/bin/mkfifo").canExecute())
        val root = tree()
        try {
            val p = ProcessBuilder("/usr/bin/mkfifo", File(root, "proj/pipe").absolutePath).start()
            org.junit.Assume.assumeTrue(p.waitFor() == 0)
            val r = UploadWalk.walk(listOf(Triple(File(root, "proj"), "proj", ConflictPolicy.FAIL)), "/r")
            assertEquals(3, r.jobs.size); assertTrue(r.jobs.none { it.second.endsWith("pipe") })
        } finally { root.deleteRecursively() }
    }
}
