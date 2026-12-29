package com.lulabs.consolu.core.sftp

/** 0.1.20: what [SftpClient.uploadResumable] did: the result, and the offset it continued from (0 = from the start). */
data class ResumeResult(val write: WriteResult, val resumedFrom: Long)

/**
 * 0.1.20: the rules for continuing a transfer from a partial file ("<name>.part"), shared by uploads (remote part)
 * and downloads (local part). Pure, so it is unit tested.
 */
object ResumePlan {
    /** How much of the part's end is compared with the source before trusting it: 1 MB. */
    const val TAIL = 1 shl 20
    /**
     * The partial file's suffix, local and remote alike. A reserved name (not a plain ".part"), so a real file of the
     * user's called "x.part" is never truncated, appended to or removed as if it were ours.
     */
    const val SUFFIX = ".consolu-part"

    fun partName(path: String): String = path + SUFFIX

    /** The range (offset, length) of a part of [partSize] bytes whose bytes are compared: its last [TAIL] bytes. */
    fun tailRange(partSize: Long): Pair<Long, Int> {
        val len = minOf(partSize, TAIL.toLong()).toInt()
        return (partSize - len) to len
    }

    /**
     * Where to continue: [partSize] when the part is a usable prefix of a [sourceSize]-byte source (not longer, and
     * [tailMatches] confirms its last bytes), else 0 (start over). A part as long as the source is still checked (it
     * is then only renamed); an empty or missing part starts at 0.
     */
    fun offset(partSize: Long?, sourceSize: Long, tailMatches: (Long, Int) -> Boolean): Long {
        if (partSize == null || partSize <= 0 || sourceSize <= 0 || partSize > sourceSize) return 0
        val (off, len) = tailRange(partSize)
        return if (try { tailMatches(off, len) } catch (e: FsException) {
                if (e.error == FsError.CONNECTION_LOST || e.error == FsError.CANCELLED) throw e
                false
            }) partSize else 0
    }

    fun sameTail(a: ByteArray, b: ByteArray): Boolean = a.size == b.size && a.contentEquals(b)

    /** The source as it was when a run started from 0: size + modification time (local ms or remote seconds). */
    data class Fingerprint(val size: Long, val mtime: Long)

    /**
     * May this run continue from the part at all? Only when resume was asked for (Keep partial, or waiting after a drop)
     * AND the source still has the size and modification time it had when the part was started. A new transfer never
     * resumes (a stale part from an earlier run is not trusted), and a source edited in place (same size, earlier bytes
     * changed: the tail check alone can't see it) starts over from 0.
     */
    fun mayResume(wanted: Boolean, recorded: Fingerprint?, now: Fingerprint?): Boolean =
        wanted && recorded != null && now != null && recorded == now

    /**
     * A download is complete when the part holds exactly what this run read on top of where it started, and at least the
     * size the source had at the start. A file that grew between the stat and the read (a live log) is fine: the copy
     * is then simply longer.
     */
    fun downloadComplete(partLength: Long, start: Long, read: Long, statSize: Long): Boolean =
        partLength == start + read && partLength >= statSize

    /** Message of the "the local file changed while it was being sent" failure (shown translated by the desktop). */
    const val ERR_CHANGED = "The local file changed while it was being sent"

    /** Message of the server-side size check; [parseSize] reads it back so the desktop can show it translated. */
    fun sizeMessage(have: Long, want: Long) = "Size check failed: $have of $want bytes on the server"

    private val sizeRx = Regex("^Size check failed: (\\d+) of (\\d+) bytes on the server$")

    fun parseSize(message: String?): Pair<Long, Long>? =
        message?.let { sizeRx.matchEntire(it) }?.let { it.groupValues[1].toLong() to it.groupValues[2].toLong() }
}
