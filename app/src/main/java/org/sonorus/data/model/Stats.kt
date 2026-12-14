package org.sonorus.data.model

import kotlinx.serialization.Serializable

/**
 * The statistics answers, from `src/models/stats.js`. Every one of them is for one
 * period: the width (`day|week|month|year|all`) and the key say which.
 */
@Serializable
data class StatsPeriod(
    val range: String = "day",
    val key: String = "",
    /** The two ends the arrows may not step past; `all` has neither. */
    val first: String = "",
    val current: String = "",
    val firstPlay: String? = null,
)

/** `/api/stats/overview`. */
@Serializable
data class StatsOverview(
    val period: StatsPeriod = StatsPeriod(),
    /** The media the totals were counted for. */
    val media: List<String> = listOf("music", "spoken", "video"),
    val totals: OverviewTotals = OverviewTotals(),
    /** Rows per list in the period, deliberately not narrowed by the media choice. */
    val lists: Map<String, Int> = emptyMap(),
    /** `music podcast book drama movie show`, not narrowed by the media choice either. */
    val kinds: Map<String, StatAmount> = emptyMap(),
    val lifetime: StatLifetimeSummary = StatLifetimeSummary(),
)

@Serializable
data class OverviewTotals(
    val plays: Int = 0,
    val seconds: Double = 0.0,
    val activeDays: Int = 0,
    val tracks: Int = 0,
    val artists: Int = 0,
    val albums: Int = 0,
    /** Songs first heard in the period. */
    val discovered: Int = 0,
)

@Serializable
data class StatAmount(val plays: Int = 0, val seconds: Double = 0.0)

/** Everything since the first play, for the chosen media. */
@Serializable
data class StatLifetimeSummary(
    val plays: Int = 0,
    val seconds: Double = 0.0,
    val activeDays: Int = 0,
    val days: Int = 0,
    val bestDay: StatDay? = null,
    val average: StatAverages = StatAverages(),
)

@Serializable
data class StatAverages(
    val day: Double = 0.0,
    val activeDay: Double = 0.0,
    val play: Double = 0.0,
    val playsPerDay: Double = 0.0,
)

/** `/api/stats/decades`, music only, by album year. */
@Serializable
data class StatsDecades(val decades: List<StatDecade> = emptyList())

/** [decade] is null for songs without a year. */
@Serializable
data class StatDecade(val decade: Int? = null, val plays: Int = 0, val seconds: Double = 0.0)

/** `/api/stats/library`: what the libraries hold, and how much of the music ran in the period. */
@Serializable
data class StatsLibrary(
    val library: LibraryStats = LibraryStats(),
    val coverage: StatCoverage = StatCoverage(),
    val spoken: StatSpoken = StatSpoken(),
)

@Serializable
data class StatCoverage(val heard: Int = 0, val total: Int = 0)

@Serializable
data class StatSpoken(
    val podcasts: PodcastStats = PodcastStats(),
    val books: SpokenStats = SpokenStats(),
    val dramas: SpokenStats = SpokenStats(),
)

/** `/api/stats/habits`. [hours] has 24 entries, [weekdays] 7 with Monday first. */
@Serializable
data class StatsHabits(
    val period: StatsPeriod = StatsPeriod(),
    val days: List<StatDay> = emptyList(),
    val hours: List<Double> = emptyList(),
    val weekdays: List<Double> = emptyList(),
    val records: StatRecords = StatRecords(),
)

@Serializable
data class StatDay(val day: String = "", val plays: Int = 0, val seconds: Double = 0.0)

@Serializable
data class StatRecords(
    val seconds: Double = 0.0,
    val activeDays: Int = 0,
    val elapsedDays: Int = 0,
    val perActiveDay: Double = 0.0,
    val streak: StatStreak? = null,
    val bestDay: StatDay? = null,
    val bestWeek: StatWeek? = null,
)

@Serializable
data class StatStreak(val days: Int = 0, val from: String = "", val to: String = "")

/** A week by its Monday. */
@Serializable
data class StatWeek(val key: String = "", val seconds: Double = 0.0)

/** `/api/stats/top/:list`, one page. */
@Serializable
data class StatsPage(
    val list: String = "",
    val offset: Int = 0,
    val total: Int = 0,
    val items: List<StatItem> = emptyList(),
)

/** One row of any list. Which of the counts is there depends on the list. */
@Serializable
data class StatItem(
    val rank: Int = 0,
    val id: Int = 0,
    val title: String = "",
    val sub: String? = null,
    val cover: String? = null,
    /** Artists ("Various") and genres: the 2x2 mosaic. */
    val covers: List<String> = emptyList(),
    val plays: Int = 0,
    val seconds: Double = 0.0,
    val albumId: Int? = null,
    val artistId: Int? = null,
    val tracks: Int? = null,
    val artists: Int? = null,
    val episodes: Int? = null,
)

/** `/api/stats/item/:list/:id`. */
@Serializable
data class StatsItemResponse(
    val period: StatsPeriod = StatsPeriod(),
    val list: String = "",
    val item: StatItem = StatItem(),
    /** Null when the item was not played in the period. */
    val inPeriod: StatPlace? = null,
    val total: StatLifetime = StatLifetime(),
    /** From the item's first week to now, quiet weeks included. */
    val weeks: List<StatWeek> = emptyList(),
    val months: List<StatMonth> = emptyList(),
    val habit: StatHabit? = null,
)

@Serializable
data class StatPlace(val rank: Int = 0, val plays: Int = 0, val seconds: Double = 0.0)

@Serializable
data class StatLifetime(
    val plays: Int = 0,
    val seconds: Double = 0.0,
    val starts: Int = 0,
    val skips: Int = 0,
    val firstPlay: String? = null,
    val lastPlay: String? = null,
)

@Serializable
data class StatMonth(val key: String = "", val rank: Int? = null, val seconds: Double = 0.0)

/** Monday = 0. Both null when no time was measured for the item. */
@Serializable
data class StatHabit(val weekday: Int? = null, val hour: Int? = null)
