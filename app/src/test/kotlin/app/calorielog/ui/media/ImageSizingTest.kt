package app.calorielog.ui.media

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageSizingTest {
    @Test
    fun shrinksTheLongEdgeTo1536() {
        assertEquals(1536 to 1152, ImageSizing.target(4000, 3000))
        assertEquals(1152 to 1536, ImageSizing.target(3000, 4000))
        assertEquals(1536 to 1536, ImageSizing.target(5000, 5000))
    }

    @Test
    fun neverEnlarges() {
        assertEquals(800 to 600, ImageSizing.target(800, 600))
        assertEquals(1536 to 100, ImageSizing.target(1536, 100))
    }

    @Test
    fun keepsAtLeastOnePixel() {
        assertEquals(1536 to 1, ImageSizing.target(20000, 3))
    }

    @Test
    fun sampleSizeIsThePowerOfTwoThatStaysAboveTheTarget() {
        assertEquals(2, ImageSizing.sampleSize(4000, 3000))
        assertEquals(1, ImageSizing.sampleSize(2000, 1500))
        assertEquals(4, ImageSizing.sampleSize(8000, 6000))
        assertEquals(1, ImageSizing.sampleSize(800, 600))
    }
}
