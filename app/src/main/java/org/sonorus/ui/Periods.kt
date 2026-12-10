package org.sonorus.ui

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * How the client walks the statistics periods.
 *
 * The server only ever answers for *one* period; stepping to its neighbour and
 * knowing what a period is made of happens here. This mirrors `RANGES` in
 * `public/js/views.js`.
 *
 * The calendars are laid out here as well, because the server only returns the
 * days that have plays: the quiet ones have to be filled in by the client.
 *
 * Keys are built from their parts rather than parsed as a date string, because
 * `2026-07-25` read as an instant is UTC midnight and lands on the 24th west of
 * Greenwich.
 */
enum class Range(val key: String, val label: String) {
    DAY("day", "Tage"),
    WEEK("week", "Wochen"),
    MONTH("month", "Monate"),
    YEAR("year", "Jahre"),
    ALL("all", "Gesamt");

    companion object {
        fun of(key: String): Range = entries.firstOrNull { it.key == key } ?: DAY
    }
}

private val german = Locale.GERMANY
private val WEEKDAYS = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")
private val WEEKDAY_NAMES = listOf("Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag")
private val MONTH_ABBR = listOf(
    "Jan.", "Feb.", "März", "Apr.", "Mai", "Juni", "Juli", "Aug.", "Sep.", "Okt.", "Nov.", "Dez.",
)
private val MONTHS = listOf(
    "Januar", "Februar", "März", "April", "Mai", "Juni",
    "Juli", "August", "September", "Oktober", "November", "Dezember",
)

/** `YYYY-MM-DD` or `YYYY-MM` into a real date, built from the parts. */
private fun keyDate(key: String): LocalDate {
    val p = key.split("-")
    val year = p.getOrNull(0)?.toIntOrNull() ?: return LocalDate.now()
    val month = p.getOrNull(1)?.toIntOrNull() ?: 1
    val day = p.getOrNull(2)?.toIntOrNull() ?: 1
    return runCatching { LocalDate.of(year, month, day) }.getOrElse { LocalDate.now() }
}

private fun iso(d: LocalDate) = "%04d-%02d-%02d".format(d.year, d.monthValue, d.dayOfMonth)
private fun dayLabel(key: String): String {
    val d = keyDate(key)
    return "${d.dayOfMonth}. ${MONTHS[d.monthValue - 1]} ${d.year}"
}
private fun monthTitle(key: String): String {
    val p = key.split("-")
    val month = p.getOrNull(1)?.toIntOrNull() ?: return key
    return "${MONTHS[month - 1]} ${p[0]}"
}

object Periods {

    /** The heading over the selected period. */
    fun title(range: Range, key: String): String = when (range) {
        Range.DAY -> {
            val d = keyDate(key)
            val weekday = WEEKDAYS[d.dayOfWeek.value - 1]
            "$weekday, ${dayLabel(key)}"
        }
        Range.WEEK -> {
            val start = keyDate(key)
            val end = start.plusDays(6)
            val week = start.get(java.time.temporal.WeekFields.ISO.weekOfWeekBasedYear())
            "KW $week · ${start.dayOfMonth}. ${MONTHS[start.monthValue - 1].take(3)} - ${dayLabel(iso(end))}"
        }
        Range.MONTH -> monthTitle(key)
        Range.YEAR -> key
        Range.ALL -> "Seit dem ersten Anhören"
    }

    /**
     * The neighbouring period, or null for `all` - every period at once has no
     * neighbour to step to, which is also what hides the arrows.
     */
    fun step(range: Range, key: String, by: Long): String? = when (range) {
        Range.DAY -> iso(keyDate(key).plusDays(by))
        Range.WEEK -> iso(keyDate(key).plusWeeks(by))
        // Stepping from the first of the month, so a 31st cannot skip a short one.
        Range.MONTH -> keyDate(key).withDayOfMonth(1).plusMonths(by).let {
            "%04d-%02d".format(it.year, it.monthValue)
        }
        Range.YEAR -> ((key.toIntOrNull() ?: LocalDate.now().year) + by).toString()
        Range.ALL -> null
    }

    /** True while the arrow may not step further in that direction. */
    fun atEnd(range: Range, key: String, boundary: String): Boolean =
        range == Range.ALL || key == boundary || boundary.isEmpty()

    /** "Mo" to "So", Monday first. */
    val weekdayShort: List<String> get() = WEEKDAYS

    /** Monday = 0, the way the server counts. */
    fun weekdayName(index: Int): String = WEEKDAY_NAMES.getOrElse(index) { "" }

    /** "freitags, 21 Uhr": when something is played most. */
    fun habit(weekday: Int, hour: Int): String =
        "${weekdayName(weekday).lowercase(german)}s, $hour Uhr"

    /** The day number of a `YYYY-MM-DD` key. */
    fun dayOfMonth(key: String): Int = keyDate(key).dayOfMonth

    /** "6. November 2026". */
    fun dayTitle(key: String): String = dayLabel(key)

    /** "6. Nov." */
    fun dayShort(key: String): String {
        val d = keyDate(key)
        return "${d.dayOfMonth}. ${MONTH_ABBR[d.monthValue - 1]}"
    }

    /** "Jan" to "Dez", for the heatmap's column heads. */
    fun monthShort(month: Int): String = MONTHS.getOrElse(month - 1) { "" }.take(3)

    /** "November 2026" for a `YYYY-MM` key. */
    fun monthLabel(key: String): String = monthTitle(key)

    /** "KW 45, 2026" for the Monday that starts it. */
    fun weekLabel(monday: String): String {
        val d = keyDate(monday)
        return "KW ${d.get(WeekFields.ISO.weekOfWeekBasedYear())}, ${d.get(WeekFields.ISO.weekBasedYear())}"
    }

    /**
     * A month in rows of seven, Monday first. Null pads the first and the last row,
     * so every day sits under its weekday.
     */
    fun monthGrid(key: String): List<List<String?>> {
        val first = keyDate(key).withDayOfMonth(1)
        val length = YearMonth.of(first.year, first.monthValue).lengthOfMonth()
        val cells = List<String?>(first.dayOfWeek.value - 1) { null } +
            (1..length).map { iso(first.withDayOfMonth(it)) }
        return cells.chunked(7).map { row -> row + List(7 - row.size) { null } }
    }

    /** The seven days of the week that starts on [monday]. */
    fun weekDays(monday: String): List<String> = (0L..6L).map { iso(keyDate(monday).plusDays(it)) }

    /**
     * The heatmap of a year or of everything: one column per week, Monday at the top.
     * Days outside [from]..[to] are null, so the first and the last column can be partial.
     */
    fun weekColumns(from: String, to: String): List<List<String?>> {
        val start = keyDate(from)
        val end = keyDate(to)
        if (end.isBefore(start)) return emptyList()
        var monday = start.minusDays((start.dayOfWeek.value - 1).toLong())
        val columns = mutableListOf<List<String?>>()
        while (!monday.isAfter(end)) {
            columns += (0L..6L).map { offset ->
                val day = monday.plusDays(offset)
                if (day.isBefore(start) || day.isAfter(end)) null else iso(day)
            }
            monday = monday.plusWeeks(1)
        }
        return columns
    }

    /** The span the heatmap covers: the year, or everything since the first play, up to today. */
    fun heatmapSpan(range: Range, key: String, firstPlay: String?, today: LocalDate = LocalDate.now()): Pair<String, String> {
        if (range == Range.YEAR) {
            val end = keyDate("$key-12-31")
            return "$key-01-01" to iso(if (end.isAfter(today)) today else end)
        }
        return (firstPlay?.take(10)?.takeIf { it.length == 10 } ?: iso(today)) to iso(today)
    }
}
