package org.sonorus.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioRetryTest {

    private val retry = AudioRetry()

    @Test
    fun `a refused output is tried three times, then it stops`() {
        assertEquals(500L, retry.failed(0))
        assertEquals(1_000L, retry.failed(700))
        assertEquals(2_000L, retry.failed(1_900))
        assertNull(retry.failed(4_100))
    }

    @Test
    fun `a hanging player gets one more try`() {
        assertEquals(500L, retry.failed(0))
        assertNull(retry.failed(500 + AudioRetry.STUCK_AFTER_MS))
    }

    @Test
    fun `pressing play after giving up starts over`() {
        retry.failed(0)
        assertNull(retry.failed(8_500))
        assertEquals(500L, retry.failed(9_000))
    }

    @Test
    fun `a failure long after the last one is a new one`() {
        retry.failed(0)
        retry.failed(700)
        assertEquals(500L, retry.failed(60_000))
    }
}
