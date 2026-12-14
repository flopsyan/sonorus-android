package org.sonorus.ui

import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.sonorus.data.ApiJson
import org.sonorus.ui.screens.importSummary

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
}
