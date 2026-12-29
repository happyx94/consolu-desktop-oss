package com.lulabs.consolu.desktop.ui.theme

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/**
 * Monospace text in the app chrome (addresses, fingerprints, paths, snippet bodies). Compose's generic
 * FontFamily.Monospace becomes a Courier-like face on Windows; pin Cascadia Mono → Consolas, then the generic family.
 */
object UiFonts {
    /** Preferred UI mono families, in order. */
    val CHAIN = listOf("Cascadia Mono", "Consolas")

    /** First [CHAIN] family in [installed] (case-insensitive), else null = use the generic monospace (pure, unit-tested). */
    fun pick(installed: Set<String>): String? {
        val lower = installed.mapTo(HashSet()) { it.lowercase() }
        return CHAIN.firstOrNull { it.lowercase() in lower }
    }

    /**
     * Which [CHAIN] families exist, asked of Skia directly (one match per name) instead of AWT's full font enumeration
     * (getAvailableFontFamilyNames loads every installed family: hundreds of ms on a cold first launch with many fonts).
     */
    private val installed: Set<String> by lazy {
        try {
            val mgr = org.jetbrains.skia.FontMgr.default
            CHAIN.filter { n -> mgr.matchFamilyStyle(n, org.jetbrains.skia.FontStyle.NORMAL)?.familyName?.equals(n, ignoreCase = true) == true }.toSet()
        } catch (_: Throwable) { emptySet() }
    }

    /** The resolved family name ("monospace" when neither Cascadia Mono nor Consolas is installed). */
    val familyName: String by lazy { pick(installed) ?: "monospace" }

    /**
     * The UI mono family with real weights: the installed family as system fonts at Normal / Medium / SemiBold / Bold,
     * so Skia picks the matching face (Consolas Bold, Cascadia Mono SemiBold …) instead of smearing the regular face
     * into a synthetic bold. The family is only resolved by name here: no font file is read before it is drawn.
     */
    @OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
    val mono: FontFamily by lazy {
        val name = pick(installed) ?: return@lazy FontFamily.Monospace
        try {
            FontFamily(WEIGHTS.map { w -> androidx.compose.ui.text.platform.SystemFont(name, w) })
        } catch (_: Throwable) { FontFamily.Monospace }
    }

    val WEIGHTS = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

    /** Windows CI check: the bold request resolves to a real bold face (null = no chain family installed). */
    fun boldIsReal(): Boolean? {
        val name = pick(installed) ?: return null
        val b = org.jetbrains.skia.FontMgr.default.matchFamilyStyle(name, org.jetbrains.skia.FontStyle.BOLD) ?: return false
        return b.isBold && b.familyName.equals(name, ignoreCase = true)
    }
}
