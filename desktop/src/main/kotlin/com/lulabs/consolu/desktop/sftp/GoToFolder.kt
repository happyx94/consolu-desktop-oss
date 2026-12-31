package com.lulabs.consolu.desktop.sftp

/**
 * 1.9.0: Go to folder. The Files panel's path turns into a field (click the path, Ctrl+L in the panel, or the palette)
 * and takes a typed path the way a shell would read it: `/var/log`, `~`, `~/app`, `../logs`, `./conf`. This file holds
 * the pure part: turning what was typed into one absolute, tidy path (FilesGoToTest).
 */
object GoToFolder {
    /**
     * The absolute path for [typed] seen from [cwd] (the folder the panel shows; "" = not listed yet, then [home] stands
     * in) with [home] for `~`. Surrounding quotes and spaces are dropped (a path copied from a shell often has them),
     * `.` and `..` are worked out (`..` at the root stays at the root), repeated and trailing slashes go. Null when
     * nothing was typed. `~user` isn't expanded (SFTP can't look it up): it's taken as a folder name, like any other.
     */
    fun resolve(typed: String, cwd: String, home: String): String? {
        var t = typed.trim()
        if (t.length >= 2 && (t.first() == '"' && t.last() == '"' || t.first() == '\'' && t.last() == '\'')) t = t.substring(1, t.length - 1).trim()
        if (t.isEmpty()) return null
        val base = cwd.ifEmpty { home }.ifEmpty { "/" }
        val raw = when {
            t == "~" -> home
            t.startsWith("~/") -> home.trimEnd('/') + "/" + t.substring(2)
            t.startsWith("/") -> t
            else -> base.trimEnd('/') + "/" + t
        }
        return normalize(raw)
    }

    /** "/a//b/./c/../d/" → "/a/b/d"; "/.." → "/". Only for absolute paths. */
    fun normalize(path: String): String {
        val parts = ArrayList<String>()
        for (p in path.split('/')) when (p) {
            "", "." -> {}
            ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
            else -> parts.add(p)
        }
        return "/" + parts.joinToString("/")
    }
}
