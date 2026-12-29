package com.lulabs.consolu.desktop.platform

import java.io.File

/**
 * Where downloads go and what name the Save dialog offers (pure parts unit-tested in SaveTargetTest).
 * Start folder: the last folder the user saved a download to, else Windows' Downloads known folder
 * (SHGetKnownFolderPath FOLDERID_Downloads), else ~/Downloads, else the home folder. Never the install folder.
 */
object SaveTarget {
    /** "colors.sh" → "sh", "archive.tar.gz" → "gz", ".bashrc" → null (dotfile, no extension), "no-ext" → null. */
    fun extensionOf(name: String): String? {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return null
        return name.substring(dot + 1).takeIf { it.isNotEmpty() && it.length <= 16 && it.none { c -> c == ' ' } }
    }

    /** comdlg32 filter list: the file's own type first ("SH file (*.sh)"), then "All files (*.*)". */
    fun filterFor(name: String): List<String> {
        val ext = extensionOf(name)
        return buildList {
            if (ext != null) { add("${ext.uppercase()} file (*.$ext)"); add("*.$ext") }
            add("All files (*.*)"); add("*.*")
        }
    }

    /**
     * Windows can hand back the name without its extension when Explorer hides known extensions ("colors" for
     * "colors.sh"). If the chosen file is exactly the offered name minus its extension, put the extension back;
     * a name the user really changed is kept as typed.
     */
    fun fixChosen(chosen: File, offered: String): File {
        val ext = extensionOf(offered) ?: return chosen
        val base = offered.substring(0, offered.length - ext.length - 1)
        if (chosen.name == base) return File(chosen.parentFile, offered)
        // old comdlg32 rule: only the first three characters of lpstrDefExt are appended ("config.yam" for "config.yaml")
        if (ext.length > 3 && chosen.name == base + "." + ext.take(3)) return File(chosen.parentFile, offered)
        return chosen
    }

    // ---- start folder ----

    @Volatile private var memoFile: File? = null
    /** Where the last-used folder is remembered (set by the app at start; tests use a temp dir). */
    fun init(dataDir: File) { memoFile = File(dataDir, "last-download-dir.txt") }

    fun remember(folder: File?) {
        val f = memoFile ?: return
        if (folder == null || !folder.isDirectory) return
        try { f.writeText(folder.absolutePath) } catch (_: Exception) { }
    }

    fun lastUsed(): File? = try { memoFile?.takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.isDirectory } } catch (_: Exception) { null }

    /** Pure pick: last used → known Downloads → ~/Downloads → home. */
    fun pickStart(lastUsed: File?, knownDownloads: File?, home: File): File =
        listOfNotNull(lastUsed, knownDownloads, File(home, "Downloads")).firstOrNull { it.isDirectory } ?: home

    @Volatile private var downloadsCache: File? = null
    fun downloadsFolder(): File? {
        downloadsCache?.let { return it }
        val f = if (Platform.isWindows) try {
            File(com.sun.jna.platform.win32.Shell32Util.getKnownFolderPath(com.sun.jna.platform.win32.KnownFolders.FOLDERID_Downloads))
        } catch (_: Throwable) { null } else null
        downloadsCache = f
        return f
    }

    fun startFolder(): File = pickStart(lastUsed(), downloadsFolder(), File(System.getProperty("user.home")))
}
