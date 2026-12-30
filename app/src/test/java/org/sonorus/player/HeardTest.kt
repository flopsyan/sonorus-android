package org.sonorus.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.sonorus.data.model.Track

/** Where the queue goes on once an episode or a whole book is marked as heard. */
class HeardTest {

    private fun episode(id: Int) = Track(id = id, podcastId = 1)
    private fun part(id: Int, book: Int) = Track(id = id, audiobookId = book)

    private fun at(pos: Int, vararg tracks: Track) =
        PlayerState(queue = tracks.toList(), order = tracks.indices.toList(), pos = pos)

    @Test
    fun `an episode is followed by the next one`() {
        assertEquals(1, at(0, episode(1), episode(2), episode(3)).afterWork())
        assertNull("the last one stops", at(2, episode(1), episode(2), episode(3)).afterWork())
    }

    @Test
    fun `a book is left as a whole`() {
        val queue = arrayOf(part(1, 7), part(2, 7), part(3, 7), part(9, 8), Track(id = 20))
        assertEquals(3, at(0, *queue).afterWork())
        assertEquals(4, at(3, *queue).afterWork())
        assertNull(at(1, part(1, 7), part(2, 7), part(3, 7)).afterWork())
    }

    @Test
    fun `the play order decides, not the order of the queue`() {
        val state = PlayerState(queue = listOf(part(1, 7), Track(id = 20), part(2, 7)), order = listOf(0, 2, 1), pos = 0)
        assertEquals(2, state.afterWork())
    }
}
