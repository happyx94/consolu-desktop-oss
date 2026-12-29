package com.lulabs.consolu.desktop.term

/**
 * Terminal colour themes (Settings → Terminal → Theme). "auto" = the Consolu schemes ([TermColors.DARK] / [TermColors.LIGHT])
 * following the app theme; the others are fixed, whatever the app theme. Palettes are the published ones (Windows Terminal's
 * Campbell, One Half Dark / Light, Solarized, Dracula); selection colours are picked for ≥ 3:1 against the page.
 */
object TermThemes {
    const val AUTO = "auto"

    /** [id] = stored value, [nameKey] = i18n key of its name. */
    class Theme(val id: String, val nameKey: String, val colors: TermColors)

    private fun ansi(vararg v: Int) = v

    val CAMPBELL = Theme("campbell", "uic.theme.campbell", TermColors(true, 0x0C0C0C, 0xCCCCCC, ansi(
        0x0C0C0C, 0xC50F1F, 0x13A10E, 0xC19C00, 0x0037DA, 0x881798, 0x3A96DD, 0xCCCCCC,
        0x767676, 0xE74856, 0x16C60C, 0xF9F1A5, 0x3B78FF, 0xB4009E, 0x61D6D6, 0xF2F2F2), selBg = 0x3A4A63, selFg = 0xFFFFFF))

    val ONE_HALF_DARK = Theme("onehalfdark", "uic.theme.onehalfdark", TermColors(true, 0x282C34, 0xDCDFE4, ansi(
        0x282C34, 0xE06C75, 0x98C379, 0xE5C07B, 0x61AFEF, 0xC678DD, 0x56B6C2, 0xDCDFE4,
        0x5A6374, 0xE06C75, 0x98C379, 0xE5C07B, 0x61AFEF, 0xC678DD, 0x56B6C2, 0xFFFFFF), selBg = 0x4B5A73, selFg = 0xFFFFFF))

    val ONE_HALF_LIGHT = Theme("onehalflight", "uic.theme.onehalflight", TermColors(false, 0xFAFAFA, 0x383A42, ansi(
        0x383A42, 0xE45649, 0x50A14F, 0xC18401, 0x0184BC, 0xA626A4, 0x0997B3, 0xFAFAFA,
        0x4F525D, 0xDF6C75, 0x98C379, 0xE4C07A, 0x61AFEF, 0xC577DD, 0x56B5C1, 0xFFFFFF), selBg = 0xBFCEF0, selFg = 0x202227))

    val SOLARIZED_DARK = Theme("solarizeddark", "uic.theme.solarizeddark", TermColors(true, 0x002B36, 0x839496, ansi(
        0x073642, 0xDC322F, 0x859900, 0xB58900, 0x268BD2, 0xD33682, 0x2AA198, 0xEEE8D5,
        0x002B36, 0xCB4B16, 0x586E75, 0x657B83, 0x839496, 0x6C71C4, 0x93A1A1, 0xFDF6E3), selBg = 0x274E5A, selFg = 0xFDF6E3))

    val SOLARIZED_LIGHT = Theme("solarizedlight", "uic.theme.solarizedlight", TermColors(false, 0xFDF6E3, 0x657B83, ansi(
        0x073642, 0xDC322F, 0x859900, 0xB58900, 0x268BD2, 0xD33682, 0x2AA198, 0xEEE8D5,
        0x002B36, 0xCB4B16, 0x586E75, 0x657B83, 0x839496, 0x6C71C4, 0x93A1A1, 0xFDF6E3), selBg = 0xE3DCC5, selFg = 0x073642))

    val DRACULA = Theme("dracula", "uic.theme.dracula", TermColors(true, 0x282A36, 0xF8F8F2, ansi(
        0x21222C, 0xFF5555, 0x50FA7B, 0xF1FA8C, 0xBD93F9, 0xFF79C6, 0x8BE9FD, 0xF8F8F2,
        0x6272A4, 0xFF6E6E, 0x69FF94, 0xFFFFA5, 0xD6ACFF, 0xFF92DF, 0xA4FFFF, 0xFFFFFF), selBg = 0x44475A, selFg = 0xFFFFFF))

    /** Picker order (after "Consolu (matches the app)"). */
    val ALL = listOf(CAMPBELL, ONE_HALF_DARK, ONE_HALF_LIGHT, SOLARIZED_DARK, SOLARIZED_LIGHT, DRACULA)

    fun byId(id: String): Theme? = ALL.firstOrNull { it.id == id }

    /** The colours a terminal uses for theme [id] while the app is [appDark] (unknown id = auto). */
    fun resolve(id: String, appDark: Boolean): TermColors = byId(id)?.colors ?: if (appDark) TermColors.DARK else TermColors.LIGHT

    /** Picker entries: id → i18n name key, "auto" first. */
    val PICKER: List<Pair<String, String>> = listOf(AUTO to "uic.theme.auto") + ALL.map { it.id to it.nameKey }
}
