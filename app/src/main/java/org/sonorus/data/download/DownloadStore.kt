package org.sonorus.data.download

import org.sonorus.data.model.Bootstrap
import org.sonorus.data.model.Cue
import org.sonorus.data.model.VideoSpan
import org.sonorus.data.model.Ebook
import org.sonorus.data.model.Genre
import org.sonorus.data.model.Lyrics
import org.sonorus.data.model.PlaylistTree
import org.sonorus.data.model.Track
import org.sonorus.data.restoreReserved
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.util.concurrent.Executor

/**
 * The downloads on disk, and the index that says what they are.
 *
 * The index is one JSON file rather than a database, for the same reason the
 * rest of the app has no Room: there is one writer, and a file that can be
 * pulled off the phone and read is worth a great deal when the question is "why
 * did this not play in a plane".
 *
 * Two rules make it safe to be a file:
 *
 *  - **It is written whole, into a temporary file, and renamed over the old
 *    one.** A rename is atomic, so a process killed mid-write leaves either the
 *    previous index or the new one, never half of one.
 *  - **An audio file only enters the index once it is completely on disk.** It
 *    is downloaded as `<id>.<ext>.part` and renamed when the last byte has
 *    arrived and its length checks out, so an entry in the index is a promise
 *    that the file behind it can be played.
 *
 * [writer] runs the file writes. Thousands of songs make the index several MB,
 * so the app hands it a background thread that waits a moment first: a change
 * costs the caller only the copy in memory, and a burst of changes one write.
 * The default writes in place for the tests.
 *
 * Deliberately free of Android: its only tie to the outside is the directory it
 * is handed, which is what lets all of it be tested on a plain JVM.
 */
class DownloadStore(
    private val root: File,
    private val writer: Executor = Executor(Runnable::run),
) {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }

    val audioDir = File(root, "audio")
    val coverDir = File(root, "covers")

    /** The words of the downloaded songs, a file each - see [lyricsOf]. */
    private val lyricsDir = File(root, "lyrics")

    /** The EPUBs, and beside them the reader's own files - see [readerDir]. */
    val ebookDir = File(root, "ebooks")

    /**
     * The stylesheet, the script and the four faces the reading view is made of.
     *
     * They are the server's files and are fetched with the book rather than
     * built into the app, for the reason the whole reader lives on the server:
     * one copy, and a change to it reaches every client. Cached here so that a
     * downloaded book opens with no server at all.
     */
    val readerDir = File(ebookDir, "reader")

    /** Films and episodes, each beside a `<id>.subs.json` with its subtitle cues. */
    val videoDir = File(root, "videos")
    private val videoQueueFile = File(root, "video-queue.json")
    private val indexFile = File(root, "library.json")
    private val tempFile = File(root, "library.json.tmp")

    /**
     * The last look at the account, in a file of its own.
     *
     * It used to ride along in the index, and that was the bug behind the worst
     * failure this feature can have: a cold start with no network showed the
     * **login screen**. Three ways led there, and all three were the same
     * mistake - the proof that somebody is logged in was being thrown away with
     * data that had nothing to do with it. "Alle Downloads entfernen" wiped the
     * index and the account with it; an index that failed to parse fell back to
     * an empty snapshot and took the account down too; and a [OfflineSnapshot]
     * VERSION bump discarded the whole file on the next app update.
     *
     * Kept apart, none of the three can happen: the downloads are a fact about
     * this phone's storage and may be thrown away freely, while the account is
     * the answer to "is anybody logged in", which only logging out may change.
     */
    private val accountFile = File(root, "account.json")
    private val accountTemp = File(root, "account.json.tmp")

    /** Songs asked for and not here yet, apart from the index, which only holds what is really on the phone. */
    private val queueFile = File(root, "queue.json")
    private val queueTemp = File(root, "queue.json.tmp")

    private val lock = Any()

    /** One writer per lyrics file at a time. */
    private val lyricsLock = Any()

    /** The newest snapshot the file does not hold yet. */
    private var unwritten: OfflineSnapshot? = null

    /** A write is handed to [writer] and has not finished. */
    private var writing = false

    /** Writes in a row that failed. */
    private var failures = 0

    @Volatile
    private var state: OfflineSnapshot = OfflineSnapshot()

    /** Track id -> its entry, so a list can ask a few hundred times per frame. */
    @Volatile
    private var byId: Map<Int, DownloadedTrack> = emptyMap()

    @Volatile
    private var coverSet: Set<String> = emptySet()

    init {
        audioDir.mkdirs()
        coverDir.mkdirs()
        videoDir.mkdirs()
        load()
    }

    val snapshot: OfflineSnapshot get() = state

    // --- Reading --------------------------------------------------------------

    fun isDownloaded(trackId: Int): Boolean = byId.containsKey(trackId)

    val count: Int get() = byId.size

    /** The ids of everything downloaded, without a copy: the map is replaced, never changed. */
    val ids: Set<Int> get() = byId.keys

    val bytes: Long get() = state.tracks.sumOf { it.bytes }

    /** The index entry of a downloaded track, or null if it is not here. */
    fun entryOf(trackId: Int): DownloadedTrack? = byId[trackId]

    /** The playable file of a downloaded track, or null if it is not here. */
    fun fileOf(trackId: Int): File? {
        val entry = byId[trackId] ?: return null
        // One stat, not two: a queue of 12,000 downloaded songs asks this for every one on the main thread.
        return File(audioDir, entry.file).takeIf { it.length() > 0 }
    }

    /** The artwork of a cover path like `/covers/album-3.jpg`, if it was taken along. */
    fun coverOf(path: String?): File? {
        if (path.isNullOrEmpty() || path !in coverSet) return null
        return File(coverDir, coverName(path)).takeIf { it.isFile }
    }

    fun targetOf(trackId: Int, extension: String): File = File(audioDir, "$trackId.$extension")

    // --- Writing --------------------------------------------------------------

    /** Records a finished download. Replaces an older copy of the same song. */
    fun put(entry: DownloadedTrack) {
        // Words that did not get written cost a button, not the download.
        runCatching { writeLyrics(entry.track.id, entry.lyrics) }
        update { s ->
            // A second download with another extension leaves the old file behind.
            s.tracks.firstOrNull { it.track.id == entry.track.id }
                ?.takeIf { it.file != entry.file }
                ?.let { File(audioDir, it.file).delete() }
            s.copy(tracks = s.tracks.filter { it.track.id != entry.track.id } + entry.copy(lyrics = null))
        }
    }

    // --- Lyrics -----------------------------------------------------------------
    // A file per song beside the index, not in it. Inline they were four fifths of
    // the index - 30 of 36 MB for ten thousand songs - kept in memory whole, read
    // at every start and written again with every rating.

    private fun lyricsFile(trackId: Int) = File(lyricsDir, "$trackId.json")

    /** The words taken along with a downloaded song, or null. Reads a file, so not for the main thread. */
    fun lyricsOf(trackId: Int): Lyrics? {
        val entry = byId[trackId] ?: return null
        val stored = synchronized(lyricsLock) {
            runCatching { json.decodeFromString(Lyrics.serializer(), lyricsFile(trackId).readText()) }.getOrNull()
        }
        // An index from before the files carries them itself until [splitLyrics] has run.
        return stored ?: entry.lyrics
    }

    private fun writeLyrics(trackId: Int, words: Lyrics?) {
        synchronized(lyricsLock) {
            val file = lyricsFile(trackId)
            if (words == null) {
                file.delete()
                return
            }
            lyricsDir.mkdirs()
            val temp = File(lyricsDir, "$trackId.json.tmp")
            temp.writeText(json.encodeToString(Lyrics.serializer(), words))
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
        }
    }

    /**
     * Moves the words an older index carries inline into their files, once, and
     * lets go of the copies in memory. A file that is already there is the newer
     * answer and stays.
     */
    private fun splitLyrics() {
        val moved = HashSet<Int>()
        for (entry in state.tracks) {
            val words = entry.lyrics ?: continue
            val id = entry.track.id
            synchronized(lyricsLock) {
                if (lyricsFile(id).isFile || runCatching { writeLyrics(id, words) }.isSuccess) moved += id
            }
        }
        update { s ->
            if (moved.isEmpty()) s
            else s.copy(tracks = s.tracks.map { if (it.lyrics != null && it.track.id in moved) it.copy(lyrics = null) else it })
        }
    }

    // --- The download queue -----------------------------------------------------

    fun saveQueue(tracks: List<Track>) {
        synchronized(queueFile) {
            root.mkdirs()
            queueTemp.writeText(json.encodeToString(ListSerializer(Track.serializer()), tracks))
            if (!queueTemp.renameTo(queueFile)) {
                queueFile.delete()
                queueTemp.renameTo(queueFile)
            }
        }
    }

    /** An unreadable queue is an empty one: the collections are asked again at the next start anyway. */
    fun loadQueue(): List<Track> = synchronized(queueFile) {
        runCatching { json.decodeFromString(ListSerializer(Track.serializer()), queueFile.readText()) }
            .getOrDefault(emptyList())
    }

    // --- Books that are read ----------------------------------------------------

    fun isEbookDownloaded(id: Int): Boolean = snapshot.ebooks.any { it.book.id == id }

    fun ebookOf(id: Int): Ebook? = snapshot.ebooks.firstOrNull { it.book.id == id }?.book

    /** The EPUB on disk, or null when the entry is there and the file is not. */
    fun ebookFileOf(id: Int): File? {
        val entry = snapshot.ebooks.firstOrNull { it.book.id == id } ?: return null
        return File(ebookDir, entry.file).takeIf { it.isFile && it.length() > 0 }
    }

    fun ebookTarget(id: Int): File = File(ebookDir, "$id.epub")

    /** One of the reader's own files, by the name it has on the server. */
    fun readerAsset(name: String): File? =
        File(readerDir, name).takeIf { it.isFile && it.length() > 0 }

    fun putEbook(book: Ebook) = update { s ->
        s.copy(ebooks = s.ebooks.filterNot { it.book.id == book.id } +
            DownloadedEbook(book = book, file = "${book.id}.epub"))
    }

    /** The book's own metadata, refreshed without touching the file. */
    fun refreshEbook(book: Ebook) = update { s ->
        if (s.ebooks.none { it.book.id == book.id && it.book != book }) s
        else s.copy(ebooks = s.ebooks.map { if (it.book.id == book.id) it.copy(book = book) else it })
    }

    /** Where the reader got to, kept on the phone while the server cannot hear it. */
    fun applyEbookProgress(id: Int, doc: Int, ratio: Double, finished: Boolean) = update { s ->
        s.copy(ebooks = s.ebooks.map { entry ->
            if (entry.book.id != id) entry
            else entry.copy(
                book = entry.book.copy(
                    progress = entry.book.progress.movedTo(
                        entry.book.documents, doc, ratio, finished, entry.book.lengths,
                    ),
                )
            )
        })
    }

    // --- Films and episodes ----------------------------------------------------

    fun videoOf(id: Int): DownloadedVideo? = state.videos.firstOrNull { it.id == id }

    fun isVideoDownloaded(id: Int): Boolean = videoOf(id) != null

    fun videoFileOf(id: Int): File? {
        val entry = videoOf(id) ?: return null
        return File(videoDir, entry.file).takeIf { it.isFile && it.length() > 0 }
    }

    val videoBytes: Long get() = state.videos.sumOf { it.bytes }

    fun videoTarget(id: Int, extension: String): File = File(videoDir, "$id.$extension")

    fun videoPart(id: Int): File = File(videoDir, "$id.part")

    fun putVideo(entry: DownloadedVideo) = update { s ->
        s.videos.firstOrNull { it.id == entry.id }
            ?.takeIf { it.file != entry.file }
            ?.let { File(videoDir, it.file).delete() }
        s.copy(videos = s.videos.filterNot { it.id == entry.id } + entry)
    }

    fun removeVideo(id: Int) = update { s ->
        s.videos.firstOrNull { it.id == id }?.let { File(videoDir, it.file).delete() }
        cuesFile(id).delete()
        videoPart(id).delete()
        s.copy(videos = s.videos.filterNot { it.id == id })
    }

    /** Where a downloaded video was left, so the phone knows it without a server. */
    fun applyVideoProgress(id: Int, position: Double, completed: Boolean) = update { s ->
        val entry = s.videos.firstOrNull { it.id == id } ?: return@update s
        if (entry.position == position && entry.completed == completed) return@update s
        s.copy(videos = s.videos.map { if (it.id == id) it.copy(position = position, completed = completed) else it })
    }

    /** Found by the server long after most episodes were downloaded, so they follow like [applyLoudness]. */
    fun applyVideoMarks(id: Int, intro: VideoSpan?, credits: Double?) {
        val info = videoOf(id)?.info ?: return
        if (info.intro == intro && info.credits == credits) return
        update { s ->
            s.copy(videos = s.videos.map {
                if (it.id == id) it.copy(info = it.info.copy(intro = intro, credits = credits)) else it
            })
        }
    }

    private fun cuesFile(id: Int) = File(videoDir, "$id.subs.json")

    private val cuesSerializer = MapSerializer(String.serializer(), ListSerializer(Cue.serializer()))

    fun saveCues(id: Int, cues: Map<String, List<Cue>>) {
        videoDir.mkdirs()
        cuesFile(id).writeText(json.encodeToString(cuesSerializer, cues))
    }

    fun cuesOf(id: Int, key: String): List<Cue>? =
        runCatching { json.decodeFromString(cuesSerializer, cuesFile(id).readText())[key] }.getOrNull()

    fun saveVideoQueue(items: List<VideoDownloads.Item>) {
        synchronized(videoQueueFile) {
            root.mkdirs()
            videoQueueFile.writeText(json.encodeToString(ListSerializer(VideoDownloads.Item.serializer()), items))
        }
    }

    fun loadVideoQueue(): List<VideoDownloads.Item> = synchronized(videoQueueFile) {
        runCatching {
            json.decodeFromString(ListSerializer(VideoDownloads.Item.serializer()), videoQueueFile.readText())
        }.getOrDefault(emptyList())
    }

    fun removeEbook(id: Int) = update { s ->
        s.ebooks.firstOrNull { it.book.id == id }?.let { File(ebookDir, it.file).delete() }
        s.copy(ebooks = s.ebooks.filterNot { it.book.id == id })
    }

    fun rememberCover(path: String) = update { s ->
        if (path in s.covers) s else s.copy(covers = s.covers + path)
    }

    /**
     * What a collection held when the server was last asked - and, for a
     * playlist, the order somebody chose.
     *
     * Matched on [OfflineCollection.key] rather than on the plain id, or the
     * genre page `/genres/3,7` and the page `/genres/3` would overwrite each
     * other's baseline.
     */
    fun rememberCollection(collection: OfflineCollection) = update { s ->
        // Every reconcile ends here, and most of them found nothing new.
        if (collection in s.playlists) s
        else s.copy(playlists = s.playlists.filterNot { it.key == collection.key } + collection)
    }

    /** The collections this phone is keeping in step with the server. */
    val collections: List<OfflineCollection> get() = state.playlists

    fun collectionOf(kind: String, ids: List<Int>): OfflineCollection? {
        val key = OfflineCollection(kind = kind, id = ids.firstOrNull() ?: 0, ids = ids).key
        return state.playlists.firstOrNull { it.key == key }
    }

    /** This collection is no longer downloaded as a whole. */
    fun forgetCollection(key: String) = update { s ->
        s.copy(playlists = s.playlists.filterNot { it.key == key })
    }

    /**
     * Songs somebody asked for on their own. They are held by nothing else, so
     * without this they would be the first thing a reconcile deleted.
     */
    fun rememberManual(ids: List<Int>) = update { s ->
        val fresh = ids.filterNot { it in s.manual }
        if (fresh.isEmpty()) s else s.copy(manual = s.manual + fresh)
    }

    /**
     * Whether anything still wants [trackId] on this phone: a collection that
     * holds it, or the fact that somebody once fetched it by hand.
     *
     * [exceptKey] is the collection that is letting go of it right now, and it
     * must not count itself.
     */
    fun isHeld(trackId: Int, exceptKey: String? = null): Boolean {
        val s = state
        if (trackId in s.manual) return true
        return s.playlists.any { it.key != exceptKey && trackId in it.trackIds }
    }

    /** The downloaded collections that list [trackId]; a hand download is not one of them. */
    fun holdersOf(trackId: Int): List<OfflineCollection> = state.playlists.filter { trackId in it.trackIds }

    /**
     * Lets go of a hand download, the way unlinking one hardlink does: answers
     * the songs nothing holds any more, which are the ones that may be deleted.
     */
    fun dropManual(ids: List<Int>): List<Int> {
        update { s -> if (ids.none { it in s.manual }) s else s.copy(manual = s.manual.filterNot { it in ids }) }
        return ids.filterNot { isHeld(it) }
    }

    /** The same question for a whole list at once - what a reconcile needs. */
    fun heldBy(exceptKey: String? = null): Set<Int> {
        val s = state
        return s.manual.toSet() + s.playlists.filter { it.key != exceptKey }.flatMap { it.trackIds }
    }

    /**
     * "I deleted this one on purpose" - remembered so the collection it belongs
     * to does not fetch it back on the next sync. See [OfflineSnapshot.excluded].
     */
    fun exclude(trackIds: List<Int>) = update { s ->
        val fresh = trackIds.filterNot { it in s.excluded }
        if (fresh.isEmpty()) s else s.copy(excluded = s.excluded + fresh)
    }

    /**
     * A collection that lived on this phone only has a real id now.
     *
     * The songs stay exactly where they are - only the name of the box changes,
     * which is what keeps a playlist created in a plane from turning into a
     * second, empty list the moment it is synced.
     */
    fun remapCollection(kind: String, local: Int, real: Int, name: String) = update { s ->
        val old = s.playlists.firstOrNull { it.kind == kind && it.id == local } ?: return@update s
        s.copy(
            playlists = s.playlists.filterNot { it.key == old.key } +
                old.copy(id = real, ids = emptyList(), name = name.ifEmpty { old.name }),
        )
    }

    /**
     * A song into, or out of, a playlist that lives on this phone.
     *
     * The collection's list is the baseline the next reconcile diffs against,
     * so an edit made offline has to be written into it: once the queued write
     * reaches the server, the server holds the same list, and the sync then
     * has nothing to do - which is the correct answer.
     */
    fun addToCollection(playlistId: Int, trackId: Int, name: String = "") = update { s ->
        val old = s.playlists.firstOrNull { it.kind == "playlist" && it.id == playlistId }
        val next = (old ?: OfflineCollection(kind = "playlist", id = playlistId, name = name))
            .let { it.copy(trackIds = it.trackIds.filterNot { id -> id == trackId } + trackId) }
        s.copy(playlists = s.playlists.filterNot { it.key == next.key } + next)
    }

    fun removeFromCollection(playlistId: Int, trackId: Int) = update { s ->
        val old = s.playlists.firstOrNull { it.kind == "playlist" && it.id == playlistId }
            ?: return@update s
        s.copy(
            playlists = s.playlists.filterNot { it.key == old.key } +
                old.copy(trackIds = old.trackIds.filterNot { it == trackId }),
        )
    }

    /**
     * The playlist tree as this phone last saw it, changed by hand.
     *
     * Offline this is what the sidebar draws, so a list renamed or deleted
     * without a server has to be changed here too - otherwise the app would
     * accept the edit and go on showing the old name until the next bootstrap.
     */
    fun updateTree(block: (PlaylistTree) -> PlaylistTree) {
        synchronized(lock) {
            val account = state.account ?: return
            val next = account.copy(playlists = block(account.playlists))
            writeAccount(next)
            publish(state.copy(account = next))
        }
    }

    /** Asking for these songs again takes back the exclusion. */
    fun unexclude(trackIds: List<Int>) = update { s ->
        if (trackIds.none { it in s.excluded }) s
        else s.copy(excluded = s.excluded.filterNot { it in trackIds })
    }

    fun rememberGenres(genres: List<Genre>) = update { s -> if (s.genres == genres) s else s.copy(genres = genres) }

    /**
     * The last look at the account. Stored on every successful bootstrap,
     * because who is logged in and how the player is set cannot be asked for
     * once the server is gone - and the shell needs both before it draws.
     *
     * Written to [accountFile] rather than into the index; see the note there.
     */
    fun rememberAccount(bootstrap: Bootstrap) {
        synchronized(lock) {
            writeAccount(bootstrap)
            publish(state.copy(account = bootstrap))
        }
    }

    /** Logging out. The only thing that may take the account away. */
    fun forgetAccount() {
        synchronized(lock) {
            accountFile.delete()
            publish(state.copy(account = null))
        }
    }

    /**
     * Drops one song and its file. The artwork stays - other songs share it.
     *
     * **The collections keep their track lists**, which is the opposite of what
     * this used to do. They are the baseline the next reconcile diffs against,
     * and a baseline edited from this side would read as "the server dropped
     * this song" - so the sync would delete it a second time, or fetch it back
     * because the server still has it. A collection is only forgotten once
     * nothing of it is left on the phone at all.
     */
    fun remove(trackId: Int) = update { s ->
        s.tracks.firstOrNull { it.track.id == trackId }?.let { File(audioDir, it.file).delete() }
        lyricsFile(trackId).delete()
        val kept = s.tracks.filterNot { it.track.id == trackId }
        val have = kept.map { it.track.id }.toSet()
        s.copy(
            tracks = kept,
            manual = s.manual.filterNot { it == trackId },
            // Only a collection this song was in: one still queued, or made offline and empty, stays.
            playlists = s.playlists.filter { c -> trackId !in c.trackIds || c.trackIds.any { it in have } },
        )
    }

    /** The rating somebody gave offline, written onto the row this phone holds. */
    fun applyRating(trackId: Int, stars: Int) = update { s ->
        val entry = s.tracks.firstOrNull { it.track.id == trackId } ?: return@update s
        if (entry.track.stars == stars) return@update s
        s.copy(tracks = s.tracks.map {
            if (it.track.id == trackId) it.copy(track = it.track.copy(stars = stars)) else it
        })
    }

    /**
     * The words the server sends now, kept in place of the copy taken with the
     * download. That copy is otherwise kept for good, also after the server has
     * repaired them (lyrics a tagger had run onto one line) or found a `.lrc` since.
     * Reads and writes a file, so not for the main thread.
     */
    fun applyLyrics(trackId: Int, lyrics: Lyrics) {
        val entry = byId[trackId] ?: return
        val next = lyrics.takeIf { it.text.isNotEmpty() || it.lines.isNotEmpty() }
        if (lyricsOf(trackId) == next) return
        writeLyrics(trackId, next)
        // An inline copy not moved out yet would bring removed words back.
        if (entry.lyrics != null) update { s ->
            s.copy(tracks = s.tracks.map { if (it.track.id == trackId) it.copy(lyrics = null) else it })
        }
    }

    /**
     * How far into an episode or a book part the listener got, written onto the
     * row this phone holds.
     *
     * The counterpart of [applyRating], and it is what makes a downloaded book
     * worth downloading: the position lives on the server, so without this a
     * book heard in a plane would come back to the shelf at second zero. The
     * write also runs while online - the row has to be right the moment the
     * network goes, not from the next sync onwards.
     *
     * A song is not written: it has no position, and asking every ten seconds
     * whether it does would rewrite the index for nothing.
     */
    fun applyProgress(trackId: Int, position: Double, completed: Boolean) = update { s ->
        val entry = s.tracks.firstOrNull { it.track.id == trackId } ?: return@update s
        if (!entry.track.isSpoken) return@update s
        if (entry.track.position == position && entry.track.completed == completed) return@update s
        s.copy(tracks = s.tracks.map {
            if (it.track.id != trackId) it
            else it.copy(
                track = it.track.copy(
                    position = position,
                    completed = completed,
                    // What the player picks up at, which is zero once it is
                    // done with - the same rule the server's `partsOf` applies.
                    resumeAt = if (completed) 0.0 else position,
                )
            )
        })
    }

    /** The places of several parts at once, taken from [rows]. */
    fun applyPlaces(rows: List<Track>) {
        val places = rows.associateBy { it.id }
        if (places.keys.none(::isDownloaded)) return
        update { s ->
            s.copy(tracks = s.tracks.map { entry ->
                val row = places[entry.track.id] ?: return@map entry
                entry.copy(
                    track = entry.track.copy(position = row.position, completed = row.completed, resumeAt = row.resumeAt)
                )
            })
        }
    }

    /**
     * How loud the songs are, from [rows] the server just sent: most were downloaded long before
     * they were measured, and nothing else refreshes a downloaded row.
     */
    fun applyLoudness(rows: List<Track>) {
        val news = rows.filter { row -> byId[row.id]?.track?.let { !it.soundsLike(row) } == true }.associateBy { it.id }
        if (news.isEmpty()) return
        update { s ->
            s.copy(tracks = s.tracks.map { entry ->
                val row = news[entry.track.id] ?: return@map entry
                entry.copy(
                    track = entry.track.copy(
                        loudness = row.loudness,
                        peak = row.peak,
                        albumLoudness = row.albumLoudness,
                        albumPeak = row.albumPeak,
                    )
                )
            })
        }
    }

    private fun Track.soundsLike(other: Track) = loudness == other.loudness && peak == other.peak &&
        albumLoudness == other.albumLoudness && albumPeak == other.albumPeak

    /**
     * Every downloaded file goes, and the index with it.
     *
     * The account snapshot deliberately **stays**. Throwing away the songs on
     * this phone says nothing about who is logged in, and taking the login with
     * them is how a phone with no network ended up at the login screen after
     * nothing worse than "Alle Downloads entfernen".
     */
    fun clear() {
        synchronized(lock) {
            audioDir.deleteRecursively()
            coverDir.deleteRecursively()
            lyricsDir.deleteRecursively()
            ebookDir.deleteRecursively()
            videoDir.deleteRecursively()
            audioDir.mkdirs()
            coverDir.mkdirs()
            videoDir.mkdirs()
            write(OfflineSnapshot(account = state.account))
        }
    }

    /**
     * Throws away entries whose file is gone - which is what a phone that ran
     * out of space, or a user who cleared the app's storage, leaves behind.
     * Called once at startup: an index that promises a file that is not there
     * is exactly the failure this feature exists to prevent.
     */
    fun prune(): Int {
        var dropped = 0
        update { s ->
            val kept = s.tracks.filter { File(audioDir, it.file).let { f -> f.isFile && f.length() > 0 } }
            dropped = s.tracks.size - kept.size
            if (dropped > 0) (s.tracks - kept.toSet()).forEach { lyricsFile(it.track.id).delete() }
            val covers = s.covers.filter { File(coverDir, coverName(it)).isFile }
            val books = s.ebooks.filter { File(ebookDir, it.file).let { f -> f.isFile && f.length() > 0 } }
            dropped += s.ebooks.size - books.size
            val videos = s.videos.filter { File(videoDir, it.file).let { f -> f.isFile && f.length() > 0 } }
            dropped += s.videos.size - videos.size
            if (kept.size == s.tracks.size && covers.size == s.covers.size &&
                books.size == s.ebooks.size && videos.size == s.videos.size
            ) s
            else s.copy(tracks = kept, covers = covers, ebooks = books, videos = videos)
        }
        return dropped
    }

    // --- Internals ------------------------------------------------------------

    private inline fun update(block: (OfflineSnapshot) -> OfflineSnapshot) {
        synchronized(lock) {
            val next = block(state)
            if (next !== state) write(next)
        }
    }

    private fun write(next: OfflineSnapshot) {
        val stamped = next.copy(version = OfflineSnapshot.VERSION)
        publish(stamped)
        unwritten = stamped
        schedule()
    }

    // One write at a time, and it takes the newest snapshot, so a burst of changes costs one write.
    private fun schedule() {
        if (writing) return
        writing = true
        writer.execute(::drain)
    }

    private fun drain() {
        val next = synchronized(lock) { unwritten.also { if (it == null) writing = false } } ?: return
        val written = runCatching { persist(next) }.isSuccess
        synchronized(lock) {
            writing = false
            if (written) {
                failures = 0
                if (unwritten === next) unwritten = null
            } else {
                failures++
            }
            // A failed write stays unwritten: it is tried again here, and after that with the next change.
            if (unwritten != null && failures < MAX_FAILURES) schedule()
        }
    }

    /**
     * Whole file, then rename: a kill mid-write cannot leave half an index.
     *
     * Streamed into the file. Built as one String first, the index of ten thousand
     * songs took 180 MB of a 256 MB heap, and the write died of it.
     *
     * The account is stripped before writing. It lives in [accountFile] and
     * having it in both would let a stale copy in the index win on the next
     * load.
     */
    @OptIn(ExperimentalSerializationApi::class)
    private fun persist(next: OfflineSnapshot) {
        root.mkdirs()
        tempFile.outputStream().buffered().use {
            json.encodeToStream(OfflineSnapshot.serializer(), next.copy(account = null), it)
        }
        if (!tempFile.renameTo(indexFile)) {
            // Some filesystems refuse to rename onto an existing file.
            indexFile.delete()
            tempFile.renameTo(indexFile)
        }
    }

    private fun writeAccount(account: Bootstrap) {
        root.mkdirs()
        runCatching {
            accountTemp.writeText(json.encodeToString(Bootstrap.serializer(), account))
            if (!accountTemp.renameTo(accountFile)) {
                accountFile.delete()
                accountTemp.renameTo(accountFile)
            }
        }
    }

    /**
     * Reads both files, and reads them **independently**.
     *
     * A failure on one must not cost the other: an index that cannot be parsed
     * leaves an empty download list and a phone that is still logged in, which
     * is exactly what the situation is.
     */
    @OptIn(ExperimentalSerializationApi::class)
    private fun load() {
        val index = runCatching {
            indexFile.takeIf { it.isFile }?.inputStream()?.buffered()
                ?.use { json.decodeFromStream(OfflineSnapshot.serializer(), it) }
        }.getOrNull()
            ?.takeIf { it.version == OfflineSnapshot.VERSION }
            ?: OfflineSnapshot()

        val account = runCatching { accountFile.takeIf { it.isFile }?.readText() }.getOrNull()
            ?.let { runCatching { json.decodeFromString(Bootstrap.serializer(), it) }.getOrNull() }
            // An index written before the account moved out still carries one.
            // Taken over rather than dropped, so an update does not log anybody
            // out of their downloads.
            ?: index.account

        publish(index.restored().copy(account = account))
        if (account != null && !accountFile.isFile) writeAccount(account)
        if (state.tracks.any { it.lyrics != null }) writer.execute(::splitLyrics)
    }

    // A download keeps the names it was fetched with, and nothing refreshes
    // them - so the ones from before the server read the look-alikes back are
    // read back here. A playlist's name is typed by the user and stays.
    private fun OfflineSnapshot.restored() = copy(
        tracks = tracks.map { it.copy(track = it.track.restored()) },
        ebooks = ebooks.map {
            it.copy(book = it.book.copy(title = restoreReserved(it.book.title), author = restoreReserved(it.book.author)))
        },
        playlists = playlists.map { if (it.kind == "playlist") it else it.copy(name = restoreReserved(it.name)) },
    )

    private fun Track.restored() = copy(
        title = restoreReserved(title),
        artist = restoreReserved(artist),
        album = restoreReserved(album),
        podcast = restoreReserved(podcast),
        book = restoreReserved(book),
        author = restoreReserved(author),
    )

    private fun publish(next: OfflineSnapshot) {
        state = next
        byId = next.tracks.associateBy { it.track.id }
        coverSet = next.covers.toSet()
    }

    companion object {
        /** Tries in a row before a failing write waits for the next change. */
        private const val MAX_FAILURES = 3

        /**
         * The file name a cover path gets on disk. Flattened rather than nested,
         * because the server serves one directory and a path separator in a file
         * name is how a download escapes its own folder.
         */
        fun coverName(path: String): String = path.trim('/').replace(UNSAFE, "_")

        // Compiled once: a queue of ten thousand songs asks for ten thousand cover names.
        private val UNSAFE = Regex("[^A-Za-z0-9._-]")

        /**
         * The extension a downloaded file gets. It is cosmetic - the player
         * sniffs the content either way - but a directory of `4711.flac` is
         * readable and one of `4711.bin` is not.
         */
        fun extensionFor(track: Track, contentType: String?): String {
            val fromType = contentType?.substringBefore(';')?.trim()?.lowercase()?.let { MIME[it] }
            val fromCodec = track.codec.lowercase().replace(Regex("[^a-z0-9]"), "").takeIf { it.isNotEmpty() }
            return fromType ?: fromCodec ?: "audio"
        }

        /** Mirrors `AUDIO_MIME` in the server's `src/routes/api.js`. */
        private val MIME = mapOf(
            "audio/mpeg" to "mp3",
            "audio/flac" to "flac",
            "audio/x-flac" to "flac",
            "audio/ogg" to "ogg",
            "audio/opus" to "opus",
            "audio/mp4" to "m4a",
            "audio/aac" to "aac",
            "audio/wav" to "wav",
            "audio/x-wav" to "wav",
            "audio/aiff" to "aiff",
            "audio/x-ms-wma" to "wma",
            "audio/x-monkeys-audio" to "ape",
            "audio/x-wavpack" to "wv",
            "audio/x-musepack" to "mpc",
            "audio/x-dsf" to "dsf",
            "audio/x-dff" to "dff",
        )
    }
}
