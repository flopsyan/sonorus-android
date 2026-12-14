package org.sonorus.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.launch
import org.sonorus.data.errorMessage
import org.sonorus.data.model.StatWeek
import org.sonorus.data.model.StatsItemResponse
import org.sonorus.ui.AppViewModel
import org.sonorus.ui.Fmt
import org.sonorus.ui.LoadBox
import org.sonorus.ui.LocalOffline
import org.sonorus.ui.LocalScreenTitle
import org.sonorus.ui.Periods
import org.sonorus.ui.Range
import org.sonorus.ui.Routes
import org.sonorus.ui.components.ServerOnlyNote
import org.sonorus.ui.components.SonorusButton
import org.sonorus.ui.rememberLoad
import org.sonorus.ui.theme.SonorusTheme
import org.sonorus.ui.theme.num
import org.sonorus.ui.theme.numRight

/** One row of a statistics list, opened: its place in the period and its history. */
@UnstableApi
@Composable
fun StatsItemScreen(
    vm: AppViewModel,
    list: String,
    id: Int,
    range: String,
    period: String?,
    onGo: (String) -> Unit,
) {
    if (LocalOffline.current) return ServerOnlyNote("Die Statistik")
    val load = rememberLoad("stats-item", list, id, range, period) {
        vm.api.statsItem(list, id, range, period)
    }
    LoadBox(load) { data -> ItemBody(vm, data, onGo) }
}

@UnstableApi
@Composable
private fun ItemBody(vm: AppViewModel, data: StatsItemResponse, onGo: (String) -> Unit) {
    val colors = SonorusTheme.colors
    val item = data.item
    val screenTitle = LocalScreenTitle.current
    LaunchedEffect(item.title) { screenTitle.value = item.title }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            StatCover(vm, data.list, item, Modifier.size(96.dp), corner = 8.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.text,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    item.sub?.takeIf { it.isNotEmpty() } ?: kindOf(data.list),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textDim,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Actions(vm, data, onGo)

        val periodTitle = Periods.title(Range.of(data.period.range), data.period.key)
        StatCard {
            CardTitle(periodTitle, Modifier.padding(bottom = 10.dp))
            val place = data.inPeriod
            if (place == null) {
                Text("In diesem Zeitraum nicht gehört.", style = MaterialTheme.typography.bodyMedium, color = colors.textDim)
            } else {
                Row(Modifier.fillMaxWidth()) {
                    StatTile("Platz", "${place.rank}", Modifier.weight(1f), accent = true)
                    StatTile("Zeit", Fmt.durationRack(place.seconds), Modifier.weight(1f))
                    StatTile("Gehört", "${Fmt.number(place.plays)}×", Modifier.weight(1f))
                }
            }
        }

        if (data.weeks.isNotEmpty()) {
            StatCard {
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    CardTitle("Pro Woche", Modifier.weight(1f))
                    Text("seit ${Periods.dayShort(data.weeks.first().key)}", style = num(11.5.sp), color = colors.textDim)
                }
                WeekBars(data.weeks)
            }
        }

        if (data.months.isNotEmpty()) {
            StatCard {
                CardTitle("Platz je Monat", Modifier.padding(bottom = 8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Newest first: the month running now is what is looked for.
                    for (month in data.months.asReversed()) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                Periods.monthLabel(month.key),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textDim,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                month.rank?.let { "$it." } ?: "-",
                                style = numRight(14.sp),
                                color = if (month.rank == 1) colors.accent else colors.text,
                                modifier = Modifier.width(56.dp),
                            )
                            Text(
                                Fmt.durationRack(month.seconds),
                                style = numRight(12.sp),
                                color = colors.textFaint,
                                modifier = Modifier.width(88.dp),
                            )
                        }
                    }
                }
            }
        }

        StatCard {
            val total = data.total
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ValueRow("Insgesamt", Fmt.durationRack(total.seconds), Fmt.plural(total.plays, "Wiedergabe", "Wiedergaben"))
                // Server time without a zone, so the date part is taken as it is.
                total.firstPlay?.let { ValueRow("Zuerst gehört", Periods.dayTitle(it.take(10))) }
                total.lastPlay?.let { ValueRow("Zuletzt gehört", Periods.dayTitle(it.take(10))) }
                data.habit?.let { h ->
                    if (h.weekday != null && h.hour != null) ValueRow("Meist gehört", Periods.habit(h.weekday, h.hour))
                }
                ValueRow("Übersprungen", "${Fmt.number(total.skips)} von ${Fmt.number(total.starts)}")
            }
        }
    }
}

/** A song is played from here; everything else leads to its own page. */
@UnstableApi
@Composable
private fun Actions(vm: AppViewModel, data: StatsItemResponse, onGo: (String) -> Unit) {
    val item = data.item
    val scope = rememberCoroutineScope()
    val page: Pair<String, String>? = when (data.list) {
        "tracks" -> item.albumId?.let { "Zum Album" to Routes.album(it) }
        "artists" -> "Zum Interpreten" to Routes.artist(item.id)
        "albums" -> "Zum Album" to Routes.album(item.id)
        "genres" -> "Zum Genre" to Routes.genre(listOf(item.id))
        "podcasts" -> "Zur Sendung" to Routes.podcast(item.id)
        "books" -> "Zum Hörbuch" to Routes.book("audiobooks", item.id)
        "dramas" -> "Zum Hörspiel" to Routes.book("audiodramas", item.id)
        "movies" -> "Zum Film" to Routes.movie(item.id)
        "shows" -> "Zur Serie" to Routes.show(item.id)
        else -> null
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (data.list == "tracks") {
            SonorusButton("Abspielen", Modifier.weight(1f), primary = true) {
                scope.launch {
                    runCatching { vm.lib.tracksByIds(listOf(item.id)).tracks.firstOrNull() }
                        .onSuccess { track ->
                            // One song and no list behind it, so the queue names no page.
                            if (track != null) vm.player.playTracks(listOf(track), 0, "Statistik", "")
                            else vm.say("Den Song gibt es nicht mehr.", isError = true)
                        }
                        .onFailure { vm.say(errorMessage(it), isError = true) }
                }
            }
        }
        page?.let { (label, route) ->
            SonorusButton(label, Modifier.weight(1f), primary = data.list != "tracks") { onGo(route) }
        }
    }
}

/** Every week since the first play, the latest on the right. */
@Composable
private fun WeekBars(weeks: List<StatWeek>) {
    val colors = SonorusTheme.colors
    val max = weeks.maxOf { it.seconds }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 3.dp
        val fit = (maxWidth - gap * (weeks.size - 1)) / weeks.size
        val bar = fit.coerceIn(6.dp, 18.dp)
        // Reverse scrolling opens at the right end when the weeks do not fit.
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(), reverseScrolling = true),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.Bottom,
        ) {
            for (week in weeks) {
                val share = if (max > 0) week.seconds / max else 0.0
                Box(
                    Modifier
                        .width(bar)
                        .height((4 + 76 * share).dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (week.seconds > 0) colors.accent else colors.surface3)
                )
            }
        }
    }
    Spacer(Modifier.height(2.dp))
}

private fun kindOf(list: String): String = when (list) {
    "tracks" -> "Song"
    "artists" -> "Interpret"
    "albums" -> "Album"
    "genres" -> "Genre"
    "podcasts" -> "Sendung"
    "books" -> "Hörbuch"
    "dramas" -> "Hörspiel"
    "movies" -> "Film"
    "shows" -> "Serie"
    else -> ""
}
