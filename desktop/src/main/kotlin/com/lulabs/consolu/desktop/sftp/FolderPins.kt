package com.lulabs.consolu.desktop.sftp

/**
 * 1.16.0: pinned folders in the Files panel, per saved host (/var/log, /etc/nginx, a project folder): one click from
 * the panel's pin menu instead of typing the path again. Pure list rules; [FilesPrefs] keeps them across restarts.
 */
object FolderPins {
    /** Pins kept per host; pinning one more drops the oldest. */
    const val CAP = 20

    /** [pins] with [path] pinned (added at the end) or, when it's pinned already, unpinned. */
    fun toggle(pins: List<String>, path: String): List<String> {
        val p = clean(path) ?: return pins
        return if (p in pins) pins - p else (pins + p).takeLast(CAP)
    }

    /** The pin [before] lost to the cap when [after] pinned one more (shown in a short notice), or null. */
    fun dropped(before: List<String>, after: List<String>): String? =
        if (after.all { it in before }) null else before.firstOrNull { it !in after }

    /** A folder path that can be pinned (absolute, one line), without a trailing slash; else null. */
    fun clean(path: String): String? {
        if (!path.startsWith("/") || path.any { it == '\n' || it == '\r' || it == '\u0000' }) return null
        return if (path.length > 1) path.trimEnd('/').ifEmpty { "/" } else path
    }

    /** How the list is stored: one path per line. */
    fun encode(pins: List<String>): String = pins.joinToString("\n")

    /** The stored list, cleaned, duplicates dropped, at most [CAP]. */
    fun decode(text: String?): List<String> =
        text.orEmpty().split('\n').mapNotNull { clean(it) }.distinct().takeLast(CAP)

    /** The menu label for [path]: its last folder name, then where it is (`nginx  /etc/nginx`); "/" is itself. */
    fun label(path: String): Pair<String, String> =
        if (path == "/") "/" to "" else path.substringAfterLast('/') to path
}
