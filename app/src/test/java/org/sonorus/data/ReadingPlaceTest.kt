package org.sonorus.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonorus.data.model.Ebook
import org.sonorus.data.model.EbookProgress
import org.sonorus.data.sync.PendingWrite

/** The reading place the phone keeps while the server has not heard it yet. */
class ReadingPlaceTest {

    private val book = Ebook(id = 4, documents = 10, progress = EbookProgress(doc = 1, ratio = 0.5, started = true, read = 0.15))

    @Test
    fun `a place moved offline carries its share the way the server works it out`() {
        val moved = book.progress.movedTo(book.documents, doc = 6, ratio = 0.5, finished = false)

        // "Gelesen: 15 %" stayed after reading on to the seventh document.
        assertEquals(0.65, moved.read, 1e-9)
        assertTrue(moved.started)
        assertEquals(1.0, moved.movedTo(10, 6, 0.5, finished = true).read, 1e-9)
    }

    @Test
    fun `a queued place wins over the older one the server answers with`() {
        val queued = listOf(PendingWrite(kind = "ebookProgress", ebookId = 4, doc = 6, ratio = 0.25))

        val shown = withQueuedPlace(book, queued)

        assertEquals(6, shown.progress.doc)
        assertEquals(0.25, shown.progress.ratio, 1e-9)
        assertEquals(book, withQueuedPlace(book, listOf(PendingWrite(kind = "ebookProgress", ebookId = 5, doc = 9))))
    }
}
