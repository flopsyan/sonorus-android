package org.sonorus.data.download

import org.sonorus.data.ApiException
import org.sonorus.data.Library
import org.sonorus.data.model.Track
import kotlinx.coroutines.CancellationException

/**
 * The two things a reconcile does to the phone.
 *
 * An interface and not [Downloads] itself, so [DownloadSync.apply] - the piece
 * that decides whether a file is deleted - can be driven on a plain JVM. The
 * same reason [Reconcile] is pure.
 */
interface DownloadTarget {
    fun add(tracks: List<Track>, manual: Boolean = true)
    fun remove(trackId: Int)
}

/**
 * Keeps the downloads in step with the collections they came from.
 *
 * Florian's rule, and it is the whole feature: **a downloaded playlist is a
 * standing order, not a copy taken once.** A song added to it is fetched, a song
 * taken out of it goes - and a song that goes from one list but still sits in
 * another downloaded one stays, because something still wants it here.
 *
 * Three things make that work, and each of them is a decision worth keeping:
 *
 *  - **The diff is against the last server answer, not against the disk.** Each
 *    collection stores what it held when it was last looked at
 *    ([OfflineCollection.trackIds]); what appeared since is fetched, what
 *    disappeared is let go. Diffing against the files instead would have no way
 *    to tell "the server dropped this" from "the download has not run yet".
 *  - **Deleting asks who else wants it.** A track is only really deleted when
 *    no other collection holds it and nobody fetched it by hand - see
 *    [DownloadStore.isHeld] and [OfflineSnapshot.manual].
 *  - **A song deleted by hand stays deleted** ([OfflineSnapshot.excluded]).
 *    Without that, a collection would fetch it again on the next sync, and
 *    "remove this one download" would be a button that does nothing.
 *
 * Nothing here polls. A reconcile runs when the app already knows something
 * changed: at start, after the app itself edits a playlist, and when a screen
 * that has just loaded a collection draws its download button - that last one
 * costs no request at all, because the list is already in hand.
 */
class DownloadSync(
    private val lib: Library,
    private val downloads: DownloadTarget,
    private val store: DownloadStore,
) {

    /** What one reconcile did, so a toast can say it. */
    data class Change(val added: Int = 0, val removed: Int = 0) {
        val any: Boolean get() = added > 0 || removed > 0

        operator fun plus(other: Change) = Change(added + other.added, removed + other.removed)
    }

    /**
     * Every remembered collection, asked of the server one after the other.
     *
     * One request per collection and no parallelism: this runs at start next to
     * everything else the app is doing, and a handful of small reads in a row
     * costs less than a burst that competes with the first screen.
     */
    suspend fun reconcileAll(): Change {
        if (lib.offline.value) return Change()
        var total = Change()
        for (collection in store.collections) {
            total += reconcileOne(collection)
        }
        refreshLoose()
        refreshVideoMarks()
        return total
    }

    /** Songs and episodes downloaded one by one sit in no collection, so nothing above asked about them. */
    private suspend fun refreshLoose() {
        val asked = store.collections.flatMapTo(HashSet()) { it.trackIds }
        val loose = store.ids.filter { it !in asked }
        if (loose.isEmpty()) return
        try {
            store.applyLoudness(lib.tracksByIds(loose).tracks)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            // The next start asks again.
        }
    }

    /** Episodes downloaded before the server had looked for their intro and credits. [Library.playerInfo] stores them. */
    private suspend fun refreshVideoMarks() {
        store.snapshot.videos
            .filter { !it.isMovie && it.info.intro == null && it.info.credits == null }
            .forEach { lib.playerInfo(it.id) }
    }

    /**
     * One rating, carried into the star selections this phone keeps. The server is not
     * asked for them again: with "Nicht bewertet" downloaded that was the whole library,
     * megabytes for the one song that moved.
     */
    suspend fun rated(trackId: Int, stars: Int) {
        if (lib.offline.value) return
        if (!applyRated(store, downloads, trackId, stars)) return
        lib.tracksByIds(listOf(trackId)).tracks.firstOrNull()?.let { downloads.add(listOf(it), manual = false) }
    }

    /** One collection, if it is one this phone keeps in step. */
    suspend fun reconcile(kind: String, ids: List<Int>): Change {
        if (lib.offline.value) return Change()
        val collection = store.collectionOf(kind, ids) ?: return Change()
        return reconcileOne(collection)
    }

    private suspend fun reconcileOne(collection: OfflineCollection): Change {
        val fresh = try {
            fetch(collection)
        } catch (error: ApiException) {
            // Deleted on the server: kept, it came back offline for good. A list made offline has no server id yet.
            if (error.code == "not_found" && collection.id > 0) return applyGone(store, downloads, collection)
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            null
        } ?: return Change()
        return apply(fresh.collection, fresh.tracks)
    }

    /**
     * The same reconcile against a list the caller already has.
     *
     * This is the cheap path and the one that runs most often: a screen that has
     * just loaded its playlist knows exactly what the server says it holds, so
     * the sync needs no request of its own.
     */
    fun apply(collection: OfflineCollection, current: List<Track>): Change =
        applyReconcile(store, downloads, collection, current)

    /** What one fetch brought back: the contents, and the collection itself. */
    private data class Fetched(val collection: OfflineCollection, val tracks: List<Track>)

    /**
     * What the server says the collection holds now, or `null` for a kind this
     * sync does not know.
     *
     * **Null and not an empty list**, and the difference is the whole
     * collection: [apply] reads its argument as the complete current contents,
     * so an empty list means "the server dropped every song" and deletes them
     * all. A kind that is registered by a screen but forgotten here would land
     * exactly there. Null is the only answer that means "no idea", and
     * [reconcileOne] leaves the collection alone on it.
     *
     * A book hands back a changed collection as well as its parts, which is why
     * this answers a pair rather than a list: its chapter marks are the one
     * thing about it that no file carries, so a book re-scanned on the server
     * would otherwise keep the marks it was downloaded with for good.
     */
    private suspend fun fetch(collection: OfflineCollection): Fetched? {
        if (collection.kind == "book" || collection.kind == "drama") {
            val book = lib.book(Offline.baseOfKind(collection.kind), collection.id).book
            return Fetched(
                collection.copy(chapters = book.chapters, name = book.title.ifEmpty { collection.name }),
                book.parts,
            )
        }
        val tracks = when (collection.kind) {
            "playlist" -> lib.playlist(collection.id).tracks
            "album" -> lib.album(collection.id).album.tracks
            "artist" -> lib.artist(collection.id).artist.tracks
            "genre" -> lib.genre(collection.selection).genre.tracks
            "stars" -> lib.stars(collection.selection).tracks
            else -> return null
        }
        return Fetched(collection, tracks)
    }
}

/**
 * What [DownloadSync.apply] really does, with no library in the way.
 *
 * Out here for the reason [Reconcile] is: this is the half that writes to the
 * phone, so it has to be drivable on a plain JVM. [DownloadSync] needs a
 * [org.sonorus.data.Library] for the paths that fetch, and a Library needs an
 * Android context - which would otherwise put the most dangerous code in the
 * app out of reach of a unit test.
 */
internal fun applyReconcile(
    store: DownloadStore,
    downloads: DownloadTarget,
    collection: OfflineCollection,
    current: List<Track>,
): DownloadSync.Change {
    // A collection the store has since forgotten is not reconciled, and the
    // write below is why: `rememberCollection` would put it back. That is the
    // "1 Song wird nachgeladen" at every start Florian reported - the start
    // reconcile asks the server about one collection at a time, he removes the
    // radio play while its answer is still in flight, and the answer revives a
    // collection whose parts are now neither downloaded nor excluded. They land
    // in `plan.add` on every start from then on.
    //
    // Both callers only ever want collections the store knows, so this narrows
    // nothing but the window.
    if (store.collections.none { it.key == collection.key }) return DownloadSync.Change()
    store.applyLoudness(current)
    val here = current.filterNot { it.missing }
    val plan = Reconcile.plan(
        previous = collection.trackIds,
        current = here.map { it.id },
        downloaded = store.snapshot.tracks.map { it.track.id }.toSet(),
        excluded = store.snapshot.excluded.toSet(),
        heldElsewhere = store.heldBy(exceptKey = collection.key),
    )
    // The baseline moves first. If the fetch below is interrupted, the songs are
    // still in the collection and the next reconcile queues what is missing -
    // where a baseline written afterwards would have lost them.
    store.rememberCollection(collection.copy(trackIds = here.map { it.id }))
    if (plan.add.isNotEmpty()) {
        downloads.add(here.filter { it.id in plan.add }, manual = false)
    }
    for (id in plan.delete) downloads.remove(id)
    return DownloadSync.Change(added = plan.add.size, removed = plan.delete.size)
}

/** A collection the server no longer has: forgotten, and its songs go unless something else holds them. */
internal fun applyGone(store: DownloadStore, downloads: DownloadTarget, collection: OfflineCollection): DownloadSync.Change {
    if (store.collections.none { it.key == collection.key }) return DownloadSync.Change()
    val elsewhere = store.heldBy(exceptKey = collection.key)
    val going = collection.trackIds.filter { it !in elsewhere }.distinct()
    val removed = going.count { store.isDownloaded(it) }
    store.forgetCollection(collection.key)
    for (id in going) downloads.remove(id)
    return DownloadSync.Change(removed = removed)
}

/**
 * What one rating does to the downloaded star selections, and whether the song has to be
 * fetched for one of them. Out here for the reason [applyReconcile] is.
 */
internal fun applyRated(store: DownloadStore, downloads: DownloadTarget, trackId: Int, stars: Int): Boolean {
    var wanted = false
    var left = false
    for (collection in store.collections) {
        if (collection.kind != "stars") continue
        val inside = stars in collection.selection
        if (inside) wanted = true
        if (inside == (trackId in collection.trackIds)) continue
        if (!inside) left = true
        store.rememberCollection(
            collection.copy(trackIds = if (inside) collection.trackIds + trackId else collection.trackIds - trackId)
        )
    }
    val here = store.isDownloaded(trackId)
    // Only a song this rating took out of a selection, and only if nothing else holds it.
    if (left && here && !store.isHeld(trackId)) downloads.remove(trackId)
    return wanted && !here && trackId !in store.snapshot.excluded
}

/**
 * The diff itself, with nothing around it.
 *
 * Pure on purpose, like [Offline]: this is the piece that decides whether a file
 * is deleted, so it is the piece that has to be provable on a plain JVM rather
 * than on a phone.
 */
object Reconcile {

    data class Plan(val add: List<Int> = emptyList(), val delete: List<Int> = emptyList())

    /**
     * @param previous what the collection held when the server was last asked
     * @param current what it holds now
     * @param downloaded every song that is on this phone
     * @param excluded songs the user deleted by hand although a collection holds them
     * @param heldElsewhere songs another collection wants, or somebody fetched by hand
     */
    fun plan(
        previous: List<Int>,
        current: List<Int>,
        downloaded: Set<Int>,
        excluded: Set<Int> = emptySet(),
        heldElsewhere: Set<Int> = emptySet(),
    ): Plan {
        // A set, or a star selection of thousands of songs is compared pair by pair on the main thread.
        val now = current.toSet()
        return Plan(
            // Everything the collection holds and the phone does not - which also
            // picks up what an interrupted run never got to, not only what is new.
            add = current.filter { it !in downloaded && it !in excluded }.distinct(),
            // Only what really left the collection, and only if nothing else wants
            // it. A song still on the phone that was never in this list is none of
            // its business.
            delete = previous.filter { it !in now && it in downloaded && it !in heldElsewhere }.distinct(),
        )
    }
}
