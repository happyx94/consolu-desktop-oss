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
        // Belgian AZERTY has its own - key (right of the ) key): nothing to add
        "0000080C" to (emptyList<String>() to emptyList()),
        // the runner has a 101-key keyboard, so Japanese loads its US-style key map here (a JIS keyboard gets Alt+Shift+^)
        "00000411" to (emptyList<String>() to emptyList()),
        "00000809" to (emptyList<String>() to emptyList()),
        "0000040A" to (emptyList<String>() to emptyList()),
    )
    // layouts the runner already had stay; the ones loaded here are unloaded again (and never shown in the language bar)
    val before = layouts(u)
    for ((id, exp) in want) {
        try {
            val hkl = u.LoadKeyboardLayoutW(com.sun.jna.WString(id), 0x80 /* KLF_NOTELLSHELL */)
            if (hkl == null) { println("LAYOUT SKIP $id (not available)"); continue }
            val l = LayoutKeys.read(hkl)
            val right = LayoutKeys.extras(AppShortcut.SPLIT_RIGHT, l).map { it.label }
            val down = LayoutKeys.extras(AppShortcut.SPLIT_DOWN, l).map { it.label }
            val ok = right == exp.first && down == exp.second
            println("LAYOUT ${if (ok) "OK" else "DIFF"} $id read=$l right=$right down=$down")
        } catch (t: Throwable) { println("LAYOUT ERROR $id ${t.javaClass.simpleName}: ${t.message}") }
    }
    for (h in layouts(u)) if (h !in before) {
        try { u.UnloadKeyboardLayout(com.sun.jna.platform.win32.WinDef.HKL(com.sun.jna.Pointer(h))) } catch (_: Throwable) { }
    }
    println("LAYOUT done: ${before.size} layout(s) before, ${layouts(u).size} after")
}

private fun layouts(u: KL): Set<Long> {
    val arr = arrayOfNulls<com.sun.jna.Pointer>(64)
    val n = u.GetKeyboardLayoutList(arr.size, arr)
    return (0 until n).mapNotNull { arr[it]?.let { p -> com.sun.jna.Pointer.nativeValue(p) } }.toSet()
}

/** Keyboard layout calls jna-platform's User32 doesn't have. */
private interface KL : com.sun.jna.win32.StdCallLibrary {
    fun LoadKeyboardLayoutW(id: com.sun.jna.WString, flags: Int): com.sun.jna.platform.win32.WinDef.HKL?
    fun GetKeyboardLayoutList(n: Int, list: Array<com.sun.jna.Pointer?>): Int
    fun UnloadKeyboardLayout(hkl: com.sun.jna.platform.win32.WinDef.HKL): Boolean
    companion object { val INSTANCE: KL = com.sun.jna.Native.load("user32", KL::class.java) }
}
