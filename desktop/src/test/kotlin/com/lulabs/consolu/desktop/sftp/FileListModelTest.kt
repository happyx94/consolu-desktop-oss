package com.lulabs.consolu.desktop.sftp

import com.lulabs.consolu.core.sftp.ConflictPolicy
import com.lulabs.consolu.core.sftp.EntryType
import com.lulabs.consolu.core.sftp.RemoteEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class FileListModelTest {
    private fun f(name: String, size: Long, mtime: Long) = RemoteEntry(name, "/d/$name", EntryType.FILE, size, mtime, 0x81a4, 0, 0)
    private fun d(name: String, mtime: Long) = RemoteEntry(name, "/d/$name", EntryType.DIRECTORY, 4096, mtime, 0x41ed, 0, 0)
    private val list = listOf(f("b.txt", 300, 20), f("A.log", 10, 30), d("zeta", 5), f("c.bin", 2000, 10), d("Alpha", 50))

    @Test fun nameSortFoldersFirstCaseInsensitive() {
        assertEquals(listOf("Alpha", "zeta", "A.log", "b.txt", "c.bin"), FileSort.sort(list, FileSort.Order()).map { it.name })
        assertEquals(listOf("zeta", "Alpha", "c.bin", "b.txt", "A.log"), FileSort.sort(list, FileSort.Order(FileSort.Key.NAME, false)).map { it.name })
    }

    @Test fun sizeAndModifiedSortKeepFoldersFirst() {
        assertEquals(listOf("Alpha", "zeta", "c.bin", "b.txt", "A.log"), FileSort.sort(list, FileSort.Order(FileSort.Key.SIZE, false)).map { it.name })
        assertEquals(listOf("Alpha", "zeta", "A.log", "b.txt", "c.bin"), FileSort.sort(list, FileSort.Order(FileSort.Key.SIZE, true)).map { it.name })
        assertEquals(listOf("Alpha", "zeta", "A.log", "b.txt", "c.bin"), FileSort.sort(list, FileSort.Order(FileSort.Key.MODIFIED, false)).map { it.name })
        assertEquals(listOf("zeta", "Alpha", "c.bin", "b.txt", "A.log"), FileSort.sort(list, FileSort.Order(FileSort.Key.MODIFIED, true)).map { it.name })
    }

    @Test fun headerClicks() {
        val o = FileSort.Order()
        assertEquals(FileSort.Order(FileSort.Key.NAME, false), o.click(FileSort.Key.NAME))
        assertEquals(FileSort.Order(FileSort.Key.SIZE, false), o.click(FileSort.Key.SIZE))
        assertEquals(FileSort.Order(FileSort.Key.SIZE, true), o.click(FileSort.Key.SIZE).click(FileSort.Key.SIZE))
        assertEquals(FileSort.Order(FileSort.Key.MODIFIED, false), o.click(FileSort.Key.MODIFIED))
    }

    @Test fun crumbs() {
        assertEquals(listOf("/" to "/"), FileSort.crumbs("/"))
        assertEquals(listOf("/" to "/", "home" to "/home", "me" to "/home/me"), FileSort.crumbs("/home/me"))
        assertEquals(emptyList<Pair<String, String>>(), FileSort.crumbs(""))
    }

    @Test fun clashesOnlyExistingTopLevelNames() {
        assertEquals(listOf("a.txt"), UploadConflicts.clashes(listOf("a.txt", "b.txt", "a.txt"), setOf("a.txt", "z")))
        assertEquals(emptyList<String>(), UploadConflicts.clashes(listOf("new"), setOf("a")))
    }

    @Test fun planReplaceSkipKeepBoth() {
        val names = listOf("a.txt", "logs", "new.txt")
        val isDir = { n: String -> n == "logs" }
        val existing = setOf("a.txt", "logs", "logs (1)")
        assertEquals(listOf(
            UploadConflicts.Item("a.txt", "a.txt", ConflictPolicy.REPLACE),
            UploadConflicts.Item("logs", "logs", ConflictPolicy.REPLACE),
            UploadConflicts.Item("new.txt", "new.txt", ConflictPolicy.KEEP_BOTH)),
            UploadConflicts.plan(names, isDir, existing, UploadConflicts.Choice.REPLACE))
        assertEquals(listOf(UploadConflicts.Item("new.txt", "new.txt", ConflictPolicy.KEEP_BOTH)),
            UploadConflicts.plan(names, isDir, existing, UploadConflicts.Choice.SKIP))
        assertEquals(listOf(
            UploadConflicts.Item("a.txt", "a.txt", ConflictPolicy.KEEP_BOTH),
            UploadConflicts.Item("logs", "logs (2)", ConflictPolicy.KEEP_BOTH),
            UploadConflicts.Item("new.txt", "new.txt", ConflictPolicy.KEEP_BOTH)),
            UploadConflicts.plan(names, isDir, existing, UploadConflicts.Choice.KEEP_BOTH))
        // no answer (no clash case) = keep both for everything
        assertEquals(3, UploadConflicts.plan(names, isDir, existing, null).count { it.policy == ConflictPolicy.KEEP_BOTH })
    }

    @Test fun uniqueNames() {
        assertEquals("a (1).txt", UploadConflicts.uniqueName("a.txt", setOf("a.txt")))
        assertEquals("a (2).txt", UploadConflicts.uniqueName("a.txt", setOf("a.txt", "a (1).txt")))
        assertEquals(".bashrc (1)", UploadConflicts.uniqueName(".bashrc", setOf(".bashrc")))
        assertEquals("v1.2 (1)", UploadConflicts.uniqueName("v1.2", setOf("v1.2"), splitExt = false))
    }

    @Test fun sameNameFromTwoFoldersKeepsBoth() {
        // C:\a\notes.txt + C:\b\notes.txt + two "logs" folders, nothing on the server
        val names = listOf("notes.txt", "notes.txt", "logs", "logs")
        val dirs = listOf(false, false, true, true)
        assertEquals(listOf(
            UploadConflicts.Item("notes.txt", "notes.txt", ConflictPolicy.KEEP_BOTH),
            UploadConflicts.Item("notes.txt", "notes (1).txt", ConflictPolicy.KEEP_BOTH),
            UploadConflicts.Item("logs", "logs", ConflictPolicy.KEEP_BOTH),
            UploadConflicts.Item("logs", "logs (1)", ConflictPolicy.KEEP_BOTH)),
            UploadConflicts.planBatch(names, { dirs[it] }, emptySet(), null))
        // server has notes.txt and the user said Replace: the first replaces it, the second never replaces the first
        val r = UploadConflicts.planBatch(listOf("notes.txt", "notes.txt"), { false }, setOf("notes.txt", "notes (1).txt"), UploadConflicts.Choice.REPLACE)
        assertEquals(UploadConflicts.Item("notes.txt", "notes.txt", ConflictPolicy.REPLACE), r[0])
        assertEquals(UploadConflicts.Item("notes.txt", "notes (2).txt", ConflictPolicy.KEEP_BOTH), r[1])
        // Skip skips the clash and its batch twin (no "notes (1).txt" sneaks in)
        val k = UploadConflicts.planBatch(listOf("notes.txt", "notes.txt"), { false }, setOf("notes.txt"), UploadConflicts.Choice.SKIP)
        assertEquals(null, k[0]); assertEquals(null, k[1])
        // a twin of a name that isn't on the server is still kept under a free name
        val k2 = UploadConflicts.planBatch(listOf("new.txt", "new.txt"), { false }, setOf("notes.txt"), UploadConflicts.Choice.SKIP)
        assertEquals("new.txt", k2[0]?.remoteName); assertEquals("new (1).txt", k2[1]?.remoteName)
        // Keep both: the clash and its batch twin both get free names picked here (not "notes (1) (1).txt")
        val kb = UploadConflicts.planBatch(listOf("notes.txt", "notes.txt"), { false }, setOf("notes.txt"), UploadConflicts.Choice.KEEP_BOTH)
        assertEquals("notes (1).txt", kb[0]?.remoteName); assertEquals("notes (2).txt", kb[1]?.remoteName)
    }
}
