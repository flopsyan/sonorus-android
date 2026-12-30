package org.sonorus.player

import org.junit.Assert.assertEquals
import org.junit.Test
import org.sonorus.data.model.CueCanvas

/** Where the frame of a disc lies over the film. The numbers are what the web player gives too. */
class CuePicturesTest {

    private val bluRay = CueCanvas(1920f, 1080f)
    private val dvd = CueCanvas(720f, 576f)

    private fun assertPlaced(left: Float, top: Float, width: Float, height: Float, at: Placed) {
        assertEquals("left", left, at.left, 0.6f)
        assertEquals("top", top, at.top, 0.6f)
        assertEquals("width", width, at.width, 0.6f)
        assertEquals("height", height, at.height, 0.6f)
    }

    @Test
    fun `a film of the disc's own shape is covered exactly`() {
        assertPlaced(0f, 0f, 1600f, 900f, placeCanvas(1600f, 900f, 16f / 9f, bluRay))
        assertPlaced("on a longer phone, between its two sides", 240f, 0f, 1920f, 1080f, placeCanvas(2400f, 1080f, 16f / 9f, bluRay))
    }

    @Test
    fun `a film cut to its picture gets the bars of the disc back`() {
        // 2.4:1 on a 16:9 screen: 1600 x 667 of film, 117 of bar above and below.
        assertPlaced(0f, 0f, 1600f, 900f, placeCanvas(1600f, 900f, 2.4f, bluRay))
    }

    @Test
    fun `where the frame is higher than the screen its bottom edge counts`() {
        // 2.4:1 on a 20:9 phone fills the width; the 16:9 frame is 1350 high.
        assertPlaced(0f, -270f, 2400f, 1350f, placeCanvas(2400f, 1080f, 2.4f, bluRay))
    }

    @Test
    fun `a DVD takes its shape from the film`() {
        assertPlaced(240f, 0f, 1920f, 1080f, placeCanvas(2400f, 1080f, 16f / 9f, dvd))
        assertPlaced(480f, 0f, 1440f, 1080f, placeCanvas(2400f, 1080f, 4f / 3f, dvd))
        assertPlaced("cut to 2.35:1 it was still a 16:9 disc", 0f, -270f, 2400f, 1350f, placeCanvas(2400f, 1080f, 2.35f, dvd))
    }

    private fun assertPlaced(why: String, left: Float, top: Float, width: Float, height: Float, at: Placed) {
        assertEquals("$why: left", left, at.left, 0.6f)
        assertEquals("$why: top", top, at.top, 0.6f)
        assertEquals("$why: width", width, at.width, 0.6f)
        assertEquals("$why: height", height, at.height, 0.6f)
    }
}
