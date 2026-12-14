package org.sonorus.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.launch
import org.sonorus.data.model.StatAmount
import org.sonorus.data.model.StatItem
import org.sonorus.data.model.StatRecords
import org.sonorus.data.model.StatsHabits
import org.sonorus.data.model.StatsOverview
import org.sonorus.ui.AppViewModel
import org.sonorus.ui.Fmt
import org.sonorus.ui.LocalOffline
import org.sonorus.ui.Motion
import org.sonorus.ui.Periods
import org.sonorus.ui.Range
import org.sonorus.ui.Routes
import org.sonorus.ui.components.Chip
import org.sonorus.ui.components.CoverMosaic
import org.sonorus.ui.components.EmptyNote
import org.sonorus.ui.components.ErrorNote
import org.sonorus.ui.components.Loading
import org.sonorus.ui.components.RackLabelText
import org.sonorus.ui.components.ServerOnlyNote
import org.sonorus.ui.theme.SonorusTheme
import org.sonorus.ui.theme.num
import org.sonorus.ui.theme.numRight
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// The header and the summary are the first two items; the list headers follow.
private const val LISTS_START = 2

// After the lists, the way the web orders its sections. Both load when opened.
private val EXTRA_SECTIONS = listOf("decades" to "Jahrzehnte", "library" to "Bibliothek")

/**
 * The listening statistics: the period, the habits of that period, and every list
 * as an accordion that loads in pages of 50 while it is scrolled.
 *
 * One `LazyColumn` for the whole page, so thousands of rows stay smooth. The media
 * chips narrow the summary only; each list is one medium anyway.
 */
@UnstableApi
@Composable
fun StatsScreen(vm: AppViewModel, onGo: (String) -> Unit) {
    // The play log lives on the server and nowhere else.
    if (LocalOffline.current) return ServerOnlyNote("Die Statistik")
    val model: StatsModel = viewModel {
        StatsModel(vm.api, Range.of(vm.prefs.statsRange), parseMedia(vm.prefs.statsMedia))
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val overview = model.overview
    val shown = overview?.let { o -> STAT_LISTS.filter { (o.lists[it.first] ?: 0) > 0 } }.orEmpty()

    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
        item("head", contentType = "head") {
            StatsHeader(
                model,
                onRange = {
                    model.pickRange(it)
                    vm.saveStatsRange(it.key)
                },
                onMedia = {
                    model.pickMedia(it)
                    vm.saveStatsMedia(mediaWire(it))
                },
            )
        }
        when {
            model.overviewError != null -> item("state") {
                ErrorNote(model.overviewError.orEmpty(), onRetry = model::reload)
            }
            overview == null -> item("state") { Loading() }
            else -> {
                item("summary", contentType = "summary") { Summary(model, overview) }
                val headers = shown + EXTRA_SECTIONS
                for ((name, label) in headers) {
                    val list = model.lists[name]
                    val count = overview.lists[name]
                    val open = model.open == name
                    stickyHeader(key = "acc:$name", contentType = "acc") {
                        AccordionHeader(label, count, open) {
                            // Deep in an endless list, the next header is out of reach,
                            // so the one tapped comes to the top instead.
                            val deep = listState.firstVisibleItemIndex >= LISTS_START
                            model.toggle(name)
                            if (deep) {
                                val at = LISTS_START + headers.indexOfFirst { it.first == name }
                                scope.launch { listState.scrollToItem(at) }
                            }
                        }
                    }
                    if (!open) continue
                    when (name) {
                        "decades" -> item("body:$name") { DecadesBody(model) }
                        "library" -> item("body:$name") { LibraryBody(model) }
                        else -> if (list != null) {
                            val items = list.items
                            val rankWidth = rankWidth(count ?: 0)
                            itemsIndexed(items, key = { i, _ -> "row:$name:$i" }, contentType = { _, _ -> "row" }) { i, item ->
                                if (i >= items.size - 15) LaunchedEffect(items.size) { model.more(name) }
                                StatRow(vm, name, item, rankWidth) {
                                    onGo(Routes.statsItem(name, item.id, model.range.key, model.periodKey))
                                }
                            }
                            item("foot:$name", contentType = "foot") { ListFoot(model, list) }
                        }
                    }
                }
                item("end") { Line() }
            }
        }
    }
}

@Composable
private fun StatsHeader(model: StatsModel, onRange: (Range) -> Unit, onMedia: (Set<String>) -> Unit) {
    val colors = SonorusTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((key, label) in STAT_MEDIA) {
                val on = key in model.media
                Chip(label, on, icon = if (on) Icons.Filled.Check else null) {
                    val next = if (on) model.media - key else model.media + key
                    // At least one medium stays on, or there would be nothing to count.
                    if (next.isNotEmpty()) onMedia(next)
                }
            }
        }
        Segmented(model.range, onRange)

        val range = model.range
        val key = model.periodKey
        val bounds = model.overview?.period
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (range == Range.ALL) Spacer(Modifier.size(48.dp))
            else {
                val canBack = key != null && bounds != null && !Periods.atEnd(range, key, bounds.first)
                IconButton(onClick = { model.step(-1) }, enabled = canBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        "Früherer Zeitraum",
                        tint = if (canBack) colors.text else colors.textFaint,
                    )
                }
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (range == Range.ALL || key != null) Periods.title(range, key.orEmpty()) else "",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val totals = model.overview?.totals
                Text(
                    when {
                        totals == null -> ""
                        totals.seconds <= 0 -> "Nichts gehört"
                        else -> "${Fmt.durationRack(totals.seconds)} an ${Fmt.plural(totals.activeDays, "Tag", "Tagen")}"
                    },
                    style = num(12.sp),
                    color = colors.textDim,
                    maxLines = 1,
                )
            }
            if (range == Range.ALL) Spacer(Modifier.size(48.dp))
            else {
                val canForward = key != null && bounds != null && !Periods.atEnd(range, key, bounds.current)
                IconButton(onClick = { model.step(1) }, enabled = canForward) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        "Späterer Zeitraum",
                        tint = if (canForward) colors.text else colors.textFaint,
                    )
                }
            }
        }
    }
}

/** The five widths as one switch. */
@Composable
private fun Segmented(selected: Range, onPick: (Range) -> Unit) {
    val colors = SonorusTheme.colors
    val pill = RoundedCornerShape(999.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(pill)
            .background(colors.surface)
            .border(1.dp, colors.line, pill)
            .padding(2.dp)
    ) {
        for (range in Range.entries) {
            val on = range == selected
            val fill by animateColorAsState(if (on) colors.surface3 else Color.Transparent, Motion.quick(), label = "seg")
            Box(
                Modifier
                    .weight(1f)
                    .height(32.dp)
                    .clip(pill)
                    .background(fill)
                    .clickable { onPick(range) }
                    .semantics { this.selected = on },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    range.label,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (on) colors.text else colors.textDim,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun Summary(model: StatsModel, overview: StatsOverview) {
    val habits = model.habits
    Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
        OverviewCard(overview)
        KindsCard(overview.kinds)
        when {
            model.habitsError != null -> ErrorNote(model.habitsError.orEmpty(), onRetry = model::retryHabits)
            habits == null -> Loading()
            else -> {
                val range = Range.of(habits.period.range)
                if (range != Range.DAY) CalendarCard(range, habits)
                ClockCard(habits)
                // A single day is its own record, every row would say the same.
                if (range != Range.DAY) RecordsCard(range, habits.records)
            }
        }
        AverageCard(overview)
    }
}

@Composable
internal fun StatCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = SonorusTheme.colors
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.line, shape)
            .padding(14.dp),
        content = content,
    )
}

@Composable
internal fun CardTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        color = SonorusTheme.colors.text,
        modifier = modifier,
    )
}

/** The fill of a calendar day: the amber turned up with the time listened. */
private data class Heat(val fill: Color, val ink: Color)

@Composable
private fun heat(seconds: Double, max: Double): Heat {
    val colors = SonorusTheme.colors
    if (seconds <= 0 || max <= 0) return Heat(Color.Transparent, colors.textFaint)
    val alpha = (0.15 + 0.85 * seconds / max).toFloat().coerceIn(0f, 1f)
    return Heat(colors.accent.copy(alpha = alpha), if (alpha > 0.55f) colors.accentInk else colors.text)
}

@Composable
private fun CalendarCard(range: Range, habits: StatsHabits) {
    val colors = SonorusTheme.colors
    val byDay = remember(habits) { habits.days.associate { it.day to it.seconds } }
    val max = remember(habits) { habits.days.maxOfOrNull { it.seconds } ?: 0.0 }
    StatCard {
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            CardTitle("Kalender", Modifier.weight(1f))
            // One day is not a run; the web leaves it out as well.
            habits.records.streak?.takeIf { it.days > 1 }?.let {
                Text(
                    "${Fmt.plural(it.days, "Tag", "Tage")} am Stück",
                    style = num(11.5.sp),
                    color = colors.textDim,
                )
            }
        }
        when (range) {
            Range.MONTH -> DayGrid(Periods.monthGrid(habits.period.key), byDay, max)
            Range.WEEK -> DayGrid(listOf(Periods.weekDays(habits.period.key)), byDay, max)
            else -> Heatmap(range, habits, byDay, max)
        }
    }
}

/** Rows of seven days under their weekdays; null leaves a gap. */
@Composable
private fun DayGrid(rows: List<List<String?>>, byDay: Map<String, Double>, max: Double) {
    val colors = SonorusTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (day in Periods.weekdayShort) {
                Text(
                    day,
                    style = num(10.sp).copy(textAlign = TextAlign.Center),
                    color = colors.textFaint,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        for (row in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (day in row) {
                    if (day == null) {
                        Spacer(Modifier.weight(1f))
                        continue
                    }
                    val seconds = byDay[day] ?: 0.0
                    val (fill, ink) = heat(seconds, max)
                    val shape = RoundedCornerShape(6.dp)
                    Box(
                        Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(shape)
                            .background(fill)
                            .then(if (seconds <= 0) Modifier.border(1.dp, colors.line, shape) else Modifier)
                            .semantics {
                                contentDescription = "${Periods.dayTitle(day)}: ${Fmt.durationRack(seconds)}"
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("${Periods.dayOfMonth(day)}", style = num(11.5.sp), color = ink)
                    }
                }
            }
        }
    }
}

/** A year or everything: one column per week, scrolled to the latest. */
@Composable
private fun Heatmap(range: Range, habits: StatsHabits, byDay: Map<String, Double>, max: Double) {
    val colors = SonorusTheme.colors
    val span = remember(habits) { Periods.heatmapSpan(range, habits.period.key, habits.period.firstPlay) }
    val columns = remember(span) { Periods.weekColumns(span.first, span.second) }
    val firstLabelled = columns.indexOfFirst { col -> col.any { it != null && Periods.dayOfMonth(it) == 1 } }
    val cell = 12.dp
    val gap = 3.dp
    Row {
        Column(Modifier.padding(top = 16.dp, end = 6.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
            Periods.weekdayShort.forEachIndexed { i, day ->
                Box(Modifier.height(cell), contentAlignment = Alignment.CenterStart) {
                    if (i % 2 == 0) Text(day, style = num(9.sp), color = colors.textFaint)
                }
            }
        }
        // Reverse scrolling starts at the right end, where the latest weeks are.
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState(), reverseScrolling = true),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            columns.forEachIndexed { c, column ->
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    val first = column.firstOrNull { it != null && Periods.dayOfMonth(it) == 1 }
                        ?: column.firstOrNull { it != null }?.takeIf { c == 0 && (firstLabelled < 0 || firstLabelled >= 3) }
                    Box(Modifier.width(cell).height(13.dp)) {
                        if (first != null) {
                            Text(
                                Periods.monthShort(first.substring(5, 7).toInt()),
                                style = num(9.sp),
                                color = colors.textFaint,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.wrapContentWidth(Alignment.Start, unbounded = true),
                            )
                        }
                    }
                    for (day in column) {
                        if (day == null) {
                            Spacer(Modifier.size(cell))
                            continue
                        }
                        val seconds = byDay[day] ?: 0.0
                        Box(
                            Modifier
                                .size(cell)
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (seconds > 0) heat(seconds, max).fill else colors.surface2)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClockCard(habits: StatsHabits) {
    val colors = SonorusTheme.colors
    StatCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(150.dp)) {
                CardTitle("Tageszeit", Modifier.padding(bottom = 4.dp))
                Clock(habits.hours, Modifier.size(150.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CardTitle("Wochentage", Modifier.padding(bottom = 2.dp))
                val max = habits.weekdays.maxOrNull() ?: 0.0
                Periods.weekdayShort.forEachIndexed { i, day ->
                    val seconds = habits.weekdays.getOrElse(i) { 0.0 }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(day, style = num(11.sp), color = colors.textDim, modifier = Modifier.width(22.dp))
                        Box(
                            Modifier
                                .weight(1f)
                                .height(10.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(colors.surface2)
                        ) {
                            if (seconds > 0 && max > 0) {
                                Box(
                                    Modifier
                                        .fillMaxWidth((seconds / max).toFloat())
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(colors.accent)
                                )
                            }
                        }
                    }
                }
                if (max > 0) {
                    Text(
                        "${Periods.weekdayName(habits.weekdays.indexOf(max))} am meisten",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textDim,
                    )
                }
            }
        }
    }
}

/** 24 bars around a dial, midnight at the top, the busiest hour in full amber. */
@Composable
private fun Clock(hours: List<Double>, modifier: Modifier = Modifier) {
    val colors = SonorusTheme.colors
    val measurer = rememberTextMeasurer()
    val labelStyle = num(9.sp).copy(color = colors.textFaint)
    val max = hours.maxOrNull() ?: 0.0
    val peak = if (max > 0) hours.indexOf(max) else -1
    val calm = colors.accent.copy(alpha = 0.55f)
    Canvas(
        modifier.semantics {
            contentDescription =
                if (peak >= 0) "Hörzeit nach Uhrzeit, am meisten um $peak Uhr" else "Hörzeit nach Uhrzeit"
        }
    ) {
        // Drawn on a 200 unit dial, the design's own measure.
        val unit = size.minDimension / 200f
        drawCircle(colors.surface3, radius = 30 * unit, center = center, style = Stroke(width = 1.dp.toPx()))
        for (h in 0 until 24) {
            val seconds = hours.getOrElse(h) { 0.0 }
            val angle = h / 24.0 * 2 * PI - PI / 2
            val inner = 38 * unit
            val outer = (44 + (if (max > 0) seconds / max * 40 else 0.0)).toFloat() * unit
            val dx = cos(angle).toFloat()
            val dy = sin(angle).toFloat()
            drawLine(
                color = when {
                    seconds <= 0 -> colors.surface3
                    h == peak -> colors.accent
                    else -> calm
                },
                start = Offset(center.x + inner * dx, center.y + inner * dy),
                end = Offset(center.x + outer * dx, center.y + outer * dy),
                strokeWidth = 7 * unit,
                cap = StrokeCap.Round,
            )
        }
        val top = measurer.measure("0", labelStyle)
        val right = measurer.measure("6", labelStyle)
        val bottom = measurer.measure("12", labelStyle)
        val left = measurer.measure("18", labelStyle)
        drawText(top, topLeft = Offset(center.x - top.size.width / 2f, 0f))
        drawText(right, topLeft = Offset(size.width - right.size.width, center.y - right.size.height / 2f))
        drawText(bottom, topLeft = Offset(center.x - bottom.size.width / 2f, size.height - bottom.size.height))
        drawText(left, topLeft = Offset(0f, center.y - left.size.height / 2f))
    }
}

@Composable
private fun RecordsCard(range: Range, records: StatRecords) {
    StatCard {
        CardTitle("Rekorde", Modifier.padding(bottom = 8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            records.streak?.let {
                ValueRow(
                    "Längste Serie",
                    Fmt.plural(it.days, "Tag", "Tage"),
                    if (it.days > 1) "${Periods.dayShort(it.from)} bis ${Periods.dayShort(it.to)}" else Periods.dayShort(it.from),
                )
            }
            records.bestDay?.let { ValueRow("Bester Tag", Fmt.durationRack(it.seconds), Periods.dayTitle(it.day)) }
            if (range != Range.WEEK) {
                records.bestWeek?.let { ValueRow("Beste Woche", Fmt.durationRack(it.seconds), Periods.weekLabel(it.key)) }
            }
            ValueRow("Hörtage", "${Fmt.number(records.activeDays)} von ${Fmt.number(records.elapsedDays)}")
            ValueRow("Pro Hörtag", Fmt.durationRack(records.perActiveDay))
        }
    }
}

/** A label with its value on the right, and an optional quiet line under the label. */
@Composable
internal fun ValueRow(label: String, value: String, note: String? = null) {
    val colors = SonorusTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.textDim)
            if (note != null) {
                Text(note, style = MaterialTheme.typography.bodySmall, color = colors.textFaint, maxLines = 1)
            }
        }
        Text(value, style = num(14.sp), color = colors.text)
    }
}

@Composable
private fun Line() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(SonorusTheme.colors.line))
}

@Composable
private fun AccordionHeader(label: String, count: Int?, open: Boolean, onClick: () -> Unit) {
    val colors = SonorusTheme.colors
    val turn by animateFloatAsState(if (open) 180f else 0f, Motion.quick(), label = "chevron")
    // Opaque, because the open list's header stays pinned while its rows pass under it.
    Column(Modifier.fillMaxWidth().background(colors.bg)) {
        Line()
        Row(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clickable(onClick = onClick)
                .semantics { stateDescription = if (open) "Aufgeklappt" else "Zugeklappt" }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.text,
                modifier = Modifier.weight(1f),
            )
            if (count != null) Text(Fmt.number(count), style = num(12.sp), color = colors.textDim)
            Icon(
                Icons.Filled.KeyboardArrowDown,
                null,
                tint = colors.textDim,
                modifier = Modifier.size(20.dp).rotate(turn),
            )
        }
    }
}

/** Wide enough for the longest rank the list can reach, so the column holds. */
private fun rankWidth(count: Int): Dp = when {
    count >= 1000 -> 34.dp
    count >= 100 -> 27.dp
    else -> 20.dp
}

@Composable
private fun StatRow(vm: AppViewModel, list: String, item: StatItem, rankWidth: Dp, onClick: () -> Unit) {
    val colors = SonorusTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("${item.rank}", style = numRight(12.5.sp), color = colors.textDim, modifier = Modifier.width(rankWidth))
        StatCover(vm, list, item, Modifier.size(40.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = subOf(list, item)
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Fmt.durationRack(item.seconds), style = num(12.5.sp), color = colors.text)
            Text("${Fmt.number(item.plays)}×", style = num(10.5.sp), color = colors.textFaint)
        }
    }
}

/** Artists are round, and a genre or "Various" wears the 2x2 mosaic. */
@Composable
internal fun StatCover(vm: AppViewModel, list: String, item: StatItem, modifier: Modifier, corner: Dp = 5.dp) {
    val urls = remember(item.cover, item.covers) {
        item.covers.mapNotNull { vm.coverUrl(it) }.ifEmpty { listOfNotNull(vm.coverUrl(item.cover)) }
    }
    CoverMosaic(urls, modifier, if (list == "artists") CircleShape else RoundedCornerShape(corner), item.title)
}

/** The quiet line of a row: who, or how much of it was played. */
internal fun subOf(list: String, item: StatItem): String = when (list) {
    "artists" -> item.tracks?.let { Fmt.plural(it, "Song", "Songs") }.orEmpty()
    "genres" -> item.artists?.let { Fmt.plural(it, "Interpret", "Interpreten") }.orEmpty()
    "podcasts", "shows" -> item.episodes?.let { Fmt.plural(it, "Folge", "Folgen") }.orEmpty()
    else -> item.sub.orEmpty()
}

@Composable
private fun ListFoot(model: StatsModel, list: StatList) {
    val error = list.error
    when {
        error != null -> ErrorNote(error, onRetry = { model.retry(list.name) })
        !list.done -> {
            LaunchedEffect(list.items.size) { model.more(list.name) }
            SmallLoading()
        }
        else -> Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SmallLoading() {
    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(22.dp), color = SonorusTheme.colors.accent, strokeWidth = 2.dp)
    }
}

/** A value over its front-panel label. */
@Composable
internal fun StatTile(label: String, value: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    val colors = SonorusTheme.colors
    Column(modifier) {
        Text(
            value,
            style = num(18.sp, FontWeight.Medium),
            color = if (accent) colors.accent else colors.text,
            maxLines = 1,
        )
        RackLabelText(label, Modifier.padding(top = 2.dp))
    }
}

private data class Readout(val label: String, val value: String, val accent: Boolean = false)

/** Two columns, the way a phone has room for them. */
@Composable
private fun ReadoutGrid(cells: List<Readout>) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        for (row in cells.chunked(2)) {
            Row(Modifier.fillMaxWidth()) {
                for (cell in row) StatTile(cell.label, cell.value, Modifier.weight(1f), cell.accent)
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun OverviewCard(overview: StatsOverview) {
    val t = overview.totals
    val cells = buildList {
        add(Readout("Spielzeit", Fmt.durationRack(t.seconds), accent = true))
        add(Readout("Wiedergaben", Fmt.number(t.plays)))
        add(Readout("Hörtage", Fmt.number(t.activeDays)))
        // These count songs, so they mean nothing without music.
        if ("music" in overview.media) {
            add(Readout("Songs", Fmt.number(t.tracks)))
            add(Readout("Interpreten", Fmt.number(t.artists)))
            add(Readout("Alben", Fmt.number(t.albums)))
            add(Readout("Neu entdeckt", Fmt.plural(t.discovered, "Song", "Songs")))
        }
    }
    StatCard {
        CardTitle("Überblick", Modifier.padding(bottom = 12.dp))
        ReadoutGrid(cells)
    }
}

private val KINDS = listOf(
    "music" to "Musik",
    "podcast" to "Podcasts",
    "book" to "Hörbücher",
    "drama" to "Hörspiele",
    "movie" to "Filme",
    "show" to "Serien",
)

@Composable
private fun KindsCard(kinds: Map<String, StatAmount>) {
    val total = KINDS.sumOf { kinds[it.first]?.seconds ?: 0.0 }
    if (total <= 0) return
    StatCard {
        CardTitle("Nach Medium")
        Text(
            "Alles, was in diesem Zeitraum lief, unabhängig von der Auswahl.",
            style = MaterialTheme.typography.bodySmall,
            color = SonorusTheme.colors.textFaint,
            modifier = Modifier.padding(top = 2.dp, bottom = 12.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for ((key, label) in KINDS) {
                val amount = kinds[key] ?: StatAmount()
                ShareRow(label, amount.seconds, amount.plays, total)
            }
        }
    }
}

/** Label, share, plays and time over a bar of the share. */
@Composable
private fun ShareRow(label: String, seconds: Double, plays: Int, total: Double) {
    val colors = SonorusTheme.colors
    val share = if (total > 0) seconds / total else 0.0
    // Quiet ones step back rather than disappear, so every kind keeps its row.
    val quiet = seconds <= 0
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (quiet) colors.textFaint else colors.textDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!quiet) Text(Fmt.percent(share), style = num(11.sp), color = colors.textFaint)
            Text("${Fmt.number(plays)}×", style = num(11.sp), color = colors.textFaint)
            Text(Fmt.durationRack(seconds), style = num(13.sp), color = if (quiet) colors.textFaint else colors.text)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(colors.surface2)
        ) {
            if (share > 0) {
                Box(
                    Modifier
                        // A sliver stays visible: below half a percent it would be gone.
                        .fillMaxWidth(share.toFloat().coerceAtLeast(0.005f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(3.dp))
                        .background(colors.accent)
                )
            }
        }
    }
}

/** Since the first play, for the chosen media; the period does not narrow it. */
@Composable
private fun AverageCard(overview: StatsOverview) {
    val life = overview.lifetime
    if (life.plays <= 0) return
    val average = life.average
    StatCard {
        CardTitle("Durchschnitt", Modifier.padding(bottom = 8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ValueRow("Pro Tag", Fmt.durationRack(average.day))
            ValueRow("Pro Hörtag", Fmt.durationRack(average.activeDay))
            ValueRow("Pro Wiedergabe", Fmt.durationRack(average.play))
            ValueRow("Wiedergaben pro Tag", "%.1f".format(Locale.GERMANY, average.playsPerDay))
            life.bestDay?.let { ValueRow("Bester Tag", Fmt.durationRack(it.seconds), Periods.dayTitle(it.day)) }
        }
        // Server time without a zone, so the date part is taken as it is.
        overview.period.firstPlay?.takeIf { it.length >= 10 }?.let {
            Text(
                "Seit dem ersten Anhören am ${Periods.dayTitle(it.take(10))}.",
                style = MaterialTheme.typography.bodySmall,
                color = SonorusTheme.colors.textFaint,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

/** "70er", and the full number from 2000 on, where "00er" would be a riddle. */
internal fun decadeLabel(decade: Int?): String = when {
    decade == null -> "Ohne Jahr"
    decade in 1920..1990 -> "${decade % 100}er"
    else -> "${decade}er"
}

@Composable
private fun DecadesBody(model: StatsModel) {
    val part = model.decades
    val data = part.value
    val error = part.error
    when {
        error != null -> ErrorNote(error, onRetry = { model.retry(part, "decades") })
        data == null -> SmallLoading()
        data.decades.isEmpty() -> EmptyNote("In diesem Zeitraum lief keine Musik.")
        else -> {
            val total = data.decades.sumOf { it.seconds }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                for (decade in data.decades) ShareRow(decadeLabel(decade.decade), decade.seconds, decade.plays, total)
            }
        }
    }
}

@Composable
private fun LibraryBody(model: StatsModel) {
    val colors = SonorusTheme.colors
    val part = model.library
    val data = part.value
    val error = part.error
    when {
        error != null -> ErrorNote(error, onRetry = { model.retry(part, "library") })
        data == null -> SmallLoading()
        else -> Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val coverage = data.coverage
            val share = if (coverage.total > 0) coverage.heard.toDouble() / coverage.total else 0.0
            Text(Fmt.percent(share), style = num(18.sp), color = colors.accent)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.surface2)
            ) {
                if (share > 0) {
                    Box(
                        Modifier
                            .fillMaxWidth(share.toFloat().coerceAtLeast(0.005f))
                            .fillMaxHeight()
                            .background(colors.accent)
                    )
                }
            }
            Text(
                "${Fmt.number(coverage.heard)} von ${Fmt.plural(coverage.total, "Song", "Songs")} " +
                    "${if (coverage.heard == 1) "lief" else "liefen"} in diesem Zeitraum",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textDim,
            )

            RackLabelText("Musik", Modifier.padding(top = 10.dp, bottom = 2.dp))
            val library = data.library
            ReadoutGrid(
                listOf(
                    Readout("Songs", Fmt.number(library.tracks)),
                    Readout("Interpreten", Fmt.number(library.artists)),
                    Readout("Alben", Fmt.number(library.albums)),
                    Readout("Singles", Fmt.number(library.singles)),
                    Readout("Genres", Fmt.number(library.genres)),
                    Readout("Spielzeit", Fmt.durationRack(library.duration)),
                )
            )

            RackLabelText("Gesprochenes", Modifier.padding(top = 10.dp, bottom = 2.dp))
            val spoken = data.spoken
            SpokenRow(
                "Podcasts",
                listOf(
                    Fmt.plural(spoken.podcasts.shows, "Sendung", "Sendungen"),
                    Fmt.plural(spoken.podcasts.episodes, "Folge", "Folgen"),
                    "${Fmt.number(spoken.podcasts.unplayed)} ungehört",
                ),
                spoken.podcasts.duration,
            )
            SpokenRow(
                "Hörbücher",
                listOf(
                    Fmt.plural(spoken.books.books, "Buch", "Bücher"),
                    Fmt.plural(spoken.books.authors, "Autor", "Autoren"),
                    "${Fmt.number(spoken.books.open)} offen",
                ),
                spoken.books.duration,
            )
            SpokenRow(
                "Hörspiele",
                listOf(
                    Fmt.plural(spoken.dramas.books, "Hörspiel", "Hörspiele"),
                    Fmt.plural(spoken.dramas.authors, "Autor", "Autoren"),
                    "${Fmt.number(spoken.dramas.open)} offen",
                ),
                spoken.dramas.duration,
            )
        }
    }
}

@Composable
private fun SpokenRow(label: String, parts: List<String>, seconds: Double) {
    val colors = SonorusTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.text)
            Text(
                parts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textDim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(Fmt.durationRack(seconds), style = num(13.sp), color = colors.text)
    }
}
