package com.thomaswcode.decrastination.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Contrast on the app's cards, controls and deadline widget in both themes (D-150). */
class ColoursTest {

    @Test
    fun `the deadline widget keeps urgent and ordinary words readable in either theme`() {
        for (scheme in listOf(Colours.Light, Colours.Dark)) {
            val tile = scheme.surfaceVariant
            assertTrue(contrast(scheme.error, tile) >= 4.5f, "overdue date")
            assertTrue(contrast(scheme.onSurface, tile) >= 4.5f, "title")
            assertTrue(contrast(scheme.onSurfaceVariant, tile) >= 4.5f, "due time")
            assertTrue(contrast(scheme.primary, tile) >= 3f, "timer control")
            assertTrue(contrast(scheme.onErrorContainer, scheme.errorContainer) >= 4.5f, "overdue minutes")
        }
    }

    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = max(a.luminance(), b.luminance()) to min(a.luminance(), b.luminance())
        return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test
    fun `the lilac and the words on it read, by day and by night`() {
        for (scheme in listOf(Colours.Light, Colours.Dark)) {
            assertTrue(contrast(scheme.primary, scheme.surface) >= 4.5f, "primary on surface")
            assertTrue(contrast(scheme.onPrimary, scheme.primary) >= 4.5f, "on primary")
            assertTrue(contrast(scheme.onPrimaryContainer, scheme.primaryContainer) >= 4.5f, "on primary container")
            assertTrue(contrast(scheme.onSurface, scheme.surface) >= 7f, "on surface")
            assertTrue(contrast(scheme.onSurfaceVariant, scheme.surfaceVariant) >= 4.5f, "on surface variant")
        }
    }

    @Test
    fun `by night the cards and chips are light, as the website's, not a dim colour that reads murky`() {
        val dark = Colours.Dark
        for (container in listOf(dark.primaryContainer, dark.secondaryContainer, dark.tertiaryContainer)) {
            assertTrue(container.luminance() >= 0.3f, "$container is too dark")
        }
    }

    @Test
    fun `what's drawn on a lilac card in the lilac or the red reads there, and is the scheme's own by day`() {
        for (scheme in listOf(Colours.Light, Colours.Dark)) {
            assertTrue(Colours.contrast(Colours.accentOn(scheme), scheme.primaryContainer) >= 4.5f, "accent on card")
            assertTrue(Colours.contrast(Colours.errorOn(scheme), scheme.primaryContainer) >= 4.5f, "red on card")
        }
        assertEquals(Colours.Light.primary, Colours.accentOn(Colours.Light))
        assertEquals(Colours.Light.error, Colours.errorOn(Colours.Light))
    }

    @Test
    fun `on a lilac card Material's buttons, labels and marks read by night, and by day the scheme is its own`() {
        for (scheme in listOf(Colours.Light, Colours.Dark)) {
            for (card in listOf(scheme.primaryContainer, scheme.secondaryContainer, scheme.tertiaryContainer)) {
                val on = Colours.onCard(scheme, card)
                assertTrue(Colours.contrast(on.primary, card) >= 4.5f, "an outlined or text button's words on $card")
                assertTrue(Colours.contrast(on.onPrimary, on.primary) >= 4.5f, "a filled button's words on $card")
                assertTrue(Colours.contrast(on.error, card) >= 4.5f, "the red on $card")
                assertTrue(Colours.contrast(on.onSurfaceVariant, card) >= 4.5f, "the quieter words on $card")
                assertTrue(Colours.contrast(on.outline, card) >= 3f, "an outlined button's rim on $card")
            }
        }
        for (card in listOf(Colours.Light.primaryContainer, Colours.Light.secondaryContainer)) assertEquals(Colours.Light, Colours.onCard(Colours.Light, card))
        // On the night's greys the lilac reads already.
        assertEquals(Colours.Dark, Colours.onCard(Colours.Dark, Colours.Dark.surfaceContainer))
    }

    @Test
    fun `the widget's frame is dark by night, and its heading, its words and its card read on it`() {
        for ((scheme, frame) in listOf(Colours.Light to Colours.WidgetFrameDay, Colours.Dark to Colours.WidgetFrameNight)) {
            assertTrue(Colours.contrast(scheme.primary, frame) >= 4.5f, "the day's count on the frame")
            assertTrue(Colours.contrast(scheme.onSurface, frame) >= 7f, "Felix's line on the frame")
        }
        // By night the lilac card stands out from the frame round it, rather than sitting on a paler lilac.
        assertTrue(Colours.WidgetFrameNight.luminance() < 0.05f, "the night frame is dark")
        assertTrue(Colours.contrast(Colours.Dark.primaryContainer, Colours.WidgetFrameNight) >= 3f, "the card on the frame")
    }

    @Test
    fun `by night the surfaces are greys that never lean warm, so none reads as brown`() {
        val dark = Colours.Dark
        for (surface in listOf(dark.surface, dark.surfaceVariant, dark.surfaceContainerLowest, dark.surfaceContainerLow, dark.surfaceContainer, dark.surfaceContainerHigh, dark.surfaceContainerHighest)) {
            val channels = listOf(surface.red, surface.green, surface.blue)
            // A cool lean of a few steps in 255 is allowed (the website's #26262B leans 5 to blue); red over blue never.
            assertTrue(channels.max() - channels.min() <= 6 / 255f, "$surface: more than a lean")
            assertTrue(surface.red <= surface.blue, "$surface leans warm")
        }
    }
}
