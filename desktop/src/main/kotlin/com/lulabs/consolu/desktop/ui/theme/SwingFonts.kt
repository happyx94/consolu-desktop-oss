package com.lulabs.consolu.desktop.ui.theme

import java.awt.Font
import java.util.concurrent.ConcurrentHashMap

/**
 * 1.25.0 (fix review NIT9): Windows' own Chinese UI faces, Traditional first, in one list for the Swing pieces
 * ([SwingFonts.CJK_CHAIN]) and the terminal's glyph fallbacks ([com.lulabs.consolu.desktop.term.TerminalPrefs.GLYPH_FALLBACKS]).
 * A plain object, so the terminal reading it doesn't build [SwingFonts]' caches.
 */
object CjkFaces {
    val WINDOWS = listOf("Microsoft JhengHei UI", "Microsoft JhengHei", "Microsoft YaHei UI", "Microsoft YaHei")
}

/**
 * 1.23.0: the font for the few Swing pieces of the app (the tab and terminal right-click menus, the find bar, the drop
 * overlay). Compose finds a Chinese face on its own; Swing doesn't. Segoe UI is a plain (physical) font in Swing with no
 * fallback, so on Windows every Chinese label drew as empty boxes. When the UI face can't draw the text, the first of
 * Windows' own Chinese UI faces that can is used, and failing that Java's logical Dialog font (a composite that carries
 * the system's CJK fallback).
 *
 * 1.24.0: which of [CJK_CHAIN] are installed is looked up once (a family that isn't there can make Windows scan the
 * whole font folder the first time), off the UI thread at start ([warm]), and the fallbacks are only built when the base
 * face can't draw the text, so an English menu never pays for them.
 */
object SwingFonts {
    private val bases = ConcurrentHashMap<Int, Font>()
    private val chains = ConcurrentHashMap<Int, List<Font>>()
    private fun key(style: Int, size: Int) = style * 1000 + size

    /** The usual UI face: Segoe UI, or sans-serif where it isn't installed. */
    fun base(style: Int, size: Int): Font = bases.getOrPut(key(style, size)) {
        Font("Segoe UI", style, size).let { if (it.family == Font.DIALOG) Font(Font.SANS_SERIF, style, size) else it }
    }

    /** Tried in order when [base] can't draw the text (Traditional Chinese first: that's the app's second language). */
    val CJK_CHAIN = CjkFaces.WINDOWS + listOf("PingFang TC", "Noto Sans CJK TC", "Noto Sans TC")

    /** The installed [CJK_CHAIN] families, found once: a family that isn't installed comes back as Dialog. */
    private val installed: List<String> by lazy {
        CJK_CHAIN.filter { try { Font(it, Font.PLAIN, 13).getFamily(java.util.Locale.ROOT) != Font.DIALOG } catch (_: Throwable) { false } }
    }

    /** The fallbacks for [base] at [style] / [size]: the installed [CJK_CHAIN] faces, then the logical Dialog font (kept per style and size). */
    fun fallbacks(style: Int, size: Int): List<Font> = chains.getOrPut(key(style, size)) {
        installed.map { Font(it, style, size) } + Font(Font.DIALOG, style, size)
    }

    /** Finds the installed faces and builds the usual sizes; at start, on the warm-up thread, so the first menu doesn't. */
    fun warm() {
        try {
            for ((style, size) in listOf(Font.PLAIN to 13, Font.BOLD to 15)) {
                base(style, size).canDisplayUpTo("A")
                fallbacks(style, size).forEach { it.canDisplayUpTo("搜尋") }
            }
        } catch (_: Throwable) { }
    }

    /** What [forText] answered last (the drop note asks on every repaint while a file is dragged over the terminal). */
    @Volatile private var last: Triple<String, Int, Font>? = null

    /** A UI font that can draw all of [text]. */
    fun forText(text: String, style: Int, size: Int): Font {
        val k = key(style, size)
        last?.let { (t, lk, f) -> if (lk == k && t == text) return f }
        return pick(base(style, size), text) { fallbacks(style, size) }.also { last = Triple(text, k, it) }
    }

    /**
     * [primary] when it draws every character of [text], else the first of [fallbacks] that does, else the one that
     * gets furthest (pure; unit-tested with a Latin-only [primary]). [fallbacks] is only asked for when [primary] falls short.
     */
    fun pick(primary: Font, text: String, fallbacks: () -> List<Font>): Font {
        if (text.isEmpty() || primary.canDisplayUpTo(text) == -1) return primary
        val all = fallbacks()
        all.firstOrNull { it.canDisplayUpTo(text) == -1 }?.let { return it }
        fun reach(f: Font) = f.canDisplayUpTo(text).let { if (it == -1) text.length else it }
        return (listOf(primary) + all).maxByOrNull { reach(it) } ?: primary
    }

    fun pick(primary: Font, text: String, fallbacks: List<Font>): Font = pick(primary, text) { fallbacks }

    /**
     * 1.24.0: the font for a field or label whose text changes ([current] = the one it has now): [primary] while that
     * draws the text, else [current] while that still does (no switching back and forth while typing), else a face that
     * does. So English stays in the UI face, and Chinese, Korean or anything else gets a face that has it.
     */
    fun forField(text: String, current: Font?, primary: Font, fallbacks: () -> List<Font>): Font = when {
        text.isEmpty() || primary.canDisplayUpTo(text) == -1 -> primary
        current != null && current.family != Font.DIALOG && current.canDisplayUpTo(text) == -1 -> current
        else -> pick(primary, text, fallbacks)
    }

    fun forField(text: String, current: Font?, style: Int, size: Int): Font = forField(text, current, base(style, size)) { fallbacks(style, size) }
}
