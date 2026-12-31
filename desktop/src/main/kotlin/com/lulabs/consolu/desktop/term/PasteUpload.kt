package com.lulabs.consolu.desktop.term

import java.io.File

/**
 * 1.3.0: Ctrl+V of files copied in Explorer uploads them. Dragging is deliberate; a paste may not be (the files may
 * have been copied long ago), so a folder, more than [MAX_FILES] files or more than [MAX_BYTES] in all asks first.
 */
object PasteUpload {
    const val MAX_FILES = 5
    const val MAX_BYTES = 50L * 1024 * 1024

    fun needsAsk(files: List<File>): Boolean =
        files.size > MAX_FILES || files.any { it.isDirectory } || files.sumOf { if (it.isFile) it.length() else 0L } > MAX_BYTES

    /** Total size of the plain files (folders aren't walked: they can be huge). */
    fun bytes(files: List<File>): Long = files.sumOf { if (it.isFile) it.length() else 0L }

    /** "820 KB", "1.2 GB" (for the ask card). */
    fun size(b: Long): String = when {
        b >= 1L shl 30 -> "%.1f GB".format(b / (1024.0 * 1024 * 1024))
        b >= 1L shl 20 -> "%.1f MB".format(b / (1024.0 * 1024))
        else -> "%d KB".format(maxOf(1L, (b + 1023) / 1024))
    }
}
