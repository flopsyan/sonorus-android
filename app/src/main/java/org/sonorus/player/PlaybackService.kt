package org.sonorus.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import org.sonorus.MainActivity
import org.sonorus.SonorusApp
import org.sonorus.data.model.PlayerPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/**
 * A foreground service is what buys the native client its two real advantages
 * over the web app: playback that survives the app going to the background, and
 * a system notification Android draws itself - metadata, artwork, a progress
 * bar and prev/next - instead of one the browser decides how much of to grant.
 *
 * The player is the one from [SonorusApp], not a second one: service and UI
 * live in the same process, so the session wraps the player the screens are
 * already driving and the two can never drift apart.
 *
 * It is a **[MediaLibraryService] rather than a `MediaSessionService`**, which
 * is the whole of Android Auto: a session only answers transport commands, a
 * library session also lets a controller browse. The car is then just another
 * controller of the same player - what it starts shows up in the app's queue,
 * and what the app plays shows up in the car.
 */
private val SHUFFLE = SessionCommand("org.sonorus.SHUFFLE", Bundle.EMPTY)
private val REPEAT = SessionCommand("org.sonorus.REPEAT", Bundle.EMPTY)

/**
 * Prev/next from outside the app (lock screen, notification, headset, car) go through
 * [PlayerController], so they walk the same history as the app's own buttons. Sent
 * straight to ExoPlayer they left it behind, and the app's Zurück then jumped forward.
 */
@UnstableApi
private class SessionPlayer(
    private val controller: PlayerController,
    /** Writes the modes to the account after a controller outside the app changed them. */
    private val modesChanged: () -> Unit,
) : ForwardingPlayer(controller.exoPlayer) {
    override fun seekToPrevious() = controller.previous()
    override fun seekToPreviousMediaItem() = controller.previous(restartFirst = false)
    override fun seekToNext() = controller.next()
    override fun seekToNextMediaItem() = controller.next()

    // A car or the Assistant would otherwise switch ExoPlayer's own shuffle, which the app keeps off.
    // Only a change: setting shuffle again re-deals the queue.
    override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) {
        if (controller.state.value.shuffle == shuffleModeEnabled) return
        controller.setShuffle(shuffleModeEnabled)
        modesChanged()
    }

    override fun getShuffleModeEnabled() = controller.state.value.shuffle

    override fun setRepeatMode(repeatMode: Int) {
        controller.setRepeat(
            when (repeatMode) {
                Player.REPEAT_MODE_ALL -> "all"
                Player.REPEAT_MODE_ONE -> "one"
                else -> "off"
            }
        )
        modesChanged()
    }
}

@UnstableApi
class PlaybackService : MediaLibraryService() {

    private lateinit var app: SonorusApp
    private lateinit var tree: MediaBrowseTree
    private var mediaSession: MediaLibrarySession? = null

    /** Browsing is I/O, and the callbacks have to answer without blocking. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        app = application as SonorusApp
        tree = MediaBrowseTree(app.library)
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        mediaSession = MediaLibrarySession.Builder(this, SessionPlayer(app.player, ::saveModes), LibraryCallback())
            .setSessionActivity(openApp)
            // Artwork has to come through the same OkHttp client as everything
            // else, and for the same reason the stream does: `/covers` needs the
            // session cookie, and the stock loader sends none. `DefaultDataSource`
            // on top so a downloaded cover is read straight off the phone.
            .setBitmapLoader(
                DataSourceBitmapLoader.Builder(this)
                    .setDataSourceFactory(
                        DefaultDataSource.Factory(this, OkHttpDataSource.Factory(app.api.client))
                    )
                    .build()
            )
            .build()
        followPlayer()
    }

    /**
     * Swaps the notification's two skip buttons for what is playing.
     *
     * Spoken word gets the same fifteen seconds the app's own players show, and
     * music keeps prev/next. The notification was the one surface still stepping
     * whole **files**: a press in the middle of a book landed in the next part.
     *
     * The buttons are bound to `COMMAND_SEEK_BACK`/`COMMAND_SEEK_FORWARD`, which
     * is the only kind of skip a controller outside the app can ask for - the
     * fifteen seconds themselves are the player's own seek increments, set in
     * [PlayerController]. A button in `SLOT_BACK` or `SLOT_FORWARD` replaces the
     * default one there, so music keeps prev/next as long as its own buttons stay
     * out of those two slots.
     *
     * Music gets shuffle and repeat instead, in the two slots Android keeps for an
     * app's own buttons and draws either side of prev / bar / next - the order the
     * full player has. Session commands rather than ExoPlayer's shuffle, which is
     * off: the shuffled order is the controller's own.
     */
    private fun followPlayer() {
        scope.launch {
            app.player.state
                .map { Triple(it.current?.isSpoken == true, it.shuffle, it.repeat) }
                .distinctUntilChanged()
                .collect { (spoken, shuffle, repeat) ->
                    mediaSession?.setMediaButtonPreferences(
                        if (spoken) skipButtons else modeButtons(shuffle, repeat)
                    )
                }
        }
    }

    private fun modeButtons(shuffle: Boolean, repeat: String) = listOf(
        CommandButton.Builder(if (shuffle) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF)
            .setSessionCommand(SHUFFLE)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .setDisplayName("Zufall")
            .build(),
        CommandButton.Builder(
            when (repeat) {
                "all" -> CommandButton.ICON_REPEAT_ALL
                "one" -> CommandButton.ICON_REPEAT_ONE
                else -> CommandButton.ICON_REPEAT_OFF
            }
        )
            .setSessionCommand(REPEAT)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .setDisplayName("Wiederholen")
            .build(),
    )

    /**
     * Onto the account like the app's own switches, or the next start would put the
     * old mode back. Volume and mute are carried over from the stored account, as in
     * `AppViewModel.savePlayerPrefs`; without one nothing is written rather than a default.
     */
    private fun saveModes() {
        val s = app.player.state.value
        val account = app.library.store.snapshot.account ?: return
        val modes = account.prefs.player.copy(shuffle = s.shuffle, repeat = s.repeat)
        // Onto the stored account as well, or an offline start puts the old mode back.
        app.library.store.rememberAccount(account.copy(prefs = account.prefs.copy(player = modes)))
        val value = Json.encodeToJsonElement(PlayerPrefs.serializer(), modes)
        scope.launch { runCatching { app.api.setPref("player", value) } }
    }

    /** Media3 ships a glyph that says 15, so nothing here has to be drawn. */
    private val skipButtons by lazy {
        listOf(
            CommandButton.Builder(CommandButton.ICON_SKIP_BACK_15)
                .setPlayerCommand(Player.COMMAND_SEEK_BACK)
                .setSlots(CommandButton.SLOT_BACK)
                .setDisplayName("15 Sekunden zurück")
                .build(),
            CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_15)
                .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
                .setSlots(CommandButton.SLOT_FORWARD)
                .setDisplayName("15 Sekunden vor")
                .build(),
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaSession

    /**
     * Swiping the notification away with nothing playing should end the service
     * rather than leave a dead card standing.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        // playWhenReady stays true after the queue ended or failed, so the state is asked too.
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0 ||
            player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE
        ) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        // The player belongs to the application and outlives this service, so
        // only the session is released here.
        scope.cancel()
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {

        // The two mode buttons are session commands, and a controller only gets the
        // ones it is handed here - the notification included.
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                        .add(SHUFFLE)
                        .add(REPEAT)
                        .build()
                )
                .build()

        /**
         * A headset's next and previous in spoken word go to the chapters. A single-file book has
         * no next item, so media3 would refuse the key before it reached [SessionPlayer].
         */
        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            if (key == null || app.player.state.value.current?.isSpoken != true) {
                return super.onMediaButtonEvent(session, controllerInfo, intent)
            }
            when (key.keyCode) {
                KeyEvent.KEYCODE_MEDIA_NEXT -> if (key.action == KeyEvent.ACTION_DOWN) app.player.next()
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (key.action == KeyEvent.ACTION_DOWN) app.player.previous()
                else -> return super.onMediaButtonEvent(session, controllerInfo, intent)
            }
            return true
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                SHUFFLE.customAction -> app.player.setShuffle(!app.player.state.value.shuffle)
                REPEAT.customAction -> app.player.cycleRepeat()
                else -> return super.onCustomCommand(session, controller, customCommand, args)
            }
            saveModes()
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(tree.root(), params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = answer {
            LibraryResult.ofItemList(tree.children(parentId).page(page, pageSize), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = answer {
            tree.item(mediaId)?.let { LibraryResult.ofItem(it, null) }
                ?: LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
        }

        /**
         * A voice search, and the one browsing path that answers in two steps:
         * the car is told how many results there are and asks for them after.
         */
        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = answer {
            val hits = tree.search(query)
            session.notifySearchResultChanged(browser, query, hits.size, params)
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = answer {
            LibraryResult.ofItemList(tree.search(query).page(page, pageSize), params)
        }

        /**
         * A row was tapped in the car. What arrives is the media id and nothing
         * else, so the song has to be looked up - and with it the list it was
         * listed in, because tapping the third song of an album has to play the
         * album from the third song, exactly as it does on the phone.
         *
         * [PlayerController.adoptQueue] writes the app's own queue and hands
         * back the order; the session puts that order into ExoPlayer itself.
         */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val picked = mediaItems.getOrNull(if (startIndex == C.INDEX_UNSET) 0 else startIndex)
            val leaf = picked?.mediaId?.let(MediaIds::parse)
            val query = picked?.requestMetadata?.searchQuery
            // The items a controller sends carry no URI, so handing them back would crash
            // the player; a failed future makes media3 drop the request instead.
            if (leaf == null && query == null) return Futures.immediateFailedFuture(UnsupportedOperationException())

            val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            scope.launch {
                val queued = runCatching {
                    if (leaf != null) {
                        val (parent, trackId) = leaf
                        val list = tree.tracksFor(parent, trackId)
                        val at = list.indexOfFirst { it.id == trackId }
                        // The browse ids *are* the app's routes (`albums/7`), so
                        // the node a song was tapped under is already the key the
                        // screens compare against - put an album on in the car and
                        // its page on the phone marks it as playing from there.
                        if (at >= 0) app.player.adoptQueue(list, at, tree.label(parent), parent)
                        else app.player.adoptQueue(app.library.tracksByIds(listOf(trackId)).tracks)
                    } else {
                        // "Play music" with nothing named asks for something to be put on.
                        val node = if (query.isNullOrBlank()) MediaIds.SHUFFLE
                        else MediaIds.SEARCH.also { tree.search(query) }
                        app.player.adoptQueue(tree.tracksOf(node), 0, tree.label(node), node)
                    }
                }.getOrNull()
                if (queued == null || queued.tracks.isEmpty()) {
                    future.setException(UnsupportedOperationException())
                } else {
                    future.set(
                        MediaSession.MediaItemsWithStartPosition(
                            app.player.mediaItems(queued.tracks),
                            queued.startIndex,
                            // An episode opens where it was left, as on the phone.
                            ((queued.tracks.getOrNull(queued.startIndex)?.resumeAt ?: 0.0) * 1000).toLong(),
                        )
                    )
                }
            }
            return future
        }
    }

    /**
     * Runs a browsing answer off the callback thread. A failure is an ordinary
     * result rather than a broken future: the server can simply be gone, and
     * the car should say so instead of the session dying with it.
     */
    private fun <T : Any> answer(block: suspend () -> LibraryResult<T>): ListenableFuture<LibraryResult<T>> {
        val future = SettableFuture.create<LibraryResult<T>>()
        scope.launch {
            if (!app.session.isConfigured) {
                future.set(LibraryResult.ofError(LibraryResult.RESULT_ERROR_SESSION_AUTHENTICATION_EXPIRED))
                return@launch
            }
            future.set(
                runCatching { block() }
                    .getOrElse { LibraryResult.ofError(LibraryResult.RESULT_ERROR_IO) }
            )
        }
        return future
    }

    /**
     * The car walks a long list in pages, and a page past the end is a legal
     * question with an empty answer - not a crash.
     */
    private fun List<MediaItem>.page(page: Int, pageSize: Int): ImmutableList<MediaItem> {
        if (pageSize <= 0) return ImmutableList.copyOf(this)
        val from = page.toLong() * pageSize
        if (from >= size) return ImmutableList.of()
        return ImmutableList.copyOf(subList(from.toInt(), minOf(from + pageSize, size.toLong()).toInt()))
    }
}
