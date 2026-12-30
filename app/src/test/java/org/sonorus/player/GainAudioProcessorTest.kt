package org.sonorus.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What happens to the samples between the decoder and the speaker. */
class GainAudioProcessorTest {

    private val gain = GainAudioProcessor().apply {
        configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
        flush(AudioProcessor.StreamMetadata.DEFAULT)
    }

    private fun play(vararg samples: Int): IntArray {
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { input.putShort(it.toShort()) }
        input.flip()
        gain.queueInput(input)
        assertEquals("everything is taken", 0, input.remaining())
        val out = gain.output
        return IntArray(out.remaining() / 2) { out.short.toInt() }
    }

    @Test
    fun `at unity not a bit changes`() {
        assertArrayEquals(intArrayOf(1, -1, 32767, -32768), play(1, -1, 32767, -32768))
    }

    @Test
    fun `a new song has its gain from the first sample on`() {
        gain.startAt(0.5f)
        assertArrayEquals(intArrayOf(500, -500, 1000, -1000), play(1000, -1000, 2000, -2000))
        gain.startAt(2f)
        assertArrayEquals(intArrayOf(2000, -2000), play(1000, -1000))
    }

    @Test
    fun `a change within a song is reached over one buffer, both channels alike`() {
        gain.startAt(1f)
        gain.wanted = 0.5f
        assertArrayEquals(intArrayOf(875, 875, 750, 750, 625, 625, 500, 500), play(*IntArray(8) { 1000 }))
        assertArrayEquals(intArrayOf(500, 500), play(1000, 1000))
    }

    @Test
    fun `a sample never wraps around`() {
        gain.startAt(3f)
        assertArrayEquals(intArrayOf(32767, -32768), play(20_000, -20_000))
    }

    @Test
    fun `an empty buffer is no trouble`() {
        gain.startAt(0.5f)
        assertTrue(play().isEmpty())
    }
}
