package com.lulabs.consolu.desktop.shots

import com.lulabs.consolu.desktop.term.AppShortcut
import com.lulabs.consolu.desktop.term.LayoutKeys

/**
 * 1.2.0, Windows CI (report only): loads a few real keyboard layouts and prints what [LayoutKeys] reads from each and the
 * split keys it adds, so the tables in LayoutKeysTest can be compared with what Windows reports.
 * Prints "LAYOUT OK"/"LAYOUT DIFF" per layout; exit 0 either way.
 */
fun main() {
    if (!System.getProperty("os.name").lowercase().contains("win")) { println("LAYOUT SKIP not Windows"); return }
    val u = KL.INSTANCE
    // id → the extra keys we expect for (split right, split down)
    val want = linkedMapOf(
        "00000409" to (emptyList<String>() to emptyList()),
        "00000407" to (emptyList<String>() to emptyList()),
        "0000040C" to (emptyList<String>() to listOf("Alt+Shift+)")),
        "0000080C" to (emptyList<String>() to listOf("Alt+Shift+)")),
        "00000411" to (listOf("Alt+Shift+^") to emptyList()),
        "00000809" to (emptyList<String>() to emptyList()),
        "0000040A" to (emptyList<String>() to emptyList()),
    )
    for ((id, exp) in want) {
        try {
            val hkl = u.LoadKeyboardLayoutW(com.sun.jna.WString(id), 0)
            if (hkl == null) { println("LAYOUT SKIP $id (not available)"); continue }
            val l = LayoutKeys.read(hkl)
            val right = LayoutKeys.extras(AppShortcut.SPLIT_RIGHT, l).map { it.label }
            val down = LayoutKeys.extras(AppShortcut.SPLIT_DOWN, l).map { it.label }
            val ok = right == exp.first && down == exp.second
            println("LAYOUT ${if (ok) "OK" else "DIFF"} $id read=$l right=$right down=$down")
        } catch (t: Throwable) { println("LAYOUT ERROR $id ${t.javaClass.simpleName}: ${t.message}") }
    }
}

/** LoadKeyboardLayoutW isn't in jna-platform's User32. */
private interface KL : com.sun.jna.win32.StdCallLibrary {
    fun LoadKeyboardLayoutW(id: com.sun.jna.WString, flags: Int): com.sun.jna.platform.win32.WinDef.HKL?
    companion object { val INSTANCE: KL = com.sun.jna.Native.load("user32", KL::class.java) }
}
