package org.sonorus.ui.screens

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.sonorus.data.SonorusApi
import org.sonorus.data.errorMessage
import org.sonorus.data.model.StatItem
import org.sonorus.data.model.StatsDecades
import org.sonorus.data.model.StatsHabits
import org.sonorus.data.model.StatsLibrary
import org.sonorus.data.model.StatsOverview
import org.sonorus.ui.Periods
import org.sonorus.ui.Range

/** The lists in the order the screen shows them, with their German names. */
val STAT_LISTS = listOf(
    "tracks" to "Songs",
    "artists" to "Interpreten",
    "albums" to "Alben",
    "genres" to "Genres",
    "podcasts" to "Podcasts",
    "books" to "Hörbücher",
    "dramas" to "Hörspiele",
    "movies" to "Filme",
    "shows" to "Serien",
)

val STAT_MEDIA = listOf("music" to "Musik", "spoken" to "Gesprochenes", "video" to "Videos")

/** The account's `statsMedia` pref, read leniently: nothing usable means all three. */
fun parseMedia(pref: String): Set<String> {
    val known = STAT_MEDIA.map { it.first }
    val picked = pref.split(",").map { it.trim() }.filter { it in known }.toSet()
    return picked.ifEmpty { known.toSet() }
}

/** In the order the server and the web write it. */
fun mediaWire(media: Set<String>): String = STAT_MEDIA.map { it.first }.filter { it in media }.joinToString(",")

private const val PAGE = 50

/** One list's rows as far as they have been loaded. */
@Stable
class StatList internal constructor(val name: String) {
    var items by mutableStateOf<List<StatItem>>(emptyList())
        internal set
    /** -1 until the first page has said how many there are. */
    var total by mutableIntStateOf(-1)
        internal set
    var loading by mutableStateOf(false)
        internal set
    var error by mutableStateOf<String?>(null)
        internal set
    val done: Boolean get() = total >= 0 && items.size >= total
    internal var job: Job? = null
    // A cancelled load still runs its `finally`, possibly after the next one started.
    internal var generation = 0
}

/** A section that loads once, when its accordion is first opened. */
@Stable
class StatPart<T> internal constructor() {
    var value by mutableStateOf<T?>(null)
        internal set
    var error by mutableStateOf<String?>(null)
        internal set
    internal var job: Job? = null
}

/**
 * Everything the statistics screen has loaded. A view model of the screen's own
 * back stack entry, so a detail screen and back finds the pages and the scroll
 * position where they were instead of loading page one again.
 */
class StatsModel(private val api: SonorusApi, range: Range, media: Set<String>) : ViewModel() {

    var range by mutableStateOf(range)
        private set
    /** Null is the period running now; the server names it in its answer. */
    var period by mutableStateOf<String?>(null)
        private set
    var media by mutableStateOf(media)
        private set

    var overview by mutableStateOf<StatsOverview?>(null)
        private set
    var overviewError by mutableStateOf<String?>(null)
        private set
    var habits by mutableStateOf<StatsHabits?>(null)
        private set
    var habitsError by mutableStateOf<String?>(null)
        private set

    /** One list open at a time: each is endless, so a second one would sit behind it. */
    var open by mutableStateOf<String?>("tracks")
        private set

    val lists: Map<String, StatList> = STAT_LISTS.associate { it.first to StatList(it.first) }
    val decades = StatPart<StatsDecades>()
    val library = StatPart<StatsLibrary>()

    private var overviewJob: Job? = null
    private var habitsJob: Job? = null

    init {
        reload()
    }

    /** The key of the period on screen, once known. Empty for `all`. */
    val periodKey: String? get() = period ?: overview?.period?.key

    fun pickRange(next: Range) {
        if (next == range) return
        range = next
        period = null
        reload()
    }

    fun step(by: Long) {
        val key = periodKey ?: return
        period = Periods.step(range, key, by) ?: return
        reload()
    }

    /** The lists are one medium each, so only the summary depends on this. */
    fun pickMedia(next: Set<String>) {
        if (next.isEmpty() || next == media) return
        media = next
        loadOverview(keep = true)
        loadHabits(keep = true)
    }

    fun toggle(name: String) {
        open = if (open == name) null else name
        open?.let { show(it) }
    }

    /** Loads what [name] needs to be drawn, unless it is there or on its way. */
    fun show(name: String) {
        when (name) {
            "decades" -> fetch(decades) { api.statsDecades(range.key, period) }
            "library" -> fetch(library) { api.statsLibrary(range.key, period) }
            else -> more(name)
        }
    }

    fun retry(part: StatPart<*>, name: String) {
        part.error = null
        show(name)
    }

    private fun <T> fetch(part: StatPart<T>, call: suspend () -> T) {
        if (part.value != null || part.error != null || part.job?.isActive == true) return
        part.job = viewModelScope.launch {
            try {
                part.value = call()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Throwable) {
                part.error = errorMessage(failure)
            }
        }
    }

    fun reload() {
        loadOverview(keep = false)
        loadHabits(keep = false)
        for (list in lists.values) {
            list.job?.cancel()
            list.generation++
            list.items = emptyList()
            list.total = -1
            list.loading = false
            list.error = null
        }
        for (part in listOf(decades, library)) {
            part.job?.cancel()
            part.value = null
            part.error = null
        }
        open?.let { if (it == "decades" || it == "library") show(it) }
    }

    fun retryHabits() = loadHabits(keep = false)

    /** The next page of [name], unless one is on its way, it has failed or there is none. */
    fun more(name: String) {
        val list = lists[name] ?: return
        if (list.loading || list.done || list.error != null) return
        load(list)
    }

    fun retry(name: String) {
        val list = lists[name] ?: return
        list.error = null
        more(name)
    }

    private fun load(list: StatList) {
        val range = range.key
        val period = period
        val offset = list.items.size
        val generation = list.generation
        list.loading = true
        list.job = viewModelScope.launch {
            try {
                val page = api.statsTop(list.name, range, period, offset, PAGE)
                if (generation != list.generation) return@launch
                list.items = list.items + page.items
                // A short page ends the list even if the count moved since the first one.
                list.total = if (page.items.size < PAGE) list.items.size else page.total
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Throwable) {
                if (generation == list.generation) list.error = errorMessage(failure)
            } finally {
                if (generation == list.generation) list.loading = false
            }
        }
    }

    // [keep] holds the old numbers on screen while new ones for the same period load.
    private fun loadOverview(keep: Boolean) {
        overviewJob?.cancel()
        if (!keep) overview = null
        overviewError = null
        val range = range.key
        val period = period
        val media = mediaWire(media)
        overviewJob = viewModelScope.launch {
            try {
                overview = api.statsOverview(range, period, media)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Throwable) {
                overviewError = errorMessage(failure)
            }
        }
    }

    private fun loadHabits(keep: Boolean) {
        habitsJob?.cancel()
        if (!keep) habits = null
        habitsError = null
        val range = range.key
        val period = period
        val media = mediaWire(media)
        habitsJob = viewModelScope.launch {
            try {
                habits = api.statsHabits(range, period, media)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Throwable) {
                habitsError = errorMessage(failure)
            }
        }
    }
}
