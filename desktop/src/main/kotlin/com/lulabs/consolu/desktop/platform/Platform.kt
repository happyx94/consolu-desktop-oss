package com.lulabs.consolu.desktop.platform

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI

/** OS facts and small OS actions the shell needs. Everything Windows-only is guarded by [isWindows]. */
object Platform {
    val isWindows: Boolean = System.getProperty("os.name", "").lowercase().startsWith("windows")

    /**
     * Where Consolu keeps its stores: `%APPDATA%\Lu Labs\Consolu` on Windows, `~/.config/consolu` elsewhere (dev hosts).
     * `CONSOLU_DATA_DIR` (env) or `-Dconsolu.dataDir` overrides it (tests, screenshots).
     */
    fun dataDir(): File {
        val override = System.getProperty("consolu.dataDir") ?: System.getenv("CONSOLU_DATA_DIR")
        val dir = when {
            !override.isNullOrBlank() -> File(override)
            isWindows -> File(System.getenv("APPDATA") ?: (System.getProperty("user.home") + "\\AppData\\Roaming"), "Lu Labs\\Consolu")
            else -> File(System.getProperty("user.home"), ".config/consolu")
        }
        dir.mkdirs()
        return dir
    }

    private const val PERSONALIZE = "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize"
    private const val DWM = "Software\\Microsoft\\Windows\\DWM"

    /** Windows "Choose your app mode": true = Dark. null = unknown (not Windows / value missing). */
    fun systemDark(): Boolean? {
        System.getProperty("consolu.dev.systemDark")?.let { return it == "1" || it == "true" }
        if (!isWindows) return null
        return try {
            if (!Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, PERSONALIZE, "AppsUseLightTheme")) null
            else Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, PERSONALIZE, "AppsUseLightTheme") == 0
        } catch (_: Throwable) { null }
    }

    /** Windows accent colour as 0xRRGGBB (DWM AccentColor is stored as 0xAABBGGRR). null when unknown. */
    fun systemAccent(): Int? {
        if (!isWindows) return null
        return try {
            if (!Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, DWM, "AccentColor")) null
            else {
                val abgr = Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, DWM, "AccentColor")
                val r = abgr and 0xFF; val g = (abgr shr 8) and 0xFF; val b = (abgr shr 16) and 0xFF
                (r shl 16) or (g shl 8) or b
            }
        } catch (_: Throwable) { null }
    }

    fun computerName(): String? = System.getenv("COMPUTERNAME") ?: System.getenv("HOSTNAME")

    fun copyToClipboard(text: String) {
        try { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) } catch (_: Throwable) { }
    }

    /**
     * Default browser. Desktop.browse first; on Windows, when it's unsupported or fails (some PCs have no "browse"
     * association for Java's call), the shell's URL handler (`rundll32 url.dll,FileProtocolHandler`). Callers pass only
     * checked http(s) URLs (terminal links go through TermLinks.isSafe).
     */
    fun openBrowser(url: String): Boolean {
        openBrowserHook?.let { return it(url) }
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) { Desktop.getDesktop().browse(URI(url)); return true }
        } catch (_: Throwable) { }
        if (isWindows) try {
            ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).redirectErrorStream(true).start()
            return true
        } catch (_: Throwable) { }
        return false
    }

    /** 1.19.0: tests catch [openBrowser] here instead of opening a browser. */
    @Volatile var openBrowserHook: ((String) -> Boolean)? = null

    /** 1.11.0: tests catch [showInFolder] here instead of opening a window. */
    @Volatile var showInFolderHook: ((File) -> Boolean)? = null

    /** 1.11.0: File Explorer with [file] selected (elsewhere: its folder). False when nothing could be opened. */
    fun showInFolder(file: File): Boolean {
        showInFolderHook?.let { return it(file) }
        // a comma without a space in the path would reach Explorer unquoted and be split there: open the folder instead
        if (isWindows && file.exists() && (!file.absolutePath.contains(',') || file.absolutePath.contains(' '))) try {
            ProcessBuilder("explorer.exe", "/select,", file.absolutePath)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            return true
        } catch (_: Throwable) { }
        return openFolder(file.parentFile ?: return false)
    }

    /** 1.14.0: tests catch [openFile] here instead of starting a program. */
    @com.lulabs.consolu.core.VisibleForTesting
    @Volatile var openFileHook: ((File) -> Boolean)? = null

    /**
     * 1.14.0: [file] in the program Windows opens that type with. When nothing is set for the type, Windows' own
     * "How do you want to open this file?" picker. False when neither could be started.
     */
    fun openFile(file: File): Boolean {
        openFileHook?.let { return it(file) }
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) { Desktop.getDesktop().open(file); return true }
        } catch (_: Throwable) { }
        if (isWindows) try {
            ProcessBuilder("rundll32.exe", "shell32.dll,OpenAs_RunDLL", file.absolutePath)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            return true
        } catch (_: Throwable) { }
        return false
    }

    fun openFolder(dir: File): Boolean = try {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) { Desktop.getDesktop().open(dir); true } else false
    } catch (_: Throwable) { false }
}
