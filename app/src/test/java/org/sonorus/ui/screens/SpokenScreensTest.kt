package org.sonorus.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonorus.data.model.Track
import org.sonorus.player.PlayerState

/**
 * A tap on the episode or book that is already in the player.
 *
 * The page's place is the one the server had when the page was opened. Starting
 * from it again threw the listener back and stored the old place over the new one.
 */
class SpokenScreensTest {

    private val episodes = listOf(
        Track(id = 1, podcastId = 7, duration = 3600.0),
        Track(id = 2, podcastId = 7, duration = 1800.0, resumeAt = 120.0),
    )

    private fun playing(pos: Int, positionMs: Long, durationMs: Long) = PlayerState(
        queue = episodes,
        order = episodes.indices.toList(),
        pos = pos,
        positionMs = positionMs,
        durationMs = durationMs,
    )

    @Test
    fun `the episode in the player carries on instead of starting at the page's place`() {
        assertTrue(carriesOn(playing(1, 1_200_000, 1_800_000), listOf(2)))
    }

    @Test
    fun `another episode is started`() {
        assertFalse(carriesOn(playing(1, 1_200_000, 1_800_000), listOf(1)))
    }

    @Test
    fun `any part of the book in the player carries the book on`() {
        assertTrue(carriesOn(playing(0, 60_000, 3_600_000), listOf(1, 2)))
    }

    @Test
    fun `an episode played to its end starts again`() {
        assertFalse(carriesOn(playing(1, 1_800_000, 1_800_000), listOf(2)))
    }

    @Test
    fun `a restored queue that has no length yet carries on`() {
        assertTrue(carriesOn(playing(1, 1_200_000, 0), listOf(2)))
    }

    @Test
    fun `an empty player starts what was tapped`() {
        assertFalse(carriesOn(PlayerState(), listOf(2)))
    }
}
