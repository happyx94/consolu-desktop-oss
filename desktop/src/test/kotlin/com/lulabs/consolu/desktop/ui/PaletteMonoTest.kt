package com.lulabs.consolu.desktop.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Audit S3: addresses and commands in the palette use the UI mono face; titles, tabs and actions don't. */
class PaletteMonoTest {
    @Test fun monoOnlyForHostAndSnippetSubtitles() {
        assertEquals(setOf(PaletteSection.HOSTS, PaletteSection.SNIPPETS), PaletteSection.values().filter { paletteMonoSubtitle(it) }.toSet())
    }
}
