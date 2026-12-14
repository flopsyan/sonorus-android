package org.sonorus.ui.screens

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the video player asks for a stream again instead of ending or converting. */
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
}
