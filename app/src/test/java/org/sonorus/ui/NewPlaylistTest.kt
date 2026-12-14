package org.sonorus.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.sonorus.data.model.Playlist
import org.sonorus.data.model.PlaylistFolder
import org.sonorus.data.model.PlaylistTree

class NewPlaylistTest {

    @Test
    fun `a new list with an existing name is the newest one, not the first`() {
        val tree = PlaylistTree(
            folders = listOf(PlaylistFolder(1, "Ordner", listOf(Playlist(3, "Mix")))),
            loose = listOf(Playlist(9, "Mix"), Playlist(5, "Anderes")),
        )
        assertEquals(9, newestNamed(tree, "Mix"))
    }

    @Test
    fun `no list of that name is null`() {
        assertEquals(null, newestNamed(PlaylistTree(), "Mix"))
    }
}
