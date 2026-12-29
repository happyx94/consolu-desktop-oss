package com.lulabs.consolu.desktop.sftp

import com.lulabs.consolu.core.sftp.FsCancel
import com.lulabs.consolu.core.sftp.FsError
import com.lulabs.consolu.core.sftp.FsException
import com.lulabs.consolu.core.sftp.FsProgress
import com.lulabs.consolu.core.sftp.RemoteFs
import com.lulabs.consolu.core.sftp.ResumePlan
import com.lulabs.consolu.desktop.i18n.tr
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 0.1.20: speed and time left of one transfer, and when its row may repaint. A sample is taken at most every
 * [minGapMs] (10 per second; a multi-GB file used to post one UI update per 32 KB chunk); the speed is smoothed
 * (EWMA) so the number doesn't jump. Pure (time is passed in), so it is unit tested.
 */
class TransferMeter(private val minGapMs: Long = 100, private val alpha: Double = 0.3) {
    var speed = 0L; private set
    var etaSec: Long? = null; private set
    private var lastMs = -1L
    private var lastBytes = 0L
    private var started = -1L
    private var startBytes = 0L

    /** Records [done] of [total] at [nowMs]; true when the row should repaint (gap passed, or the end). */
    fun sample(done: Long, total: Long, nowMs: Long): Boolean {
        if (lastMs < 0) { lastMs = nowMs; lastBytes = done; started = nowMs; startBytes = done; return true }
        val end = total in 1..done
        val dt = nowMs - lastMs
        if (dt < minGapMs && !end) return false
        if (dt > 0) {
            val inst = (done - lastBytes) * 1000.0 / dt
            speed = if (speed == 0L && nowMs - started <= dt) inst.toLong() else (alpha * inst + (1 - alpha) * speed).toLong()
        }
        lastMs = nowMs; lastBytes = done
        etaSec = if (speed > 0 && total > done) (total - done + speed - 1) / speed else if (end) 0 else null
        return true
    }

    companion object {
        fun size(n: Long): String = when {
            n < 1024 -> "$n B"
            n < 1L shl 20 -> String.format("%.1f KB", n / 1024.0)
            n < 1L shl 30 -> String.format("%.1f MB", n / 1048576.0)
            else -> String.format("%.2f GB", n / 1073741824.0)
        }

        /** "1:05:09" / "4:07" / "12 s". */
        fun eta(sec: Long): String = when {
            sec < 60 -> tr("sftp.eta.sec", sec)
            sec < 3600 -> String.format("%d:%02d", sec / 60, sec % 60)
            else -> String.format("%d:%02d:%02d", sec / 3600, (sec / 60) % 60, sec % 60)
        }

        /** "1.2 GB / 2.00 GB · 48.3 MB/s · 0:17 left" for a running row. */
        fun line(done: Long, total: Long, speed: Long, etaSec: Long?): String = buildString {
            append(size(done)).append(" / ").append(size(total))
            if (speed > 0) append("  ·  ").append(tr("sftp.speed", size(speed)))
            if (etaSec != null && speed > 0) append("  ·  ").append(tr("sftp.eta", eta(etaSec)))
        }
    }
}

/**
 * 0.1.20: a download that lands in "<dest>.consolu-part" first and is moved to [dest] only once complete and size-checked,
 * so a cut-off download never looks like the real file; Resume continues from the part's end after checking its last
 * MB against the server.
 */
object PartDownload {
    fun part(dest: File) = File(dest.path + ResumePlan.SUFFIX)

    /** Returns the offset it continued from. On failure the part is deleted unless [keepPart] says to keep it. */
    fun run(fs: RemoteFs, remote: String, dest: File, progress: FsProgress?, cancel: FsCancel?, resume: Boolean, keepPart: (FsException) -> Boolean): Long {
        val size = fs.stat(remote).size
        val part = part(dest)
        val start = if (resume && part.isFile) ResumePlan.offset(part.length(), size) { off, len -> sameTail(fs, remote, part, off, len) } else 0L
        if (start == 0L) part.delete()
        try {
            val n = java.io.FileOutputStream(part, start > 0).buffered(256 * 1024).use { out -> fs.download(remote, out, start, progress, cancel) }
            // what this run really read, not the size stat'ed before it: a file that grows meanwhile (a live log) is
            // read up to its newer length, and that is a complete copy
            if (!ResumePlan.downloadComplete(part.length(), start, n, size))
                throw FsException(FsError.FAILURE, remote, tr("sftp.err.size", part.length(), maxOf(size, start + n)))
            try { Files.move(part.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(part.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING) }
            return start
        } catch (e: FsException) {
            if (!keepPart(e)) part.delete()
            throw e
        } catch (e: java.io.IOException) {
            part.delete()
            throw FsException(FsError.FAILURE, remote, e.message ?: "I/O error", e)
        }
    }

    private fun sameTail(fs: RemoteFs, remote: String, part: File, off: Long, len: Int): Boolean {
        val mine = ByteArray(len)
        RandomAccessFile(part, "r").use { it.seek(off); it.readFully(mine) }
        val theirs = ByteArray(len)
        var n = 0
        fs.openRead(remote, off).use { inp -> while (n < len) { val r = inp.read(theirs, n, len - n); if (r < 0) break; n += r } }
        return n == len && ResumePlan.sameTail(mine, theirs)
    }
}
