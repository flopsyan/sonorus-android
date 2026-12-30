package org.sonorus.player

import android.content.Context
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.MediaSource
import org.sonorus.data.model.Track
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/**
 * Sets loudness and speed where the first sample of a song is written.
 *
 * The player reports a new song only once it is heard, and a volume set then reaches the speaker
 * a moment into the song, over Bluetooth a good part of a second. A loud song after a quiet one
 * would start with a bump.
 *
 * Every media item has to carry its [Track] as its tag.
 */
@UnstableApi
class SongRenderers(
    context: Context,
    private val asAlbum: (track: Track, previous: Track?, next: Track?) -> Boolean,
    private val gainOf: (track: Track, asAlbum: Boolean) -> Float,
    private val speedOf: (Track) -> Float,
) : DefaultRenderersFactory(context) {

    private val gain = GainAudioProcessor()

    /** What is being written, and whether it plays as part of its album. Decided once per song. */
    @Volatile
    private var song: Pair<Track, Boolean>? = null

    /** The setting changed: heard within the running song, as soon as what is already written has played. */
    fun relevel() {
        song?.let { (track, asAlbum) -> gain.wanted = gainOf(track, asAlbum) }
    }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(gain)).build()

    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>,
    ) {
        out.add(SongRenderer(context, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, audioSink))
    }

    private inner class SongRenderer(
        context: Context,
        selector: MediaCodecSelector,
        fallback: Boolean,
        handler: Handler,
        listener: AudioRendererEventListener,
        sink: AudioSink,
    ) : MediaCodecAudioRenderer(context, codecAdapterFactory, selector, fallback, handler, listener, sink) {

        /** The songs handed over but not written yet, by the offset their samples carry. */
        private val coming = HashMap<Long, Any>()
        private val period = Timeline.Period()
        private val window = Timeline.Window()

        override fun onStreamChanged(
            formats: Array<out Format>,
            startPositionUs: Long,
            offsetUs: Long,
            mediaPeriodId: MediaSource.MediaPeriodId,
        ) {
            coming[offsetUs] = mediaPeriodId.periodUid
            super.onStreamChanged(formats, startPositionUs, offsetUs, mediaPeriodId)
        }

        /** Called between the last sample of one song and the first of the next. */
        override fun onOutputStreamOffsetUsChanged(outputStreamOffsetUs: Long) {
            super.onOutputStreamOffsetUsChanged(outputStreamOffsetUs)
            val at = coming.remove(outputStreamOffsetUs)?.let(timeline::getIndexOfPeriod) ?: return
            if (at == C.INDEX_UNSET) return
            val index = timeline.getPeriod(at, period).windowIndex
            val track = trackAt(index) ?: return
            val asAlbum = asAlbum(track, trackAt(index - 1), trackAt(index + 1))
            song = track to asAlbum
            gain.startAt(gainOf(track, asAlbum))
            val speed = speedOf(track)
            if (playbackParameters.speed != speed) playbackParameters = PlaybackParameters(speed)
        }

        private fun trackAt(index: Int): Track? =
            if (index !in 0 until timeline.windowCount) null
            else timeline.getWindow(index, window).mediaItem.localConfiguration?.tag as? Track

        override fun onDisabled() {
            coming.clear()
            super.onDisabled()
        }
    }
}

/** Multiplies every sample. The sink hands its processors 16 bit whatever the file holds. */
@UnstableApi
internal class GainAudioProcessor : BaseAudioProcessor() {

    /** Reached over the next buffer, so a change in the middle of a song does not click. */
    @Volatile
    var wanted = 1f

    private var applied = 1f

    /** From the very next sample on. Only on the thread that queues them. */
    fun startAt(gain: Float) {
        wanted = gain
        applied = gain
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val out = replaceOutputBuffer(inputBuffer.remaining())
        val target = wanted
        if (applied == 1f && target == 1f) {
            out.put(inputBuffer)
        } else {
            val step = (target - applied) * inputAudioFormat.bytesPerFrame / inputBuffer.remaining().coerceAtLeast(1)
            while (inputBuffer.hasRemaining()) {
                applied += step
                repeat(inputAudioFormat.channelCount) {
                    val sample = (inputBuffer.short * applied).roundToInt()
                    out.putShort(sample.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                }
            }
            applied = target
        }
        out.flip()
    }
}
