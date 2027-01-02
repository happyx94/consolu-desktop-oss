package com.lulabs.consolu.desktop.ui.theme

import java.awt.Font

/**
 * 1.23.0: the font for the few Swing pieces of the app (the tab and terminal right-click menus, the find bar, the drop
 * overlay). Compose finds a Chinese face on its own; Swing doesn't. Segoe UI is a plain (physical) font in Swing with no
 * fallback, so on Windows every Chinese label drew as empty boxes. When the UI face can't draw the text, the first of
 * Windows' own Chinese UI faces that can is used, and failing that Java's logical Dialog font (a composite that carries
 * the system's CJK fallback).
 */
object SwingFonts {
    /** The usual UI face: Segoe UI, or sans-serif where it isn't installed. */
    fun base(style: Int, size: Int): Font = Font("Segoe UI", style, size).let { if (it.family == Font.DIALOG) Font(Font.SANS_SERIF, style, size) else it }

    /** Tried in order when [base] can't draw the text (Traditional Chinese first: that's the app's second language). */
    val CJK_CHAIN = listOf("Microsoft JhengHei UI", "Microsoft JhengHei", "Microsoft YaHei UI", "Microsoft YaHei",
        "PingFang TC", "Noto Sans CJK TC", "Noto Sans TC")

    /** The fallbacks for [base] at [style] / [size]: the installed [CJK_CHAIN] faces, then the logical Dialog font. */
    fun fallbacks(style: Int, size: Int): List<Font> =
        // a family that isn't installed comes back as Dialog: skip those here, Dialog itself is the last resort
        CJK_CHAIN.map { Font(it, style, size) }.filter { it.getFamily(java.util.Locale.ROOT) != Font.DIALOG } + Font(Font.DIALOG, style, size)

    /** A UI font that can draw all of [text]. */
    fun forText(text: String, style: Int, size: Int): Font = pick(base(style, size), text, fallbacks(style, size))

    /**
     * [primary] when it draws every character of [text], else the first of [fallbacks] that does, else the one that
     * gets furthest (pure; unit-tested with a Latin-only [primary]).
     */
    fun pick(primary: Font, text: String, fallbacks: List<Font>): Font {
        if (text.isEmpty() || primary.canDisplayUpTo(text) == -1) return primary
        fallbacks.firstOrNull { it.canDisplayUpTo(text) == -1 }?.let { return it }
        fun reach(f: Font) = f.canDisplayUpTo(text).let { if (it == -1) text.length else it }
        return (listOf(primary) + fallbacks).maxByOrNull { reach(it) } ?: primary
    }
}
