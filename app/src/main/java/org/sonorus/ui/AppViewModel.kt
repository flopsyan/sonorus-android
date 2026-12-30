package org.sonorus.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import org.sonorus.SonorusApp
import org.sonorus.data.ApiException
import org.sonorus.data.NO_SERVER
import org.sonorus.data.errorMessage
import org.sonorus.data.Library
import org.sonorus.data.LoudnessLevel
import org.sonorus.data.Quality
import org.sonorus.data.ReaderStyle
import org.sonorus.data.SonorusApi
import org.sonorus.data.formatLabel
import org.sonorus.data.serverAnswered
import org.sonorus.data.download.DownloadSync
import org.sonorus.data.download.Downloads
import org.sonorus.data.download.OfflineCollection
import org.sonorus.data.download.VideoDownloads
import org.sonorus.data.sync.PendingWrites
import org.sonorus.data.sync.TreeEdits
import org.sonorus.data.sync.WriteSync
import org.sonorus.data.model.Bootstrap
import org.sonorus.data.model.Lyrics
import org.sonorus.data.model.Playlist
import org.sonorus.data.model.PlaylistTree
import org.sonorus.data.model.Prefs
import org.sonorus.data.model.ResumeTile
import org.sonorus.data.model.SortPref
import org.sonorus.data.model.Track
import org.sonorus.data.model.TreeResponse
import org.sonorus.player.PlayerController
import org.sonorus.ui.theme.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement

/** Where the app is before it can show anything. */
sealed interface AppPhase {
    data object Starting : AppPhase
    data class NeedsLogin(val message: String = "") : AppPhase

    /**
     * Logged in, no server, and nothing downloaded to fall back on.
     *
     * Its own phase rather than [NeedsLogin], because it is not a login problem
     * and the login form cannot fix it. Showing that form here is the single
     * worst thing this app can do - it reads as "you have been logged out" on a
     * phone that is merely out of coverage, and it was the one failure Florian
     * called out as "darf niemals passieren".
     */
    data class OfflineEmpty(val message: String = "") : AppPhase

    data class Ready(val bootstrap: Bootstrap) : AppPhase
}

/** The stored theme name back as a mode; anything unknown is the default, Dunkel. */
internal fun themeOf(stored: String?): ThemeMode =
    ThemeMode.entries.firstOrNull { it.name.equals(stored, ignoreCase = true) } ?: ThemeMode.DARK

/**
 * The list a create just made, out of the tree it answered with. The newest of that name:
 * ids only grow (AUTOINCREMENT), and the first match added the song to an older namesake.
 */
internal fun newestNamed(tree: PlaylistTree, name: String): Int? =
    (tree.loose + tree.folders.flatMap { it.playlists }).filter { it.name == name }.maxOfOrNull { it.id }

/** A one-off message shown in a snackbar, like the web app's toasts. */
data class Toast(
    val text: String,
    val isError: Boolean = false,
    /** Puts a "Rückgängig" beside the text. */
    val undo: (() -> Unit)? = null,
    val id: Long = System.nanoTime(),
)

@UnstableApi
class AppViewModel : ViewModel() {

    private val app: SonorusApp get() = SonorusApp.instance
    val api: SonorusApi get() = app.api
    val player: PlayerController get() = app.player

    /**
     * Where the screens get their data. Not [api] directly: offline the same
     * answers come out of the downloads, and no screen has to know which.
     */
    val lib: Library get() = app.library
    val downloads: Downloads get() = app.downloads

    /** What was done without a server and is waiting to be sent. */
    private val pending: PendingWrites get() = app.pending
    private val writeSync: WriteSync get() = app.writeSync
    private val downloadSync: DownloadSync get() = app.downloadSync

    /**
     * How many offline edits are still waiting, for the line in Einstellungen.
     * Plays are not counted: nobody thinks of listening as an edit, and a number
     * that climbs while you simply listen would read as something being stuck.
     */
    private val _waiting = MutableStateFlow(0)
    val waitingWrites: StateFlow<Int> = _waiting.asStateFlow()

    private fun countWaiting() {
        _waiting.value = pending.edits
    }

    /** True while the app is working out of its downloads. */
    val offline: StateFlow<Boolean> get() = lib.offline

    /** Artwork, from this phone when it is here and from the server otherwise. */
    fun coverUrl(path: String?): String? = lib.coverUrl(path)

    private val json = Json { ignoreUnknownKeys = true }

    // A screen Android rebuilt while the music played on starts from what the last one
    // showed, not from a spinner: the process and the player never went away.
    private val _phase = MutableStateFlow(lastReady?.let { AppPhase.Ready(it) } ?: AppPhase.Starting)
    val phase: StateFlow<AppPhase> = _phase.asStateFlow()

    private val _toast = MutableStateFlow<Toast?>(null)
    val toast: StateFlow<Toast?> = _toast.asStateFlow()

    private val _theme = MutableStateFlow(themeOf(app.settings.theme))
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

    private val _loggingIn = MutableStateFlow(false)
    val loggingIn: StateFlow<Boolean> = _loggingIn.asStateFlow()

    /**
     * The server turned the stored password down. A login always stores a password, so a
     * session without one is this state carried over a restart.
     */
    private val _loginRejected = MutableStateFlow(app.session.isConfigured && app.session.password.isEmpty())
    val loginRejected: StateFlow<Boolean> = _loginRejected.asStateFlow()

    /** The last loaded bootstrap, kept so the sidebar can redraw after a change. */
    val bootstrap: Bootstrap? get() = (_phase.value as? AppPhase.Ready)?.bootstrap

    init {
        viewModelScope.launch { _phase.collect { lastReady = (it as? AppPhase.Ready)?.bootstrap } }
        start()
        // A finished play changes the star playlists and the home page, so the
        // shell reloads what it shows in the sidebar.
        player.onPlayCounted = { refreshQuietly() }
        player.onFailure = { say(it, isError = true) }
        // A phone that finds its server again picks up by itself.
        //
        // Watched on `offline` and not on the radio, which is the fix for the
        // banner that used to stay up until the app was restarted: the radio
        // never changed in that case, the *server* had come back, and nothing
        // was listening for that. `Library` now clears its own unreachable flag
        // - from a request that worked or from its own probe - and this is what
        // turns that into a screen that redraws.
        //
        // `drop(1)` skips the value the flow already holds; the start below has
        // just acted on it.
        viewModelScope.launch {
            lib.offline.drop(1).collect { offline ->
                if (!offline) start() else refreshQuietly()
            }
        }

        // The chapters of the book that is playing, fetched once per book - the
        // same "load it once and only when it changed" the lyrics follow per
        // song. The player cannot do this itself: it talks to ExoPlayer and to
        // the API, and which chapters a book has is a library question.
        viewModelScope.launch {
            player.state
                .map { it.current?.takeIf { t -> t.audiobookId != null } }
                .map { it?.audiobookId to (it?.bookKind ?: "") }
                .distinctUntilChanged()
                .collect { (bookId, kind) ->
                    if (bookId == null) {
                        player.setChapters(null, emptyList())
                        return@collect
                    }
                    val base = if (kind == "drama") "audiodramas" else "audiobooks"
                    // A book without its chapters is the book as it was before
                    // they existed: one long bar and its own title. Nothing here
                    // is worth an error message.
                    val chapters = runCatching { lib.book(base, bookId).book.chapters }
                        .getOrDefault(emptyList())
                    player.setChapters(bookId, chapters)
                }
        }
    }

    /**
     * Brings the app up.
     *
     * The order matters and is the point of the whole feature: **a phone with no
     * network never makes a request.** It reads the downloads and is on the
     * library, rather than sitting in a connect timeout and then offering a
     * login form for a server that is not there.
     *
     * The rule this now follows without exception: **while a session is stored,
     * the login screen is never shown.** It used to be shown for a genuine auth
     * failure, and that was too clever by half - a captive portal answering 401
     * to `/login` is indistinguishable from Sonorus doing it, and both ended
     * with the user thrown out on a ferry. A password that really has changed is
     * a rare, recoverable thing with an obvious cure (Abmelden under
     * Einstellungen); being locked out of your own downloads at sea is neither.
     *
     * So there are exactly three outcomes: the library from the server, the
     * library from the downloads, or - only when there is nothing downloaded at
     * all - [AppPhase.OfflineEmpty], which says what is wrong and offers to try
     * again rather than asking for a password nobody got wrong.
     */
    fun start() {
        viewModelScope.launch {
            if (!app.session.isConfigured) {
                // Nobody is logged in. The files on the phone are still the
                // user's, so if that is how they last chose to use it, that is
                // where they land - see [openDownloads].
                if (app.settings.downloadsOnly && hasDownloads) {
                    enterDownloads()
                    return@launch
                }
                _phase.value = AppPhase.NeedsLogin()
                return@launch
            }
            if (lib.offline.value) {
                fallBackToDownloads(reason = if (lib.manualOffline.value) "" else NO_SERVER)
                return@launch
            }
            // Only a cold start shows the spinner. Coming back from offline the
            // shell is already up and playing, and tearing it down for a moment
            // would throw the navigation away and blink the player bar.
            if (_phase.value !is AppPhase.Ready) _phase.value = AppPhase.Starting
            val account = try {
                lib.bootstrap()
            } catch (cancel: CancellationException) {
                // Not a failure and not a dead server - the scope went away. It
                // has to be rethrown rather than caught, or a `runCatching` here
                // would report the app's own teardown as a server that is gone.
                throw cancel
            } catch (error: Throwable) {
                // `markUnreachable` is what makes the next read take the
                // downloads instead of the server, and it has to have taken
                // effect before it runs - see [Library.offline]. It is the blunt
                // one on purpose: the read that just failed is the app's own
                // first request, so there is nothing left to confirm.
                lib.markUnreachable()
                noteRejected(error)
                fallBackToDownloads(reason = message(error))
                return@launch
            }
            applyBootstrap(account)
            syncWithServer()
        }
    }

    /**
     * Shows the library as it looks without a server, and says why once.
     *
     * [reason] empty means nothing is wrong that the user did not choose - the
     * manual offline switch needs no explanation, the banner in the shell says
     * it already.
     */
    private suspend fun fallBackToDownloads(reason: String) {
        if (!lib.hasSnapshot) {
            _phase.value = AppPhase.OfflineEmpty(reason.ifEmpty { NO_SERVER })
            return
        }
        val wasReady = _phase.value is AppPhase.Ready
        runCatching { applyBootstrap(lib.bootstrap()) }
            .onSuccess { if (!wasReady && reason.isNotEmpty()) say(OFFLINE_TOAST) }
            .onFailure {
                // The snapshot said there was an account and reading it still
                // failed, which leaves nothing to draw. Not a login problem
                // either, so still not the login form.
                _phase.value = AppPhase.OfflineEmpty(message(it))
            }
    }

    /**
     * Whether this phone has downloads to fall back on, login or no login.
     *
     * Read by the login screen, and the reason logging out does not take the
     * files: what is on the device belongs to the device. See [openDownloads].
     */
    val hasDownloads: Boolean get() = lib.store.snapshot.tracks.isNotEmpty()

    /**
     * Into the downloads without a login, the way Jellyfin does it.
     *
     * Florian's rule, and he meant it absolutely: **music that is already on the
     * phone plays, always.** A login is how the library is reached, not a lock
     * on files that have already been paid for and fetched.
     *
     * It is the offline switch that carries it, so nothing new can leak a
     * request: with no session stored there is nobody to ask anyway, and
     * [org.sonorus.data.download.Offline.bootstrap] already answers without an
     * account - a synthetic "Offline" user, the site's default name, and the
     * library derived from what is on the disk. Turning the switch off in
     * Einstellungen leads back to the login form by itself.
     */
    fun openDownloads() {
        app.settings.downloadsOnly = true
        viewModelScope.launch { enterDownloads() }
    }

    private suspend fun enterDownloads() {
        lib.setManualOffline(true)
        runCatching { lib.bootstrap() }
            .onSuccess { applyBootstrap(it) }
            .onFailure { _phase.value = AppPhase.OfflineEmpty(message(it)) }
    }

    /** Tries the server once more from the offline screen or the banner. */
    fun retryConnection() {
        lib.markReachable()
        start()
    }

    fun login(server: String, user: String, pass: String, onDone: (Boolean) -> Unit) {
        if (_loggingIn.value) return
        _loggingIn.value = true
        viewModelScope.launch {
            runCatching {
                api.login(server, user, pass)
                LoadCache.clear()
                app.settings.downloadsOnly = false
                lib.markReachable()
                // Through the library, not the API: this is the answer that gets
                // stored for the first offline start, and a phone that logged in
                // and then lost the network would otherwise have nothing at all
                // to fall back on.
                lib.bootstrap()
            }.onSuccess {
                _loginRejected.value = false
                _loggingIn.value = false
                applyBootstrap(it)
                onDone(true)
            }.onFailure {
                _loggingIn.value = false
                _phase.value = AppPhase.NeedsLogin(message(it))
                onDone(false)
            }
        }
    }

    /**
     * The stored password was turned down on a re-login. Forgetting it stops the automatic
     * re-login, which otherwise posted to `/login` every 20 s until the rate limit blocked
     * the phone; the cookie, the account and the downloads stay. See [loginRejected].
     */
    private fun noteRejected(error: Throwable) {
        if (error !is ApiException || error.code != "bad_login") return
        val session = app.session
        if (session.password.isNotEmpty()) session.store(session.serverUrl, session.username, "")
        _loginRejected.value = true
    }

    /**
     * The only thing that may take the stored account away, which is why it also
     * clears it here: [start] hands a phone with a snapshot straight into its
     * downloads and never asks for a password, so a logout that left the
     * snapshot behind would be undone by the next cold start.
     */
    fun logout() {
        viewModelScope.launch {
            app.settings.downloadsOnly = false
            player.clearQueue()
            ratings.clear()
            // Edits made under this account must not go up under the next one.
            pending.clear()
            drafts.clear()
            countWaiting()
            _loginRejected.value = false
            api.logout()
            LoadCache.clear()
            lib.store.forgetAccount()
            _phase.value = AppPhase.NeedsLogin()
        }
    }

    private fun applyBootstrap(data: Bootstrap) {
        _phase.value = AppPhase.Ready(data)
        // Asked here rather than in `init`, which is the fix for a picker that
        // insisted the server had no ffmpeg: at construction time nobody is
        // logged in yet, so the request came back 401 and the answer - false -
        // was then kept for the rest of the session. This runs after every
        // successful bootstrap, which is exactly when the question can be
        // answered, and it is cheap enough not to need a guard.
        loadQualitySupport()
        // Player settings live on the account so they follow to another device -
        // all but the volume, which is not applied here at all. It is the web
        // app's slider, and on a phone the loudness is the system's: multiplying
        // the two only made every song quiet with no control in the app to undo
        // it. See [org.sonorus.player.PlayerController].
        val p = data.prefs.player
        // Only a change: setting the same mode again re-deals a shuffled queue, and this runs
        // on every start and every time the server is found again.
        if (player.state.value.shuffle != p.shuffle) player.setShuffle(p.shuffle)
        player.setRepeat(p.repeat)
        // And the queue itself, which does not: it is a fact about this phone.
        // After the modes on purpose - shuffle has to be the one it was left on
        // before an order is laid over it. Once per start; the second call is a
        // no-op, and every path into here can be walked more than once.
        viewModelScope.launch { player.restoreQueue() }
    }

    /**
     * Everything that was waiting for a server, now that there is one.
     *
     * Runs after every successful bootstrap, which is both the app's start and
     * the moment it finds its way back - see the collector in `init`. The order
     * is not free: **the edits go up before the downloads are reconciled**, or
     * a song added to a playlist in a plane would be compared against a server
     * that has not heard about it yet and be deleted again on the spot.
     */
    private fun syncWithServer() {
        viewModelScope.launch {
            val sent = runCatching { writeSync.flush() }.getOrNull()
            countWaiting()
            settleDrafts()
            if (sent != null && sent.sent > 0) refreshQuietly()
            // A flush cut short by a passing error is tried again while online, not at the next start.
            if (sent?.stopped == true) launch {
                val later = writeSync.retryStopped { !lib.offline.value } ?: return@launch
                countWaiting()
                settleDrafts()
                if (later.sent > 0) refreshQuietly()
            }
            if (sent != null && sent.dropped > 0) {
                say(
                    "${Fmt.plural(sent.dropped, "Änderung", "Änderungen")} vom Server " +
                        "abgelehnt - vermutlich gibt es die Playlist nicht mehr.",
                    true,
                )
            }
            val changed = runCatching { downloadSync.reconcileAll() }.getOrNull() ?: return@launch
            if (changed.added > 0 && changed.removed > 0) {
                say("Downloads angeglichen: ${changed.added} dazu, ${changed.removed} entfernt.")
            } else if (changed.added > 0) {
                say("${Fmt.plural(changed.added, "Song", "Songs")} werden nachgeladen.")
            } else if (changed.removed > 0) {
                say("${Fmt.plural(changed.removed, "Download", "Downloads")} entfernt.")
            }
        }
    }

    /**
     * The collection on screen, against the list the screen has just loaded.
     *
     * The cheap half of the sync: no request, because the page already holds
     * what the server says. This is what makes an album or a playlist right the
     * moment it is opened rather than at the next start.
     */
    fun reconcileOnScreen(collection: OfflineCollection?, tracks: List<Track>) {
        if (collection == null || lib.offline.value) return
        viewModelScope.launch {
            val changed = downloadSync.apply(collection, tracks)
            if (changed.added > 0) say("${Fmt.plural(changed.added, "Song", "Songs")} werden nachgeladen.")
            if (changed.removed > 0) say("${Fmt.plural(changed.removed, "Download", "Downloads")} entfernt.")
        }
    }

    /** Reloads the sidebar numbers without flipping the screen to a spinner. */
    fun refreshQuietly() {
        viewModelScope.launch {
            runCatching { lib.bootstrap() }
                .onSuccess { _phase.value = AppPhase.Ready(it) }
                .onFailure { noteRejected(it) }
        }
    }

    /**
     * Says no to everything that would have to reach the server, and says why.
     * Every write goes through here: a rating handed out in a plane cannot be
     * kept, and a screen that pretends otherwise is worse than one that does not
     * take it.
     */
    private fun needsServer(): Boolean {
        if (!lib.offline.value) return false
        say("Offline - das geht erst wieder mit Verbindung.", true)
        return true
    }

    /** Runs [action] only with a server, and says why not otherwise - for edits a screen opens itself. */
    fun whenOnline(action: () -> Unit) {
        if (!needsServer()) action()
    }

    // --- Downloads ------------------------------------------------------------

    /**
     * Puts songs on this phone. Anything already here is skipped rather than
     * fetched twice, and a missing file is never queued - it cannot be played
     * online either.
     */
    fun download(tracks: List<Track>, words: DownloadWords = DownloadWords.SONGS) {
        if (needsServer()) return
        val fresh = tracks.filter { !it.missing && !downloads.store.isDownloaded(it.id) }
        if (fresh.isEmpty()) {
            say("Ist schon heruntergeladen.")
            return
        }
        downloads.add(fresh)
        say(
            when {
                !downloads.allowedNow -> "Wartet auf WLAN."
                fresh.size == 1 -> "Wird heruntergeladen."
                else -> "${Fmt.plural(fresh.size, words.one, words.many)} werden heruntergeladen."
            }
        )
    }

    /**
     * Takes named songs off the phone, and remembers that it was on purpose.
     *
     * The second half is what makes the button stick: a song of a downloaded
     * playlist would otherwise be fetched again by the next reconcile, which is
     * doing what it is for and looks exactly like a bug. Asking for the song
     * again - on its own or with its collection - takes the exclusion back.
     */
    fun removeDownloads(tracks: List<Track>) {
        val ids = tracks.map { it.id }
        downloads.store.exclude(ids)
        downloads.removeAll(ids)
        say(if (tracks.size == 1) "Download entfernt." else "${tracks.size} Downloads entfernt.")
    }

    /** A whole collection onto the phone, and kept in step with the server. */
    fun downloadCollection(
        collection: OfflineCollection,
        tracks: List<Track>,
        words: DownloadWords = DownloadWords.SONGS,
    ) {
        if (needsServer()) return
        val fresh = tracks.filterNot { it.missing }
        downloads.addCollection(collection, fresh)
        val missing = fresh.count { !downloads.store.isDownloaded(it.id) }
        say(
            when {
                !downloads.allowedNow -> "Wartet auf WLAN."
                missing == 0 -> "Ist schon heruntergeladen."
                missing == 1 -> "Wird heruntergeladen."
                else -> "${Fmt.plural(missing, words.one, words.many)} werden heruntergeladen."
            }
        )
    }

    /**
     * Gives a collection back. Only the songs nothing else holds really go -
     * one that also sits in a downloaded album or playlist stays.
     */
    fun removeCollection(collection: OfflineCollection, words: DownloadWords = DownloadWords.SONGS) {
        val kept = collection.trackIds.size - downloads.removeCollection(collection)
        say(
            when {
                kept > 0 -> "Download entfernt. ${Fmt.plural(kept, words.stays, words.stay)} - " +
                    "sie hängen noch woanders drin."
                else -> "Download entfernt."
            }
        )
    }

    /** A page's songs given back where no collection holds them; see [Downloads.removeLoose]. */
    fun removeLoose(tracks: List<Track>, words: DownloadWords = DownloadWords.SONGS) {
        val ids = tracks.map { it.id }
        val had = ids.count { downloads.store.isDownloaded(it) }
        val kept = had - downloads.removeLoose(ids)
        say(
            when {
                kept > 0 -> "Download entfernt. ${Fmt.plural(kept, words.stays, words.stay)} - " +
                    "sie hängen noch woanders drin."
                else -> "Download entfernt."
            }
        )
    }

    /**
     * Where a downloaded song is still held besides by hand, as "Album „X“". A download
     * of several star levels or genres names only the ones this song is in: all six
     * levels at once said nothing about where it hangs.
     */
    fun downloadHolders(track: Track): List<String> =
        downloads.store.holdersOf(track.id).map { c ->
            when {
                c.selection.size < 2 -> holderLabel(c)
                c.kind == "stars" -> holderLabel(c.copy(name = starLabel(starsOf(track))))
                c.kind == "genre" -> {
                    val own = c.name.split(", ").filter { it in track.genres }
                    holderLabel(if (own.isEmpty()) c else c.copy(name = own.joinToString(", ")))
                }
                else -> holderLabel(c)
            }
        }.distinct()

    /**
     * The download of what is playing, given back as a whole.
     *
     * A part of a book is never taken alone: the listener means the book, and
     * one part missing out of forty is a download nobody can use. A song and a
     * podcast episode are each one thing and go on their own.
     */
    fun removeWork(track: Track) {
        val bookId = track.audiobookId
        if (bookId == null) {
            removeDownloads(listOf(track))
            return
        }
        val kind = track.bookKind.ifEmpty { "book" }
        val collection = downloads.store.collectionOf(kind, listOf(bookId))
        if (collection != null) {
            removeCollection(collection, DownloadWords.PARTS)
            return
        }
        // Fetched part by part rather than as a whole - then what lies on the
        // phone is all there is to give back.
        val parts = downloads.store.snapshot.tracks
            .map { it.track }
            .filter { it.audiobookId == bookId }
        if (parts.isNotEmpty()) removeDownloads(parts)
    }

    fun clearDownloads() {
        videoDownloads.cancelAll()
        downloads.clear()
        say("Alle Downloads entfernt.")
    }

    // --- Films and series -------------------------------------------------------

    val videoDownloads: VideoDownloads get() = app.videoDownloads
    val videoDownloadQuality: StateFlow<String> get() = app.settings.videoDownloadQuality

    fun setVideoDownloadQuality(value: String) = app.settings.setVideoDownloadQuality(value)

    var videoFill: Boolean
        get() = app.settings.videoFill
        set(value) { app.settings.videoFill = value }

    /** A film or episode is open; set by the shell, read where the window size decides the layout. */
    var watching by mutableStateOf(false)

    fun downloadVideos(items: List<VideoDownloads.Item>) {
        if (items.isEmpty()) return
        videoDownloads.add(items)
        say(if (items.size == 1) "Wird heruntergeladen." else "${items.size} Folgen werden heruntergeladen.")
    }

    fun removeVideoDownload(videoId: Int) {
        videoDownloads.remove(videoId)
        say("Download entfernt.")
    }

    fun removeVideoDownloads(ids: List<Int>) {
        ids.forEach(videoDownloads::remove)
        say("Download entfernt.")
    }

    /** A season's cancel: what this run fetched of it goes, see [VideoDownloads.cancelRun]. */
    fun cancelVideoRun(ids: List<Int>) {
        val removed = videoDownloads.cancelRun(ids)
        say(
            when (removed) {
                0 -> "Download abgebrochen."
                1 -> "Download abgebrochen, 1 Folge wieder entfernt."
                else -> "Download abgebrochen, $removed Folgen wieder entfernt."
            }
        )
    }

    /** A video pref (subtitle language, autoplay): stored on the account like the web does. */
    fun saveVideoPref(key: String, value: JsonElement, apply: (Prefs) -> Prefs) {
        viewModelScope.launch { runCatching { api.setPref(key, value) } }
        bootstrap?.let { b -> _phase.value = AppPhase.Ready(b.copy(prefs = apply(b.prefs))) }
    }

    /**
     * Stops a running download and takes back what it fetched.
     *
     * Only what **this** run fetched - see [Downloads.cancelRun]. Anything that
     * was already on the phone stays, which is the difference between a cancel
     * and a wipe.
     */
    /**
     * Stops one song's download.
     *
     * Nothing is taken back, unlike [cancelDownloadRun]: what has been written
     * stays and the next attempt picks it up from there. One song is a small
     * enough thing that a half of it is worth keeping, and there is no run whose
     * songs would have to be told apart from what was already on the phone.
     */
    fun cancelDownload(track: Track) {
        downloads.cancel(track.id)
        say("Download abgebrochen.")
    }

    fun cancelDownloadRun() {
        val removed = downloads.cancelRun()
        say(
            when (removed) {
                0 -> "Download abgebrochen."
                1 -> "Download abgebrochen, 1 Song wieder entfernt."
                else -> "Download abgebrochen, $removed Songs wieder entfernt."
            }
        )
    }

    // --- Quality --------------------------------------------------------------
    // Per device, not per account: this phone on mobile data and the browser on
    // the LAN are the same login and want opposite things. See [Settings].

    val streamQuality: StateFlow<Quality> get() = app.settings.streamQuality
    val downloadQuality: StateFlow<Quality> get() = app.settings.downloadQuality

    // --- Reading --------------------------------------------------------------

    val readerStyle: StateFlow<ReaderStyle> get() = app.settings.readerStyle

    fun setReaderStyle(style: ReaderStyle) = app.settings.setReaderStyle(style)

    /**
     * Where the reader stopped.
     *
     * Fire and forget: a page turn must not wait for the network, and a lost
     * write costs the position of one page. The reader saves again when it is
     * left, which is the one that really has to land.
     */
    // --- Books that are taken along --------------------------------------------

    val ebookDownloads get() = app.ebookDownloads

    fun downloadEbook(book: org.sonorus.data.model.Ebook) {
        app.ebookDownloads.download(book)
        say("„${book.title}“ wird heruntergeladen.")
    }

    fun removeEbookDownload(book: org.sonorus.data.model.Ebook) {
        app.ebookDownloads.remove(book.id)
        say("„${book.title}“ ist nicht mehr auf dem Gerät.")
    }

    /** The measured page counts of a book, if this phone still has them. */
    fun storedReaderPages(bookId: Int, key: String): List<Int>? =
        app.settings.readerPages(bookId, key)

    fun storeReaderPages(bookId: Int, key: String, pages: List<Int>) =
        app.settings.setReaderPages(bookId, key, pages)

    /** Marks a book read, or unread, without moving the place it was left at. */
    suspend fun setEbookFinished(book: org.sonorus.data.model.Ebook, finished: Boolean) =
        lib.setEbookProgress(book.id, book.progress.doc, book.progress.ratio, finished)

    fun saveEbookProgress(id: Int, doc: Int, ratio: Double, finished: Boolean = false) {
        viewModelScope.launch {
            runCatching { lib.setEbookProgress(id, doc, ratio, finished) }
        }
    }

    /** What is really asked for, which on mobile data need not be what is set. */
    val servedStreamQuality: StateFlow<Quality> get() = app.quality.streamQuality

    /** Whether the original may be asked for at all on this connection. */
    val losslessAllowed: StateFlow<Boolean> get() = app.quality.losslessAllowed

    /** The one song that has been granted the original this once, if any. */
    val losslessException: StateFlow<Int?> get() = app.quality.exceptionFor

    val losslessWifiOnly: StateFlow<Boolean> get() = app.settings.losslessWifiOnly

    fun setLosslessWifiOnly(on: Boolean) {
        app.settings.setLosslessWifiOnly(on)
        // The running song keeps its stream on purpose: switching this must not
        // put a gap in the music. It applies to the next track, and to this one
        // as soon as anything else reopens it.
        say(if (on) "Original nur noch über WLAN." else "Original auch über mobile Daten.")
    }

    fun setDownloadsWifiOnly(on: Boolean) {
        downloads.setWifiOnly(on)
        say(if (on) "Downloads warten auf WLAN." else "Downloads laufen auch über mobile Daten.")
    }

    /**
     * Whether the server can serve anything but the original.
     *
     * Asked once and remembered. An instance without ffmpeg has one quality, and
     * a picker offering a second there would be a switch that does nothing.
     */
    private val _qualityReady = MutableStateFlow(false)
    val qualityReady: StateFlow<Boolean> = _qualityReady.asStateFlow()

    private fun loadQualitySupport() {
        // Offline the question cannot be asked, and the last answer is the best
        // one there is - so it is left alone rather than reset to false.
        if (lib.offline.value) return
        viewModelScope.launch {
            runCatching { api.quality() }.onSuccess { _qualityReady.value = it.ready }
        }
    }

    /**
     * Changing the stream quality applies to the **running song too**, not only
     * to the next one. A setting you have to skip a track to hear is a setting
     * nobody tries out; the position is carried over, so it costs the buffer.
     */
    fun setStreamQuality(quality: Quality) {
        // The one thing the picker may not do: pick the original on a metered
        // connection while it is meant to be Wi-Fi only. Said out loud rather
        // than silently ignored - a switch that does not move and does not
        // explain itself reads as broken.
        if (quality == Quality.ORIGINAL && !losslessAllowed.value) {
            say("Original ist auf WLAN beschränkt - mit mobilen Daten bleibt es bei Opus 128.", true)
            return
        }
        app.settings.setStreamQuality(quality)
        player.reopenAtCurrentQuality()
        say("Streamen: ${quality.label}")
    }

    /**
     * The download default. Deliberately does **not** touch anything already on
     * the phone: a song fetched as FLAC stays a FLAC, and this only decides what
     * the next download asks for.
     */
    fun setDownloadQuality(quality: Quality) {
        app.settings.setDownloadQuality(quality)
        say("Downloads: ${quality.label}")
    }

    val levelling: StateFlow<Boolean> get() = app.settings.levelling
    val loudness: StateFlow<LoudnessLevel> get() = app.settings.loudness

    fun setLevelling(on: Boolean) = app.settings.setLevelling(on)

    fun setLoudness(value: LoudnessLevel) = app.settings.setLoudness(value)

    /** How fast spoken word plays on this phone. */
    val spokenSpeed: StateFlow<Float> get() = app.settings.spokenSpeed

    fun setSpokenSpeed(value: Float) = app.settings.setSpokenSpeed(value)

    /** The check beside the transport: the running episode or the whole book is done with. */
    fun markHeard() {
        val mark = player.markHeard() ?: return
        val title = mark.track.book.ifEmpty { mark.track.title }
        say("„$title“ als gehört markiert.", undo = { player.takeBack(mark) })
    }

    /** The format [track] is really being heard in, for the player's indicator. */
    fun formatOf(track: Track): String = formatLabel(track, player.servedQuality(track))

    /**
     * Whether the chip under the transport opens its picker, and what it says
     * when it does not.
     *
     * It used to switch on the tap itself. A sheet with the choices in it is
     * what it is now - there are two of them today, and the moment there is a
     * third a toggle would have been the wrong shape all along.
     */
    /**
     * The original, for this one song, over mobile data.
     *
     * Deliberately not a setting and deliberately not sticky: it is bound to the
     * track id and the player drops it the moment anything else starts, so a
     * step forward and back means confirming again. The song is reopened at
     * once, or the exception would only take effect on the next one.
     */
    fun allowLosslessOnce() {
        val track = player.state.value.current ?: return
        app.quality.allowOnce(track.id)
        player.reopenAtCurrentQuality()
        say("Einmalig im Original - nur für diesen Song.")
    }

    fun qualityPickerBlocked(): String? =
        if (_qualityReady.value) null else "Dieser Server liefert nur das Original aus - dort ist kein ffmpeg installiert."

    /**
     * The quality a song lies here in, or null when it is not downloaded.
     *
     * What the picker needs to tell the truth about a downloaded song: it plays
     * from the phone, in this, and the one thing that can still be asked for is
     * the original, once.
     */
    fun downloadedQuality(track: org.sonorus.data.model.Track): Quality? =
        downloads.store.entryOf(track.id)?.let { Quality.of(it.quality) }

    /**
     * The user's own offline switch. Turning it off is also the way back after
     * the app fell offline by itself, so it re-reads the library either way.
     */
    fun setOfflineMode(on: Boolean) {
        // Turning it off is a request for the server, and on a phone with no
        // login that means the login form. Without this, `start` would put it
        // straight back into the downloads and there would be no way out.
        if (!on) app.settings.downloadsOnly = false
        lib.setManualOffline(on)
        start()
    }

    /** True while this phone is on its downloads with nobody logged in. */
    val downloadsOnly: Boolean get() = app.settings.downloadsOnly && !app.session.isConfigured

    /** Out of the downloads and back to the login form. */
    fun signIn() {
        app.settings.downloadsOnly = false
        lib.setManualOffline(false)
        _phase.value = AppPhase.NeedsLogin(
            if (_loginRejected.value) "Der Server hat das gespeicherte Passwort abgelehnt." else ""
        )
    }

    // --- Preferences ----------------------------------------------------------
    // `users.prefs` is the answer to every "das soll dauerhaft so bleiben", and
    // it lives on the account rather than on the device.

    val prefs: Prefs get() = bootstrap?.prefs ?: Prefs()

    fun savePlayerPrefs() {
        val s = player.state.value
        val value = json.encodeToJsonElement(
            org.sonorus.data.model.PlayerPrefs(
                // Carried over rather than read off the player: this client has
                // no volume of its own, and writing one back would reach across
                // and move the web app's slider.
                volume = prefs.player.volume,
                muted = prefs.player.muted,
                shuffle = s.shuffle,
                repeat = s.repeat,
            )
        )
        viewModelScope.launch { runCatching { api.setPref("player", value) } }
    }

    /** Tiles or a list for one collection. Stored on the account, like the web. */
    fun viewOf(collection: String): String =
        prefs.collectionView[collection]?.takeIf { it == "list" || it == "grid" } ?: "grid"

    fun saveView(collection: String, value: String) {
        val next = prefs.collectionView + (collection to value)
        viewModelScope.launch {
            runCatching { api.setPref("collectionView", json.encodeToJsonElement(next)) }
        }
        bootstrap?.let { b ->
            _phase.value = AppPhase.Ready(b.copy(prefs = b.prefs.copy(collectionView = next)))
        }
    }

    fun saveSort(key: String, sort: SortPref) {
        viewModelScope.launch { runCatching { api.setPref(key, json.encodeToJsonElement(sort)) } }
        // Keep the local copy in step so a screen reopened right away agrees.
        bootstrap?.let { b ->
            val next = when (key) {
                "albumSort" -> b.prefs.copy(albumSort = sort)
                "trackSort" -> b.prefs.copy(trackSort = sort)
                else -> b.prefs
            }
            _phase.value = AppPhase.Ready(b.copy(prefs = next))
        }
    }

    fun saveStatsRange(range: String) {
        viewModelScope.launch { runCatching { api.setPref("statsRange", JsonPrimitive(range)) } }
        bootstrap?.let { _phase.value = AppPhase.Ready(it.copy(prefs = it.prefs.copy(statsRange = range))) }
    }

    fun saveStatsMedia(media: String) {
        viewModelScope.launch { runCatching { api.setPref("statsMedia", JsonPrimitive(media)) } }
        bootstrap?.let { _phase.value = AppPhase.Ready(it.copy(prefs = it.prefs.copy(statsMedia = media))) }
    }

    fun setTheme(mode: ThemeMode) {
        app.settings.theme = mode.name.lowercase()
        _theme.value = mode
    }

    /**
     * Arms or disarms shuffle, and remembers it on the account like the player's
     * own switch does.
     *
     * **Starts nothing.** That is the whole point of the change: shuffle is a
     * setting, and the play button is what plays. See
     * [org.sonorus.player.PlayerController.playCollection].
     */
    fun toggleShuffle() {
        player.setShuffle(!player.state.value.shuffle)
        savePlayerPrefs()
    }

    /**
     * Play a whole collection from a page that carries its own shuffle switch.
     *
     * The switch belongs to the page and not to the player - see
     * [rememberShuffle] - so the player hears about it here, at the one moment
     * it can be acted on without surprising anybody. Merely looking at an album
     * while a shuffled playlist runs leaves that playlist shuffled.
     */
    fun playCollection(tracks: List<Track>, source: String, sourceKey: String, shuffle: Boolean?) {
        armShuffle(shuffle, tracks)
        player.playCollection(tracks, source, sourceKey)
    }

    /**
     * The same for one row: tapping a song is playing from this page too, so the
     * switch standing over the list has to mean the same thing for both.
     */
    fun playTracks(
        tracks: List<Track>,
        index: Int,
        source: String,
        sourceKey: String,
        shuffle: Boolean?,
    ) {
        armShuffle(shuffle, tracks)
        player.playTracks(tracks, index, source, sourceKey)
    }

    /** Null is a page with no switch of its own, which leaves the player alone. */
    private fun armShuffle(on: Boolean?, tracks: List<Track>) {
        if (on == null || player.state.value.shuffle == on) return
        player.armShuffleFor(tracks, on)
        savePlayerPrefs()
    }

    // --- Ratings --------------------------------------------------------------

    /**
     * What a rating looks like while the server has not confirmed it: the value
     * to *draw*, which is not always the value being written. Clearing a rating
     * keeps its stars on screen, pale, until the server agrees - a row that
     * empties on the tap has nothing left to show as waiting.
     *
     * Seeded from the queue on disk, so a rating given in a tunnel and still
     * unsent is pale after a restart too rather than claiming the full colour
     * for something only this phone knows.
     */
    private val drafts = mutableStateMapOf<Int, Int>().apply {
        for (write in pending.writes) if (write.kind == "rating") put(write.trackId, write.stars)
    }

    /**
     * Drafts whose write the queue has sent since: the server has them, so they are drawn in
     * full. Only the direct path in [rate] cleared its draft, so a rating that went up with a
     * flush stayed pale until the activity was rebuilt.
     */
    private fun settleDrafts() {
        val waiting = pending.writes.filter { it.kind == "rating" }.map { it.trackId }.toSet()
        for (id in drafts.keys.toList()) if (id !in waiting) drafts.remove(id)
    }

    /** The rating to draw for [track]: what this phone last set, else the row's. */
    fun starsOf(track: Track): Int = ratings[track.id] ?: drafts[track.id] ?: track.stars

    /** The same, but what the widget paints - see [drafts]. */
    fun starsShown(track: Track): Int = drafts[track.id] ?: starsOf(track)

    /** Whether that rating is still on its way to the server. */
    fun ratingWaiting(track: Track): Boolean = drafts.containsKey(track.id)

    /**
     * Clicking the rating a track already has clears it, exactly like the web
     * app. [onDone] carries the new value back so a list can redraw its row.
     *
     * The rating is written into the queue **first, always**, and only then
     * sent. It used to go into the queue only when the app already knew it was
     * offline, and "offline" here means the radio is down - not that the server
     * can be reached. So a rating given on a dying wifi took the other path,
     * failed, and was gone but for a toast; measured in the database that was
     * one or two lost per evening of rating, turning up unrated again days
     * later. Queue first costs one file write and cannot lose anything.
     */
    fun rate(trackId: Int, stars: Int, current: Int, onDone: (Int) -> Unit = {}) {
        val next = if (current == stars) 0 else stars
        val seq = pending.rate(trackId, next)
        downloads.store.applyRating(trackId, next)
        ratings[trackId] = next
        drafts[trackId] = if (next > 0) next else current
        onDone(next)
        countWaiting()
        if (lib.offline.value) {
            say("Bewertet - wird übertragen, sobald der Server wieder da ist.")
            return
        }
        viewModelScope.launch {
            runCatching { api.rate(trackId, next) }
                .onSuccess {
                    // A second rating of the same song replaces the first in the
                    // queue, so ours may no longer be the one that counts. Then
                    // the newer one owns the stars and this answer is stale.
                    val ours = pending.writes.any { w -> w.seq == seq }
                    pending.done(seq)
                    countWaiting()
                    if (!ours) return@onSuccess
                    // The server's answer, not `next` - it is the one that counts.
                    ratings[trackId] = it.stars
                    drafts.remove(trackId)
                    onDone(it.stars)
                    refreshQuietly()
                    // A star moves a song between the star playlists, so a
                    // downloaded one has to follow.
                    viewModelScope.launch { runCatching { downloadSync.rated(trackId, it.stars) } }
                }
                .onFailure {
                    // Nothing was lost - it is queued, and the stars stay pale
                    // until it goes up. Marking the server unreachable is what
                    // makes the next read use the downloads and the flush happen
                    // on the way back; without it every following rating would
                    // take this same path and fail the same way.
                    if (!serverAnswered(it)) lib.markUnreachable()
                    say("Bewertet - wird übertragen, sobald der Server wieder da ist.")
                }
        }
    }

    /**
     * Starts a random run through the library, like the button on the home page.
     *
     * With [unrated] it draws only from what has no star yet, which is the other
     * thing a random run is for: rating a library is a job done by ear, and
     * picking the next unrated song out of a list of a few thousand by hand is
     * the part that makes it stop happening.
     */
    fun shufflePlay(unrated: Boolean = false) {
        viewModelScope.launch {
            runCatching { lib.shuffle(unrated = unrated) }
                .onSuccess {
                    if (it.tracks.isEmpty()) {
                        say(if (unrated) "Alles ist bewertet." else "Hier gibt es nichts zum Abspielen.")
                    } else {
                        player.playTracks(
                            it.tracks,
                            0,
                            if (unrated) "Unbewertete" else "Zufall",
                            // A mix dealt by the server is no list on screen. Its own
                            // key is what lets "Weiterhören" offer it again.
                            if (unrated) "shuffle-unrated" else "shuffle",
                        )
                    }
                }
                .onFailure { say(message(it), true) }
        }
    }

    /**
     * "Weiterhören" on the home page: the list behind [tile] again, under its own key so it
     * stays the same tile. Mixed if the player is set to mix, from the top otherwise.
     */
    fun playResume(tile: ResumeTile) {
        when (tile.key) {
            "shuffle" -> return shufflePlay()
            "shuffle-unrated" -> return shufflePlay(unrated = true)
        }
        viewModelScope.launch {
            runCatching { resumeTracks(tile.key).filterNot { it.missing } }
                .onSuccess { list ->
                    when {
                        list.isEmpty() -> say("Hier gibt es nichts zum Abspielen.")
                        player.state.value.shuffle -> player.shuffleTracks(list, tile.title, tile.key)
                        else -> player.playTracks(list, 0, tile.title, tile.key)
                    }
                }
                .onFailure { say(message(it), true) }
        }
    }

    /** The keys are the routes of these lists, as the server hands them back. */
    private suspend fun resumeTracks(key: String): List<Track> {
        val parts = key.split('/')
        fun ids(at: Int) = parts[at].split(',').map(String::toInt)
        return when (parts[0]) {
            "albums" -> lib.album(parts[1].toInt()).album.tracks
            "playlists" -> lib.playlist(parts[1].toInt()).tracks
            "genres" -> lib.genre(ids(1)).genre.tracks
            "stars" -> lib.stars(ids(1)).tracks
            "tracks" -> lib.tracks(sort = prefs.trackSort.key, dir = prefs.trackSort.dir).tracks
            "artists" -> {
                val artist = lib.artist(parts[1].toInt()).artist
                when (parts.getOrNull(2)) {
                    "singles" -> artist.singles
                    "stars" -> ids(3).let { wanted -> artist.tracks.filter { it.stars in wanted } }
                    else -> artist.tracks
                }
            }
            else -> emptyList()
        }
    }

    /** A song the picked playlist already holds, waiting for "add it again?". */
    data class DuplicateAdd(val playlistId: Int, val trackId: Int, val playlistName: String)

    private val _duplicateAdd = MutableStateFlow<DuplicateAdd?>(null)
    val duplicateAdd: StateFlow<DuplicateAdd?> = _duplicateAdd.asStateFlow()

    /**
     * Adds a track to a playlist and refreshes the sidebar counts. A song that is
     * already there is asked about first; offline only a downloaded list can tell.
     */
    fun addToPlaylist(playlistId: Int, trackId: Int, playlistName: String) {
        if (lib.offline.value) {
            val held = downloads.store.collectionOf("playlist", listOf(playlistId))?.trackIds.orEmpty()
            if (trackId in held) _duplicateAdd.value = DuplicateAdd(playlistId, trackId, playlistName)
            else offlineAdd(playlistId, trackId, playlistName)
            return
        }
        viewModelScope.launch {
            runCatching { api.addToPlaylistIfNew(playlistId, listOf(trackId)) }
                .onSuccess {
                    if (it.duplicates.isNotEmpty()) {
                        _duplicateAdd.value = DuplicateAdd(playlistId, trackId, playlistName)
                    } else {
                        addedToPlaylist(playlistId, playlistName)
                    }
                }
                .onFailure { say(message(it), true) }
        }
    }

    fun addAgain() {
        val d = _duplicateAdd.value ?: return
        _duplicateAdd.value = null
        if (lib.offline.value) {
            offlineAdd(d.playlistId, d.trackId, d.playlistName)
            return
        }
        viewModelScope.launch {
            runCatching { api.addToPlaylist(d.playlistId, listOf(d.trackId)) }
                .onSuccess { addedToPlaylist(d.playlistId, d.playlistName) }
                .onFailure { say(message(it), true) }
        }
    }

    fun cancelAddAgain() {
        _duplicateAdd.value = null
    }

    private fun addedToPlaylist(playlistId: Int, playlistName: String) {
        say("Zu „$playlistName“ hinzugefügt.")
        refreshQuietly()
        playlistChanged(playlistId)
    }

    // --- Lyrics ---------------------------------------------------------------
    // The words come out of the audio file itself - nothing is looked up
    // anywhere - so a song either carries them or it does not. `hasLyrics` on
    // the track says which, and a track that has none is never asked about.

    private val _lyrics = MutableStateFlow(Lyrics())
    val lyrics: StateFlow<Lyrics> = _lyrics.asStateFlow()

    /** Which track [_lyrics] belongs to, so the same one is not fetched twice. */
    private var lyricsFor: Int? = null

    /**
     * Fetches the lyrics of [track], unless they are the ones already held.
     *
     * Only the full-screen player asks, and only while it is open: nothing else
     * shows them, and a request per track change in the background would be
     * paid for by a phone that never looks.
     */
    fun loadLyrics(track: Track?) {
        if (lyricsFor == track?.id) return
        lyricsFor = track?.id
        _lyrics.value = Lyrics()
        val id = track?.id ?: return
        if (!track.hasLyrics) return
        viewModelScope.launch {
            runCatching { lib.lyrics(id) }
                // A track change while the answer was on its way must not land
                // on the song that is playing now.
                .onSuccess { if (lyricsFor == id) _lyrics.value = it.lyrics }
        }
    }

    /** The write of [setLyricsOffset], so a slider does not send one per pixel. */
    private var offsetWrite: Job? = null

    /**
     * Moves the text of [trackId] against the music, in seconds and positive
     * for later. Clamped to +/-5 and rounded to a tenth here as well as on the
     * server, so the control cannot come to rest between two notches.
     *
     * The lyric held in [lyrics] is corrected at once and the request follows
     * half a second later: the whole point of the control is to be dragged
     * while the song runs, and the line under the light has to move with the
     * finger. The correction is a fact about the file, so it cannot be written
     * from a plane - the value is left alone offline rather than changed
     * locally and lost.
     */
    fun setLyricsOffset(trackId: Int, seconds: Double) {
        if (needsServer()) return
        val value = Math.round(seconds.coerceIn(-5.0, 5.0) * 10) / 10.0
        if (lyricsFor == trackId) _lyrics.value = _lyrics.value.copy(offset = value)
        offsetWrite?.cancel()
        offsetWrite = viewModelScope.launch {
            delay(500)
            runCatching { api.setLyricsOffset(trackId, value) }
                .onFailure { say("Versatz nicht gespeichert.", true) }
        }
    }

    /**
     * Says whether the words of a `.lrc` fit [trackId]. Fitting ones stay; the others
     * are gone at once, and whatever the file carries itself takes their place. The
     * files are dealt with later on the workstation - the server never writes music.
     */
    fun reviewLyrics(trackId: Int, fits: Boolean) {
        if (needsServer()) return
        viewModelScope.launch {
            runCatching { api.reviewLyrics(trackId, fits) }
                .onSuccess {
                    // A download keeps its own copy of the words, and it must not bring
                    // rejected ones back on the next flight.
                    lib.keepLyrics(trackId, it.lyrics)
                    if (lyricsFor == trackId) _lyrics.value = it.lyrics
                    say(if (fits) "Songtext vorgemerkt." else "Songtext entfernt.")
                }
                .onFailure { say(message(it), true) }
        }
    }

    // --- Playlist management --------------------------------------------------
    // Every one of these answers with the whole tree, so the sidebar is redrawn
    // from the server's answer rather than from a guess about what changed.

    /** The track waiting for a playlist to be picked, if any. */
    private val _pendingAdd = MutableStateFlow<Track?>(null)
    val pendingAdd: StateFlow<Track?> = _pendingAdd.asStateFlow()

    /**
     * Whether that picker may also create a list. The plus in the full screen
     * player says no: that button promises one decision - which list - and an
     * entry opening a second dialog on top of it is one step more than that.
     */
    private val _pendingAddCanCreate = MutableStateFlow(true)
    val pendingAddCanCreate: StateFlow<Boolean> = _pendingAddCanCreate.asStateFlow()

    fun askForPlaylist(track: Track, allowCreate: Boolean = true) {
        // No server needed any more: putting a song into a playlist is one of
        // the things that works offline and is sent later.
        _pendingAddCanCreate.value = allowCreate
        _pendingAdd.value = track
    }

    /** The single whose edit dialog is open, if any. */
    private val _editingSingle = MutableStateFlow<Track?>(null)
    val editingSingle: StateFlow<Track?> = _editingSingle.asStateFlow()

    fun editSingle(track: Track) {
        if (needsServer()) return
        _editingSingle.value = withEdits(track)
    }

    /** A single's edit as the server answered it; see [withEdits]. */
    fun singleSaved(track: Track) {
        editedSingles[track.id] = track
        refreshQuietly()
    }

    /**
     * [track] with the date, genres and cover this phone last saved for it. A row is a
     * snapshot that nothing refetches, so without this a second edit started from the old
     * values and sent them back.
     */
    fun withEdits(track: Track): Track {
        val e = editedSingles[track.id] ?: return track
        return track.copy(releaseDate = e.releaseDate, year = e.year, genres = e.genres, cover = e.cover)
    }

    fun closeSingleEditor() {
        _editingSingle.value = null
    }

    fun cancelAdd() {
        _pendingAdd.value = null
    }

    private fun withTree(onDone: () -> Unit = {}, block: suspend () -> TreeResponse) {
        if (needsServer()) return
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { answer ->
                    bootstrap?.let { _phase.value = AppPhase.Ready(it.copy(playlists = answer.tree)) }
                    onDone()
                }
                .onFailure { say(message(it), true) }
        }
    }

    /** The tree an answer already brought along, drawn without asking again. */
    fun applyPlaylistTree(tree: PlaylistTree) {
        bootstrap?.let { _phase.value = AppPhase.Ready(it.copy(playlists = tree)) }
    }

    /** A dynamic list needs no name and exists at once; [then] gets its id. */
    fun createDynamicPlaylist(then: (Int) -> Unit) {
        if (needsServer()) return
        viewModelScope.launch {
            runCatching { api.createDynamicPlaylist() }
                .onSuccess {
                    applyPlaylistTree(it.tree)
                    then(it.playlist.id)
                }
                .onFailure { say(message(it), true) }
        }
    }

    /** Keeps a dynamic list for good, under a name of its own. */
    fun keepPlaylist(id: Int, name: String, then: (Playlist) -> Unit) {
        if (needsServer()) return
        viewModelScope.launch {
            runCatching { api.keepPlaylist(id, name) }
                .onSuccess {
                    applyPlaylistTree(it.tree)
                    then(it.playlist)
                    say("Playlist gespeichert.")
                }
                .onFailure { say(message(it), true) }
        }
    }

    fun extendPlaylist(id: Int, then: (Playlist) -> Unit) {
        if (needsServer()) return
        viewModelScope.launch {
            runCatching { api.extendPlaylist(id) }
                .onSuccess {
                    applyPlaylistTree(it.tree)
                    then(it.playlist)
                }
                .onFailure { say(message(it), true) }
        }
    }

    /** Its filters changed, so a kept and downloaded dynamic list catches up. */
    fun dynamicChanged(id: Int) = playlistChanged(id)

    fun createPlaylist(name: String, folderId: Int? = null, then: (() -> Unit)? = null) {
        if (lib.offline.value) {
            createLocalPlaylist(name, folderId)
            then?.invoke()
            say("Playlist „$name“ angelegt - wird nachgetragen.")
            return
        }
        withTree(onDone = { then?.invoke(); say("Playlist „$name“ angelegt.") }) {
            api.createPlaylist(name, folderId)
        }
    }

    /**
     * A playlist that exists on this phone and nowhere else yet.
     *
     * Its id is negative and handed out by the queue, which is what lets songs
     * be put into it before any server has heard of it - see
     * [org.sonorus.data.sync.PendingWrites.localId]. When the create is finally
     * sent, the real id takes its place everywhere at once.
     */
    private fun createLocalPlaylist(name: String, folderId: Int?): Int {
        val id = pending.localId()
        pending.createPlaylist(id, name, folderId)
        downloads.store.rememberCollection(OfflineCollection(kind = "playlist", id = id, name = name))
        downloads.store.updateTree {
            TreeEdits.addPlaylist(it, Playlist(id = id, name = name, folderId = folderId))
        }
        countWaiting()
        refreshQuietly()
        return id
    }

    /**
     * Creates a playlist and puts the waiting track straight into it - the one
     * flow where a new list is never wanted empty.
     */
    fun createPlaylistWithTrack(name: String, track: Track) {
        // Closed now, not on the answer: the picker came back while the request ran.
        _pendingAdd.value = null
        if (lib.offline.value) {
            val id = createLocalPlaylist(name, null)
            offlineAdd(id, track.id, name)
            return
        }
        viewModelScope.launch {
            runCatching {
                val created = api.createPlaylist(name, null)
                val id = created.playlist?.id ?: newestNamed(created.tree, name)
                if (id != null) api.addToPlaylist(id, listOf(track.id))
                created
            }.onSuccess {
                say("Zu „$name“ hinzugefügt.")
                refreshQuietly()
            }.onFailure { say(message(it), true) }
        }
    }

    /** Counts renames from the drawer and the sheet, so an open playlist page reloads under its new name. */
    var playlistsRenamed by mutableIntStateOf(0)

    /** Deleted in this run, so the shell can close the page of one that is open. */
    val deletedPlaylists = mutableStateListOf<Int>()

    fun renamePlaylist(id: Int, name: String, then: () -> Unit = {}) {
        if (lib.offline.value) {
            pending.renamePlaylist(id, name)
            downloads.store.rememberCollection(
                downloads.store.collectionOf("playlist", listOf(id))?.copy(name = name)
                    ?: OfflineCollection(kind = "playlist", id = id, name = name)
            )
            downloads.store.updateTree { TreeEdits.renamePlaylist(it, id, name) }
            countWaiting()
            refreshQuietly()
            then()
            say("Umbenannt - wird nachgetragen.")
            return
        }
        withTree(then) { api.renamePlaylist(id, name) }
    }

    /** Online only: a favourite changes nothing that plays, so it is not worth a pending write. */
    fun setFavorite(kind: String, id: Int, favorite: Boolean, then: (Boolean) -> Unit) {
        if (needsServer()) return
        viewModelScope.launch {
            runCatching { api.setFavorite(kind, id, favorite) }
                .onSuccess {
                    then(it.favorite)
                    say(if (it.favorite) "Zu Favoriten hinzugefügt." else "Aus Favoriten entfernt.")
                }
                .onFailure { say(message(it), true) }
        }
    }

    fun pinPlaylist(id: Int, pinned: Boolean, then: () -> Unit = {}) =
        withTree(then) { api.pinPlaylist(id, pinned) }

    fun deletePlaylist(id: Int, after: () -> Unit = {}) {
        val then = { deletedPlaylists.add(id); after() }
        if (lib.offline.value) {
            pending.deletePlaylist(id)
            // The songs stay on the phone unless nothing else wants them - the
            // same rule as removing the download of a collection, because that
            // is what deleting a downloaded playlist is.
            downloads.store.collectionOf("playlist", listOf(id))?.let { downloads.removeCollection(it) }
            downloads.store.updateTree { TreeEdits.deletePlaylist(it, id) }
            countWaiting()
            refreshQuietly()
            then()
            say("Playlist gelöscht - wird nachgetragen.")
            return
        }
        withTree({ then(); say("Playlist gelöscht.") }) { api.deletePlaylist(id) }
    }

    fun createFolder(name: String) {
        if (lib.offline.value) {
            val id = pending.localId()
            pending.createFolder(id, name)
            downloads.store.updateTree { TreeEdits.addFolder(it, id, name) }
            countWaiting()
            refreshQuietly()
            say("Ordner „$name“ angelegt - wird nachgetragen.")
            return
        }
        withTree({ say("Ordner „$name“ angelegt.") }) { api.createFolder(name) }
    }

    fun renameFolder(id: Int, name: String) {
        if (lib.offline.value) {
            pending.renameFolder(id, name)
            downloads.store.updateTree { TreeEdits.renameFolder(it, id, name) }
            countWaiting()
            refreshQuietly()
            return
        }
        withTree { api.renameFolder(id, name) }
    }

    /** Deleting a folder keeps its playlists - they move to the top level. */
    fun deleteFolder(id: Int) {
        if (lib.offline.value) {
            pending.deleteFolder(id)
            downloads.store.updateTree { TreeEdits.deleteFolder(it, id) }
            countWaiting()
            refreshQuietly()
            say("Ordner gelöscht, die Playlists sind erhalten - wird nachgetragen.")
            return
        }
        withTree({ say("Ordner gelöscht, die Playlists sind erhalten.") }) { api.deleteFolder(id) }
    }

    fun movePlaylist(id: Int, folderId: Int?) {
        if (lib.offline.value) {
            pending.movePlaylist(id, folderId)
            downloads.store.updateTree { TreeEdits.movePlaylist(it, id, folderId) }
            countWaiting()
            refreshQuietly()
            return
        }
        withTree { api.movePlaylist(id, folderId) }
    }

    /**
     * Takes a song out of a playlist - and, if the playlist is downloaded, off
     * the phone with it.
     *
     * The whole track rather than its item id, because offline there may be no
     * item id at all: a song put into the list in a plane has no row on the
     * server yet.
     */
    fun removeFromPlaylist(playlistId: Int, track: Track, onDone: () -> Unit) {
        if (lib.offline.value) {
            offlineRemoveFromPlaylist(playlistId, track, onDone)
            return
        }
        val itemId = track.itemId?.toInt() ?: return
        viewModelScope.launch {
            runCatching { api.removeFromPlaylist(playlistId, itemId) }
                .onSuccess {
                    onDone()
                    refreshQuietly()
                    // The download follows the playlist: the song goes unless
                    // something else on this phone still holds it.
                    playlistChanged(playlistId)
                }
                .onFailure { say(message(it), true) }
        }
    }

    /** A playlist changed on the server, so its download has to catch up. */
    private fun playlistChanged(playlistId: Int) {
        if (lib.offline.value) return
        if (downloads.store.collectionOf("playlist", listOf(playlistId)) == null) return
        viewModelScope.launch {
            val changed = runCatching { downloadSync.reconcile("playlist", listOf(playlistId)) }
                .getOrNull() ?: return@launch
            if (changed.added > 0) say("${Fmt.plural(changed.added, "Song", "Songs")} werden geladen.")
            if (changed.removed > 0) say("${Fmt.plural(changed.removed, "Download", "Downloads")} entfernt.")
        }
    }

    // --- The same writes, without a server ------------------------------------
    //
    // Every one of these does the same two things: change what this phone shows
    // *now*, and write down what the server has to be told later. Doing only the
    // second would look like the app had swallowed the edit.

    private fun offlineAdd(playlistId: Int, trackId: Int, playlistName: String) {
        val queued = pending.addToPlaylist(playlistId, trackId)
        downloads.store.addToCollection(playlistId, trackId, playlistName)
        applyOfflineCount(playlistId)
        countWaiting()
        say(
            if (queued) "Zu „$playlistName“ hinzugefügt - wird nachgetragen."
            else "Zu „$playlistName“ hinzugefügt."
        )
    }

    /**
     * Takes a song out of a playlist without a server.
     *
     * The download goes with it when nothing else holds it - the same rule the
     * online path follows, and the reason it is worth having offline too: the
     * point of taking a song out of a downloaded playlist is usually the space.
     */
    private fun offlineRemoveFromPlaylist(playlistId: Int, track: Track, onDone: () -> Unit) {
        pending.removeFromPlaylist(playlistId, track.id, track.itemId?.toInt() ?: 0)
        downloads.store.removeFromCollection(playlistId, track.id)
        val key = OfflineCollection(kind = "playlist", id = playlistId).key
        if (!downloads.store.isHeld(track.id, exceptKey = key)) downloads.remove(track.id)
        applyOfflineCount(playlistId)
        countWaiting()
        onDone()
        say("Entfernt - wird nachgetragen.")
    }

    /** The sidebar count of a playlist that changed while there was no server. */
    private fun applyOfflineCount(playlistId: Int) {
        val songs = downloads.store.collectionOf("playlist", listOf(playlistId))?.trackIds.orEmpty()
            .mapNotNull { downloads.store.entryOf(it)?.track }
        downloads.store.updateTree {
            TreeEdits.setCount(it, playlistId, songs.size, songs.sumOf { t -> t.duration })
        }
        refreshQuietly()
    }

    // --- Messages -------------------------------------------------------------

    fun say(text: String, isError: Boolean = false, undo: (() -> Unit)? = null) {
        _toast.value = Toast(text, isError, undo)
    }

    fun clearToast() {
        _toast.value = null
    }

    /** What to put in front of somebody when something failed - see [errorMessage]. */
    fun message(error: Throwable): String = errorMessage(error)

    private companion object {
        const val OFFLINE_TOAST = "Offline - du hörst deine Downloads."

        /** What the last view model showed, kept for the life of the process like the player. */
        @Volatile var lastReady: Bootstrap? = null

        /**
         * The ratings handed out on this phone since the screens fetched their data.
         *
         * A [Track] is one immutable row of a server response, and nothing on a
         * screen refetches after a rating - so without this the star the user just
         * gave would be accepted by the server and still be drawn the old way, which
         * looks exactly like nothing happened. Refetching the whole list instead is
         * the wrong trade on a list of several hundred songs, and it would not help
         * the full player at all: its track comes from the playback queue, not from
         * a screen's load.
         *
         * So every place that draws a rating asks [starsOf] instead of reading the
         * row, and the map is what makes the answer current.
         *
         * Process-scoped like the queue it corrects: Android rebuilds the activity
         * behind a locked screen while the music plays on, and a map that went with
         * the old view model left the queue's unrated row to draw empty stars.
         */
        val ratings = mutableStateMapOf<Int, Int>()

        /** Process-scoped like [ratings], for the same rebuilt activity. */
        val editedSingles = mutableStateMapOf<Int, Track>()
    }
}
