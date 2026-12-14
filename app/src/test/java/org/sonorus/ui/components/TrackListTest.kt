package org.sonorus.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test
import org.sonorus.data.model.Track

class TrackListTest {

    @Test
    fun `a song held twice under one entry id still gets two keys`() {
        val song = Track(id = 7, title = "A", itemId = 42)
        val keys = rowKeys(listOf(song, Track(id = 8, title = "B"), song))
        assertEquals(3, keys.toSet().size)
        assertEquals(42, keys[0])
    }

    @Test
    fun `rows without an entry id are told apart by place`() {
        val song = Track(id = 7, title = "A")
        assertEquals(2, rowKeys(listOf(song, song)).toSet().size)
    }
}
