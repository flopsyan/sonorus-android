package org.sonorus.player

import org.junit.Assert.assertEquals
import org.junit.Test
import org.sonorus.data.model.Track

/** Which row of the playable list a tapped row of the page becomes. */
class QueueStartTest {

    private fun track(id: Int, missing: Boolean = false) = Track(id = id, title = "Song $id", missing = missing)

    @Test
    fun theSecondCopyOfASongStartsAtTheSecondCopy() {
        val tracks = listOf(track(1), track(2), track(1), track(3))
        assertEquals(2, startIn(tracks, 2))
    }

    @Test
    fun missingRowsBeforeTheTapAreLeftOut() {
        val tracks = listOf(track(1), track(2, missing = true), track(3), track(4))
        assertEquals(2, startIn(tracks, 3))
    }

    @Test
    fun aMissingOrOutOfRangeRowStartsAtTheTop() {
        val tracks = listOf(track(1), track(2, missing = true), track(3))
        assertEquals(0, startIn(tracks, 1))
        assertEquals(0, startIn(tracks, 7))
    }
}
