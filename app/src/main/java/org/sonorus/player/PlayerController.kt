package org.sonorus.player

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.StuckPlayerException
import androidx.media3.common.util.Util
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import org.sonorus.data.ApiException
import org.sonorus.data.Library
import org.sonorus.data.PlayLog
import org.sonorus.data.isAudioOutputError
import org.sonorus.data.playbackMessage
import org.sonorus.data.model.Chapter
import org.sonorus.data.Quality
import org.sonorus.data.QualityPolicy
import org.sonorus.data.Settings
import org.sonorus.data.Shuffle
import org.sonorus.data.download.Offline
import org.sonorus.data.sync.PendingWrites
import org.sonorus.data.sync.permanentRefusal
import org.sonorus.data.SonorusApi
import org.sonorus.data.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.core.net.toUri
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the UI draws. */
data class PlayerState(
    val queue: List<Track> = emptyList(),
    /** Indices into [queue] - the order playback actually follows. */
    val order: List<Int> = emptyList(),
    val pos: Int = -1,
    /** Whether the transport shows pause: true while buffering, so buffering does not read as paused. */
    val playing: Boolean = false,
    val shuffle: Boolean = false,
    /** `off`, `all` or `one`. */
    val repeat: String = "off",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** Where the queue came from, e.g. "Album: Kid A". */
    val source: String = "",
    /**
     * The *route* the queue was started from - `albums/3`, `stars/5,4`,
     * `downloads`. The label above says it in words for a human; this one is
     * for comparing, so that a list can tell whether the song it is drawing is
     * playing from *it* or from somewhere else entirely.
     *
     * Empty for a queue nothing named a list for: one built by hand out of
     * single tracks belongs to no page, so every row marks itself as playing
     * from elsewhere. That is correct rather than a gap.
     */
    val sourceKey: String = "",
) {
    val current: Track? get() = order.getOrNull(pos)?.let { queue.getOrNull(it) }
    val hasNext: Boolean get() = repeat != "off" || pos < order.size - 1
    val hasPrevious: Boolean get() = order.isNotEmpty()
    /** The real upcoming order, which is what shuffling once up front buys. */
    val upcoming: List<Track> get() = order.drop(pos + 1).mapNotNull { queue.getOrNull(it) }
}

/**
 * The player.
 *
 * The queue model is taken from `public/js/player.js` rather than from
 * ExoPlayer's own shuffle, and that is deliberate: two lists, [PlayerState.queue]
 * (what you added) and [PlayerState.order] (indices into it, the order playback
 * follows). Shuffling **rewrites `order` once** instead of picking a random
 * track at each transition, which is the only way the queue panel can show the
 * real upcoming order - a requirement carried over from the web app. ExoPlayer
 * is therefore always handed a plain, already-ordered playlist with its own
 * shuffle switched off.
 *
 * What rewrites it is [Shuffle], not `shuffled()`: a plain permutation is
 * correct and still puts the same interpret next to itself often enough that the
 * shuffle sounds stuck on one artist.
 *
 * Repeat is ExoPlayer's, because the two models agree there.
 *
 * **There is deliberately no volume here.** The account carries a `volume` from
 * the web app, where an in-page slider is the only one there is, and applying it
 * on a phone was a bug with no way out: it multiplies whatever the hardware keys
 * already set, and the app shows no slider to undo it with. A slider left low in
 * the browser - perfectly reasonable on a desktop that makes the loudness up in
 * its own mixer - then played every song on the phone at that fraction with the
 * volume already against the stop, in the car as much as over Bluetooth. On
 * Android the loudness belongs to the system, so the player runs at unity and
 * the pref is left to the client it belongs to; [org.sonorus.ui.AppViewModel]
 * writes it back untouched.
 *
 * "Lautstärke anpassen" does not change that: [SongRenderers] scales the samples
 * of each song, and the player's volume stays at one for the system to duck.
 */
/**
 * How far one skip moves the playhead in spoken word.
 *
 * Florian asked for fifteen seconds, which is also what every reader uses. It
 * lives here rather than in a screen because four surfaces have to agree on it:
 * the full player, the minimised bar, the Maps strip - and the notification,
 * which reaches it through ExoPlayer's own seek increments below.
 */
const val SKIP_MS = 15_000L

/** What spoken word can be played at. */
val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

@UnstableApi
class PlayerController(
    context: Context,
    private val api: SonorusApi,
    private val library: Library,
    private val settings: Settings,
    /** Whether the original may be asked for on this connection - see [QualityPolicy]. */
    private val quality: QualityPolicy,
    private val playLog: PlayLog,
    /** Where a position written without a server waits for one. */
    private val pending: PendingWrites,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
) {

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    /** Positions in [PlayerState.queue] that were really played, oldest first. */
    private val history = ArrayDeque<Int>()

    /** How many times in a row playback has been rescued - see [onPlayerError]. */
    private var recoveries = 0

    /** Called when a rating or a play is written, so the UI can refresh. */
    var onPlayCounted: (() -> Unit)? = null

    /** Called with a sentence when a song cannot be played, so the UI can say why. */
    var onFailure: ((String) -> Unit)? = null

    /** Songs in a row that would not play - see [skipUnplayable]. */
    private var failedInRow = 0

    private val audioRetry = AudioRetry()
    private var audioRetryJob: Job? = null
    private var stuckJob: Job? = null
    /** The audio output failed and nothing has played since, so a stream is watched like a file. */
    private var audioSuspect = false

    private val renderers = SongRenderers(
        context,
        asAlbum = { track, previous, next -> inAlbumOrder(track, previous, next, _state.value.shuffle) },
        gainOf = { track, asAlbum -> factorOf(gainDb(measured(track), asAlbum, settings.loudnessTarget)) },
        speedOf = ::speedOf,
    )

    val exoPlayer: ExoPlayer = ExoPlayer.Builder(context, renderers)
        .setMediaSourceFactory(
            // Two kinds of source, one factory. `DefaultDataSource` reads
            // `file://` itself and hands everything else to the base factory -
            // which has to be the OkHttp client the API uses, because the stream
            // endpoint needs the session cookie and the stock data source would
            // send none and get a 401 on every track.
            //
            // Handing OkHttp the file URIs instead would break offline playback
            // outright: it speaks HTTP and nothing else. This one line is what
            // lets a downloaded song play with no network at all.
            DefaultMediaSourceFactory(
                DefaultDataSource.Factory(context, OkHttpDataSource.Factory(api.client))
            )
        )
        // Without this the player is built with `CONTENT_TYPE_UNKNOWN` and asks
        // for no audio focus at all, and both cost loudness. A phone and a car
        // put a stream on their music path - and through whatever loudness and
        // EQ processing sits on it - by what the stream says it is, so a song
        // that says nothing plays dry and audibly under every other app while
        // the device is already at maximum. Focus is the other half: it is what
        // makes a call, a navigation prompt or another player interrupt this one
        // instead of talking over it, and what makes this one duck rather than
        // fight.
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        // Holds Wi-Fi as well as the CPU while playing, or a stream can stall with the screen off.
        .setWakeMode(C.WAKE_MODE_NETWORK)
        // What the notification's two skip buttons move by. They are bound to
        // `COMMAND_SEEK_BACK`/`COMMAND_SEEK_FORWARD` rather than to anything of
        // this class's own, because a controller outside the app - the
        // notification, the car, a watch - can only ask the player itself.
        .setSeekBackIncrementMs(SKIP_MS)
        .setSeekForwardIncrementMs(SKIP_MS)
        .build()
        .apply {
            shuffleModeEnabled = false
            addListener(PlayerListener())
        }

    // --- Play counting --------------------------------------------------------
    // The statistics count time actually listened, so pausing, skipping ahead
    // and leaving early all have to show up - the track length alone would never
    // tell.

    private var playWritten = false
    private var playId: Int? = null

    /** The handle of a play written to [PlayLog] because the phone was offline. */
    private var pendingPlay: Long? = null

    /** Counts plays, so an answer to [SonorusApi.startPlay] can tell it came too late. */
    private var playGen = 0

    // --- Spoken word ----------------------------------------------------------
    // Where the listener is in an episode or a book part, and which chapter of a
    // book that second falls in. Both are what make a 50-hour file usable: one
    // so it can be left and come back to, the other so the skip buttons and the
    // notification have something to move between.

    /** The track whose position is being reported, and the last value sent. */
    private var progressTrack: Int? = null
    private var progressSent = 0.0

    /** The chapters of the running title, and which one the playhead is in. */
    private val _chapters = MutableStateFlow<List<Chapter>>(emptyList())
    val chapters: StateFlow<List<Chapter>> = _chapters.asStateFlow()
    private var chapterBook: Int? = null

    private val _chapterAt = MutableStateFlow(-1)

    /** Index into [chapters] of the one being heard, or -1. */
    val chapterAt: StateFlow<Int> = _chapterAt.asStateFlow()

    /**
     * Hands the player the chapters of the book that is playing. Called by the
     * view model when the running track belongs to a different book - the same
     * "load it once per book" the lyrics follow per song.
     */
    fun setChapters(bookId: Int?, list: List<Chapter>) {
        chapterBook = bookId
        _chapters.value = list
        _chapterAt.value = -1
        followChapter()
    }

    /** The chapters that lie inside the running *file*, in order. */
    private fun chaptersHere(): List<Chapter> {
        val track = _state.value.current ?: return emptyList()
        if (track.audiobookId != chapterBook) return emptyList()
        // A chapter's part is the book's part, i.e. the queue index, not the place in the play order.
        val part = _state.value.order.getOrNull(_state.value.pos) ?: return emptyList()
        return _chapters.value.filter { it.part == part }
    }

    private fun followChapter() {
        val here = chaptersHere()
        if (here.isEmpty()) {
            if (_chapterAt.value != -1) _chapterAt.value = -1
            return
        }
        val at = exoPlayer.currentPosition / 1000.0
        var found = here.first()
        for (chapter in here) {
            if (chapter.start <= at + 0.01 || chapter.offset <= at + 0.01) found = chapter else break
        }
        if (_chapterAt.value != found.index) _chapterAt.value = found.index
    }

    /** The chapter being heard, or null. */
    fun currentChapter(): Chapter? =
        _chapters.value.firstOrNull { it.index == _chapterAt.value }

    /**
     * One chapter back or forward, and whether there was one to move to.
     *
     * Back puts the playhead at the start of the chapter first and only leaves
     * it on a second press inside [RESTART_AFTER_MS] - the same rule "back" already
     * follows for a track, and the one a listener wants from a book: the usual
     * reason to press it is having missed the last minute.
     */
    private fun skipChapter(forward: Boolean): Boolean {
        val here = chaptersHere()
        if (here.isEmpty()) return false
        val current = currentChapter() ?: return false
        val at = here.indexOfFirst { it.index == current.index }
        if (at < 0) return false
        val into = exoPlayer.currentPosition / 1000.0 - current.offset

        if (!forward) {
            if (into > RESTART_AFTER_MS / 1000.0) {
                exoPlayer.seekTo((current.offset * 1000).toLong())
                return true
            }
            if (at == 0) return false
            exoPlayer.seekTo((here[at - 1].offset * 1000).toLong())
            return true
        }
        if (at + 1 >= here.size) return false
        exoPlayer.seekTo((here[at + 1].offset * 1000).toLong())
        return true
    }

    /**
     * Sends where the listener is, for an episode or a book part only.
     *
     * "Close enough to the end" is `min(30, duration * 5%)` and not a flat 30
     * seconds - the web app learned that the hard way: against a 70-minute
     * episode 30 s is nothing, against a 40-second book part it calls everything
     * past second ten finished. Seeking back out of the tail un-finishes it,
     * which is why the track is still followed after it was marked complete.
     */
    private fun reportProgress() {
        val track = _state.value.current ?: return
        if (!track.isSpoken) return
        val position = exoPlayer.currentPosition / 1000.0
        val duration = exoPlayer.duration.takeIf { it > 0 }?.div(1000.0) ?: track.duration
        if (duration <= 0) return
        if (progressTrack == track.id && kotlin.math.abs(position - progressSent) < PROGRESS_EVERY) return
        sendProgress(track, position, position >= duration - minOf(30.0, duration * 0.05))
    }

    /**
     * The spoken track [tick] last saw and where it stood. A transition has already moved the
     * playhead into the next item, so the part being left is flushed from here.
     */
    private class Heard(val track: Track, val position: Double, val duration: Double)
    private var heard: Heard? = null

    /** Flushes the part being left; [ended] when it played to its end. */
    private fun flushHeard(ended: Boolean) {
        val h = heard ?: return
        heard = null
        if (h.duration <= 0) return
        val position = if (ended) h.duration else h.position
        sendProgress(h.track, position, ended || position >= h.duration - minOf(30.0, h.duration * 0.05))
    }

    private fun sendProgress(track: Track, position: Double, done: Boolean, then: () -> Unit = {}) {
        progressTrack = track.id
        progressSent = position

        // Written onto the download first, and while online as well as offline.
        // A downloaded book that forgets its place the moment the network goes
        // is the whole reason to download one undone, and the row has to be
        // right *before* the connection is lost rather than from the next sync.
        library.store.applyProgress(track.id, position, done)
        val seq = pending.progress(track.id, position, done)
        write(listOf(seq), then) { api.setProgress(track.id, position, done) }
    }

    /** Places go out one after the other, or an older one could land on top of a mark made after it. */
    private val writeOrder = Mutex()

    /** Queued before it is sent, so a mark the server did not hear is not lost - see [PendingWrites.sendNow]. */
    private fun write(queued: List<Long>, then: () -> Unit = {}, send: suspend () -> Unit) {
        if (library.offline.value) return then()
        scope.launch {
            writeOrder.withLock {
                pending.sendNow(queued) {
                    try {
                        send()
                    } catch (error: ApiException) {
                        // Refused for good, so keeping it would only have it refused again.
                        if (!permanentRefusal(error.code)) throw error
                    }
                }
            }
            then()
        }
    }

    // --- "Als gehört markieren" -------------------------------------------------

    /** Where [markHeard] was pressed, for [takeBack]. */
    class HeardMark internal constructor(
        val track: Track,
        internal val positionMs: Long,
        internal val playing: Boolean,
        /** What the phone knew of the book before, part by part. */
        internal val before: List<Track>,
        /** The parts already behind the listener. */
        internal val behind: List<Int>,
    )

    private val _heardMarks = MutableStateFlow(0)

    /** Moves with every mark set or taken back, so a page that shows what was heard can ask again. */
    val heardMarks: StateFlow<Int> = _heardMarks.asStateFlow()

    /**
     * Marks the running episode, or the whole running book, as heard and goes on to what comes
     * after it, or stops. Null when nothing spoken is playing.
     */
    fun markHeard(): HeardMark? {
        val state = _state.value
        val track = state.current?.takeIf { it.isSpoken } ?: return null
        // Played out, it is marked already.
        if (exoPlayer.playbackState == Player.STATE_ENDED) return null
        val downloaded = library.store.snapshot.tracks.map { it.track }.filter { isSameWork(it, track) }
        val behind = state.order.take(state.pos).map { state.queue[it] }.filter { isSameWork(it, track) }.map { it.id }
        val mark = HeardMark(track, exoPlayer.currentPosition, exoPlayer.playWhenReady, downloaded, behind)
        if (track.audiobookId != null) sendBookHeard(track, true, then = ::marked)
        else sendProgress(track, track.duration, true, then = ::marked)
        // Leaving the place would otherwise write it down on top of the mark.
        heard = null

        wake()
        val after = state.afterWork()
        if (after != null) {
            pushHistory()
            exoPlayer.seekTo(after, (state.queue[state.order[after]].resumeAt * 1000).toLong())
        } else {
            // Where the queue stands once it has played out, so the next press of play starts over.
            val last = state.order.lastIndex
            exoPlayer.seekTo(last, (state.queue[state.order[last]].duration * 1000).toLong())
        }
        return mark
    }

    /** Takes the mark back and returns to where it was made, if that is still in the queue. */
    fun takeBack(mark: HeardMark) {
        val track = mark.track
        // The end of the book it stopped at is part of the mark; the place in anything else is not.
        heard = heard?.takeIf { !isSameWork(it.track, track) }
        if (track.audiobookId != null) {
            sendBookHeard(track, false)
            // That empties every part, and a later download would then start the book over.
            write(pending.heard(mark.behind, true)) { mark.behind.forEach { api.setProgress(it, 0.0, true) } }
            library.store.applyPlaces(mark.before)
        }
        sendProgress(track, mark.positionMs / 1000.0, false, then = ::marked)

        val state = _state.value
        val at = state.order.indexOfFirst { state.queue[it].id == track.id }
        if (at < 0) return
        wake()
        exoPlayer.seekTo(at, mark.positionMs)
        exoPlayer.playWhenReady = mark.playing
        startTicker()
    }

    private fun marked() {
        _heardMarks.value += 1
    }

    /**
     * The whole book in one request, as its own page does it. Without a server it is queued part by
     * part, for the parts this phone knows of.
     */
    private fun sendBookHeard(track: Track, heard: Boolean, then: () -> Unit = {}) {
        val book = track.audiobookId ?: return
        val rows = library.store.snapshot.tracks.map { it.track } + _state.value.queue
        val parts = rows.filter { it.audiobookId == book }.distinctBy { it.id }
        library.store.applyPlaces(parts.map { it.copy(position = 0.0, completed = heard, resumeAt = 0.0) })
        val base = Offline.baseOfKind(track.bookKind)
        write(pending.heard(parts.map { it.id }, heard), then) { api.setBookHeard(base, book, heard) }
    }

    private var listened = 0.0
    private var lastTick = -1.0
    private var reported = 0
    private var ticker: Job? = null

    /**
     * Spotify's rule, and the one the web client uses: a track counts after 30
     * seconds of real playback. A track shorter than that can never reach it,
     * so for those a third of the length is the mark. The server decides it from
     * the seconds (stats.js); this side only reports the moment it gets there.
     */
    private fun countThreshold(durationSeconds: Double): Double =
        if (durationSeconds < COUNT_AFTER) durationSeconds / 3.0 else COUNT_AFTER

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (true) {
                delay(TICK_MS)
                tick()
            }
        }
    }

    private fun tick() {
        val playing = exoPlayer.isPlaying
        val positionSec = exoPlayer.currentPosition / 1000.0
        heard = _state.value.current?.takeIf { it.isSpoken }?.let {
            Heard(it, positionSec, exoPlayer.duration.takeIf { d -> d > 0 }?.div(1000.0) ?: it.duration)
        }
        // A download that came or went changes which songs play from the phone.
        if (library.store.ids !== seenDownloads) {
            seenDownloads = library.store.ids
            refreshUpcoming()
        }
        _state.value = _state.value.copy(
            positionMs = exoPlayer.currentPosition,
            durationMs = exoPlayer.duration.takeIf { it > 0 } ?: 0,
            playing = !Util.shouldShowPlayButton(exoPlayer),
        )
        if (!playing) {
            lastTick = -1.0
            return
        }

        // The playhead as it moves, so closing the app and opening it again
        // comes back to the second the song was left at rather than to its
        // start. Every few seconds is enough: being wrong costs a handful of
        // seconds of music, where writing on every tick would touch storage
        // twice a second for the rest of the song. The comparison is absolute
        // on purpose - a jump *backwards* has to be written down too, or the
        // app reopens further along than it was left.
        if (abs(positionSec - savedPositionMs / 1000.0) >= SAVE_POSITION_EVERY) saveQueue()

        // Only a step that looks like ordinary playback counts. A larger one is
        // a seek, and seeking past 30 seconds must not count as having heard it.
        // Divided by the speed: an hour of a book at double speed is half an hour spent.
        if (lastTick >= 0) {
            val step = (positionSec - lastTick) / exoPlayer.playbackParameters.speed
            if (step > 0 && step < MAX_STEP) listened += step
        }
        lastTick = positionSec

        // Where the listener is in an episode or a book, and which chapter that
        // is. Both return at once unless something actually changed.
        reportProgress()
        followChapter()

        val track = _state.value.current ?: return
        val mark = countThreshold(track.duration.takeIf { it > 0 } ?: COUNT_AFTER)
        // Written after the first second, so a skip still counts as time.
        if (!playWritten && listened >= START_AFTER) {
            playWritten = true
            reported = listened.roundToInt()
            val id = track.id
            val seconds = listened
            val source = _state.value.sourceKey
            // Offline there is nobody to tell, and a request per song that can
            // only time out is worth not making - so the play is written down
            // instead and goes out with the next connection. It carries the
            // moment it happened, because the server would otherwise stamp it
            // on arrival and file a fortnight of holiday under one day.
            if (library.offline.value) {
                pendingPlay = playLog.record(id, reported, source, open = true)
            } else {
                val gen = playGen
                scope.launch {
                    runCatching { api.startPlay(id, seconds, source = source) }
                        .onSuccess {
                            // A play id arriving after the song changed belongs to no running play.
                            if (gen == playGen) playId = it.playId
                            if (seconds >= mark) onPlayCounted?.invoke()
                        }
                        .onFailure {
                            // Lost on the way: written down instead, like an offline play. A refusal
                            // from the server itself would only be refused again.
                            if (it is ApiException && !it.code.startsWith("http_5")) return@onFailure
                            val handle = playLog.record(id, seconds.roundToInt(), source, open = gen == playGen)
                            if (gen == playGen) pendingPlay = handle
                        }
                }
            }
        } else if (playId != null || pendingPlay != null) {
            val reaching = reported < mark && listened >= mark
            if (listened - reported >= REPORT_EVERY || reaching) {
                reportListening(if (reaching) onPlayCounted else null)
            }
        }
    }

    /**
     * Sends the running total for this play, or corrects it on the phone while
     * the play is one that has not been sent yet. [sent] runs once the server
     * has it.
     */
    private fun reportListening(sent: (() -> Unit)? = null) {
        val total = listened.roundToInt()
        if (total <= reported) return
        val pending = pendingPlay
        val id = playId
        reported = total
        when {
            pending != null -> playLog.update(pending, total)
            id != null -> scope.launch {
                runCatching { api.updatePlay(id, total.toDouble()) }.onSuccess { sent?.invoke() }
            }
        }
    }

    /**
     * Flushes the current play and starts counting fresh. Playing the same song
     * again is a second play, so this also runs on repeat-one and on both
     * restart paths of [previous].
     */
    private fun resetListening() {
        reportListening()
        pendingPlay?.let(playLog::close)
        playGen += 1
        playWritten = false
        playId = null
        pendingPlay = null
        listened = 0.0
        lastTick = -1.0
        reported = 0
    }

    // --- Persistence ----------------------------------------------------------
    // Coming back to what was playing is what the web app has had all along
    // (`public/js/player.js`), and the app had none of it: every start opened on
    // an empty player. The queue is a fact about this phone, so it lives in
    // SharedPreferences next to the two download switches and not on the
    // account - the same line the web app draws by keeping it in localStorage.

    private val store = Json { ignoreUnknownKeys = true }

    /**
     * False until [restoreQueue] has had its turn.
     *
     * Nothing may be written before then, or the empty player every start opens
     * with would overwrite the queue it is about to be given - and a start that
     * never gets past the login screen would throw it away for good.
     */
    private var persisting = false

    /** [persisting] for the screens: the full player may only close for an empty queue after this. */
    private val _queueRestored = MutableStateFlow(false)
    val queueRestored: StateFlow<Boolean> = _queueRestored.asStateFlow()

    /** Where the playhead stood when it was last written down. */
    private var savedPositionMs = 0L

    init {
        // Every queue change ends up in the state, so one collector catches all
        // of them - rather than a save() sprinkled through the ten methods that
        // move the queue, which is the shape the web app has and the one that
        // is easy to forget in the eleventh.
        scope.launch {
            _state
                .map { QueueKey(it.queue, it.order, it.pos, it.source, it.sourceKey) }
                .distinctUntilChanged()
                .collect { saveQueue() }
        }
        // Leaving Wi-Fi or switching the quality must reach the songs already queued.
        scope.launch { quality.streamQuality.collect { refreshUpcoming() } }
        scope.launch { merge(settings.levelling, settings.loudness).collect { renderers.relevel() } }
        scope.launch { settings.spokenSpeed.collect { applySpeed() } }
    }

    /**
     * Writes the queue down. Public because leaving the app is a moment worth
     * catching too, and only the activity knows about that one.
     */
    fun saveQueue() {
        if (!persisting) return
        val state = _state.value
        savedPositionMs = exoPlayer.currentPosition.coerceAtLeast(0)
        settings.playerQueue = if (state.queue.isEmpty()) null else store.encodeToString(
            SavedQueue.serializer(),
            SavedQueue(
                ids = state.queue.map { it.id },
                order = state.order,
                pos = state.pos,
                source = state.source,
                sourceKey = state.sourceKey,
                positionMs = savedPositionMs,
            ),
        )
    }

    /**
     * Puts the last queue back, **cued and not playing**. Spotify sets the song
     * up and waits for the button; a phone that starts singing because it was
     * unlocked is a different thing entirely.
     *
     * Runs once per app start, after the account is known, and is a no-op from
     * the second call on. Offline the songs come out of the download snapshot,
     * which is exactly the case the queue is worth keeping for.
     *
     * The stored `order` is a list of positions into the *old* queue. Songs
     * that did not come back - gone from the library, or not downloaded when
     * the app starts offline - are dropped from it and the rest keeps its
     * place; see [orderFor]. Same rule as the web.
     */
    suspend fun restoreQueue() {
        if (persisting) return
        val stored = runCatching {
            settings.playerQueue?.let { store.decodeFromString(SavedQueue.serializer(), it) }
        }.getOrNull()
        try {
            if (stored == null || stored.ids.isEmpty()) return
            val tracks = runCatching { library.queueTracks(stored.ids).tracks }.getOrNull().orEmpty()
            if (tracks.isEmpty()) return
            // Something was put on while the songs were fetched (a tap, the car), and that wins.
            if (_state.value.queue.isNotEmpty()) return

            val (order, pos, resumes) = stored.orderFor(tracks, _state.value.shuffle && tracks.none { it.isSpoken })
            val positionMs = if (resumes) stored.positionMs else 0

            _state.value = _state.value.copy(
                queue = tracks,
                order = order,
                pos = pos,
                source = stored.source,
                sourceKey = stored.sourceKey,
                positionMs = positionMs,
            )
            savedPositionMs = positionMs
            // Deliberately no `playWhenReady`: this cues the song up, it does
            // not start it.
            pushPlaylist(order.map { tracks[it] }, pos, positionMs)
        } finally {
            // Even a restore that found nothing has had its turn, or nothing
            // played afterwards would ever be written down either.
            persisting = true
            _queueRestored.value = true
        }
    }

    // --- Queue ----------------------------------------------------------------

    /** A missing file has no business in the queue - it cannot be played. */
    private fun playable(tracks: List<Track>) = tracks.filter { !it.missing }

    /** A queue in the order playback will follow, and where it starts. */
    data class Queued(val tracks: List<Track>, val startIndex: Int)

    /**
     * Plays a list from [startIndex]. The index is remapped onto the filtered
     * list, or clicking row 5 of a list with a missing row 2 would start the
     * wrong song.
     */
    /**
     * `startAtSeconds` is for spoken word: an episode or a book part is opened
     * *where it was left*, and a chapter tapped in a list is opened at its own
     * offset. Handing it to `setMediaItems` rather than seeking afterwards is
     * what stops the file being opened at zero and jumped a moment later.
     */
    fun playTracks(
        tracks: List<Track>,
        startIndex: Int = 0,
        source: String = "",
        sourceKey: String = "",
        startAtSeconds: Double = -1.0,
    ) {
        val queued = adoptQueue(tracks, startIndex, source, sourceKey)
        if (queued.tracks.isEmpty()) return
        val at = if (startAtSeconds >= 0) startAtSeconds
        else queued.tracks.getOrNull(queued.startIndex)?.resumeAt ?: 0.0
        pushPlaylist(queued.tracks, queued.startIndex, (at * 1000).toLong())
        exoPlayer.playWhenReady = true
    }

    /**
     * A collection put on from its "Zufällig" button.
     *
     * Nothing was tapped here, so no song has earned the front of the queue -
     * and that is the whole point: [adoptQueue] keeps the index it is given in
     * front while shuffling, so a fixed zero opened every random run of a genre
     * or an artist with the same song, the first row of the list. Only the rest
     * was random. The opener is drawn like every other position instead.
     *
     * Drawn from what can actually be played rather than from [tracks]: a
     * missing file is dropped from the queue, and drawing one would fall back to
     * the front of the list - exactly the song this is here to avoid.
     */
    fun shuffleTracks(tracks: List<Track>, source: String = "", sourceKey: String = "") {
        armShuffleFor(tracks, true)
        val list = playable(tracks)
        if (list.isEmpty()) return
        playTracks(list, list.indices.random(), source, sourceKey)
    }

    /**
     * The play button of a collection: this list, from the top or dealt out,
     * according to whether shuffle is **already** armed.
     *
     * The distinction from [shuffleTracks] is the whole of Spotify's rule and
     * the reason this exists. Shuffle there is a switch, not a verb: throwing it
     * arms the next thing you play and starts nothing by itself. Sonorus had it
     * as a second play button, so the one control that is supposed to be
     * harmless to try started the music every time it was touched.
     */
    fun playCollection(tracks: List<Track>, source: String = "", sourceKey: String = "") {
        val list = playable(tracks)
        if (list.isEmpty()) return
        // Shuffled, no song has earned the front of the queue - a fixed zero
        // would open every random run of an album with its first track and only
        // shuffle the rest.
        val start = if (_state.value.shuffle) list.indices.random() else 0
        playTracks(list, start, source, sourceKey)
    }

    /**
     * The same queue, but for a caller that hands the songs to ExoPlayer itself:
     * Android Auto, where the session sets the playlist the moment a row is
     * tapped. Only the app's own view of the queue is written here - pushing the
     * playlist as well would build it twice and prepare the player twice.
     *
     * The order it returns is the one that must be handed over: shuffle is a
     * rewritten order in this app, not a mode of ExoPlayer's, and the car has to
     * play the same order the phone would.
     */
    fun adoptQueue(
        tracks: List<Track>,
        startIndex: Int = 0,
        source: String = "",
        sourceKey: String = "",
    ): Queued {
        val list = playable(tracks)
        if (list.isEmpty()) return Queued(emptyList(), 0)
        val start = startIn(tracks, startIndex)

        history.clear()
        // A book or a podcast is never dealt out; the switch is hidden there.
        val shuffle = _state.value.shuffle && list.none { it.isSpoken }
        val order = if (shuffle) {
            // Keep the track that was clicked, spread everything else behind it -
            // and not with its own name first, which is the one repeat the spread
            // cannot see for itself. See [Shuffle].
            val rest = Shuffle.spread(
                items = list.indices.filter { it != start },
                avoid = Shuffle.artistOf(list[start]),
            ) { Shuffle.artistOf(list[it]) }
            listOf(start) + rest
        } else {
            list.indices.toList()
        }
        val pos = if (shuffle) 0 else start

        _state.value = _state.value.copy(
            queue = list, order = order, pos = pos, source = source, sourceKey = sourceKey,
        )
        resetListening()
        startTicker()
        return Queued(order.map { list[it] }, pos)
    }

    fun enqueue(tracks: List<Track>) {
        val list = playable(tracks)
        if (list.isEmpty()) return
        val state = _state.value
        val queue = state.queue + list
        val added = list.indices.map { state.queue.size + it }
        val order = state.order + added
        _state.value = state.copy(queue = queue, order = order)
        for (track in list) exoPlayer.addMediaItem(mediaItem(track))
        wake()
        if (state.pos < 0) {
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
            // Nothing named a list here: the queue was built by hand out of
            // single tracks, so it belongs to no page and every row marks
            // itself as playing from somewhere else. Which is what happened.
            _state.value = _state.value.copy(pos = 0, sourceKey = "")
            startTicker()
        }
    }

    /** Puts tracks right behind the running one. */
    fun playNext(tracks: List<Track>) {
        val list = playable(tracks)
        if (list.isEmpty()) return
        val state = _state.value
        if (state.pos < 0) return playTracks(list)
        val queue = state.queue + list
        val added = list.indices.map { state.queue.size + it }
        val order = state.order.toMutableList().apply { addAll(state.pos + 1, added) }
        _state.value = state.copy(queue = queue, order = order)
        list.forEachIndexed { i, track ->
            exoPlayer.addMediaItem(exoPlayer.currentMediaItemIndex + 1 + i, mediaItem(track))
        }
    }

    fun clearQueue() {
        resetListening()
        history.clear()
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        _state.value = _state.value.copy(
            queue = emptyList(), order = emptyList(), pos = -1,
            playing = false, source = "", sourceKey = "", positionMs = 0, durationMs = 0,
        )
        ticker?.cancel()
        ticker = null
    }

    /** Removes one entry of the play order without disturbing the rest. */
    fun removeFromQueue(orderIndex: Int) {
        val state = _state.value
        if (orderIndex !in state.order.indices || orderIndex == state.pos) return
        val order = state.order.toMutableList().apply { removeAt(orderIndex) }
        val pos = if (orderIndex < state.pos) state.pos - 1 else state.pos
        _state.value = state.copy(order = order, pos = pos)
        exoPlayer.removeMediaItem(orderIndex)
    }

    /**
     * Moves one entry of the play order, leaving the running track where it is.
     *
     * Only what is still to come can move: a move that landed on or before the
     * current position would push the running song into a past it has already
     * left, and the panel offers no handle there for the same reason. [from] and
     * [to] read as they do in `moveInQueue` in the web app - the entry is taken
     * out first and put back at [to] in the shortened list, which is what
     * `Player.moveMediaItem` does too, so the two lists stay in step.
     *
     * The position is read back off the new order rather than adjusted, because
     * the order *is* the answer to where the running track ended up.
     */
    fun moveInQueue(from: Int, to: Int) {
        val state = _state.value
        if (from == to || from !in state.order.indices || to !in state.order.indices) return
        if (from == state.pos || to <= state.pos) return
        val current = state.order.getOrNull(state.pos) ?: return
        val order = state.order.toMutableList().apply { add(to, removeAt(from)) }
        _state.value = state.copy(order = order, pos = order.indexOf(current))
        // Nothing around the running item is re-opened by this, so the sound
        // carries on - unlike a fresh setMediaItems, see [rearrangeAround].
        exoPlayer.moveMediaItem(from, to)
    }

    // --- Transport ------------------------------------------------------------

    fun play() {
        // Prepares after an error and starts over after the queue ended, where playWhenReady alone does nothing.
        Util.handlePlayButtonAction(exoPlayer)
        startTicker()
    }

    /** A player stopped by an error ignores seeks until it is prepared again. */
    private fun wake() {
        if (exoPlayer.playbackState == Player.STATE_IDLE && exoPlayer.mediaItemCount > 0) exoPlayer.prepare()
    }

    fun pause() {
        exoPlayer.playWhenReady = false
        reportListening()
        // Nothing moves after this, so the last position would otherwise stay
        // up to SAVE_POSITION_EVERY seconds stale for as long as it is paused.
        saveQueue()
    }

    // Not isPlaying: while buffering that is false, and the button would press play again.
    fun toggle() = if (Util.shouldShowPlayButton(exoPlayer)) play() else pause()

    fun next() {
        val state = _state.value
        if (state.order.isEmpty()) return
        wake()
        // Inside a book "next" means one chapter, not one file - there is only
        // ever the one file, so the old meaning had nothing to do. Running out
        // of chapters falls through to the queue, so a book of several parts
        // carries on into the next file instead of stopping dead.
        if (skipChapter(forward = true)) {
            resetListening()
            return
        }
        // Only a move goes into the history, or "back" would walk a song that never left.
        if (exoPlayer.hasNextMediaItem()) {
            pushHistory()
            exoPlayer.seekToNextMediaItem()
        } else if (state.repeat == "all" && state.current?.isSpoken != true) {
            pushHistory()
            // Wrapping around deals a fresh order while shuffled.
            if (state.shuffle) reshuffleFromStart() else exoPlayer.seekTo(0, 0)
        }
    }

    /**
     * Back either starts the track over or goes back to what played before, and
     * what "before" means depends on the mode. Shuffled it comes from the
     * history, because the queue re-deals its order when it wraps and the track
     * that played is anywhere but one position back. Without shuffle the play
     * order *is* the order on screen, so "before" is one step down it.
     *
     * The history is emptied whenever the order is re-dealt by hand, so right
     * after shuffle was switched on there is nothing behind the running song and
     * back can only start it over. That is deliberate: the songs before it were
     * picked in an order that no longer exists.
     *
     * [restartFirst] is the classic "first press restarts the song" rule, and
     * only the transport button keeps it. A wipe right over the artwork sets it
     * false and always leaves for the song before - a wipe is a page turn, and a
     * page turn that sometimes only scrolls the page back to the top reads as
     * the gesture having been missed. Spotify draws the same line.
     */
    fun previous(restartFirst: Boolean = true) {
        val state = _state.value
        if (state.order.isEmpty()) return
        wake()

        // More than three seconds in, the first press starts the track over. The
        // second press is then inside those three seconds and goes back for
        // real.
        // One chapter back, for the same reason "next" moves one forward.
        if (skipChapter(forward = false)) {
            resetListening()
            return
        }

        if (restartFirst && exoPlayer.currentPosition > RESTART_AFTER_MS) {
            resetListening()
            exoPlayer.seekTo(0)
            return
        }

        val target = if (state.shuffle && state.current?.isSpoken != true) popHistory(state.order) else state.pos - 1
        if (target == null || target < 0) {
            resetListening()
            exoPlayer.seekTo(0)
            return
        }
        resetListening()
        exoPlayer.seekTo(target, 0)
    }

    /**
     * Straight to one chapter of the running title.
     *
     * A chapter names the part it lies in and how far into it, so this is a
     * jump to that part and a seek - and where it is the part already playing,
     * only the seek, which keeps the file open.
     */
    fun playChapter(chapter: Chapter) {
        val state = _state.value
        val at = state.order.indexOf(chapter.part)
        if (at < 0) return
        val ms = (chapter.offset * 1000).toLong().coerceAtLeast(0L)
        if (chapter.part == state.order.getOrNull(state.pos)) {
            seekTo(ms)
            return
        }
        pushHistory()
        resetListening()
        wake()
        exoPlayer.seekTo(at, ms)
        exoPlayer.playWhenReady = true
        startTicker()
    }

    fun jumpTo(orderIndex: Int) {
        val state = _state.value
        if (orderIndex !in state.order.indices) return
        pushHistory()
        resetListening()
        wake()
        exoPlayer.seekTo(orderIndex, 0)
        exoPlayer.playWhenReady = true
        startTicker()
    }

    /**
     * Reopens the running track at the quality that is set now.
     *
     * A download is normally the file it is and nothing here re-fetches one -
     * unless the one-off exception names this very song, which is the one way
     * to ask for the original of something that lies here small.
     * `rearrangeAround` cannot help - the URI has changed, so the item really
     * does have to be built again - but the position and whether it was playing
     * are carried over, so the switch costs the buffer and nothing else.
     */
    fun reopenAtCurrentQuality() {
        val track = _state.value.current ?: return
        if (library.store.fileOf(track.id) != null && !quality.isExceptionFor(track.id)) return
        val at = exoPlayer.currentPosition.coerceAtLeast(0)
        val wasPlaying = exoPlayer.playWhenReady
        val index = exoPlayer.currentMediaItemIndex
        exoPlayer.replaceMediaItem(index, mediaItem(track))
        exoPlayer.seekTo(index, at)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = wasPlaying
    }

    /**
     * A jump of [byMs] from where the playhead is, clamped to the part.
     *
     * What the skip buttons do for spoken word: a chapter is not a track, and
     * stepping to the next file is not what "back" means in the middle of one.
     */
    fun skipBy(byMs: Long) {
        val duration = exoPlayer.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        seekTo((exoPlayer.currentPosition + byMs).coerceIn(0L, duration))
    }

    fun seekTo(ms: Long) {
        exoPlayer.seekTo(ms)
        // The rail is let go and drawn from the state again in the same frame,
        // so the new position has to be in it already - waiting for the next
        // tick lets the playhead snap back for half a second first.
        _state.value = _state.value.copy(positionMs = ms)
        // A seek is not listening; the counter carries on from the new spot.
        lastTick = -1.0
    }

    // --- Modes ----------------------------------------------------------------

    fun setShuffle(on: Boolean) {
        val state = _state.value
        // Spoken word keeps its order and only remembers the mode for the next music.
        if (state.order.isEmpty() || state.current?.isSpoken == true) {
            _state.value = state.copy(shuffle = on)
            if (!on) history.clear()
            applyRepeat()
            return
        }
        val current = state.order[state.pos]
        val order: List<Int>
        val pos: Int
        if (on) {
            val rest = Shuffle.spread(
                items = state.order.filter { it != current },
                avoid = Shuffle.artistOf(state.queue[current]),
            ) { Shuffle.artistOf(state.queue[it]) }
            order = listOf(current) + rest
            pos = 0
        } else {
            // Back to the order the tracks were added in - sorted from what is
            // in the play order, because rebuilding from `queue` would put
            // removed tracks back in.
            order = state.order.sorted()
            pos = order.indexOf(current)
        }
        // Either way the order has just been re-dealt, so the path walked before
        // it leads nowhere any more: "back" would look up a track that now sits
        // somewhere else entirely, jump there, and carry on with a completely
        // different set of songs behind it. Switching shuffle therefore starts a
        // fresh path - back restarts the running song until it has really moved
        // on, and after ten songs it walks those ten.
        history.clear()
        _state.value = state.copy(order = order, pos = pos, shuffle = on)
        rearrangeAround(order.map { state.queue[it] }, pos)
        applyRepeat()
    }

    /**
     * The switch for a list that is about to replace the queue. Dealing the old queue out
     * first, as [setShuffle] does, cost a second full rebuild of thousands of songs per tap.
     */
    fun armShuffleFor(tracks: List<Track>, on: Boolean) {
        if (_state.value.shuffle == on) return
        if (playable(tracks).isEmpty()) return setShuffle(on)
        _state.value = _state.value.copy(shuffle = on)
        history.clear()
        applyRepeat()
    }

    private fun reshuffleFromStart() {
        val state = _state.value
        // A new round must not open with the interpret the last one ended on.
        val last = state.order.getOrNull(state.pos)?.let { Shuffle.artistOf(state.queue[it]) }
        val order = Shuffle.spread(state.order, avoid = last) { Shuffle.artistOf(state.queue[it]) }
        _state.value = state.copy(order = order, pos = 0)
        // The new opener can be the song just heard, which the transition would take for a reopen.
        resetListening()
        pushPlaylist(order.map { state.queue[it] }, 0, 0)
        exoPlayer.playWhenReady = true
    }

    fun cycleRepeat() {
        val next = when (_state.value.repeat) {
            "off" -> "all"
            "all" -> "one"
            else -> "off"
        }
        setRepeat(next)
    }

    fun setRepeat(mode: String) {
        _state.value = _state.value.copy(repeat = mode)
        applyRepeat()
    }

    /**
     * ExoPlayer's repeat for the app's. Off while spoken word plays, whose switch is hidden; and
     * off for a shuffled "all", whose wrap deals a fresh order in [next] and at the end of the queue.
     */
    private fun applyRepeat() {
        val state = _state.value
        val mode = when {
            state.current?.isSpoken == true -> Player.REPEAT_MODE_OFF
            state.repeat == "one" -> Player.REPEAT_MODE_ONE
            state.repeat == "all" && !state.shuffle -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
        if (exoPlayer.repeatMode != mode) exoPlayer.repeatMode = mode
    }

    // --- Loudness and speed -----------------------------------------------------

    /** The queue can be older than the measurement, the downloads are asked again at every start. */
    private fun measured(track: Track): Track =
        if (track.loudness != null) track else library.store.entryOf(track.id)?.track ?: track

    /** Spoken word at the speed this phone is set to, music always at 1. */
    private fun speedOf(track: Track): Float = if (track.isSpoken) settings.spokenSpeed.value else 1f

    /** For the setting and a track opened by hand; one that follows by itself gets it from [SongRenderers]. */
    private fun applySpeed() {
        val speed = speedOf(_state.value.current ?: return)
        if (exoPlayer.playbackParameters.speed != speed) exoPlayer.setPlaybackSpeed(speed)
    }

    // --- Internals ------------------------------------------------------------

    private fun pushHistory() {
        val state = _state.value
        val current = state.order.getOrNull(state.pos) ?: return
        history.addLast(current)
        if (history.size > HISTORY_MAX) history.removeFirst()
    }

    /** The last played track still in the play order, as an index into it. */
    private fun popHistory(order: List<Int>): Int? {
        while (history.isNotEmpty()) {
            val at = order.indexOf(history.removeLast())
            if (at >= 0) return at
        }
        return null
    }

    /**
     * A downloaded song is played from the phone, always - not only when there
     * is no network. That is what makes a download worth having on a mobile
     * connection: the same song, and not a byte of data for it.
     */
    fun mediaItem(track: Track, artwork: Uri? = library.coverUrl(track.cover)?.toUri()): MediaItem {
        // The one-off beats the download. It is a deliberate "this song, in
        // full, now", and answering it out of a file that was fetched small
        // would be refusing it without saying so.
        val local = library.store.fileOf(track.id)
            ?.takeIf { !quality.isExceptionFor(track.id) }
        return MediaItem.Builder()
            .setUri(
                local?.let { Uri.fromFile(it) }
                    // Streamed at whatever this phone is set to. A download is
                    // never re-fetched for it: what is here is here, and the
                    // point of a download is that nothing is fetched twice.
                    // The policy, not the plain setting: on mobile data with
                    // "Lossless nur über WLAN" on, this is Opus even though the
                    // setting says original.
                    ?: api.streamUrl(track.id, quality.qualityFor(track.id)).toUri()
            )
            .setMediaId(track.id.toString())
            // Read back by [SongRenderers].
            .setTag(track)
            // Any type at all spares Media3 guessing one from the URI, which was 60 % of
            // `setMediaItems` for 12,000 songs. The extractor still sniffs the real format.
            .setMimeType(MimeTypes.AUDIO_UNKNOWN)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle(track.album.ifEmpty { null })
                    // The downloaded cover for the same reason: the notification
                    // draws artwork, and offline there is nothing to fetch.
                    .setArtworkUri(artwork)
                    .setTrackNumber(track.trackNo)
                    .setReleaseYear(track.year)
                    .build()
            )
            .build()
    }

    /** A whole queue. The artwork is looked up per cover: ten thousand songs share a few hundred. */
    fun mediaItems(tracks: List<Track>): List<MediaItem> {
        val artwork = HashMap<String?, Uri?>()
        return tracks.map { mediaItem(it, artwork.getOrPut(it.cover) { library.coverUrl(it.cover)?.toUri() }) }
    }

    /**
     * What [track] is really being heard as right now.
     *
     * Three cases, and they genuinely differ. A downloaded song is whatever it
     * was fetched as, which the index remembers - changing the setting later
     * does not reach back and change a file already on the phone. A streamed one
     * is what the server would serve for the current setting, worked out by the
     * same rule the server uses. And a song that is not playing at all has no
     * answer, so it gets the setting's own name.
     */
    fun servedQuality(track: Track): Quality {
        if (!quality.isExceptionFor(track.id)) {
            library.store.entryOf(track.id)?.let { return Quality.of(it.quality) }
        }
        return Quality.served(track, quality.qualityFor(track.id))
    }

    /** The download index [refreshUpcoming] last looked at; replaced, never changed, on every write. */
    private var seenDownloads: Set<Int>? = null

    /**
     * Points every queued item but the running one at the file or stream it should come from now.
     * The URI is baked in when an item is built, so a queue would otherwise keep asking for the
     * original on mobile data or open a download that was removed.
     */
    private fun refreshUpcoming() {
        val state = _state.value
        val running = exoPlayer.currentMediaItemIndex
        for (i in 0 until exoPlayer.mediaItemCount) {
            if (i == running) continue
            val track = state.queue.getOrNull(state.order.getOrNull(i) ?: continue) ?: continue
            val item = exoPlayer.getMediaItemAt(i)
            if (item.mediaId != track.id.toString()) continue
            val uri = item.localConfiguration?.uri?.toString()
            val local = library.store.isDownloaded(track.id) && !quality.isExceptionFor(track.id)
            val stale = if (local) uri?.startsWith("file:") != true
            else uri != api.streamUrl(track.id, quality.qualityFor(track.id))
            if (stale) exoPlayer.replaceMediaItem(i, mediaItem(track))
        }
    }

    private fun pushPlaylist(tracks: List<Track>, index: Int, positionMs: Long) {
        exoPlayer.setMediaItems(mediaItems(tracks), index, positionMs)
        exoPlayer.prepare()
    }

    /**
     * Lays a new play order over the running track without touching it.
     *
     * [pushPlaylist] would be the short way, but `setMediaItems` throws the
     * whole playlist away and builds it again - including the item playing right
     * now, which is then re-opened and buffered from scratch. That is a tenth of
     * a second of silence in the middle of a song, and on a phone it is exactly
     * the kind of gap you hear. Everything *around* the current item is replaced
     * instead: ExoPlayer keeps the one it is playing and the audio never stops.
     *
     * [tracks] is the full new order and [index] the place the running track
     * takes in it.
     */
    private fun rearrangeAround(tracks: List<Track>, index: Int) {
        val at = exoPlayer.currentMediaItemIndex
        val count = exoPlayer.mediaItemCount
        // Nothing to keep - only reachable if the playlist was never pushed.
        if (count == 0 || at >= count) return pushPlaylist(tracks, index, 0)
        exoPlayer.removeMediaItems(at + 1, count)
        exoPlayer.removeMediaItems(0, at)
        // Only the running track is left, and it sits at 0.
        if (index > 0) exoPlayer.addMediaItems(0, mediaItems(tracks.take(index)))
        exoPlayer.addMediaItems(mediaItems(tracks.drop(index + 1)))
    }

    /** The media id of the item last transitioned to. */
    private var openItem: String? = null

    private inner class PlayerListener : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // The part that is being left keeps its position, or a book of
            // several files would forget the boundary it just crossed. AUTO means
            // it played to its end, which nothing else reports as finished.
            flushHeard(ended = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
            progressTrack = null
            progressSent = 0.0
            // Repeat-one plays the same row again, which is a second play. The same song
            // reopened (quality switch, offline recovery) is still the one listen.
            val reopened = reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED &&
                mediaItem?.mediaId == openItem
            openItem = mediaItem?.mediaId
            if (!reopened) resetListening()
            val index = exoPlayer.currentMediaItemIndex
            // The next part of a book carries its own position, and an automatic
            // advance would otherwise start it at zero - the one place a book of
            // several files could still lose where the listener was. Only then:
            // a chapter or a part opened by hand names its own start.
            val next = _state.value.let { it.queue.getOrNull(it.order.getOrNull(index) ?: -1) }
            // A one-time lossless exception belongs to the song it was given
            // for and to nothing that follows it.
            quality.forgetExceptionUnless(next?.id)
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                next != null && next.isSpoken && next.resumeAt > 1.0 && exoPlayer.currentPosition < 1000
            ) {
                exoPlayer.seekTo((next.resumeAt * 1000).toLong())
            }
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                // An automatic advance still belongs in the history, or "back"
                // after a run of songs would have nothing to walk.
                val state = _state.value
                state.order.getOrNull(state.pos)?.let {
                    history.addLast(it)
                    if (history.size > HISTORY_MAX) history.removeFirst()
                }
            }
            _state.value = _state.value.copy(pos = index)
            applyRepeat()
            applySpeed()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) startTicker() else reportListening()
        }

        override fun onEvents(player: Player, events: Player.Events) {
            val showsPause = !Util.shouldShowPlayButton(exoPlayer)
            if (_state.value.playing != showsPause) _state.value = _state.value.copy(playing = showsPause)
            if (events.containsAny(
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_POSITION_DISCONTINUITY,
                )
            ) watchForStuck()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                reportListening()
                flushHeard(ended = true)
                // A shuffled "all" plays without ExoPlayer's repeat, so the wrap lands here.
                val state = _state.value
                if (state.repeat == "all" && state.shuffle && state.current?.isSpoken != true) {
                    pushHistory()
                    reshuffleFromStart()
                }
            }
            if (playbackState == Player.STATE_READY) {
                recoveries = 0
                failedInRow = 0
                audioSuspect = false
                _state.value = _state.value.copy(
                    durationMs = exoPlayer.duration.takeIf { it > 0 } ?: 0,
                )
            }
        }

        /**
         * The network went away mid-song.
         *
         * This used to surface as `Unable to resolve host "sonorus.flopsyan.eu"`
         * in the media notification, which is both ugly and useless: the phone
         * knows perfectly well that it has downloads, and Spotify in the same
         * situation simply carries on with them. So does this now.
         *
         * Three steps, in order. Tell the library the server is gone, so every
         * screen switches over and the banner appears rather than a list of
         * songs that cannot be opened. Then rebuild the queue out of what is
         * actually on the phone. Then keep playing where it makes sense to.
         *
         * A player error is **consumed** here rather than left standing:
         * ExoPlayer stays in its error state until something prepares it again,
         * and media3 shows that state in the notification. Recovering is what
         * takes it back off the lock screen.
         */
        override fun onPlayerError(error: PlaybackException) {
            // A running song whose playhead stands still: media3 reports it as a plain timeout.
            val frozen = (error.cause as? StuckPlayerException)?.stuckType == StuckPlayerException.STUCK_PLAYING_NO_PROGRESS
            if (frozen || isAudioOutputError(error.errorCode)) {
                retryAudio()
                return
            }
            val status = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            // A 404 is the server answering about one song: it is there, the file is not.
            if (status == 404 || !isNetworkError(error)) {
                skipUnplayable(error.errorCode, status)
                return
            }
            library.markUnreachable()

            // A guard against the obvious loop: recovering into another track
            // that also cannot be played would try forever. STATE_READY resets
            // it, so an ordinary drop-out costs one recovery and no more.
            if (recoveries >= MAX_RECOVERIES) {
                exoPlayer.playWhenReady = false
                return
            }
            recoveries += 1
            recoverOffline()
        }
    }

    private fun isNetworkError(error: PlaybackException): Boolean = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        -> true
        else -> false
    }

    /**
     * The phone gave out no audio output. That is not the song's fault and the next one would
     * fail the same way, so this one stays, is tried again, and stops with one message.
     */
    private fun retryAudio() {
        // Failed while paused: the next press of play prepares it again.
        if (!exoPlayer.playWhenReady) return
        val pause = audioRetry.failed(SystemClock.elapsedRealtime())
        if (pause == null) {
            exoPlayer.playWhenReady = false
            onFailure?.invoke(playbackMessage(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED, null))
            return
        }
        audioSuspect = true
        audioRetryJob?.cancel()
        audioRetryJob = scope.launch {
            delay(pause)
            if (exoPlayer.playWhenReady) wake()
        }
    }

    /**
     * A hanging audio system can block the player without any error. Only for files on the phone:
     * a stream that takes this long is usually just a slow connection.
     */
    private fun watchForStuck() {
        stuckJob?.cancel()
        val local = exoPlayer.currentMediaItem?.localConfiguration?.uri?.scheme == "file"
        if (!(local || audioSuspect) || !exoPlayer.playWhenReady || exoPlayer.playbackState != Player.STATE_BUFFERING) return
        stuckJob = scope.launch {
            delay(AudioRetry.STUCK_AFTER_MS)
            exoPlayer.stop()
            retryAudio()
        }
    }

    /**
     * Says why a song would not play and moves past it, as the web player does.
     * It used to stop without a word. Once every song in the queue has failed in
     * a row, skipping on would only go round in circles.
     */
    private fun skipUnplayable(errorCode: Int, httpStatus: Int?) {
        val title = _state.value.current?.title ?: "Dieser Song"
        onFailure?.invoke("„$title“: ${playbackMessage(errorCode, httpStatus)}")
        failedInRow += 1
        if (failedInRow < exoPlayer.mediaItemCount && exoPlayer.hasNextMediaItem()) {
            exoPlayer.seekToNextMediaItem()
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        } else {
            exoPlayer.playWhenReady = false
        }
    }

    /**
     * Carries on with what is on the phone after the network went.
     *
     * The running song keeps playing if it was downloaded - the same file, from
     * the second it stopped at. If it was being streamed, the queue moves on to
     * the next song that *is* here, because a queue that stops on the first
     * thing it cannot fetch is a queue that has ended.
     *
     * With nothing downloaded there is nothing to do but stop quietly. That is
     * not a failure to report: the phone has no network and no files, and a
     * message saying so is the banner the shell is already showing.
     */
    private fun recoverOffline() {
        val state = _state.value
        val here = state.order.filter { library.store.fileOf(state.queue[it].id) != null }
        if (here.isEmpty()) {
            exoPlayer.playWhenReady = false
            return
        }

        val current = state.order.getOrNull(state.pos)
        val keepCurrent = current != null && current in here
        val at = if (keepCurrent) here.indexOf(current) else {
            // The next downloaded song *after* where the queue stood, so the run
            // carries on forwards rather than jumping back to the top.
            here.indexOfFirst { state.order.indexOf(it) > state.pos }.takeIf { it >= 0 } ?: 0
        }
        val positionMs = if (keepCurrent) exoPlayer.currentPosition.coerceAtLeast(0) else 0

        _state.value = state.copy(order = here, pos = at)
        pushPlaylist(here.map { state.queue[it] }, at, positionMs)
        exoPlayer.playWhenReady = true
    }

    fun release() {
        reportListening()
        saveQueue()
        ticker?.cancel()
        exoPlayer.release()
    }

    private companion object {
        const val START_AFTER = 1.0
        const val COUNT_AFTER = 30.0
        const val REPORT_EVERY = 20
        /** Seconds between two position reports for spoken word. */
        const val PROGRESS_EVERY = 10.0
        const val RESTART_AFTER_MS = 3_000L
        const val HISTORY_MAX = 100
        const val TICK_MS = 500L
        /** A step this large is a seek, not playback. */
        const val MAX_STEP = 2.0
        /** Seconds of playback between two writes of the playhead. */
        const val SAVE_POSITION_EVERY = 5.0

        /**
         * One rescue per drop-out. More than that means the songs it is falling
         * back on cannot be played either, and trying again would be a loop.
         */
        const val MAX_RECOVERIES = 1
    }
}

/**
 * The queue as it is put away between two runs of the app.
 *
 * Track *ids* rather than tracks: a song can be renamed, re-rated or removed
 * from the library while the app is closed, and coming back with a stale copy
 * of it would be worse than asking for it again. The whole thing is one JSON
 * string in [Settings.playerQueue].
 */
@Serializable
internal data class SavedQueue(
    val ids: List<Int> = emptyList(),
    val order: List<Int> = emptyList(),
    val pos: Int = -1,
    val source: String = "",
    val sourceKey: String = "",
    val positionMs: Long = 0,
)

/**
 * Where [startIndex] of [tracks] lands once missing files are dropped. Counted rather than looked up
 * by id, or a list holding the same song twice starts at its first occurrence.
 */
internal fun startIn(tracks: List<Track>, startIndex: Int): Int {
    val wanted = tracks.getOrNull(startIndex) ?: return 0
    if (wanted.missing) return 0
    return tracks.take(startIndex).count { !it.missing }
}

/** Whether [a] belongs to the episode or the whole book [b] is, for a mark that covers all of it. */
internal fun isSameWork(a: Track, b: Track): Boolean =
    if (b.audiobookId != null) a.audiobookId == b.audiobookId else a.id == b.id

/** Where in the play order the first item stands that is not of the running work, or null. */
internal fun PlayerState.afterWork(): Int? {
    val running = current ?: return null
    return (pos + 1..order.lastIndex).firstOrNull { !isSameWork(queue[order[it]], running) }
}

/** [resumes] is false when the song that was playing did not come back, so its playhead means nothing. */
internal data class RestoredOrder(val order: List<Int>, val pos: Int, val resumes: Boolean)

/**
 * The stored order laid onto the [tracks] that came back: what is gone drops out, the rest keeps
 * its place. Falling back to the list's own order played a shuffled star list newest rating first.
 */
internal fun SavedQueue.orderFor(tracks: List<Track>, shuffle: Boolean): RestoredOrder {
    // The server and the downloads both answer in the order asked and only leave
    // songs out, so one walk tells where each old queue position landed.
    val moved = IntArray(ids.size) { -1 }
    var next = 0
    for (i in ids.indices) if (next < tracks.size && tracks[next].id == ids[i]) moved[i] = next++

    val fits = next == tracks.size &&
        order.all { it in ids.indices } && order.distinct().size == order.size
    val kept = if (fits) order.filter { moved[it] >= 0 } else emptyList()
    if (kept.isEmpty()) {
        val all = tracks.indices.toList()
        val dealt = if (shuffle) Shuffle.spread(all) { Shuffle.artistOf(tracks[it]) } else all
        return RestoredOrder(dealt, 0, false)
    }
    // Survivors before the old position: its song's new place, or the next one's if it is gone.
    val at = order.take(pos.coerceIn(0, order.size)).count { moved[it] >= 0 }
    val resumes = order.getOrNull(pos)?.let { moved[it] >= 0 } ?: false
    return RestoredOrder(kept.map { moved[it] }, at.coerceAtMost(kept.size - 1), resumes)
}

/**
 * What has to change before the queue is worth writing down again. The playhead
 * is deliberately not in it: it moves twice a second and has its own rule.
 *
 * The queue itself and not a list of its ids: from one tick to the next it is the
 * same object, which compares at once where a fresh list of ids was walked whole.
 */
private data class QueueKey(
    val queue: List<Track>,
    val order: List<Int>,
    val pos: Int,
    val source: String,
    val sourceKey: String,
)
