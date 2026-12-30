package org.sonorus.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonorus.data.model.Cue
import org.sonorus.data.model.CueCanvas
import org.sonorus.data.model.CuesResponse
import org.sonorus.data.model.PlayerInfoResponse
import org.sonorus.data.model.TrackResponse
import org.sonorus.data.model.VideoSpan

/** What the server measured and read out, as it writes it - and an older one that knows nothing of it. */
class VideoWireTest {

    @Test
    fun `intro, credits and picture tracks decode`() {
        val video = ApiJson.decodeFromString<PlayerInfoResponse>(
            """{ "ok": true, "video": { "id": 1, "kind": "show", "duration": 2887.0,
                 "intro": { "start": 75.54, "end": 95.36 }, "credits": 2869.57,
                 "subtitles": [ { "key": "s2", "lang": "eng", "supported": true, "external": false, "picture": true } ] } }"""
        ).video
        assertEquals(VideoSpan(75.54, 95.36), video.intro)
        assertEquals(2869.57, video.credits!!, 0.0)
        assertTrue(video.subtitles.single().picture)
    }

    @Test
    fun `nothing found and an old server read the same`() {
        val found = ApiJson.decodeFromString<PlayerInfoResponse>("""{ "video": { "id": 1, "intro": null, "credits": null } }""")
        val old = ApiJson.decodeFromString<PlayerInfoResponse>("""{ "video": { "id": 1 } }""")
        assertEquals(old, found)
        assertNull(old.video.intro)
    }

    @Test
    fun `picture cues bring their place, text cues their words`() {
        val pictures = ApiJson.decodeFromString<CuesResponse>(
            """{ "ok": true, "canvas": { "w": 1920, "h": 1080 }, "cues": [ { "s": 1.5, "e": 3.25, "x": 700, "y": 950, "w": 520, "h": 60, "i": 4 } ] }"""
        )
        assertEquals(CueCanvas(1920f, 1080f), pictures.canvas)
        assertEquals(Cue(s = 1.5, e = 3.25, i = 4, x = 700f, y = 950f, w = 520f, h = 60f), pictures.cues.single())

        val text = ApiJson.decodeFromString<CuesResponse>("""{ "ok": true, "cues": [ { "s": 1, "e": 2, "t": "Hallo" } ] }""")
        assertNull(text.canvas)
        assertEquals("Hallo", text.cues.single().t)
    }

    @Test
    fun `a song carries its loudness, or null until it is measured`() {
        fun track(rest: String) = ApiJson.decodeFromString<TrackResponse>("""{ "track": { "id": 1$rest } }""").track
        val measured = track(""", "loudness": -9, "peak": 0.4, "albumLoudness": -10.7, "albumPeak": 0.6""")
        assertEquals(listOf(-9.0, 0.4, -10.7, 0.6), listOf(measured.loudness, measured.peak, measured.albumLoudness, measured.albumPeak))
        assertNull(track(""", "loudness": null, "peak": null""").loudness)
        assertNull(track("").loudness)
    }
}
