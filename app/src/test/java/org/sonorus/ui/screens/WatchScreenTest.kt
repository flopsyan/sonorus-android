package org.sonorus.ui.screens

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonorus.data.model.VideoSpan

/** When the video player asks for a stream again, and when it offers to skip and to go on. */
class WatchScreenTest {

    @Test
    fun `a stream cut off long before the end is picked up again`() {
        assertTrue(endedEarly("remux", 1_200.0, 3_600.0))
        assertTrue(endedEarly("encode", 0.0, 3_600.0))
    }

    @Test
    fun `a stream that reached the end ends`() {
        assertFalse(endedEarly("remux", 3_598.0, 3_600.0))
    }

    @Test
    fun `a file ends where it ends`() {
        assertFalse(endedEarly("direct", 1_200.0, 3_600.0))
        assertFalse(endedEarly("local", 1_200.0, 3_600.0))
    }

    @Test
    fun `an unknown length never counts as early`() {
        assertFalse(endedEarly("remux", 10.0, 0.0))
    }

    @Test
    fun `a lost connection is a drop, a refused format is not`() {
        assertTrue(droppedConnection(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertTrue(droppedConnection(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        assertFalse(droppedConnection(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
        assertFalse(droppedConnection(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
    }

    @Test
    fun `the intro can be skipped while it runs, not in its last second`() {
        val intro = VideoSpan(start = 75.5, end = 95.4)
        assertFalse(introRuns(intro, 75.4))
        assertTrue(introRuns(intro, 75.5))
        assertTrue(introRuns(intro, 94.3))
        assertFalse(introRuns(intro, 94.5))
        assertFalse("where it jumps to", introRuns(intro, 95.4))
        assertTrue("an intro the episode opens with", introRuns(VideoSpan(0.0, 90.0), 0.0))
        assertFalse(introRuns(null, 80.0))
    }

    @Test
    fun `the next episode is offered with the credits, or shortly before the end`() {
        assertEquals(63.0, nextLead(3_697.0, 3_634.0), 1e-9)
        assertEquals("nothing found", 30.0, nextLead(3_697.0, null), 1e-9)
        assertEquals("credits past the end", 30.0, nextLead(3_697.0, 3_700.0), 1e-9)

        val lead = nextLead(3_697.0, 3_634.0)
        assertFalse(offersNext(3_633.9, 3_697.0, lead))
        assertTrue(offersNext(3_634.0, 3_697.0, lead))
        assertTrue(offersNext(3_696.0, 3_697.0, lead))
        assertFalse("the end itself is the player's", offersNext(3_696.8, 3_697.0, lead))
        assertFalse("too short to follow anything", offersNext(100.0, 110.0, 30.0))
    }
}
