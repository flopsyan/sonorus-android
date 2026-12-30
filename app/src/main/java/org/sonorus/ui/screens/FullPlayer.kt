package org.sonorus.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.media3.common.util.UnstableApi
import org.sonorus.data.download.DownloadStatus
import org.sonorus.data.model.Chapter
import org.sonorus.data.Quality
import org.sonorus.data.shortCodec
import org.sonorus.data.model.Lyrics
import org.sonorus.data.model.Track
import org.sonorus.player.PlayerState
import org.sonorus.player.SKIP_MS
import org.sonorus.player.SPEEDS
import org.sonorus.ui.AppViewModel
import org.sonorus.ui.Fmt
import org.sonorus.ui.Motion
import org.sonorus.ui.Routes
import org.sonorus.ui.nowLines
import org.sonorus.ui.armed
import org.sonorus.ui.confirmed
import org.sonorus.ui.pressable
import org.sonorus.ui.components.Chip
import org.sonorus.ui.components.ConfirmDialog
import org.sonorus.ui.components.Cover
import org.sonorus.ui.components.Elapsed
import org.sonorus.ui.components.HeldDownloadDialog
import org.sonorus.ui.components.MenuItem
import org.sonorus.ui.components.PlayerCoverKey
import org.sonorus.ui.components.RackLabelText
import org.sonorus.ui.components.RunningTitle
import org.sonorus.ui.components.SeekRail
import org.sonorus.ui.components.SkipButton
import org.sonorus.ui.components.Stars
import org.sonorus.ui.components.TransportGlyph
import org.sonorus.ui.components.rememberPlayhead
import org.sonorus.ui.theme.RackLabel
import org.sonorus.ui.theme.SonorusTheme
import org.sonorus.ui.theme.num
import org.sonorus.ui.toggled
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * How far ahead of the voice a lyric line is shown, in seconds.
 *
 * Reading a line costs a moment, so a line lit exactly on its own timestamp is
 * already half sung by the time it has been read - which is the whole reason
 * singing along to it does not work. Nothing says Spotify draws a line early;
 * its own guidance is to time a line to the first word being sung, and the sync
 * tool behind it allows a line to sit at most half a second ahead of that.
 *
 * A full second is therefore deliberately *more* than any synced lyric is built
 * with, and it is what a karaoke lead-in has always been: enough to read the
 * line, draw breath and come in on the beat. The trade is that a song whose
 * lines follow each other faster than a second will show the next one while the
 * current is still being sung. Turned up from half a second on 2026-08-06.
 */
private const val LYRICS_LEAD_SECONDS = 1.0

/**
 * The name of the song, and the line under it.
 *
 * Both are the player's own styles rather than shared tokens, for the same
 * reason the lyric lines below are: this screen is read at a glance and at arm's
 * length, and no list row wants these sizes. The title came down from
 * `displaySmall` (27 sp) and the line under it went up from `bodyLarge` (15 sp)
 * on 2026-08-24 - the old pair put almost all the weight on the title, and the
 * album it names is a link now, so it has to be readable as one.
 */
private val PlayerTitle = TextStyle(
    fontSize = 24.sp,
    fontWeight = FontWeight.Bold,
    letterSpacing = (-0.02).em,
)
private val PlayerSubtitle = TextStyle(fontSize = 17.sp, lineHeight = 23.sp)

/**
 * The two lines over the artwork: what kind of list is playing, and which one.
 *
 * The kind is read off [PlayerState.sourceKey] - the *route* the queue came from
 * (`albums/7`, `playlists/2`) - because that is the only part of the player state
 * that is structured. [PlayerState.source] is a label written for a human and its
 * shape differs per screen ("Album: Kid A", but a bare "Crywank"), so it supplies
 * the name and the prefix is taken back off.
 *
 * A list whose name *is* its kind - Downloads, Alle Songs, Suche - answers with a
 * null kind and is drawn on one line: "Wiedergabe aus Downloads / Downloads"
 * would say it twice.
 */
private fun playbackSource(state: PlayerState): Pair<String?, String> {
    val name = state.source.ifEmpty { "Wiedergabe" }
    val key = state.sourceKey
    return when {
        key.startsWith("albums/") -> "Album" to name.removePrefix("Album: ")
        key.endsWith("/singles") -> "Singles" to name.removeSuffix(": Singles").removeSuffix("Singles")
            .ifBlank { name }
        key.contains("/stars/") || key.startsWith("stars/") -> "Bewertung" to name
        key.startsWith("artists/") -> "Interpret" to name
        key.startsWith("playlists/") -> "Playlist" to name
        key.startsWith("genres/") -> "Genre" to name
        else -> null to name
    }
}

/**
 * The player as a full screen, the way Spotify does it - explicitly a phone
 * feature.
 *
 * It shows the *same* player as the bar, not a second one: every control here
 * drives the same state, which is the decision that keeps the two from ever
 * drifting apart. Ways out: the chevron, a wipe down over the artwork, the back
 * button, and following a link in it.
 *
 * ## Why this is no longer a Dialog
 *
 * It used to be one, and a `Dialog` cannot take part in a shared element: it
 * lives in its own window, outside the composition the bar is in, so the two
 * artworks could only ever be two separate pictures - the full screen appeared
 * over the bar, instantly, with nothing connecting them. As an overlay in the
 * same `SharedTransitionLayout` the cover in the bar *is* the cover here, and
 * opening the player grows it into place.
 *
 * What the dialog used to hand over for free and is therefore done by hand: the
 * back button ([BackHandler]), and swallowing taps so nothing behind the player
 * can be hit through it.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@UnstableApi
@Composable
fun SharedTransitionScope.FullPlayer(
    vm: AppViewModel,
    state: PlayerState,
    visibilityScope: AnimatedVisibilityScope,
    onClose: () -> Unit,
    onGo: (String) -> Unit,
) {
    val track = state.current ?: return
    val colors = SonorusTheme.colors
    val haptics = LocalHapticFeedback.current
    // A podcast episode, a book part or a radio play. What is on this screen
    // for a song and not for these is everything that treats it as a song:
    // rating, playlists, the download of one part, shuffle and repeat. And the
    // skips mean something different - a chapter is not a track.
    val spoken = track.isSpoken
    // Saveable for the same reason as the player's own open state, see Shell.
    var showQueue by rememberSaveable { mutableStateOf(false) }
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    var showOffset by remember { mutableStateOf(false) }
    // The song the verdict sheet was opened for: the track can end under the sheet,
    // and the verdict must not land on the next one.
    var reviewing by remember { mutableStateOf<Int?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    var showQuality by remember { mutableStateOf(false) }
    var showStreamQuality by remember { mutableStateOf(false) }
    var showSpeed by remember { mutableStateOf(false) }
    var confirmingCancel by remember { mutableStateOf(false) }
    var confirmingRemove by remember { mutableStateOf(false) }
    var scrub by remember { mutableStateOf<Float?>(null) }
    // What this phone has of the song. Read here rather than passed in, so the
    // button below redraws the moment the download finishes.
    val downloads by vm.downloads.state.collectAsState()
    val downloadStatus = downloads.statusOf(track.id)

    // Back closes what is *over* the player before it closes the player. The
    // menu is a bottom sheet and takes its own back press; the words, the queue
    // and the offset card are part of this screen, so they have to be peeled off
    // by hand - innermost first. Without this, opening the words and pressing
    // back dropped straight out to the library, which is not where you were.
    //
    // The newest handler gets Back, and the pages' one is registered while the
    // scaffold lays out. Brought back in one frame with them after Android rebuilt
    // the activity, the player's was older and Back paged the library behind it.
    // So it is registered once more after the first frame.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        settled = true
    }
    key(settled) {
        BackHandler {
            when {
                showOffset -> showOffset = false
                showQueue -> showQueue = false
                showLyrics -> showLyrics = false
                else -> onClose()
            }
        }
    }

    // Which chapter of a book is being heard. Read rather than merely collected:
    // the index is what makes this screen redraw as the playhead crosses into
    // the next one, which is the only thing that moves while a book plays.
    val chapterIndex by vm.player.chapterAt.collectAsState()
    // The list too: a new book can start on the same index as the last one.
    val chapterList by vm.player.chapters.collectAsState()
    val chapter = remember(chapterIndex, chapterList) { vm.player.currentChapter() }

    // The words come out of the file itself, and only this screen shows them -
    // so only this screen asks for them, and only while it is open.
    val lyrics by vm.lyrics.collectAsState()
    LaunchedEffect(track.id) {
        vm.loadLyrics(track)
        // The button is gone on a song without lyrics, so the panel would have no way to close.
        if (!track.hasLyrics) {
            showLyrics = false
            showOffset = false
        }
    }
    // Which line is being sung - a touch early on purpose, see
    // [LYRICS_LEAD_SECONDS] - and moved by whatever this song's own file needed,
    // see [Lyrics.offset]. -1 before the first one, and always -1 for a lyric
    // the file gave no timestamps for: there is nothing to point at then.
    val activeLine = lyrics.lineAt(state.positionMs / 1000.0 + LYRICS_LEAD_SECONDS - lyrics.offset)
    // How far the artwork is dragged sideways at the moment. Zero unless a wipe
    // is running, and animated back there when it ends.
    val swipe = remember { Animatable(0f) }

    Box(
        Modifier
            .fillMaxSize()
            // The chassis lifted towards the top rather than one flat black.
            // Same two tokens the rest of the app is built from - a player that
            // tinted itself from the artwork would be a second colour, and this
            // design has exactly one lamp.
            .background(
                Brush.verticalGradient(
                    0f to colors.surface,
                    0.5f to colors.bg,
                    1f to colors.bg,
                )
            )
            // Nothing behind the player may be hit through it. A dialog got this
            // from its own window; an overlay has to claim the taps itself.
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .systemBarsPadding()
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp)) {
                // Chevron, the two lines saying what is playing, and the menu -
                // and nothing else. What used to sit here (lyrics, queue) moved
                // below the transport: this row is what the eye lands on when
                // the player opens, and a whisper of a label with three buttons
                // beside it was the reason the top of the screen read as empty.
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.ExpandMore, "Schließen", tint = colors.text)
                    }
                    val (kind, sourceName) = playbackSource(state)
                    Column(
                        Modifier.weight(1f).padding(horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (kind != null) {
                            Text(
                                "Wiedergabe aus $kind",
                                style = RackLabel,
                                color = colors.textFaint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            sourceName,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.text,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Filled.MoreVert, "Mehr", tint = colors.text)
                    }
                }

                if (showQueue) {
                    QueuePanel(vm, state, Modifier.weight(1f).fillMaxWidth())
                } else if (showLyrics) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        LyricsView(
                            lyrics,
                            activeLine,
                            // The arithmetic over the line read backwards, so a
                            // tapped line is the lit one once the jump is
                            // through. Landing on the timestamp itself would
                            // hand the light straight to the next line on a
                            // densely sung song.
                            onSeek = { seconds ->
                                val at = (seconds - LYRICS_LEAD_SECONDS + lyrics.offset)
                                    .coerceAtLeast(0.0)
                                vm.player.seekTo((at * 1000).toLong())
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        // Over the running text and deliberately not a dialog:
                        // nothing behind it stops, so the lines keep moving
                        // while the number does - which is the only way to tell
                        // whether the number is right yet.
                        if (showOffset && lyrics.lines.isNotEmpty()) {
                            LyricOffsetCard(
                                offset = lyrics.offset,
                                onChange = { vm.setLyricsOffset(track.id, it) },
                                onClose = { showOffset = false },
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .pointerInput(Unit) {
                                coverGestures(
                                    swipe = swipe,
                                    onArmed = { haptics.armed() },
                                    onNext = { vm.player.next() },
                                    // A wipe always leaves for the song before,
                                    // however far into this one it is - see
                                    // PlayerController.previous. The button in
                                    // the transport below keeps the old rule.
                                    onPrevious = { vm.player.previous(restartFirst = false) },
                                    onClose = onClose,
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        // Paused pulls the record back a little, the way a deck
                        // lifts the arm off it. It is the one place the whole
                        // screen says "stopped" without a word for it, and it is
                        // drawn rather than laid out - the shared element the
                        // cover takes part in measures the real bounds, and
                        // those must not move under it.
                        val lift by animateFloatAsState(
                            if (state.playing) 1f else 0.93f,
                            Motion.travel(),
                            label = "coverLift",
                        )
                        Cover(
                            vm.coverUrl(track.cover),
                            Modifier
                                // The same picture the bar carries, not a copy of
                                // it: opening the player grows the 44 dp thumb
                                // into this. See [PlayerCoverKey].
                                .sharedElement(
                                    sharedContentState = rememberSharedContentState(PlayerCoverKey),
                                    animatedVisibilityScope = visibilityScope,
                                )
                                // Height first: in a split screen the box is lower
                                // than wide, and a full-width square ran over the title.
                                .aspectRatio(1f, matchHeightConstraintsFirst = true)
                                // The artwork follows the finger, so a wipe says
                                // what it is about to do before it is let go.
                                .offset { IntOffset(swipe.value.toInt(), 0) }
                                .graphicsLayer { scaleX = lift; scaleY = lift },
                            RoundedCornerShape(20.dp),
                            track.title,
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    // The one line of the lyric a phone has room for without
                    // leaving the player, in the gap between the artwork and the
                    // title. Only a timed lyric has a line to point at, and a
                    // song without one must not reserve the space. Tapping it
                    // opens the rest.
                    if (activeLine >= 0) {
                        Text(
                            lyrics.lines[activeLine].text,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.accent,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showLyrics = true },
                        )
                        Spacer(Modifier.height(14.dp))
                    }
                    // The name of the song is what this screen is opened to
                    // read, so it is set at the top of the scale rather than
                    // the same size as a list row - and the one other thing
                    // worth doing with a song you are hearing sits beside it
                    // instead of below, which is what kept the block stacked.
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            // A book names its chapter as the title here, and
                            // the book and its author below - see [nowLines].
                            val lines = nowLines(track, chapter)
                            // Too long to fit, and it is cut with an ellipsis
                            // until it is tapped - see [RunningTitle].
                            RunningTitle(
                                lines.title,
                                style = PlayerTitle,
                                color = colors.text,
                                resetKey = track.id,
                            )
                            Spacer(Modifier.height(3.dp))
                            // Two links, not one line: the album used to be part
                            // of the interpret's target and therefore led to the
                            // interpret, which is the one place in the app where
                            // a name did not go where it says.
                            //
                            // A song on a "Various" compilation names an
                            // interpret that has no page of its own, and a
                            // single has no album - either half is a plain
                            // caption then rather than a tap that does nothing.
                            // A book's two links lead into its own library: the
                            // book where a song has its interpret, the author
                            // where it has its album.
                            val spokenBase =
                                if (track.bookKind == "drama") "audiodramas" else "audiobooks"
                            val firstTarget: (() -> Unit)? = when {
                                track.audiobookId != null ->
                                    { { onGo(Routes.book(spokenBase, track.audiobookId)) } }
                                track.artistId != null -> { { onGo(Routes.artist(track.artistId)) } }
                                else -> null
                            }
                            val secondTarget: (() -> Unit)? = when {
                                track.audiobookId != null && track.bookAuthorId != null ->
                                    { { onGo(Routes.spokenAuthor(spokenBase, track.bookAuthorId)) } }
                                track.audiobookId == null && track.albumId != null ->
                                    { { onGo(Routes.album(track.albumId)) } }
                                else -> null
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (lines.artist.isNotEmpty()) {
                                    Text(
                                        lines.artist,
                                        style = PlayerSubtitle,
                                        color = colors.textDim,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .then(
                                                firstTarget?.let { go ->
                                                    Modifier.clickable { go() }
                                                } ?: Modifier
                                            ),
                                    )
                                }
                                if (lines.artist.isNotEmpty() && lines.album.isNotEmpty()) {
                                    Text(
                                        " · ",
                                        style = PlayerSubtitle,
                                        color = colors.textDim,
                                        maxLines = 1,
                                    )
                                }
                                if (lines.album.isNotEmpty()) {
                                    Text(
                                        lines.album,
                                        style = PlayerSubtitle,
                                        color = colors.textDim,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .then(
                                                secondTarget?.let { go ->
                                                    Modifier.clickable { go() }
                                                } ?: Modifier
                                            ),
                                    )
                                }
                            }
                        }
                        // Music only, all three of these. An episode belongs to
                        // its show and a part to its book, so neither goes into
                        // a playlist, neither is rated, and the download of a
                        // whole book is asked for on the book's own page - the
                        // minimised bar still has the button for what is
                        // playing. See point 10 of Florian's list, 07.09.
                        if (!spoken) {
                            IconButton(
                                onClick = { vm.askForPlaylist(track, allowCreate = false) },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Add,
                                    "Zu Playlist hinzufügen",
                                    tint = colors.textDim,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                        }
                        // Putting a song on the phone is the other thing worth
                        // doing to what is playing, and until now the only way
                        // to it was to find the song again in a list. The glyph
                        // says what tapping does *now*, exactly as the row menu
                        // does - a missing file has nothing to fetch.
                        if (!track.missing && !spoken) {
                            // While it runs the button is a ring, exactly as a
                            // whole album's is - see [CollectionDownload]. One
                            // song is a shorter wait than an album, but it is
                            // the same question being asked ("is it coming?")
                            // and the same tap that stops it, so it must not be
                            // a different control.
                            val fetching = downloadStatus == DownloadStatus.RUNNING ||
                                downloadStatus == DownloadStatus.QUEUED
                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                if (fetching) {
                                    // Queued, or running but not yet weighed:
                                    // there is nothing honest to draw, so it
                                    // sweeps rather than claiming zero.
                                    val progress = downloads.progress
                                        .takeIf { downloadStatus == DownloadStatus.RUNNING && it > 0f }
                                    if (progress == null) {
                                        CircularProgressIndicator(
                                            Modifier.size(40.dp),
                                            color = colors.accent,
                                            trackColor = colors.surface2,
                                            strokeWidth = 2.5.dp,
                                        )
                                    } else {
                                        val shown by animateFloatAsState(
                                            progress, Motion.standard(), label = "trackDownloadRing",
                                        )
                                        CircularProgressIndicator(
                                            progress = { shown },
                                            modifier = Modifier.size(40.dp),
                                            color = colors.accent,
                                            trackColor = colors.surface2,
                                            strokeWidth = 2.5.dp,
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        when {
                                            fetching -> confirmingCancel = true
                                            downloadStatus == DownloadStatus.DONE ->
                                                confirmingRemove = true
                                            else -> vm.download(listOf(track))
                                        }
                                    },
                                    modifier = Modifier.size(44.dp),
                                ) {
                                    Icon(
                                        when {
                                            // A square inside the ring, the way
                                            // every transfer that can be stopped
                                            // says so.
                                            fetching -> Icons.Filled.Stop
                                            downloadStatus == DownloadStatus.DONE -> Icons.Filled.DownloadDone
                                            else -> Icons.Filled.Download
                                        },
                                        when (downloadStatus) {
                                            DownloadStatus.DONE -> "Download entfernen"
                                            DownloadStatus.RUNNING,
                                            DownloadStatus.QUEUED -> "Download abbrechen"
                                            DownloadStatus.FAILED -> "Fehlgeschlagen - erneut versuchen"
                                            else -> "Herunterladen"
                                        },
                                        tint = when (downloadStatus) {
                                            DownloadStatus.DONE,
                                            DownloadStatus.RUNNING,
                                            DownloadStatus.QUEUED -> colors.accent
                                            DownloadStatus.FAILED -> colors.danger
                                            else -> colors.textDim
                                        },
                                        modifier = Modifier.size(if (fetching) 18.dp else 26.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (!spoken) {
                        Spacer(Modifier.height(16.dp))
                        // The full screen shows the stars again - the bar has no
                        // room for them, so this is one of the ways to hand out a
                        // rating on a phone. Deliberately nothing beyond that: the
                        // row's own menu carries the rest.
                        //
                        // The queue holds the track as it was when it was added, so
                        // its own stars go stale the moment one is given here.
                        val stars = vm.starsOf(track)
                        Stars(
                            vm.starsShown(track),
                            size = 30,
                            waiting = vm.ratingWaiting(track),
                        ) { value ->
                            vm.rate(track.id, value, stars)
                        }
                    }
                }

                Spacer(Modifier.height(20.dp))

                // Seek rail. While it is held the position is only drawn, and
                // the seek runs on release - writing the position on every move
                // makes the player re-request the file and stutter. The knob is
                // worth its space here and only here: the rail sits inside the
                // padding, so it cannot be cut off by the edge of the screen.
                val reported = scrub
                    ?: if (state.durationMs > 0) {
                        (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
                    } else 0f
                val playhead = rememberPlayhead(
                    reported, held = scrub != null, trackKey = track.id, durationMs = state.durationMs,
                )
                SeekRail(
                    fraction = { playhead.floatValue },
                    onScrub = { scrub = it },
                    onSeek = { f ->
                        if (state.durationMs > 0) {
                            vm.player.seekTo((state.durationMs * f).toLong())
                        }
                    },
                    height = 24.dp,
                    thickness = 4.dp,
                    rounded = true,
                    knob = 10.dp,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Elapsed(playhead, state.durationMs, num(12.sp))
                    Text(
                        Fmt.duration(state.durationMs / 1000.0),
                        style = num(12.sp),
                        color = colors.textDim,
                    )
                }

                Spacer(Modifier.height(12.dp))
                // Five controls that used to carry the same weight, and one of
                // them is the reason the screen is open. Play/pause is now the
                // only filled surface anywhere in the player, so the thumb
                // finds it without looking; the two skips stay glyphs, and the
                // two modes - which are settings rather than actions - sit
                // quieter still at the edges.
                //
                // The four around the circle grew on 2026-08-24. The sizes are
                // measured, not guessed: on the same phone Spotify draws its
                // shuffle 22.5 dp wide and its skips 21.3 dp, against 14.5 dp
                // and 17.9 dp here - the glyphs sit inside their boxes with more
                // padding than the declared size suggests. Play/pause is left
                // alone, because at 72 dp it is already larger than Spotify's
                // 64 dp and was never the complaint.
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (spoken) {
                        val speed by vm.spokenSpeed.collectAsState()
                        SpeedButton(speed) { showSpeed = true }
                        SkipButton(forward = false, onClick = { vm.player.skipBy(-SKIP_MS) })
                    } else {
                    IconButton(
                        onClick = {
                            vm.player.setShuffle(!state.shuffle)
                            vm.savePlayerPrefs()
                            haptics.toggled(!state.shuffle)
                        },
                        modifier = Modifier.size(52.dp),
                    ) {
                        val tint by animateColorAsState(
                            if (state.shuffle) colors.accent else colors.textDim,
                            Motion.quick(),
                            label = "shuffle",
                        )
                        Icon(Icons.Filled.Shuffle, "Zufall", tint = tint, modifier = Modifier.size(32.dp))
                    }
                    IconButton(onClick = { vm.player.previous() }, modifier = Modifier.size(60.dp)) {
                        Icon(Icons.Filled.SkipPrevious, "Zurück", tint = colors.text, modifier = Modifier.size(46.dp))
                    }
                    }
                    Box(
                        Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(colors.accent)
                            .pressable(dip = 0.94f) {
                                haptics.toggled(!state.playing)
                                vm.player.toggle()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        TransportGlyph(state.playing, tint = colors.accentInk, size = 34.dp)
                    }
                    if (spoken) {
                        SkipButton(forward = true, onClick = { vm.player.skipBy(SKIP_MS) })
                        IconButton(
                            onClick = {
                                haptics.confirmed()
                                vm.markHeard()
                            },
                            modifier = Modifier.size(52.dp),
                        ) {
                            Icon(
                                Icons.Outlined.CheckCircle,
                                "Als gehört markieren",
                                tint = colors.textDim,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                    } else {
                    IconButton(onClick = { vm.player.next() }, modifier = Modifier.size(60.dp)) {
                        Icon(Icons.Filled.SkipNext, "Weiter", tint = colors.text, modifier = Modifier.size(46.dp))
                    }
                    IconButton(
                        onClick = {
                            vm.player.cycleRepeat()
                            vm.savePlayerPrefs()
                            haptics.toggled(state.repeat == "off")
                        },
                        modifier = Modifier.size(52.dp),
                    ) {
                        // Off and all wear the same glyph, so only the tint says
                        // which - which is why the tint travels rather than
                        // switching. One is a different symbol and turns over.
                        val tint by animateColorAsState(
                            if (state.repeat != "off") colors.accent else colors.textDim,
                            Motion.quick(),
                            label = "repeat",
                        )
                        AnimatedContent(
                            targetState = state.repeat == "one",
                            transitionSpec = {
                                (fadeIn(Motion.quick()) + scaleIn(Motion.quick(), initialScale = 0.7f))
                                    .togetherWith(fadeOut(Motion.quick()) + scaleOut(Motion.quick(), targetScale = 0.7f))
                            },
                            label = "repeatGlyph",
                        ) { one ->
                            Icon(
                                if (one) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                                "Wiederholen",
                                tint = tint,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                    }
                    }
                }

                // The two panels the player can swap its middle for, under the
                // transport rather than up in the header. They were the reason
                // the top of the screen carried three buttons and no weight,
                // and they belong to what is playing rather than to where it
                // came from. The offset control comes with the words, so it
                // stands next to them and only while they are up.
                Box(Modifier.fillMaxWidth()) {
                // The format really coming out of the speaker, centred under the
                // transport - the one place on this screen with nothing else in
                // the middle. It says what is *playing*, not what is set: a 128k
                // MP3 asked for as Opus is handed over untouched, and a badge
                // that claimed otherwise would be a lie you could measure.
                // Both read so the chip redraws when either changes - the
                // format it names follows the setting and the exception alike.
                val exception by vm.losslessException.collectAsState()
                val streamed by vm.servedStreamQuality.collectAsState()
                QualityChip(
                    label = remember(track.id, exception, streamed) { vm.formatOf(track) },
                    modifier = Modifier.align(Alignment.Center),
                    // A sheet with the choices, not a switch. Tapping used to
                    // flip to the other quality, which only works while there
                    // are exactly two of them - and reads as a slip of the
                    // finger when there is no way to see what will happen.
                    onClick = {
                        val blocked = vm.qualityPickerBlocked()
                        if (blocked != null) vm.say(blocked) else showStreamQuality = true
                    },
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (track.hasLyrics) {
                        IconButton(onClick = {
                            showLyrics = !showLyrics
                            if (showLyrics) showQueue = false else showOffset = false
                        }) {
                            Icon(
                                Icons.Filled.Lyrics,
                                "Songtext",
                                tint = if (showLyrics) colors.accent else colors.textDim,
                            )
                        }
                    }
                    // Only a text that carries seconds has anything to shift,
                    // and only while it is on screen is there anything to watch
                    // the shift against - so the control is offered exactly
                    // there and nowhere else.
                    if (showLyrics && lyrics.lines.isNotEmpty()) {
                        IconButton(onClick = { showOffset = !showOffset }) {
                            Icon(
                                Icons.Filled.Tune,
                                "Versatz",
                                tint = if (showOffset) colors.accent else colors.textDim,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    // Between the quality chip and the queue: only words from a .lrc
                    // nobody has judged yet, and only while they are up.
                    if (showLyrics && lyrics.reviewable) {
                        IconButton(onClick = { reviewing = track.id }) {
                            Icon(Icons.Outlined.CheckCircle, "Passt der Songtext?", tint = colors.textDim)
                        }
                    }
                    IconButton(onClick = {
                        showQueue = !showQueue
                        if (showQueue) {
                            showLyrics = false
                            showOffset = false
                        }
                    }) {
                        Icon(
                            Icons.AutoMirrored.Filled.QueueMusic,
                            "Warteschlange",
                            tint = if (showQueue) colors.accent else colors.textDim,
                        )
                    }
                }
                }
        }
    }

    if (showMenu) {
        PlayerMenu(
            track = track,
            coverUrl = vm.coverUrl(track.cover),
            onDismiss = { showMenu = false },
            onAddToPlaylist = { vm.askForPlaylist(track, allowCreate = false) },
            onEnqueue = { vm.player.enqueue(listOf(track)) },
            onQuality = { showQuality = true },
            onGo = onGo,
        )
    }

    if (showStreamQuality) {
        StreamQualitySheet(vm, track, onDismiss = { showStreamQuality = false })
    }

    if (showSpeed) {
        SpeedSheet(vm, onDismiss = { showSpeed = false })
    }

    reviewing?.let { trackId ->
        LyricsReviewSheet(
            onPick = { fits ->
                reviewing = null
                vm.reviewLyrics(trackId, fits)
            },
            onDismiss = { reviewing = null },
        )
    }

    if (showQuality) {
        QualitySheet(vm, onDismiss = { showQuality = false })
    }

    // Asked before anything is deleted, the same as everywhere else a download
    // can be given back. A part of a book takes the whole book with it - see
    // [AppViewModel.removeWork].
    val holders = remember(confirmingRemove, track.id) {
        if (confirmingRemove && track.audiobookId == null) vm.downloadHolders(track) else emptyList()
    }
    if (confirmingRemove && holders.isNotEmpty()) {
        HeldDownloadDialog(holders, onDismiss = { confirmingRemove = false }) {
            confirmingRemove = false
            vm.removeWork(track)
        }
    } else if (confirmingRemove) {
        val whole = track.audiobookId != null
        ConfirmDialog(
            title = "Download entfernen",
            message = if (whole) {
                "„${track.book.ifEmpty { track.title }}“ wird komplett von diesem Gerät " +
                    "gelöscht. Auf dem Server bleibt alles."
            } else {
                "„${track.title}“ wird von diesem Gerät gelöscht. Auf dem Server bleibt alles."
            },
            confirmLabel = "Entfernen",
            onDismiss = { confirmingRemove = false },
            onConfirm = {
                confirmingRemove = false
                vm.removeWork(track)
            },
        )
    }

    // Asked rather than done, the way a whole collection's cancel is - a mistap
    // on a control that is *already* an accent-coloured ring should not be the
    // thing that stops the download. What it costs is different though, and the
    // wording says so: one song is stopped where it stands and picks the rest up
    // later, where cancelling a run takes its songs back off the phone.
    if (confirmingCancel) {
        ConfirmDialog(
            title = "Download abbrechen",
            message = "„${track.title}“ wird nicht weiter geladen. Was schon auf dem " +
                "Gerät ist, bleibt und wird beim nächsten Versuch fortgesetzt.",
            confirmLabel = "Download abbrechen",
            // Not "Abbrechen" next to "Abbrechen": here the action *is* an
            // abort, so the way out has to be named after what it does.
            dismissLabel = "Weiter laden",
            onDismiss = { confirmingCancel = false },
            onConfirm = {
                confirmingCancel = false
                vm.cancelDownload(track)
            },
        )
    }
}

/**
 * The queue, in the shape Spotify gives it: the running track above a line,
 * everything still to come below it, and that order in your own hands.
 *
 * What was played **before** the running track is deliberately not here. It
 * cannot be moved - a queue only ever moves forwards - and removing it would
 * change nothing that is still going to be heard. The web app's panel starts at
 * the same place for the same reason.
 *
 * Reordering is a drag off the handle and nothing else. On a touch screen a
 * drag that may start anywhere on the row is the same gesture as scrolling the
 * list, and a handle is the only thing that tells the two apart.
 *
 * The move reaches the player **once, when the finger lifts**. While the drag
 * runs only this list is reordered, which keeps ExoPlayer out of it: one move
 * per crossed row would re-cut the playlist a dozen times for a single gesture.
 *
 * Not built: scrolling the list by dragging against its edge. An entry can be
 * moved as far as the panel shows, which is about a dozen rows.
 */
@Composable
private fun QueuePanel(vm: AppViewModel, state: PlayerState, modifier: Modifier = Modifier) {
    val colors = SonorusTheme.colors
    val haptics = LocalHapticFeedback.current
    val current = state.current ?: return

    // A book or a radio play with chapter marks lists its **chapters** here,
    // not its files. The parts are never shown anywhere else in the app on
    // purpose - a book is one thing to the listener - so a queue full of them
    // would be the one place that broke that, and it is not what "was kommt
    // als Nächstes" means in a book. A podcast has no marks and keeps its
    // episodes, which is exactly the right answer there.
    val chapters by vm.player.chapters.collectAsState()
    val chapterAt by vm.player.chapterAt.collectAsState()
    if (current.audiobookId != null && chapters.isNotEmpty()) {
        ChapterQueue(vm, chapters, chapterAt, modifier)
        return
    }

    val upcoming = state.upcoming

    // Where the drag started and where it stands, both as positions in
    // [upcoming]. Null while nothing is being dragged.
    var dragFrom by remember { mutableStateOf<Int?>(null) }
    var dragTo by remember { mutableIntStateOf(0) }
    // How far the finger has come since it went down, in pixels.
    var dragOffset by remember { mutableFloatStateOf(0f) }
    // Every row here is the same height, so one measurement is what turns those
    // pixels into a number of rows.
    var rowHeight by remember { mutableIntStateOf(0) }

    // The track moving on under the finger would leave the drag pointing at a
    // different song than the one it was started on, so it ends the drag rather
    // than moving the wrong entry.
    LaunchedEffect(state.pos, upcoming.size) { dragFrom = null }
    // `pointerInput` keeps the lambda it was created with for as long as its key
    // holds - that is the whole point of the key - so a state read inside the
    // gesture would be frozen at whatever was true when the row first composed.
    // One advance later it would move an entry two places from the one under the
    // finger. Everything the gesture reads therefore comes through here.
    val live by rememberUpdatedState(state)

    val from = dragFrom
    val shown = if (from != null) upcoming.moved(from, dragTo) else upcoming

    LazyColumn(modifier, state = rememberLazyListState()) {
        item {
            RackLabelText("Jetzt läuft", Modifier.padding(top = 8.dp, bottom = 4.dp))
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    Icons.Filled.GraphicEq,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        current.title,
                        color = colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        current.artist,
                        color = colors.textDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        if (shown.isEmpty()) {
            item {
                Text(
                    when (if (state.current?.isSpoken == true) "off" else state.repeat) {
                        "one" -> "Dieser Song wird wiederholt."
                        "all" -> "Danach beginnt die Warteschlange von vorn."
                        else -> "Danach kommt nichts mehr."
                    },
                    color = colors.textFaint,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 14.dp),
                )
            }
            return@LazyColumn
        }

        item {
            RackLabelText(
                if (state.shuffle && state.current?.isSpoken != true) "Als Nächstes (Zufall)" else "Als Nächstes",
                Modifier.padding(top = 14.dp, bottom = 4.dp),
            )
        }
        // No `key` on purpose: the rows are addressed by their position, and
        // while a drag runs this list is deliberately a different order of the
        // same songs. Keys would animate the swap the drag is already showing.
        itemsIndexed(shown) { i, item ->
            Row(
                Modifier
                    .fillMaxWidth()
                    // The dragged row travels over its neighbours, not under
                    // them - a lazy list draws its items in index order.
                    .zIndex(if (from != null && i == dragTo) 1f else 0f)
                    .graphicsLayer {
                        // It follows the finger rather than the slot it has been
                        // moved into, or it would jump a whole row ahead of the
                        // hand at every crossing.
                        if (from != null && i == dragTo) {
                            translationY = dragOffset - (dragTo - from) * rowHeight.toFloat()
                        }
                    }
                    .background(if (from != null && i == dragTo) colors.surface else Color.Transparent)
                    .onSizeChanged { rowHeight = it.height }
                    .clickable { vm.player.jumpTo(state.pos + 1 + i) }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("${i + 1}", style = num(12.sp), color = colors.textFaint)
                Column(Modifier.weight(1f)) {
                    Text(
                        item.title,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        item.artist,
                        color = colors.textDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Icon(
                    Icons.Filled.DragHandle,
                    "Verschieben",
                    tint = colors.textDim,
                    modifier = Modifier
                        .size(48.dp)
                        .padding(14.dp)
                        // Keyed on the slot, which is the one thing about this
                        // row that does not change while it is being dragged.
                        .pointerInput(i) {
                            detectDragGestures(
                                onDragStart = {
                                    dragFrom = i
                                    dragTo = i
                                    dragOffset = 0f
                                    haptics.armed()
                                },
                                onDrag = { change, amount ->
                                    // Or the list scrolls along with the row.
                                    change.consume()
                                    dragOffset += amount.y
                                    val start = dragFrom ?: return@detectDragGestures
                                    if (rowHeight > 0) {
                                        dragTo = (start + (dragOffset / rowHeight).roundToInt())
                                            .coerceIn(0, live.upcoming.lastIndex)
                                    }
                                },
                                onDragEnd = {
                                    val start = dragFrom
                                    dragFrom = null
                                    if (start != null && dragTo != start) {
                                        // The panel counts from the track after
                                        // the running one; the player counts
                                        // positions in the play order.
                                        vm.player.moveInQueue(
                                            live.pos + 1 + start,
                                            live.pos + 1 + dragTo,
                                        )
                                    }
                                },
                                onDragCancel = { dragFrom = null },
                            )
                        },
                )
                IconButton(
                    onClick = { vm.player.removeFromQueue(state.pos + 1 + i) },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.Filled.Close,
                        "Aus der Warteschlange entfernen",
                        tint = colors.textDim,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/** The same list with the entry at [from] taken out and put back in at [to]. */
private fun <T> List<T>.moved(from: Int, to: Int): List<T> =
    toMutableList().apply { add(to, removeAt(from)) }

/**
 * The format under the transport, as a chip you can press.
 *
 * Quiet on purpose - it is a readout first and a control second, so it looks
 * like the rack label it sits among rather than like a button competing with
 * play. One tap switches, because there are exactly two answers and a menu for
 * two answers is a menu too many; the whole point is being able to drop to the
 * small copy mid-song when the signal gets thin, without leaving the player.
 */
@Composable
private fun QualityChip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = SonorusTheme.colors
    Text(
        label.uppercase(),
        style = RackLabel,
        color = colors.textFaint,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(999.dp))
            .border(1.dp, colors.line, RoundedCornerShape(999.dp))
            .pressable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
    )
}

/** The speed of spoken word as the number it is, lit like the modes music has in its place. */
@Composable
private fun SpeedButton(speed: Float, onClick: () -> Unit) {
    val colors = SonorusTheme.colors
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(52.dp).semantics { contentDescription = "Tempo ${Fmt.speed(speed)}" },
    ) {
        Text(
            Fmt.speed(speed),
            style = num(17.sp),
            color = if (speed == 1f) colors.textDim else colors.accent,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
private fun SpeedSheet(vm: AppViewModel, onDismiss: () -> Unit) {
    val colors = SonorusTheme.colors
    val selected by vm.spokenSpeed.collectAsState()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 28.dp)) {
            RackLabelText("Tempo", Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(10.dp))
            for (speed in SPEEDS) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .pressable(onClick = {
                            vm.setSpokenSpeed(speed)
                            onDismiss()
                        })
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(
                        if (speed == selected) Icons.Filled.RadioButtonChecked else Icons.Filled.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (speed == selected) colors.accent else colors.textDim,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(Fmt.speed(speed), style = MaterialTheme.typography.bodyLarge, color = colors.text)
                }
            }
        }
    }
}

/**
 * "Qualität ändern": both defaults in one sheet.
 *
 * Streaming and downloading are separate rows because they are separate
 * questions - a stream spends data every time the song plays, a download spends
 * it once and then costs storage. Wanting the small copy on the road and the
 * original on the shelf is an ordinary answer, and one switch could not give it.
 *
 * The line under the downloads is there because it is the thing worth promising:
 * changing this **never touches what is already on the phone**.
 */
@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
private fun QualitySheet(vm: AppViewModel, onDismiss: () -> Unit) {
    val colors = SonorusTheme.colors
    val sheet = rememberModalBottomSheetState()
    val stream by vm.streamQuality.collectAsState()
    val download by vm.downloadQuality.collectAsState()
    val ready by vm.qualityReady.collectAsState()
    val allowed by vm.losslessAllowed.collectAsState()

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = colors.surface) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            RackLabelText("Qualität")
            Spacer(Modifier.height(14.dp))
            if (!ready) {
                Text(
                    "Dieser Server liefert nur das Original aus - dort ist kein ffmpeg installiert.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textDim,
                )
                return@Column
            }

            QualityRow(
                label = "Streamen",
                hint = "Gilt sofort, auch für den Song, der gerade läuft.",
                selected = stream,
                losslessAllowed = allowed,
                onPick = { vm.setStreamQuality(it) },
            )
            Spacer(Modifier.height(18.dp))
            QualityRow(
                label = "Herunterladen",
                hint = "Gilt für neue Downloads, nicht für schon geladene Songs.",
                selected = download,
                onPick = { vm.setDownloadQuality(it) },
            )
        }
    }
}

/** The two verdicts on words from a .lrc, each row saying what it leads to - like the web dialog. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LyricsReviewSheet(onPick: (Boolean) -> Unit, onDismiss: () -> Unit) {
    val colors = SonorusTheme.colors
    val sheet = rememberModalBottomSheetState()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = colors.surface) {
        Column(Modifier.padding(bottom = 28.dp)) {
            RackLabelText("Passt der Songtext?", Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(10.dp))
            ReviewChoice(Icons.Filled.Check, "Passt", "Wird vorgemerkt, um ihn fest in die Datei zu übernehmen.") {
                onPick(true)
            }
            ReviewChoice(Icons.Filled.Close, "Passt nicht", "Der Songtext wird entfernt.") { onPick(false) }
        }
    }
}

@Composable
private fun ReviewChoice(icon: ImageVector, label: String, hint: String, onClick: () -> Unit) {
    val colors = SonorusTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, null, tint = colors.textDim)
        Column {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.text)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.textDim)
        }
    }
}

/**
 * The picker behind the chip under the transport.
 *
 * Only the streaming quality: that is what the chip is about, and what a
 * download was fetched at was decided when it was fetched. The list is the
 * shape this has to be in, not a toggle - a third profile would break a toggle,
 * and a tap that silently changes something is a tap nobody can aim.
 */
@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
private fun StreamQualitySheet(vm: AppViewModel, track: Track, onDismiss: () -> Unit) {
    val colors = SonorusTheme.colors
    val sheet = rememberModalBottomSheetState()
    val stream by vm.streamQuality.collectAsState()
    val allowed by vm.losslessAllowed.collectAsState()
    val exception by vm.losslessException.collectAsState()
    var asking by remember { mutableStateOf(false) }

    // A downloaded song is not streamed: it plays in what it was fetched at, and
    // the one thing still worth asking for is the original, this once - the same
    // exception the WLAN rule uses.
    val here = remember(track.id, exception) { vm.downloadedQuality(track) }
    val streamingThisOne = exception == track.id

    // A file that is already lossy is handed over untouched whatever is asked
    // for - ffmpeg goes down the ladder and never sideways. So there is nothing
    // to choose here, and offering "Original" and "Opus 128" with a "nur über
    // WLAN" under one of them described a decision that does not exist.
    val onlyFormat = if (track.lossless) null else shortCodec(track.codec)

    if (asking) {
        ConfirmDialog(
            title = "Einmalig in ${shortCodec(track.codec)}",
            message = if (here != null) {
                "„${track.title}“ wird vom Server geladen statt vom Gerät und braucht " +
                    "dafür Daten. Gilt nur für diesen Song - der nächste läuft wieder vom Gerät."
            } else {
                "„${track.title}“ wird über mobile Daten im Original geladen. " +
                    "Gilt nur für diesen Song - der nächste läuft wieder klein."
            },
            confirmLabel = "Einmalig laden",
            danger = false,
            onDismiss = { asking = false },
            onConfirm = {
                asking = false
                vm.allowLosslessOnce()
                onDismiss()
            },
        )
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = colors.surface) {
        Column(Modifier.padding(bottom = 28.dp)) {
            // "Streamen" would be a lie over a song that is playing off the
            // phone, and that is exactly the song this sheet is most often
            // opened on.
            RackLabelText(
                if (here != null && !streamingThisOne) "Qualität" else "Streamen",
                Modifier.padding(horizontal = 20.dp),
            )
            Spacer(Modifier.height(10.dp))
            if (here == Quality.ORIGINAL) {
                Text(
                    "Läuft vom Gerät - ${here.label}.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.text,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                )
            } else if (here != null) {
                // The list a streamed song gets, with what plays ticked. The original
                // goes through the dialog above, which says it comes from the server.
                QualityOptions(
                    selected = if (streamingThisOne) Quality.ORIGINAL else here,
                    losslessAllowed = allowed,
                    originalLabel = shortCodec(track.codec),
                    onPick = { quality ->
                        if (quality == Quality.ORIGINAL && !streamingThisOne) asking = true else onDismiss()
                    },
                )
            } else if (onlyFormat != null) {
                Text(
                    "$onlyFormat - wird nicht umgewandelt.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.text,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                )
            } else {
                QualityOptions(
                    selected = stream,
                    losslessAllowed = allowed,
                    // The original carries the format it really is here, where
                    // one song is on screen. In the settings it stays
                    // "Original", which has to hold for the whole library.
                    originalLabel = shortCodec(track.codec),
                    onPick = { quality ->
                        if (quality == Quality.ORIGINAL && !allowed) {
                            // The greyed row is still tappable, and this is why:
                            // being told no with no way to say "yes, this once"
                            // is the thing Florian asked to change.
                            asking = true
                        } else {
                            vm.setStreamQuality(quality)
                            onDismiss()
                        }
                    },
                )
            }
        }
    }
}

/**
 * The qualities as a list, **best at the top**.
 *
 * That order is [Quality.entries] itself and not a sort: the enum is written
 * from the largest to the smallest, and a third profile added in the middle
 * would land in the right place by being declared there.
 */
@Composable
private fun QualityOptions(
    selected: Quality,
    losslessAllowed: Boolean,
    /** What to call the original here. Empty keeps the general word. */
    originalLabel: String = "",
    onPick: (Quality) -> Unit,
) {
    val colors = SonorusTheme.colors
    for (quality in Quality.entries) {
        val blocked = quality == Quality.ORIGINAL && !losslessAllowed
        Row(
            Modifier
                .fillMaxWidth()
                .pressable(onClick = { onPick(quality) })
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                if (quality == selected) Icons.Filled.RadioButtonChecked else Icons.Filled.RadioButtonUnchecked,
                contentDescription = null,
                tint = when {
                    blocked -> colors.textFaint
                    quality == selected -> colors.accent
                    else -> colors.textDim
                },
                modifier = Modifier.size(20.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    if (quality == Quality.ORIGINAL && originalLabel.isNotEmpty()) originalLabel
                    else quality.label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (blocked) colors.textFaint else colors.text,
                )
                if (blocked) {
                    Text(
                        "Nur über WLAN - tippen für einmalig",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textFaint,
                    )
                }
            }
        }
    }
}

@Composable
private fun QualityRow(
    label: String,
    hint: String,
    selected: Quality,
    losslessAllowed: Boolean = true,
    onPick: (Quality) -> Unit,
) {
    val colors = SonorusTheme.colors
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.text)
        Spacer(Modifier.height(2.dp))
        Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.textFaint)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (quality in Quality.entries) {
                val blocked = quality == Quality.ORIGINAL && !losslessAllowed
                Chip(if (blocked) "${quality.label} (WLAN)" else quality.label, selected == quality) {
                    onPick(quality)
                }
            }
        }
    }
}

/**
 * What the three dots in the header open: the song it is about, and the handful
 * of things worth doing to it that are not already a button on the screen.
 *
 * Deliberately shorter than the row menu in a list. Rating has the stars right
 * there in the player, playing is what is already happening, and downloading is
 * its own button beside the title - so what is left is the two lists a song can
 * be put into and the two pages it belongs to.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerMenu(
    track: Track,
    coverUrl: String?,
    onDismiss: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onEnqueue: () -> Unit,
    onQuality: () -> Unit,
    onGo: (String) -> Unit,
) {
    val colors = SonorusTheme.colors
    val sheet = rememberModalBottomSheetState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = colors.surface,
    ) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Cover(coverUrl, Modifier.size(52.dp), RoundedCornerShape(8.dp), track.title)
                Column(Modifier.weight(1f)) {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // Artist and album on lines of their own, not joined with a
                    // dot: the sheet has the room, and the album is the half a
                    // list row usually has to drop.
                    if (track.artist.isNotEmpty()) {
                        Text(
                            track.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (track.album.isNotEmpty()) {
                        Text(
                            track.album,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textFaint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            // An episode belongs to its show and a part to its book, as on the player itself.
            if (!track.isSpoken) {
                MenuItem(Icons.AutoMirrored.Filled.PlaylistAdd, "Zu Playlist hinzufügen") {
                    onDismiss(); onAddToPlaylist()
                }
            }
            // The chip under the transport is the quick way and only switches
            // the stream. This is the one that sets both defaults, which is what
            // belongs in a menu rather than under a thumb.
            MenuItem(Icons.Filled.GraphicEq, "Qualität ändern") {
                onDismiss(); onQuality()
            }
            if (!track.missing && !track.isSpoken) {
                MenuItem(Icons.AutoMirrored.Filled.QueueMusic, "Zur Warteschlange") {
                    onDismiss(); onEnqueue()
                }
            }
            track.albumId?.let { id ->
                MenuItem(Icons.Filled.Album, "Album anzeigen") {
                    onDismiss(); onGo(Routes.album(id))
                }
            }
            track.artistId?.let { id ->
                MenuItem(Icons.Filled.Person, "Interpret anzeigen") {
                    onDismiss(); onGo(Routes.artist(id))
                }
            }
        }
    }
}

/**
 * The lyric list is the one thing in the app read at arm's length while singing
 * along, so it is set far larger than any shared typography token - which is
 * why these two are its own styles and not `MaterialTheme.typography`.
 */
private val LyricLine = TextStyle(
    fontSize = 22.sp,
    lineHeight = 30.sp,
    fontWeight = FontWeight.SemiBold,
    letterSpacing = (-0.02).em,
)
private val LyricLineActive = LyricLine.copy(
    fontSize = 26.sp,
    lineHeight = 34.sp,
    fontWeight = FontWeight.Bold,
)

/**
 * The whole lyric, in the place the artwork usually holds.
 *
 * Whether it can follow the song is the file's decision, not ours: with
 * timestamps the line being sung is lit and scrolled to, and without them the
 * text simply stands there instead of waiting for a cue that never comes.
 *
 * A timed line is also a target: tapping one seeks the song to it, which is the
 * fastest way back to the chorus and the reason the list is worth opening while
 * something is playing at all.
 *
 * Deliberately no "the reader scrolled, stop following" rule here, unlike the
 * web panel: the list is the whole screen and a finger that scrolls it is a
 * finger that has stopped watching, so the next line pulling it back is what
 * you want a moment later anyway.
 */
@Composable
private fun LyricsView(
    lyrics: Lyrics,
    activeLine: Int,
    onSeek: (Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SonorusTheme.colors
    val listState = rememberLazyListState()

    // Half the visible height up, so the line being sung sits in the middle
    // rather than at the top edge where the next ones are hidden below it.
    LaunchedEffect(activeLine) {
        if (activeLine < 0) return@LaunchedEffect
        val middle = listState.layoutInfo.viewportSize.height / 2
        listState.animateScrollToItem(activeLine, -middle)
    }

    if (lyrics.lines.isEmpty() && lyrics.text.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                "In dieser Datei steckt kein Songtext.",
                color = colors.textDim,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    // Without timestamps there is no line list, so the plain text is split into
    // one item per line and nothing is ever highlighted.
    val lines = lyrics.lines.map { it.text }.ifEmpty { lyrics.text.split("\n") }
    LazyColumn(modifier.fillMaxWidth(), state = listState) {
        itemsIndexed(lines) { i, line ->
            // Tapping a line jumps the song to it, the way Spotify does. Only a
            // timed lyric can offer that - without timestamps there is nowhere
            // to jump to, and that is exactly when `lyrics.lines` is empty.
            val at = lyrics.lines.getOrNull(i)?.time
            Text(
                line,
                style = if (i == activeLine) LyricLineActive else LyricLine,
                color = when {
                    // Nothing is lit for an untimed lyric, so it reads as one
                    // block instead of sitting there greyed out.
                    activeLine < 0 && lyrics.lines.isEmpty() -> colors.text
                    i == activeLine -> colors.accent
                    // Already sung stays readable - it is the context for the
                    // line that is running - while what is ahead is quieter.
                    i < activeLine -> colors.textDim
                    else -> colors.textFaint
                },
                // The padding sits inside the tap, so the whole strip is the
                // target and not just the glyphs.
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (at != null) Modifier.clickable { onSeek(at) } else Modifier)
                    .padding(vertical = 8.dp),
            )
        }
        // Without this the last lines can never reach the middle of the screen,
        // and the text stops following right where a song usually says the thing
        // you looked it up for.
        item { Spacer(Modifier.height(220.dp)) }
    }
}

/** The smallest step the control offers, and the range the server accepts. */
private const val OFFSET_STEP = 0.1
private const val OFFSET_MAX = 5.0

/** `+1,2 s`, `-0,4 s`, `0,0 s` - never a bare `1,2` that could be anything. */
private fun formatOffset(seconds: Double): String {
    val sign = if (seconds > 0) "+" else if (seconds < 0) "-" else ""
    return "$sign%.1f s".format(Locale.GERMANY, abs(seconds))
}

/**
 * Moving one song's text against the song.
 *
 * **An overlay over the running text, deliberately not a dialog.** It takes
 * nothing away and dims nothing: the lines keep moving behind it while the
 * number changes, and watching them against the music is the only way to find
 * the right number at all. A dialog would stop exactly the thing being judged.
 *
 * Zero is the karaoke lead-in of [LYRICS_LEAD_SECONDS] and nothing more, which
 * is why the control reads `0,0 s` where the text is already a second early.
 */
// The track is drawn by hand, and `SliderDefaults.Track` with its own drawing
// is still experimental. The same opt-in the track menu's bottom sheet needs.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LyricOffsetCard(
    offset: Double,
    onChange: (Double) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SonorusTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp)
            .background(colors.surface2, RoundedCornerShape(14.dp))
            .border(1.dp, colors.line, RoundedCornerShape(14.dp))
            // A tap that misses a button must stay on the card: the line behind it would jump there.
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RackLabelText("Versatz", Modifier.weight(1f))
            IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Close, "Schließen", tint = colors.textDim, modifier = Modifier.size(16.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { onChange(offset - OFFSET_STEP) }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Remove, "Eine Zehntelsekunde früher", tint = colors.text)
            }
            // Monospace, so the number does not jump sideways as it is dragged
            // through a digit - the eye is on the text, not on this.
            Text(
                formatOffset(offset),
                style = num(19.sp, FontWeight.SemiBold),
                color = colors.accent,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { onChange(offset + OFFSET_STEP) }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Add, "Eine Zehntelsekunde später", tint = colors.text)
            }
        }
        // One notch per tenth over the whole range, so the slider lands on the
        // same values the two buttons produce and never between them.
        val rail = SliderDefaults.colors(
            thumbColor = colors.accent,
            activeTrackColor = colors.accent,
            inactiveTrackColor = colors.line,
        )
        Slider(
            value = offset.toFloat(),
            onValueChange = { onChange(it.toDouble()) },
            valueRange = -OFFSET_MAX.toFloat()..OFFSET_MAX.toFloat(),
            steps = (OFFSET_MAX * 2 / OFFSET_STEP).roundToInt() - 1,
            colors = rail,
            track = { rangeState ->
                SliderDefaults.Track(
                    sliderState = rangeState,
                    colors = rail,
                    // Neither of the two things Material draws on a stepped
                    // track belongs here: 101 notches read as a dotted rule
                    // rather than as a scale, and a dot at one end of a range
                    // that has two ends reads as a stray mark.
                    drawStopIndicator = null,
                    drawTick = { _, _ -> },
                )
            },
        )
        // The two ends named where they are, with the way back to nothing
        // between them.
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("früher", style = MaterialTheme.typography.bodySmall, color = colors.textFaint)
            Text(
                "Zurücksetzen",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textDim,
                modifier = Modifier.minimumInteractiveComponentSize().clickable { onChange(0.0) },
            )
            Text("später", style = MaterialTheme.typography.bodySmall, color = colors.textFaint)
        }
    }
}

/**
 * The gestures on the artwork: **wipe sideways for the next or the previous
 * song**, wipe down to close - the two a phone player is expected to have.
 *
 * Both live in one handler on purpose. Two of them side by side would each
 * claim the same finger, and a drag that starts a little diagonally would run
 * both. So the first clear movement decides once what this gesture is, and the
 * other axis is ignored for the rest of it.
 *
 * The artwork follows the finger through [swipe] while it is horizontal, which
 * is what makes the gesture readable before it is let go: nothing happens until
 * a quarter of the width is behind it, and a wipe that stops short slides back
 * instead of skipping a song by accident.
 *
 * [onArmed] fires the once the wipe crosses that quarter, so the threshold can
 * be *felt* rather than guessed at. It is the whole reason the gesture is
 * trustworthy: without it there is no way to know a wipe went far enough except
 * by letting go and finding out.
 */
private suspend fun PointerInputScope.coverGestures(
    swipe: Animatable<Float, AnimationVector1D>,
    onArmed: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onClose: () -> Unit,
) = coroutineScope {
    val skipAfter = size.width / 4f
    // Further than the slop that decides the axis, so closing stays a deliberate
    // pull rather than something a shaky tap can do.
    val closeAfter = viewConfiguration.touchSlop * 4

    while (true) {
        val down = awaitPointerEventScope { awaitFirstDown() }
        // A new grab takes the artwork over from the animation that is putting it
        // back, so a quick second wipe is not fought over.
        swipe.stop()

        var dx = 0f
        var dy = 0f
        var horizontal: Boolean? = null
        var closed = false
        // Only the crossing is announced, not every frame past it - and a wipe
        // pulled back under the mark can be felt arming again.
        var armed = false

        awaitPointerEventScope {
            drag(down.id) { change ->
                val moved = change.positionChange()
                dx += moved.x
                dy += moved.y
                if (horizontal == null && maxOf(abs(dx), abs(dy)) > viewConfiguration.touchSlop) {
                    horizontal = abs(dx) > abs(dy)
                }
                if (horizontal == true) {
                    change.consume()
                    launch { swipe.snapTo(swipe.value + moved.x) }
                    val far = abs(dx) >= skipAfter
                    if (far != armed) {
                        armed = far
                        if (far) onArmed()
                    }
                } else if (horizontal == false && dy > closeAfter && !closed) {
                    closed = true
                    change.consume()
                    onClose()
                }
            }
        }

        // Left is forward: the song after this one comes in from the right, the
        // way a list moves under a finger.
        if (horizontal == true) {
            if (dx <= -skipAfter) onNext() else if (dx >= skipAfter) onPrevious()
        }
        launch { swipe.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow)) }
    }
}

/**
 * The chapters of the running book, with the one being heard marked.
 *
 * Every chapter and not only the ones still to come: a listener who wants the
 * one before is not asking for something unreasonable, and a list that only
 * ever shrinks is a list you cannot go back in.
 */
@UnstableApi
@Composable
private fun ChapterQueue(
    vm: AppViewModel,
    chapters: List<Chapter>,
    chapterAt: Int,
    modifier: Modifier = Modifier,
) {
    val colors = SonorusTheme.colors
    val listState = rememberLazyListState()
    val here = chapters.indexOfFirst { it.index == chapterAt }

    // Opened in the middle of a book, the chapter being heard is what the panel
    // has to be showing - scrolling to it by hand through forty of them is not
    // a thing anybody does twice.
    LaunchedEffect(here) {
        if (here > 1) listState.scrollToItem(here - 1)
    }

    LazyColumn(modifier, state = listState) {
        item { RackLabelText("Kapitel", Modifier.padding(top = 8.dp, bottom = 4.dp)) }
        items(chapters, key = { it.index }) { chapter ->
            val playing = chapter.index == chapterAt
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { vm.player.playChapter(chapter) }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    chapter.title.ifEmpty { "Kapitel ${chapter.index + 1}" },
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (playing) colors.accent else colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    Fmt.duration(chapter.start),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textFaint,
                )
            }
        }
    }
}

