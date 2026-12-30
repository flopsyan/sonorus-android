package org.sonorus.player

import org.sonorus.data.model.Track
import kotlin.math.pow

/** Room left under full scale when a song is lifted. */
private const val CEILING = -1.0

/**
 * Whether the album's one gain counts: played in order, a record keeps the loud and quiet its
 * makers gave it. The web player decides it the same way (`loudness.js`).
 */
fun inAlbumOrder(track: Track, previous: Track?, next: Track?, shuffle: Boolean): Boolean =
    !shuffle && track.albumId != null && (previous?.albumId == track.albumId || next?.albumId == track.albumId)

/**
 * Decibels that bring [track] to [target] LUFS. Lifted only as far as its peak allows, so nothing
 * ever clips and no limiter is needed. Zero for a song nobody has measured.
 */
fun gainDb(track: Track, asAlbum: Boolean, target: Double?): Double {
    val loudness = (if (asAlbum) track.albumLoudness else track.loudness) ?: return 0.0
    val peak = (if (asAlbum) track.albumPeak else track.peak) ?: 0.0
    val gain = (target ?: return 0.0) - loudness
    return if (gain > 0) minOf(gain, maxOf(0.0, CEILING - peak)) else gain
}

/** Decibels as what a sample is multiplied by. */
fun factorOf(db: Double): Float = 10.0.pow(db / 20).toFloat()
