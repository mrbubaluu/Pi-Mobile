package dev.pimobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarCropTest {
    @Test fun cropCoversTheSquareInBothOrientationsAtExtremePan() {
        for (aspect in listOf(.25f, 1f, 4f)) {
            for (zoom in listOf(1f, 2f, MaxAvatarZoom)) {
                for (pan in listOf(-10f, 10f)) {
                    val crop = AvatarCrop(zoom).transform(aspect, 1f, .5f, .5f, pan, pan)
                    val frame = crop.frame(aspect)
                    assertTrue(frame.left <= .00001f && frame.top <= .00001f)
                    assertTrue(frame.left + frame.width >= .99999f && frame.top + frame.height >= .99999f)
                    assertEquals(aspect, frame.width / frame.height, .00001f)
                }
            }
        }
    }

    @Test fun zoomAndPanKeepTheTouchedSourcePointUnderTheGesture() {
        val aspect = 1.5f
        val before = AvatarCrop(2f)
        val focusX = .35f
        val focusY = .65f
        val dx = .1f
        val dy = -.1f
        val original = before.frame(aspect)
        val transformed = before.transform(aspect, 1.5f, focusX, focusY, dx, dy).frame(aspect)
        assertEquals((focusX - original.left) / original.width,
            (focusX + dx - transformed.left) / transformed.width, .00001f)
        assertEquals((focusY - original.top) / original.height,
            (focusY + dy - transformed.top) / transformed.height, .00001f)
    }
}
