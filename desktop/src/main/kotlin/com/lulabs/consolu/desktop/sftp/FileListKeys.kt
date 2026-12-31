package com.lulabs.consolu.desktop.sftp

/**
 * 1.9.0: the Files list from the keyboard. Click a row (or go to a folder) and the list takes the keys: Up / Down /
 * Page Up / Page Down / Home / End move the pick, Enter opens it, Backspace or Alt+Up goes to the parent folder (with
 * the folder you came from picked), F2 renames, Delete asks to delete, and typing the start of a name jumps to it, as in
 * Explorer. The pure parts live here (FileListKeysTest).
 */
object FileListKeys {
    /** A pause longer than this starts a new name (Explorer's feel). */
    const val TYPE_AHEAD_MS = 1_000L

    /** The row to pick after moving by [delta] from [current] (-1 = none picked) in [size] rows; clamped. Null when empty. */
    fun move(current: Int, size: Int, delta: Int): Int? {
        if (size <= 0) return null
        if (delta == Int.MIN_VALUE) return 0            // Home
        if (delta == Int.MAX_VALUE) return size - 1     // End
        if (current < 0) return if (delta < 0) size - 1 else 0
        return (current.toLong() + delta).coerceIn(0, size - 1L).toInt()
    }

    /**
     * Type-ahead: the row to pick for [prefix] typed with row [current] picked (-1 = none), or null when no name fits
     * (case-insensitive, wrapping). One letter, or the same letter again and again ("sss"), steps to the next name with
     * that letter after [current], as in Explorer; a longer run ("src") looks from [current] itself on, so the pick stays
     * put while the name still fits.
     */
    fun find(names: List<String>, prefix: String, current: Int): Int? {
        if (prefix.isEmpty() || names.isEmpty()) return null
        val oneLetter = prefix.all { it.equals(prefix[0], ignoreCase = true) }
        val p = if (oneLetter) prefix.substring(0, 1) else prefix
        val first = if (current < 0) 0 else if (oneLetter) (current + 1) % names.size else current.coerceAtMost(names.size - 1)
        for (k in names.indices) { val i = (first + k) % names.size; if (names[i].startsWith(p, ignoreCase = true)) return i }
        return null
    }

    /** The prefix after typing [c]: [old] plus [c], or just [c] after a pause of [TYPE_AHEAD_MS] or more. */
    fun extend(old: String, c: Char, sinceLastMs: Long): String = if (sinceLastMs in 0 until TYPE_AHEAD_MS) old + c else c.toString()
}
