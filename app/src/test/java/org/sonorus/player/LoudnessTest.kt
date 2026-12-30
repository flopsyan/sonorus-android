package org.sonorus.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonorus.data.LoudnessLevel
import org.sonorus.data.model.Track

/** How much louder or quieter a song is played, and whose numbers decide it. */
class LoudnessTest {

    private fun song(
        loudness: Double? = null,
        peak: Double? = null,
        album: Int? = null,
        albumLoudness: Double? = null,
        albumPeak: Double? = null,
    ) = Track(
        id = 1, albumId = album, loudness = loudness, peak = peak,
        albumLoudness = albumLoudness, albumPeak = albumPeak,
    )

    private fun db(track: Track, target: Double?, asAlbum: Boolean = false) = gainDb(track, asAlbum, target)

    @Test
    fun `a loud song is turned down to the target`() {
        val loud = song(loudness = -8.0, peak = 0.4)
        assertEquals(-11.0, db(loud, LoudnessLevel.QUIET.target), 1e-9)
        assertEquals(-6.0, db(loud, LoudnessLevel.NORMAL.target), 1e-9)
        assertEquals(-3.0, db(loud, LoudnessLevel.LOUD.target), 1e-9)
    }

    @Test
    fun `a quiet song is lifted only as far as its peak allows`() {
        assertEquals("room enough", 6.0, db(song(-20.0, peak = -12.0), -14.0), 1e-9)
        assertEquals("up to one decibel under full scale", 3.0, db(song(-20.0, peak = -4.0), -14.0), 1e-9)
        assertEquals("no room at all", 0.0, db(song(-20.0, peak = -0.2), -14.0), 1e-9)
        assertEquals("a peak nobody knows", 0.0, db(song(-20.0), -14.0), 1e-9)
    }

    @Test
    fun `nothing changes without a measurement or with the setting off`() {
        assertEquals(0.0, db(song(), -14.0), 0.0)
        assertEquals(0.0, db(song(-8.0, 0.0), null), 0.0)
        assertEquals("an album is not measured by its song", 0.0, db(song(-8.0, 0.0, album = 3), -14.0, asAlbum = true), 0.0)
    }

    @Test
    fun `within its album a song gets the album's gain`() {
        val interlude = song(-24.0, peak = -10.0, album = 3, albumLoudness = -9.0, albumPeak = 0.1)
        assertEquals(-5.0, db(interlude, -14.0, asAlbum = true), 1e-9)
        assertEquals(9.0, db(interlude, -14.0), 1e-9)
    }

    @Test
    fun `an album counts as one only while it plays in order`() {
        val track = song(album = 3)
        val same = Track(id = 2, albumId = 3)
        val other = Track(id = 4, albumId = 5)
        assertTrue(inAlbumOrder(track, previous = same, next = other, shuffle = false))
        assertTrue(inAlbumOrder(track, previous = null, next = same, shuffle = false))
        assertFalse("shuffled", inAlbumOrder(track, same, same, shuffle = true))
        assertFalse("between other records", inAlbumOrder(track, other, null, shuffle = false))
        assertFalse("two singles share no album", inAlbumOrder(song(), Track(id = 6), Track(id = 7), shuffle = false))
    }

    @Test
    fun `decibels become a factor`() {
        assertEquals(1f, factorOf(0.0), 0f)
        assertEquals(0.5012f, factorOf(-6.0), 1e-4f)
        assertEquals(1.4125f, factorOf(3.0), 1e-4f)
    }
}
