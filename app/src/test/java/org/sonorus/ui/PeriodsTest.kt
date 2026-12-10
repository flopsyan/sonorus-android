package org.sonorus.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.sonorus.ui.screens.decadeLabel
import org.sonorus.ui.screens.mediaWire
import org.sonorus.ui.screens.parseMedia
import java.time.LocalDate

class PeriodsTest {

    @Test
    fun `a month grid puts the first under its weekday`() {
        // 1 November 2026 is a Sunday.
        val grid = Periods.monthGrid("2026-11")
        assertEquals(List(6) { null } + "2026-11-01", grid[0])
        assertEquals("2026-11-02", grid[1][0])
        assertEquals("2026-11-30", grid.last()[0])
        assertEquals(List(6) { null }, grid.last().drop(1))
        grid.forEach { assertEquals(7, it.size) }
        assertEquals(30, grid.flatten().count { it != null })
    }

    @Test
    fun `a month that starts on a Monday has no padding in front`() {
        assertEquals("2026-06-01", Periods.monthGrid("2026-06")[0][0])
    }

    @Test
    fun `week columns run Monday to Sunday and leave out what is outside`() {
        // 25 July 2026 is a Saturday, 10 December a Thursday.
        val columns = Periods.weekColumns("2026-07-25", "2026-12-10")
        assertEquals(List(5) { null } + listOf("2026-07-25", "2026-07-26"), columns.first())
        assertEquals(listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", null, null, null), columns.last())
        assertEquals(139, columns.flatten().count { it != null })
    }

    @Test
    fun `the year heatmap stops at today, everything starts at the first play`() {
        val today = LocalDate.of(2026, 12, 10)
        assertEquals("2026-01-01" to "2026-12-10", Periods.heatmapSpan(Range.YEAR, "2026", null, today))
        assertEquals("2025-01-01" to "2025-12-31", Periods.heatmapSpan(Range.YEAR, "2025", null, today))
        assertEquals(
            "2026-07-25" to "2026-12-10",
            Periods.heatmapSpan(Range.ALL, "", "2026-07-25 02:38:51", today),
        )
    }

    @Test
    fun `labels read the way they are spoken`() {
        assertEquals("freitags, 21 Uhr", Periods.habit(4, 21))
        assertEquals("Samstag", Periods.weekdayName(5))
        assertEquals("6. Nov.", Periods.dayShort("2026-11-06"))
        assertEquals("1. Mai", Periods.dayShort("2026-05-01"))
        assertEquals("KW 45, 2026", Periods.weekLabel("2026-11-02"))
        assertEquals("November 2026", Periods.monthLabel("2026-11"))
        assertNull(Periods.step(Range.ALL, "", 1))
    }

    @Test
    fun `decades are named the way they are spoken`() {
        assertEquals("70er", decadeLabel(1970))
        assertEquals("50er", decadeLabel(1950))
        assertEquals("2000er", decadeLabel(2000))
        assertEquals("2020er", decadeLabel(2020))
        assertEquals("Ohne Jahr", decadeLabel(null))
    }

    @Test
    fun `the media pref falls back to everything`() {
        assertEquals(setOf("music", "spoken", "video"), parseMedia(""))
        assertEquals(setOf("music", "spoken", "video"), parseMedia("nonsense"))
        assertEquals(setOf("music", "video"), parseMedia("video, music"))
        assertEquals("music,video", mediaWire(setOf("video", "music")))
    }
}
