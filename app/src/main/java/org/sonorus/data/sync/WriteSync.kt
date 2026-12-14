package org.sonorus.data.sync

import org.sonorus.data.ApiException
import org.sonorus.data.SonorusApi
import org.sonorus.data.download.DownloadStore
import org.sonorus.data.model.Track
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Sends what was edited offline, once there is a server again. Plays go their
 * own way, through [org.sonorus.data.PlayLog].
 *
 * In the order it happened, one at a time, oldest first - which matters more
 * than it looks: creating a playlist and putting six songs into it is seven
 * writes that only mean anything in that order, and the six adds name a list
 * that did not exist when they were written.
 *
 * Two kinds of failure, and telling them apart is the whole robustness of this:
 *
 *  - **The server refused, and will refuse again.** A playlist somebody deleted
 *    in the browser, a track that is gone. Only these are dropped, and only
 *    because a write that can never succeed would block every later one for
 *    good. The list is [PERMANENT] and it is deliberately short.
 *  - **Anything else.** Nothing is dropped and the flush stops where it is; the
 *    next connection picks it up at the same place. A proxy, a server mid
 *    restart and a re-login that did not go through all land here - the last of
 *    those used to count as "the server said no" and threw away every queued
 *    rating in one silent pass.
 *
 * That distinction is the same one [org.sonorus.data.Library] makes for reads,
 * and for the same reason: an error the server produced proves the server is
 * there.
 */
class WriteSync(
    private val api: SonorusApi,
    private val pending: PendingWrites,
    private val store: DownloadStore,
) {

    /** What one flush did. [stopped] means the connection went, not the queue. */
    data class Result(val sent: Int = 0, val dropped: Int = 0, val stopped: Boolean = false) {
        val any: Boolean get() = sent > 0 || dropped > 0
    }

    /** One flush at a time: two would send the same write twice. */
    private val running = Mutex()

    suspend fun flush(): Result = running.withLock {
        var sent = 0
        var dropped = 0
        while (true) {
            val write = pending.first() ?: break
            try {
                send(write)
                pending.done(write.seq)
                sent++
            } catch (error: ApiException) {
                // Only a refusal that will read the same way tomorrow is worth
                // dropping. Everything else is a "not now": `not_json` and
                // `bad_url` are a captive portal or a wrong address rather than
                // the server, a 502 is the proxy, and `bad_login` is a re-login
                // that did not go through - and that one used to throw away a
                // whole evening of ratings in one pass, silently.
                if (!permanentRefusal(error.code)) {
                    return@withLock Result(sent, dropped, stopped = true)
                }
                pending.done(write.seq)
                dropped++
            } catch (error: Throwable) {
                return@withLock Result(sent, dropped, stopped = true)
            }
        }
        Result(sent, dropped)
    }

    /** Set while [retryStopped] waits, so a second sync does not start a second loop. */
    private val retrying = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Tries a stopped flush again, with growing pauses, while [allowed] says the server may be asked.
     * Without it a 502 at the moment of the sync left the queue waiting for the next offline spell.
     */
    suspend fun retryStopped(allowed: () -> Boolean): Result? {
        if (!retrying.compareAndSet(false, true)) return null
        try {
            var attempt = 0
            var total = Result()
            while (true) {
                delay(RETRY_MS[attempt.coerceAtMost(RETRY_MS.lastIndex)])
                attempt++
                if (!allowed()) return total.copy(stopped = true)
                val result = flush()
                total = Result(total.sent + result.sent, total.dropped + result.dropped, result.stopped)
                if (!result.stopped) return total
            }
        } finally {
            retrying.set(false)
        }
    }

    private suspend fun send(write: PendingWrite) {
        when (write.kind) {
            "rating" -> api.rate(write.trackId, write.stars)
            "progress" -> api.setProgress(write.trackId, write.position, write.completed)
            "ebookProgress" ->
                api.setEbookProgress(write.ebookId, write.doc, write.ratio, write.completed)
            "videoProgress" -> api.setVideoProgress(write.videoId, write.position, write.completed)

            "playlistCreate" -> {
                val tree = api.createPlaylist(write.name, realFolder(write.folderId))
                val created = tree.playlist ?: (tree.tree.loose + tree.tree.folders.flatMap { it.playlists })
                    .filter { it.name == write.name }
                    .maxByOrNull { it.id }
                if (created != null && write.playlistId < 0) {
                    pending.remapPlaylist(write.playlistId, created.id)
                    store.remapCollection("playlist", write.playlistId, created.id, created.name)
                }
            }

            "playlistRename" -> api.renamePlaylist(write.playlistId, write.name)
            "playlistMove" -> api.movePlaylist(write.playlistId, realFolder(write.folderId))
            "playlistDelete" -> api.deletePlaylist(write.playlistId)
            "playlistAdd" -> api.addToPlaylist(write.playlistId, listOf(write.trackId))

            // The row is looked up now: the stored item id is whatever list the
            // download came from, often another playlist's or none at all.
            "playlistRemove" -> {
                val rows = api.playlist(write.playlistId).tracks
                rowToRemove(rows, write.trackId, write.itemId)?.let {
                    api.removeFromPlaylist(write.playlistId, it)
                }
            }

            "folderCreate" -> {
                val tree = api.createFolder(write.name)
                val created = tree.folder ?: tree.tree.folders.filter { it.name == write.name }.maxByOrNull { it.id }
                val local = write.folderId
                if (created != null && local != null && local < 0) pending.remapFolder(local, created.id)
            }

            "folderRename" -> write.folderId?.let { api.renameFolder(it, write.name) }
            "folderDelete" -> write.folderId?.let { api.deleteFolder(it) }
        }
    }

    /**
     * A folder id that is still local names a folder this queue creates a few
     * writes later. It cannot be sent, and null - the top level - is the
     * honest place to put the list until the folder is really there.
     */
    private fun realFolder(folderId: Int?): Int? = folderId?.takeIf { it > 0 }
}

/**
 * The playlist row a queued removal means, or null when the song is not in the
 * list any more. [itemId] only breaks the tie when the song is in it twice.
 */
internal fun rowToRemove(rows: List<Track>, trackId: Int, itemId: Int): Int? {
    val own = rows.filter { it.id == trackId }.mapNotNull { it.itemId }
    return own.firstOrNull { it == itemId } ?: own.firstOrNull()
}

private val RETRY_MS = longArrayOf(30_000, 60_000, 2 * 60_000, 5 * 60_000)

/**
 * The server's own error codes for "this will never work": the thing is gone,
 * the value is not one, the account may not.
 */
private val PERMANENT = setOf("not_found", "invalid_stars", "forbidden")

/**
 * Whether a refusal will read exactly the same way tomorrow.
 *
 * Pure and out here so a test can pin it, the same reasoning as
 * [org.sonorus.data.serverAnswered]: this is the rule that decides whether a
 * queued write is thrown away or kept, and getting it wrong is not a wrong
 * error message - it is the thing the user did, gone, and noticed days later.
 *
 * The list is deliberately short. A re-login that did not go through
 * (`bad_login`), a captive portal (`not_json`), a wrong address (`bad_url`) and
 * every 5xx are all "not now", and the queue is exactly the right place for a
 * "not now" to wait.
 */
internal fun permanentRefusal(code: String): Boolean = code in PERMANENT
