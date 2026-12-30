package org.sonorus.player

import org.sonorus.data.model.CueCanvas
import kotlin.math.max

/** A rectangle on the screen, in pixels. */
data class Placed(val left: Float, val top: Float, val width: Float, val height: Float)

/** A DVD, whose frame says nothing about the shape of the film on it. */
private const val DVD_HEIGHT = 576f

/**
 * Where the frame of the disc lies over a film of [aspect] fitted into [boxW] x [boxH].
 *
 * It covers the film and sits in the middle of it: a film cut to its picture had bars above and
 * below on the disc, and the lines were drawn onto them. The web player places it the same way
 * (`placeCanvas`).
 */
fun placeCanvas(boxW: Float, boxH: Float, aspect: Float, canvas: CueCanvas): Placed {
    val wide = boxW / boxH > aspect
    val filmW = if (wide) boxH * aspect else boxW
    val filmH = if (wide) boxH else boxW / aspect
    val disc = when {
        canvas.h > DVD_HEIGHT -> canvas.w / canvas.h
        aspect > 1.5f -> 16f / 9f
        else -> 4f / 3f
    }
    val width = max(filmW, filmH * disc)
    val height = width / disc
    // Higher than a screen shaped like the film: the top may go, not the line.
    val top = if (height > boxH) boxH - height else (boxH - height) / 2
    return Placed((boxW - width) / 2, top, width, height)
}
