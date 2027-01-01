package com.lulabs.consolu.desktop.sftp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 1.16.0: pinned folders in Files. */
class FolderPinsTest {
    @Test fun pinAndUnpin() {
        var p = FolderPins.toggle(emptyList(), "/var/log/")
        assertEquals(listOf("/var/log"), p)
        p = FolderPins.toggle(p, "/etc/nginx")
        assertEquals(listOf("/var/log", "/etc/nginx"), p)
        p = FolderPins.toggle(p, "/var/log")
        assertEquals(listOf("/etc/nginx"), p)
        assertEquals(listOf("/"), FolderPins.toggle(emptyList(), "/"))
        assertEquals("not a full path", emptyList<String>(), FolderPins.toggle(emptyList(), "logs"))
        assertNull(FolderPins.clean("/a\nb"))
    }

    @Test fun keepsTheNewestWhenFull() {
        var p = emptyList<String>()
        for (i in 1..FolderPins.CAP + 3) p = FolderPins.toggle(p, "/srv/$i")
        assertEquals(FolderPins.CAP, p.size)
        assertEquals("/srv/4", p.first())
        assertEquals("/srv/${FolderPins.CAP + 3}", p.last())
    }

    @Test fun theDroppedPinIsNamed() {
        var p = emptyList<String>()
        for (i in 1..FolderPins.CAP) p = FolderPins.toggle(p, "/srv/$i")
        val full = FolderPins.toggle(p, "/srv/new")
        assertEquals("/srv/1", FolderPins.dropped(p, full))
        assertNull("unpinning drops nothing", FolderPins.dropped(full, FolderPins.toggle(full, "/srv/5")))
        assertNull("room left", FolderPins.dropped(p.drop(1), FolderPins.toggle(p.drop(1), "/srv/x")))
    }

    @Test fun storedAndReadBack() {
        val p = listOf("/var/log", "/srv/文件/app", "/")
        assertEquals(p, FolderPins.decode(FolderPins.encode(p)))
        assertEquals(listOf("/a", "/b"), FolderPins.decode("/a\n\nrelative\n/a\n/b/"))
        assertEquals(emptyList<String>(), FolderPins.decode(null))
        assertEquals("nginx" to "/etc/nginx", FolderPins.label("/etc/nginx"))
        assertEquals("/" to "", FolderPins.label("/"))
    }

    @Test fun prefsKeepPinsPerHost() {
        val dir = java.nio.file.Files.createTempDirectory("pins116").toFile()
        try {
            val f = java.io.File(dir, "files_prefs.properties")
            val a = FilesPrefs(f)
            a.togglePin("host-1", "/var/log")
            a.togglePin("host-1", "/etc")
            a.togglePin("host-2", "/srv")
            a.togglePin(null, "/tmp")
            val b = FilesPrefs(f)
            assertEquals(listOf("/var/log", "/etc"), b.pinsFor("host-1"))
            assertEquals(listOf("/srv"), b.pinsFor("host-2"))
            assertEquals(emptyList<String>(), b.pinsFor(null))
            b.togglePin("host-2", "/srv")
            assertEquals(emptyList<String>(), FilesPrefs(f).pinsFor("host-2"))
        } finally { dir.deleteRecursively() }
    }

    /** 1.17.0: deleting a host takes its pins with it, on disk too; other hosts keep theirs. */
    @Test fun aDeletedHostsPinsGo() {
        val dir = java.nio.file.Files.createTempDirectory("pins117").toFile()
        try {
            val f = java.io.File(dir, "files_prefs.properties")
            val a = FilesPrefs(f)
            a.togglePin("host-1", "/var/log")
            a.togglePin("host-2", "/srv")
            org.junit.Assert.assertTrue(a.forgetHost("host-1"))
            assertEquals(emptyList<String>(), a.pinsFor("host-1"))
            org.junit.Assert.assertFalse("nothing left to forget", a.forgetHost("host-1"))
            val b = FilesPrefs(f)
            assertEquals(emptyList<String>(), b.pinsFor("host-1"))
            assertEquals(listOf("/srv"), b.pinsFor("host-2"))
            org.junit.Assert.assertFalse(f.readText().contains("pins.host-1"))
        } finally { dir.deleteRecursively() }
    }
}
