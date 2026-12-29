package com.lulabs.consolu.desktop.sftp

/**
 * A remote file name made safe for a Windows folder (drag-out to Explorer): characters Windows refuses (`\ / : * ? " < > |`
 * and control characters) become `_`, trailing dots / spaces (silently dropped by Windows) are removed, and the reserved
 * device names (CON, PRN, AUX, NUL, COM1–9, LPT1–9, with or without an extension) get a `_` prefix.
 */
object LocalNames {
    private val BAD = Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]")
    private val RESERVED = Regex("(?i)^(con|prn|aux|nul|com[1-9¹²³]|lpt[1-9¹²³])(\\..*)?$")

    fun safe(remoteName: String): String {
        var n = remoteName.replace(BAD, "_").trimEnd('.', ' ')
        if (n.isEmpty()) n = "file"
        if (RESERVED.matches(n)) n = "_$n"
        return n
    }
}
