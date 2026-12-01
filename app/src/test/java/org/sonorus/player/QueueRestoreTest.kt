package org.sonorus.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonorus.data.Shuffle
import org.sonorus.data.model.Track
import kotlin.random.Random

/**
 * A queue put back after the app was gone.
 *
 * Florian, 2026-12-01: in a star list of thousands, shuffled, three songs of one
 * album came in a row, then normal, then again twenty songs later. The play
 * history showed the list walked in its own order - newest rating first - from
 * the position the shuffled run had reached: the restore had thrown the dealt
 * order away while the shuffle switch stayed on.
 */
class QueueRestoreTest {

    /**
     * A star list as the server orders it, newest rating first: songs rated in
     * one sitting sit together, so every fifth stretch is three of one album.
     */
    private val list: List<Track> = buildList {
        var id = 100
        repeat(12) { block ->
            repeat(3) { add(Track(id = id++, title = "Album $block, $it", artist = "Band $block")) }
            repeat(2) { add(Track(id = id++, title = "Single $block, $it", artist = "Solo $block-$it")) }
        }
    }

    private val ids = list.map { it.id }

    private fun dealt(seed: Int) =
        Shuffle.spread(list.indices.toList(), random = Random(seed)) { list[it].artist }

    @Test
    fun `a song taken out of the queue does not cost the shuffle`() {
        for (seed in 1..20) {
            val order = dealt(seed).toMutableList().apply { removeAt(15) }
            val saved = SavedQueue(ids = ids, order = order, pos = 10)

            val restored = saved.orderFor(list, shuffle = true)

            assertEquals("seed $seed", order, restored.order)
            assertEquals("seed $seed", 10, restored.pos)
            assertTrue(restored.resumes)
        }
    }

    @Test
    fun `songs that did not come back leave the rest of the deal alone`() {
        for (seed in 1..20) {
            val order = dealt(seed)
            val current = list[order[20]]
            // Gone from the library, or not downloaded when the app started offline.
            val gone = setOf(order[3], order[25], order[40]).map { list[it].id }.toSet()
            val back = list.filter { it.id !in gone }

            val restored = SavedQueue(ids = ids, order = order, pos = 20).orderFor(back, shuffle = true)

            assertEquals("seed $seed", order.map { list[it] }.filter { it.id !in gone }, restored.order.map { back[it] })
            assertEquals("seed $seed", current, back[restored.order[restored.pos]])
            assertTrue(restored.resumes)
        }
    }

    @Test
    fun `a running song that is gone hands over to the one after it`() {
        val order = dealt(1)
        val back = list.filter { it.id != list[order[20]].id }

        val restored = SavedQueue(ids = ids, order = order, pos = 20).orderFor(back, shuffle = true)

        assertEquals(list[order[21]], back[restored.order[restored.pos]])
        assertFalse(restored.resumes)
    }

    @Test
    fun `an unshuffled queue keeps its song when one before it is gone`() {
        val back = list.filter { it.id != list[3].id }

        val restored = SavedQueue(ids = ids, order = list.indices.toList(), pos = 10).orderFor(back, shuffle = false)

        assertEquals(back.indices.toList(), restored.order)
        assertEquals(list[10], back[restored.order[restored.pos]])
    }

    @Test
    fun `an order that does not fit the queue is dealt again while shuffled`() {
        val broken = SavedQueue(ids = ids, order = listOf(0, 1, 999), pos = 1)

        val shuffled = broken.orderFor(list, shuffle = true)
        assertEquals(list.indices.toList(), shuffled.order.sorted())
        assertNotEquals(list.indices.toList(), shuffled.order)
        assertEquals(0, shuffled.pos)

        val plain = broken.orderFor(list, shuffle = false)
        assertEquals(list.indices.toList(), plain.order)
        assertEquals(0, plain.pos)
    }
}
