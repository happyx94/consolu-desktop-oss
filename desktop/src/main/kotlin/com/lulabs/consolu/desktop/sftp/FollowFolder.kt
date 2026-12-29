package com.lulabs.consolu.desktop.sftp

import com.lulabs.consolu.core.sftp.SftpPaths

/** "Follow terminal folder" (0.1.18): where the Files panel should go for the shell's reported folder (pure; FollowFolderTest). */
object FollowFolder {
    /**
     * The absolute folder for [shellCwd] ("~" and "~/x" expand against [home]); null when there's nothing to do
     * (no report yet, or the panel is already there).
     */
    fun target(shellCwd: String?, home: String, current: String): String? {
        val p = shellCwd?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val abs = when {
            p == "~" -> home
            p.startsWith("~/") -> SftpPaths.join(home, p.substring(2))
            p.startsWith("/") -> p
            else -> return null
        }.let { if (it.length > 1) it.trimEnd('/').ifEmpty { "/" } else it }
        return abs.takeIf { it != current }
    }
}
