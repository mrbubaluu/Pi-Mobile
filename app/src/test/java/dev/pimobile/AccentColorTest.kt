package dev.pimobile

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.*
import org.junit.Test

class AccentColorTest {
    @Test fun arbitraryRgbRemainsReadableWithoutChangingTheSavedColor() {
        val colors = listOf(0x000000, 0xFFFFFF, 0x0000FF, 0xFF0000, 0x00FF00, 0xFFFF00, 0x777777)
        for (dark in listOf(false, true)) for (value in colors) {
            val raw = RgbAccent(value)
            val scheme = accentScheme(dark, raw)
            val tone = scheme.secondary.luminance()
            for (surface in listOf(scheme.background, scheme.surface, scheme.surfaceVariant, scheme.secondaryContainer, scheme.onSecondary)) {
                val background = surface.luminance()
                assertTrue("${raw.hex} contrast in dark=$dark", (maxOf(tone, background) + .05f) / (minOf(tone, background) + .05f) >= 4.5f)
            }
            assertEquals(raw, RgbAccent.parse(raw.hex))
        }
    }

    @Test fun readableColorsArePreservedExactly() {
        assertEquals(Color(0xFFF090C8), accentScheme(true, RgbAccent(0xF090C8)).secondary)
        assertEquals(Color(0xFF651070), accentScheme(false, RgbAccent(0x651070)).secondary)
        assertEquals("#000102", RgbAccent(0x000102).hex)
        assertNull(RgbAccent.parse("#-00102"))
        assertNull(RgbAccent.parse("#123"))
    }
}
