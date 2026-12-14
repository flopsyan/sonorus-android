package org.sonorus.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.sonorus.data.ApiJson
import org.sonorus.data.model.Track
import org.sonorus.data.model.TreeResponse

/** What a queued write names on the server, worked out when it is sent. */
class WriteSyncTest {

    private fun row(id: Int, itemId: Int?) = Track(id = id, itemId = itemId)

    @Test
    fun `a removal finds its row by the song, not by the item id the download carried`() {
        val rows = listOf(row(1, 40), row(2, 41), row(3, 42))

        // Downloaded through an album: no item id at all.
        assertEquals(41, rowToRemove(rows, trackId = 2, itemId = 0))
        // Downloaded through another playlist: that list's row.
        assertEquals(41, rowToRemove(rows, trackId = 2, itemId = 977))
    }

    @Test
    fun `a song that is in the list twice loses the row that was meant`() {
        val rows = listOf(row(2, 41), row(5, 42), row(2, 43))

        assertEquals(43, rowToRemove(rows, trackId = 2, itemId = 43))
        assertEquals(41, rowToRemove(rows, trackId = 2, itemId = 0))
    }

    @Test
    fun `a song that already left the list is nothing to remove`() {
        assertNull(rowToRemove(listOf(row(1, 40)), trackId = 2, itemId = 41))
        // A dynamic playlist has no rows.
        assertNull(rowToRemove(listOf(row(2, null)), trackId = 2, itemId = 0))
    }

    @Test
    fun `a create names the new list and folder by id`() {
        // Two lists called "Neu": the name alone picked whichever had the higher id.
        val playlist = ApiJson.decodeFromString(
            TreeResponse.serializer(),
            """{"ok":true,"playlist":{"id":12,"name":"Neu","folderId":null},"tree":{"folders":[],"loose":[{"id":30,"name":"Neu"},{"id":12,"name":"Neu"}]}}""",
        )
        assertEquals(12, playlist.playlist?.id)
        val folder = ApiJson.decodeFromString(TreeResponse.serializer(), """{"ok":true,"folder":{"id":3,"name":"A"},"tree":{}}""")
        assertEquals(3, folder.folder?.id)
    }
}
