package org.sonorus.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonorus.data.download.LocalBook

/** A downloaded chapter loses its own scripts the way the server's `readerDocument()` strips them. */
class ReaderDocumentTest {

    private fun open(html: String) = LocalBook.inject(html, "").toString(Charsets.UTF_8)

    @Test
    fun `the book's scripts are gone and the reader's is written in`() {
        val out = open(
            "<html><head><script>steal()</script></head>" +
                "<body><p>Text</p><SCRIPT type=\"text/javascript\">\nsteal()\n</SCRIPT></body></html>"
        )
        assertFalse(out.contains("steal"))
        assertTrue(out.contains("<script defer src=\"/static/reader/reader.js\"></script>"))
        assertTrue(out.contains("<p>Text</p>"))
    }

    @Test
    fun `event handlers and javascript links are taken out`() {
        assertEquals(
            "<img src=\"a.png\"><a href=\"#\">x</a><p>y</p>",
            LocalBook.scrub("<img src=\"a.png\" onerror=\"steal()\"><a href=\"javascript:steal()\">x</a><p onclick='steal()'>y</p>"),
        )
    }

    @Test
    fun `a self-closed script tag is taken out`() {
        assertEquals("<head></head>", LocalBook.scrub("<head><script src=\"x.js\"/></head>"))
    }

    @Test
    fun `an unquoted handler is taken out too`() {
        assertEquals("<body>", LocalBook.scrub("<body onload=steal()>"))
    }

    @Test
    fun `ordinary text that mentions on is kept`() {
        val text = "<p>Carry on=forever, said the sign.</p>"
        assertEquals(text, LocalBook.scrub(text))
    }
}
