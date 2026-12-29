package com.lulabs.consolu.desktop.sftp

import com.lulabs.consolu.core.sftp.ConflictPolicy
import com.lulabs.consolu.core.sftp.SftpPaths
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

/**
 * What an upload of dropped / picked files and folders sends: every file (with its remote path) and every folder to create,
 * in order. Runs on the SFTP worker, never the UI thread. Inside a dropped folder, symbolic links and Windows junctions are
 * skipped (OneDrive placeholders, also reparse points, are uploaded) (not followed: a junction that points back up, like "Application Data", looped forever); a dropped item itself is
 * taken as the user picked it. More than [MAX_FILES] files = [Result.tooMany] and nothing is sent. Pure; UploadWalkTest.
 */
object UploadWalk {
    const val MAX_FILES = 10_000

    /** [parentReal] = the real path of the folder this node was listed from (null for a dropped item itself). */
    private data class Node(val file: File, val remote: String, val policy: ConflictPolicy, val parentReal: Path?)

    class Result(val jobs: List<Triple<File, String, ConflictPolicy>>, val dirs: List<String>, val tooMany: Boolean)

    /**
     * A reparse point inside a folder that is not a redirect: a OneDrive / cloud placeholder or a deduplicated file is a
     * reparse point too (Java reports it as "other", not a regular file), but its real path is where it is listed. A
     * junction or mount point resolves somewhere else and is skipped. On Linux "other" = fifo / socket / device: those
     * resolve in place and are then dropped by the isFile check.
     */
    private fun inPlace(f: File, parentReal: Path?): Boolean {
        if (parentReal == null) return false
        return try { f.toPath().toRealPath() == parentReal.resolve(f.name) } catch (_: Exception) { false }
    }

    /** [items] = (local file or folder, remote name, conflict policy) in [remoteDir]. */
    fun walk(items: List<Triple<File, String, ConflictPolicy>>, remoteDir: String, max: Int = MAX_FILES): Result {
        val jobs = ArrayList<Triple<File, String, ConflictPolicy>>()
        val dirs = ArrayList<String>()
        // depth first, in name order, without recursion (a deep tree can't overflow the stack)
        val stack = ArrayDeque<Node>()
        for (it in items.asReversed()) stack.addLast(Node(it.first, SftpPaths.join(remoteDir, it.second), it.third, null))
        while (stack.isNotEmpty()) {
            val (f, remote, policy, parentReal) = stack.removeLast()
            if (parentReal != null) {
                // inside a dropped folder: never follow a link or junction (a dropped item itself is taken as picked)
                val attrs = try { Files.readAttributes(f.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) } catch (_: Exception) { continue }
                if (attrs.isSymbolicLink) continue
                if (attrs.isOther && !inPlace(f, parentReal)) continue
            }
            // java.io's checks (as before 0.1.7): a cloud placeholder is a plain file / folder here
            when {
                f.isDirectory -> {
                    dirs.add(remote)
                    val real = try { f.toPath().toRealPath() } catch (_: Exception) { null } ?: continue
                    val kids = try { f.listFiles()?.sortedBy { it.name } } catch (_: Exception) { null } ?: continue
                    for (k in kids.asReversed()) stack.addLast(Node(k, SftpPaths.join(remote, k.name), policy, real))
                }
                f.isFile -> {
                    jobs.add(Triple(f, remote, policy))
                    if (jobs.size > max) return Result(emptyList(), emptyList(), tooMany = true)
                }
            }
        }
        return Result(jobs, dirs, tooMany = false)
    }
}
