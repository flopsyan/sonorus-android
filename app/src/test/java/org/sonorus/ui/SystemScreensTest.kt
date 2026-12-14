package org.sonorus.ui

import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.sonorus.data.ApiJson
import org.sonorus.data.model.StatsItemResponse
import org.sonorus.ui.screens.importSummary
import org.sonorus.ui.screens.withScheme

class SystemScreensTest {

    // The body of `POST /api/import/csv` as the server writes it (src/models/import.js), shortened.
    private fun imported(matched: Int, missing: Int, issues: Int) = ApiJson.parseToJsonElement(
        """{"ok":true,"playlists":[{"id":7,"name":"Sommer","matched":$matched,"missing":$missing}],
            "total":${matched + missing},"matched":$matched,"missing":$missing,"tree":{},"issues":$issues}"""
    ).jsonObject

    @Test
    fun `the import toast counts what the server matched`() {
        assertEquals("12 Songs importiert, 3 Mitteilungen offen.", importSummary(imported(12, 3, 3)))
        assertEquals("1 Song importiert, 1 Mitteilung offen.", importSummary(imported(1, 1, 1)))
    }

    @Test
    fun `an import without open notices says only what came in`() {
        assertEquals("40 Songs importiert.", importSummary(imported(40, 0, 0)))
    }

    @Test
    fun `a typed address without a scheme gets https`() {
        assertEquals("https://musik.example.com", withScheme(" musik.example.com "))
        assertEquals("https://musik.example.com:8443/sonorus", withScheme("musik.example.com:8443/sonorus"))
    }

    @Test
    fun `a typed scheme is kept`() {
        assertEquals("https://musik.example.com", withScheme("https://musik.example.com"))
        assertEquals("http://10.0.2.2:3111", withScheme("http://10.0.2.2:3111"))
    }

    @Test
    fun `an item without measured time has no habit instead of Monday at midnight`() {
        val body = """{"ok":true,"list":"tracks","item":{"id":1,"title":"x"},
            "total":{"plays":0,"seconds":0,"starts":2,"skips":2},"habit":{"weekday":null,"hour":null}}"""
        val habit = ApiJson.decodeFromString<StatsItemResponse>(body).habit
        assertNull(habit?.weekday)
        assertNull(habit?.hour)
    }
}
