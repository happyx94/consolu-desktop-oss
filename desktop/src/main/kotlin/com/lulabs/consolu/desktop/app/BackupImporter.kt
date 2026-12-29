package com.lulabs.consolu.desktop.app

import com.lulabs.consolu.core.power.BackupCodec
import com.lulabs.consolu.core.power.BackupError
import com.lulabs.consolu.core.power.BackupHeader
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.BackupApplied
import com.lulabs.consolu.data.BackupIo
import com.lulabs.consolu.data.BackupPayloadException
import com.lulabs.consolu.data.BackupPreview
import java.io.File

/**
 * Android backup import (the `.consolu` file the phone's Settings → Export encrypted backup writes): file → header →
 * passphrase → [BackupCodec.decrypt] → [BackupIo.preview] → [BackupIo.apply]. No UI here (the dialog and the JVM round
 * trip test both drive this class). Blocking: call off the UI thread. The decrypted payload holds secrets: [Opened.close]
 * zeroes it, and every path through the dialog closes it.
 */
class BackupImporter(private val stores: AppStores) {

    /** Why a step failed, mapped to one user-facing message key (app_*.properties). */
    enum class Problem(val key: String) {
        NOT_BACKUP("imp.err.not_backup"), TOO_BIG("imp.err.too_big"), UNREADABLE("imp.err.unreadable"),
        NEWER("imp.err.newer"), WRONG("imp.err.wrong"), DAMAGED("imp.err.damaged"), PARAMS("imp.err.params"),
        MEMORY("imp.err.memory"), FAILED("imp.err.failed"),
    }

    class ImportException(val problem: Problem, cause: Throwable? = null) : Exception(problem.name, cause)

    /** A picked file, read into memory, header checked (no passphrase yet). */
    class Picked(val name: String, val bytes: ByteArray, val header: BackupHeader)

    /** A decrypted payload. Zeroed by [close]. */
    class Opened internal constructor(private var payload: ByteArray?) : AutoCloseable {
        internal fun bytes(): ByteArray = payload ?: throw IllegalStateException("closed")
        val isOpen: Boolean get() = payload != null
        override fun close() { payload?.fill(0); payload = null }
    }

    fun pick(file: File): Picked {
        val len = try { file.length() } catch (_: Exception) { -1L }
        if (len > BackupCodec.MAX_FILE_BYTES) throw ImportException(Problem.TOO_BIG)
        val bytes = try { file.readBytes() } catch (e: Exception) { throw ImportException(Problem.UNREADABLE, e) }
        return pick(file.name, bytes)
    }

    fun pick(name: String, bytes: ByteArray): Picked {
        if (bytes.size > BackupCodec.MAX_FILE_BYTES) throw ImportException(Problem.TOO_BIG)
        val header = try { BackupCodec.peekHeader(bytes) } catch (e: BackupError) { throw ImportException(map(e), e) }
        return Picked(name, bytes, header)
    }

    /** Decrypts with [passphrase] (zeroed here either way). */
    fun open(picked: Picked, passphrase: CharArray): Opened {
        try {
            return Opened(BackupCodec.decrypt(picked.bytes, passphrase))
        } catch (e: BackupError) {
            throw ImportException(map(e), e)
        } catch (e: OutOfMemoryError) {
            throw ImportException(Problem.MEMORY)
        } finally {
            passphrase.fill('\u0000')
        }
    }

    fun preview(opened: Opened): BackupPreview = try {
        BackupIo(stores).preview(opened.bytes())
    } catch (e: BackupPayloadException) {
        throw ImportException(if (e.newer) Problem.NEWER else Problem.DAMAGED, e)
    }

    /** [replaceExisting] = "Replace existing" on (records with the same id are overwritten; trusted host keys never). */
    fun apply(opened: Opened, replaceExisting: Boolean): BackupApplied = try {
        BackupIo(stores).apply(opened.bytes(), replaceExisting)
    } catch (e: BackupPayloadException) {
        throw ImportException(if (e.newer) Problem.NEWER else Problem.DAMAGED, e)
    } catch (e: Exception) {
        throw ImportException(Problem.FAILED, e)
    }

    private fun map(e: BackupError): Problem = when (e.code) {
        BackupError.Code.BAD_MAGIC -> Problem.NOT_BACKUP
        BackupError.Code.TOO_BIG -> Problem.TOO_BIG
        BackupError.Code.BAD_HEADER -> Problem.DAMAGED
        BackupError.Code.PARAMS_OUT_OF_RANGE -> Problem.PARAMS
        BackupError.Code.WRONG_OR_DAMAGED -> Problem.WRONG
        BackupError.Code.NEWER_VERSION -> Problem.NEWER
        BackupError.Code.OUT_OF_MEMORY -> Problem.MEMORY
        BackupError.Code.PASSPHRASE_TOO_SHORT -> Problem.WRONG
    }
}
