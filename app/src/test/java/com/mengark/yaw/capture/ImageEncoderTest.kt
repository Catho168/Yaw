package com.mengark.yaw.capture

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageEncoderTest {

    @Test
    fun longEdgeIsScaledTo768KeepingAspect() {
        assertEquals(768 to 576, ImageEncoder.scaledSize(2000, 1500))
        assertEquals(576 to 768, ImageEncoder.scaledSize(1500, 2000))
    }

    @Test
    fun alreadySmallImagesAreNotUpscaled() {
        assertEquals(700 to 525, ImageEncoder.scaledSize(700, 525))
        assertEquals(768 to 768, ImageEncoder.scaledSize(768, 768))
    }

    @Test
    fun extremeAspectNeverCollapsesToZero() {
        val (w, h) = ImageEncoder.scaledSize(4000, 2)
        assertEquals(768, w)
        assertEquals(1, h)
    }

    @Test
    fun degenerateSizeIsReturnedUnchanged() {
        assertEquals(0 to 0, ImageEncoder.scaledSize(0, 0))
    }

    @Test
    fun portraitAndLandscapeAgreeOnLongEdge() {
        listOf(2000 to 1500, 1500 to 2000, 4000 to 3000).forEach { (w, h) ->
            val (sw, sh) = ImageEncoder.scaledSize(w, h)
            assertEquals(768, maxOf(sw, sh))
        }
    }
}
