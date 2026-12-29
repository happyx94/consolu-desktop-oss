package com.lulabs.consolu.desktop.sftp

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 0.1.17: the Files order is kept outside the panel (it was a remembered value, reset each time the panel was rebuilt). */
class FilesPrefsTest {
    @Test fun defaultIsNameAscending() {
        val dir = Files.createTempDirectory("fp").toFile()
        try { assertEquals(FileSort.Order(), FilesPrefs(File(dir, "files_prefs.properties")).order) } finally { dir.deleteRecursively() }
    }

    @Test fun orderSurvivesARestart() {
        val dir = Files.createTempDirectory("fp").toFile()
        try {
            val f = File(dir, "files_prefs.properties")
            val a = FilesPrefs(f)
            a.choose(a.order.click(FileSort.Key.MODIFIED))           // newest first
            assertEquals(FileSort.Order(FileSort.Key.MODIFIED, false), a.order)
            assertEquals(FileSort.Order(FileSort.Key.MODIFIED, false), FilesPrefs(f).order)
            a.choose(a.order.click(FileSort.Key.MODIFIED))           // oldest first
            assertEquals(FileSort.Order(FileSort.Key.MODIFIED, true), FilesPrefs(f).order)
        } finally { dir.deleteRecursively() }
    }

    @Test fun initReturnsTheSameInstanceForTheSameDir() {
        val dir = Files.createTempDirectory("fp").toFile()
        try {
            val a = FilesPrefs.init(dir)
            a.choose(FileSort.Order(FileSort.Key.SIZE, false))
            // the engine calls init again with the same data dir: same order, not a fresh default
            assertEquals(FileSort.Order(FileSort.Key.SIZE, false), FilesPrefs.init(dir).order)
            assertEquals(FileSort.Order(FileSort.Key.SIZE, false), FilesPrefs.get().order)
        } finally { dir.deleteRecursively() }
    }

    @Test fun badFileFallsBackToDefault() {
        val dir = Files.createTempDirectory("fp").toFile()
        try {
            val f = File(dir, "files_prefs.properties").apply { writeText("sortKey=COLOUR\nsortAscending=maybe\n") }
            assertEquals(FileSort.Order(), FilesPrefs(f).order)
            f.writeText("sortKey=SIZE\n")
            assertEquals(FileSort.Order(FileSort.Key.SIZE, false), FilesPrefs(f).order)
        } finally { dir.deleteRecursively() }
    }
}
