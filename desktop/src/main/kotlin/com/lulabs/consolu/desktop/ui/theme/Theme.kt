package com.lulabs.consolu.desktop.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Consolu design tokens (same values as the Android app's cl_* colours, light + night). */
@Immutable
data class Tokens(
    val dark: Boolean,
    val bg: Color, val surface: Color, val surface2: Color, val surface3: Color, val line: Color,
    val text: Color, val muted: Color, val faint: Color,
    val accent: Color, val onAccent: Color, val accentSoft: Color, val accentText: Color,
    val access: Color, val accessSoft: Color, val ok: Color, val okSoft: Color, val err: Color, val errSoft: Color,
    val info: Color, val infoSoft: Color, val scrim: Color, val tileTerm: Color,
)

private val Amber = Color(0xFFF4B544)

val DarkTokens = Tokens(
    dark = true,
    bg = Color(0xFF0D1015), surface = Color(0xFF151A21), surface2 = Color(0xFF1C222B), surface3 = Color(0xFF232A35), line = Color(0xFF262D38),
    text = Color(0xFFE9EDF2), muted = Color(0xFFA3ACB9), faint = Color(0xFF7F8A99),
    accent = Amber, onAccent = Color(0xFF1B1305), accentSoft = Color(0x24F4B544), accentText = Color(0xFFF6C15F),
    access = Color(0xFFFF9A45), accessSoft = Color(0x26FF8A33), ok = Color(0xFF3FD49A), okSoft = Color(0x243FD49A),
    err = Color(0xFFFF7070), errSoft = Color(0x24FF7070), info = Color(0xFF7CB3FF), infoSoft = Color(0x247CB3FF),
    scrim = Color(0x8C05070A), tileTerm = Color(0xFF0A0D11),
)

val LightTokens = Tokens(
    dark = false,
    bg = Color(0xFFF5F4F0), surface = Color(0xFFFFFFFF), surface2 = Color(0xFFEFEDE8), surface3 = Color(0xFFE6E3DC), line = Color(0xFFE2DED6),
    text = Color(0xFF14171C), muted = Color(0xFF555D6A), faint = Color(0xFF646C78),
    accent = Amber, onAccent = Color(0xFF1B1305), accentSoft = Color(0x24D69114), accentText = Color(0xFF8F5600),
    access = Color(0xFFA64A00), accessSoft = Color(0x21F07814), ok = Color(0xFF07704A), okSoft = Color(0x1A08744C),
    err = Color(0xFFB42A2A), errSoft = Color(0x1AC93030), info = Color(0xFF1F5FBF), infoSoft = Color(0x1A1F5FBF),
    scrim = Color(0x52141008), tileTerm = Color(0xFF1B2028),
)

val LocalTokens = staticCompositionLocalOf { DarkTokens }

/** [accentRgb] = the Windows accent colour (0xRRGGBB) when the user picked it, else the Consolu amber. */
fun tokensFor(dark: Boolean, accentRgb: Int?): Tokens {
    val base = if (dark) DarkTokens else LightTokens
    if (accentRgb == null) return base
    val a = Color(0xFF000000 or accentRgb.toLong())
    val on = if (a.luminance() > 0.4f) Color(0xFF111111) else Color.White
    // Accent text must stay readable on the page: lighten on dark, darken on light, by mixing with the text colour.
    val text = if (dark) lerpColor(a, Color.White, if (a.luminance() < 0.3f) 0.45f else 0.1f) else lerpColor(a, Color.Black, if (a.luminance() > 0.3f) 0.45f else 0.05f)
    return base.copy(accent = a, onAccent = on, accentSoft = a.copy(alpha = 0.16f), accentText = text)
}

private fun lerpColor(a: Color, b: Color, t: Float) = Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t, 1f)

@Composable
fun ConsoluTheme(t: Tokens, content: @Composable () -> Unit) {
    val scheme = if (t.dark) darkColorScheme(
        primary = t.accent, onPrimary = t.onAccent, primaryContainer = t.accentSoft, onPrimaryContainer = t.accentText,
        secondary = t.accent, onSecondary = t.onAccent, secondaryContainer = t.surface3, onSecondaryContainer = t.text,
        background = t.bg, onBackground = t.text, surface = t.surface, onSurface = t.text, surfaceVariant = t.surface2,
        onSurfaceVariant = t.muted, outline = t.line, outlineVariant = t.line, error = t.err, onError = Color(0xFF1B0505),
        surfaceContainer = t.surface, surfaceContainerHigh = t.surface2, surfaceContainerHighest = t.surface3,
        surfaceContainerLow = t.surface, surfaceContainerLowest = t.bg, inverseSurface = Color(0xFF232A35), inverseOnSurface = Color(0xFFE9EDF2),
    ) else lightColorScheme(
        primary = t.accent, onPrimary = t.onAccent, primaryContainer = t.accentSoft, onPrimaryContainer = t.accentText,
        secondary = t.accent, onSecondary = t.onAccent, secondaryContainer = t.surface3, onSecondaryContainer = t.text,
        background = t.bg, onBackground = t.text, surface = t.surface, onSurface = t.text, surfaceVariant = t.surface2,
        onSurfaceVariant = t.muted, outline = t.line, outlineVariant = t.line, error = t.err, onError = Color.White,
        surfaceContainer = t.surface, surfaceContainerHigh = t.surface2, surfaceContainerHighest = t.surface3,
        surfaceContainerLow = t.surface, surfaceContainerLowest = t.bg, inverseSurface = Color(0xFF232A35), inverseOnSurface = Color(0xFFE9EDF2),
    )
    val base = Typography()
    val typo = base.copy(
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, fontSize = 26.sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 13.5.sp),
        bodySmall = base.bodySmall.copy(fontSize = 12.sp),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp),
    )
    // right-click menus (key rows, text fields): the theme's colours, not Compose's light default on the dark theme
    val menu = androidx.compose.runtime.remember(t) { androidx.compose.foundation.DefaultContextMenuRepresentation(backgroundColor = t.surface, textColor = t.text, itemHoverColor = t.surface3) }
    CompositionLocalProvider(LocalTokens provides t, androidx.compose.foundation.LocalContextMenuRepresentation provides menu) {
        MaterialTheme(colorScheme = scheme, typography = typo, content = content)
    }
}

/** UI monospace (Cascadia Mono → Consolas → generic monospace, see [UiFonts]). */
val Mono: FontFamily get() = UiFonts.mono
val MonoSmall: TextStyle get() = TextStyle(fontFamily = UiFonts.mono, fontSize = 12.5.sp)

/**
 * 0.1.20: a host's own colour (Host editor → Connection options) for the theme: the line colour of its tab underline,
 * split-pane focus outline and host-list icon. Fluent-like hues, tuned per theme so each one is at least 3:1 against the
 * page, card and tab-strip backgrounds (HostTintTest). null = no colour (the app's accent / the route colour as before).
 */
fun hostTint(c: com.lulabs.consolu.core.model.HostColor?, dark: Boolean): Color? = when (c) {
    null -> null
    com.lulabs.consolu.core.model.HostColor.RED -> if (dark) Color(0xFFFF7B83) else Color(0xFFC4314B)
    com.lulabs.consolu.core.model.HostColor.ORANGE -> if (dark) Color(0xFFFF9A5C) else Color(0xFFB54A0D)
    com.lulabs.consolu.core.model.HostColor.AMBER -> if (dark) Color(0xFFF2C14E) else Color(0xFF8A6100)
    com.lulabs.consolu.core.model.HostColor.GREEN -> if (dark) Color(0xFF62D36B) else Color(0xFF0E7A0D)
    com.lulabs.consolu.core.model.HostColor.TEAL -> if (dark) Color(0xFF3ED2CB) else Color(0xFF00777A)
    com.lulabs.consolu.core.model.HostColor.BLUE -> if (dark) Color(0xFF5FAAFF) else Color(0xFF0F6CBD)
    com.lulabs.consolu.core.model.HostColor.PURPLE -> if (dark) Color(0xFFB9A2FF) else Color(0xFF7546B5)
    com.lulabs.consolu.core.model.HostColor.PINK -> if (dark) Color(0xFFF682CD) else Color(0xFFB0177F)
    com.lulabs.consolu.core.model.HostColor.GRAY -> if (dark) Color(0xFFA3ACB9) else Color(0xFF5E6672)
}

/** The swatches the Host editor offers, in order (gray stays readable for hosts that come with it from a backup). */
val HOST_SWATCHES: List<com.lulabs.consolu.core.model.HostColor> =
    listOf("red", "orange", "amber", "green", "teal", "blue", "purple", "pink").mapNotNull { com.lulabs.consolu.core.model.HostColor.fromKey(it) }
