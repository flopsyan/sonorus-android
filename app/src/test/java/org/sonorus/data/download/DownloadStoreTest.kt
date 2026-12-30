package org.sonorus.data.download

import org.sonorus.data.model.Bootstrap
import org.sonorus.data.model.Lyrics
import org.sonorus.data.model.LyricsLine
import org.sonorus.data.model.PlayerInfo
import org.sonorus.data.model.Track
import org.sonorus.data.model.User
import org.sonorus.data.model.VideoSpan
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The index on disk.
 *
 * The promise it has to keep is narrow and absolute: **an entry in the index
 * means the file behind it can be played.** Everything here is a way for that
 * to be broken - a half-written index, a file that vanished, an app restarted -
 * and a check that it is not.
 */
class DownloadStoreTest {

    private lateinit var root: File
    private lateinit var store: DownloadStore

    @Before
    fun setUp() {
        root = Files.createTempDirectory("sonorus-store").toFile()
        store = DownloadStore(root)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun track(id: Int, title: String = "Song $id", codec: String = "") =
        Track(id = id, title = title, artist = "Bowie", codec = codec)

    /** Writes a file the way a finished download would have left one. */
    private fun store(id: Int, extension: String = "mp3", bytes: Int = 32): DownloadedTrack {
        val file = store.targetOf(id, extension)
        file.writeBytes(ByteArray(bytes))
        return DownloadedTrack(track = track(id), file = file.name, bytes = file.length())
    }

    @Test
    fun `lyrics repaired on the server replace the copy taken with the download`() {
        val broken = Lyrics(text = "to men[00:20.59] As I", lines = listOf(LyricsLine(16.33, "to men[00:20.59] As I")), synced = true)
        val fixed = Lyrics(text = "to me\nAs I", lines = listOf(LyricsLine(16.33, "to me"), LyricsLine(20.59, "As I")), synced = true)
        store.put(store(1).copy(lyrics = broken))
        store.put(store(2))

        store.applyLyrics(1, fixed)
        store.applyLyrics(2, Lyrics())

        val reread = DownloadStore(root)
        assertEquals(fixed, reread.lyricsOf(1))
        assertNull("no words stays no words", reread.lyricsOf(2))
    }

    @Test
    fun `the words lie beside the index, not in it`() {
        val words = Lyrics(text = "Ground control", lines = listOf(LyricsLine(1.0, "Ground control")), synced = true)
        store.put(store(1).copy(lyrics = words))

        assertNull("the entry itself carries none", store.entryOf(1)?.lyrics)
        assertFalse(File(root, "library.json").readText().contains("Ground control"))
        assertEquals(words, DownloadStore(root).lyricsOf(1))

        store.remove(1)
        assertFalse("gone with the song", File(root, "lyrics/1.json").exists())
        assertNull(store.lyricsOf(1))
    }

    @Test
    fun `an index that still carries the words hands them over to their files`() {
        val old = Lyrics(text = "to me", lines = listOf(LyricsLine(16.33, "to me")), synced = true)
        val newer = Lyrics(text = "As I", lines = listOf(LyricsLine(20.59, "As I")), synced = true)
        store.put(store(1))
        store.put(store(2))
        store.put(store(3))
        // The index as 0.31.1 wrote it: the words inside each entry.
        val index = File(root, "library.json")
        val words = ""","lyrics":{"text":"to me","lines":[{"time":16.33,"text":"to me"}],"synced":true}"""
        index.writeText(index.readText().replace(Regex(""""file":"([12])\.mp3","bytes":32""")) { it.value + words })
        // Song 2 was asked about online before the move ran.
        File(root, "lyrics").mkdirs()
        File(root, "lyrics/2.json").writeText("""{"text":"As I","lines":[{"time":20.59,"text":"As I"}],"synced":true}""")

        val later = ArrayDeque<Runnable>()
        val moved = DownloadStore(root, writer = { later.addLast(it) })
        assertEquals("readable before the move has run", old, moved.lyricsOf(1))
        while (later.isNotEmpty()) later.removeFirst().run()

        assertEquals(old, moved.lyricsOf(1))
        assertEquals("the file that was already there is the newer answer", newer, moved.lyricsOf(2))
        assertNull(moved.lyricsOf(3))
        assertTrue(moved.snapshot.tracks.none { it.lyrics != null })
        assertFalse(index.readText().contains("lyrics"))
        assertEquals(old, DownloadStore(root).lyricsOf(1))
    }

    @Test
    fun `words taken away before the move ran do not come back with it`() {
        store.put(store(1))
        val index = File(root, "library.json")
        index.writeText(
            index.readText().replace(
                """"bytes":32""",
                """"bytes":32,"lyrics":{"text":"wrong","lines":[{"time":1.0,"text":"wrong"}],"synced":true}""",
            )
        )
        val later = ArrayDeque<Runnable>()
        val old = DownloadStore(root, writer = { later.addLast(it) })

        old.applyLyrics(1, Lyrics())
        while (later.isNotEmpty()) later.removeFirst().run()

        assertNull(old.lyricsOf(1))
        assertNull(DownloadStore(root).lyricsOf(1))
    }

    @Test
    fun `a write that fails is tried again and loses nothing`() {
        val later = ArrayDeque<Runnable>()
        val async = DownloadStore(root, writer = { later.addLast(it) })
        // A directory where the temporary file belongs makes every write fail.
        val block = File(root, "library.json.tmp").apply { mkdirs() }

        async.put(store(1))
        later.removeFirst().run()
        assertTrue("still held in memory", async.isDownloaded(1))
        assertEquals("nothing reached the file", 0, DownloadStore(root).count)
        assertEquals("and the write is queued once more", 1, later.size)

        block.delete()
        later.removeFirst().run()
        assertEquals(1, DownloadStore(root).count)
        assertTrue(later.isEmpty())
    }

    @Test
    fun `a write that keeps failing waits for the next change instead of spinning`() {
        val later = ArrayDeque<Runnable>()
        val async = DownloadStore(root, writer = { later.addLast(it) })
        val block = File(root, "library.json.tmp").apply { mkdirs() }

        async.put(store(1))
        var tries = 0
        while (later.isNotEmpty()) {
            later.removeFirst().run()
            tries++
        }
        assertEquals(3, tries)

        block.delete()
        async.put(store(2))
        while (later.isNotEmpty()) later.removeFirst().run()
        assertEquals("the next change writes both", 2, DownloadStore(root).count)
    }

    @Test
    fun `a baseline that did not change is not written again`() {
        val later = ArrayDeque<Runnable>()
        val async = DownloadStore(root, writer = { later.addLast(it) })
        val list = OfflineCollection(kind = "stars", id = 5, ids = listOf(5, 4), trackIds = listOf(1, 2))
        async.rememberCollection(list)
        while (later.isNotEmpty()) later.removeFirst().run()

        async.rememberCollection(list.copy())
        async.rememberGenres(emptyList())

        assertTrue("nothing queued", later.isEmpty())
    }

    @Test
    fun `the queue outlives the process`() {
        store.saveQueue(listOf(track(3), track(1)))

        assertEquals(listOf(3, 1), DownloadStore(root).loadQueue().map { it.id })
    }

    @Test
    fun `a queue that cannot be read is an empty one`() {
        File(root, "queue.json").writeText("{ not json")

        assertTrue(DownloadStore(root).loadQueue().isEmpty())
    }

    @Test
    fun `what was downloaded is still there after a restart`() {
        store.put(store(1))
        store.rememberCover("/covers/album-7.jpg")
        File(store.coverDir, DownloadStore.coverName("/covers/album-7.jpg")).writeBytes(ByteArray(4))

        // A second store over the same directory is what a cold start is.
        val again = DownloadStore(root)

        assertTrue(again.isDownloaded(1))
        assertEquals(1, again.count)
        assertEquals(32L, again.bytes)
        assertEquals("1.mp3", again.fileOf(1)?.name)
        assertTrue(again.coverOf("/covers/album-7.jpg")?.isFile == true)
    }

    @Test
    fun `a song that was never downloaded has no file`() {
        assertFalse(store.isDownloaded(1))
        assertNull(store.fileOf(1))
        assertNull(store.coverOf("/covers/album-7.jpg"))
        assertNull(store.coverOf(null))
    }

    @Test
    fun `an entry whose file vanished does not survive the next start`() {
        store.put(store(1))
        store.put(store(2))
        store.targetOf(1, "mp3").delete()

        // What a phone that ran out of space, or storage that was cleared,
        // leaves behind - and exactly the lie this feature must not tell.
        assertNull(store.fileOf(1))
        assertEquals(1, store.prune())

        val again = DownloadStore(root)
        assertFalse(again.isDownloaded(1))
        assertTrue(again.isDownloaded(2))
    }

    @Test
    fun `removing a song takes its file, and leaves the playlist's own list alone`() {
        store.put(store(1))
        store.put(store(2))
        store.rememberCollection(OfflineCollection(id = 5, name = "Abends", trackIds = listOf(1, 2)))

        store.remove(1)

        assertFalse(store.targetOf(1, "mp3").exists())
        assertTrue(store.targetOf(2, "mp3").exists())
        // The list is what the *server* said the playlist holds, and it is the
        // baseline the next reconcile diffs against. Editing it from this side
        // would read as "the server dropped this song" and delete it a second
        // time - or fetch it back, because the server still has it. Deleting a
        // download on purpose is recorded as an exclusion instead.
        assertEquals(listOf(1, 2), store.snapshot.playlists.single().trackIds)
    }

    @Test
    fun `a playlist that loses its last song loses its entry`() {
        store.put(store(1))
        store.rememberCollection(OfflineCollection(id = 5, name = "Abends", trackIds = listOf(1)))

        store.remove(1)

        assertTrue(store.snapshot.playlists.isEmpty())
    }

    @Test
    fun `removing a song costs no other collection its standing order`() {
        store.put(store(1))
        // Asked for and still in the queue, and a list made offline that is empty so far.
        store.rememberCollection(OfflineCollection(id = 5, name = "Abends", trackIds = listOf(7, 8)))
        store.rememberCollection(OfflineCollection(id = -1, name = "Neu"))

        store.remove(1)

        assertEquals(setOf("playlist:5", "playlist:-1"), store.snapshot.playlists.map { it.key }.toSet())
    }

    // --- Who still wants a song, and who deleted one on purpose ---------------

    @Test
    fun `a song is held by every collection that lists it, and by a hand download`() {
        store.rememberCollection(OfflineCollection(kind = "playlist", id = 5, trackIds = listOf(1, 2)))
        store.rememberCollection(OfflineCollection(kind = "album", id = 9, trackIds = listOf(2, 3)))
        store.rememberManual(listOf(4))

        val playlist = OfflineCollection(kind = "playlist", id = 5).key
        // Song 2 is in the album as well: the playlist letting go is not enough.
        assertTrue(store.isHeld(2, exceptKey = playlist))
        // Song 1 is only in this playlist, so it really is going.
        assertFalse(store.isHeld(1, exceptKey = playlist))
        // And one somebody fetched on its own is held by that alone.
        assertTrue(store.isHeld(4, exceptKey = playlist))
        assertEquals(setOf(2, 3, 4), store.heldBy(exceptKey = playlist))
    }

    @Test
    fun `the holders of a song are the collections, never the hand download`() {
        store.rememberCollection(OfflineCollection(kind = "album", id = 9, name = "Low", trackIds = listOf(1, 2)))
        store.rememberCollection(OfflineCollection(kind = "playlist", id = 5, name = "Abends", trackIds = listOf(2)))
        store.rememberManual(listOf(2, 3))

        assertEquals(listOf("Low"), store.holdersOf(1).map { it.name })
        assertEquals(listOf("Low", "Abends"), store.holdersOf(2).map { it.name })
        assertTrue(store.holdersOf(3).isEmpty())
    }

    @Test
    fun `letting go of hand downloads frees only what no collection holds`() {
        store.rememberCollection(OfflineCollection(kind = "playlist", id = 5, trackIds = listOf(2)))
        store.rememberManual(listOf(1, 2, 4))

        // 1 was only fetched by hand, 2 is in a playlist too, 3 was never manual.
        assertEquals(listOf(1, 3), store.dropManual(listOf(1, 2, 3)))
        assertEquals(listOf(4), store.snapshot.manual)
        assertTrue(store.isHeld(2))
        assertFalse(store.isHeld(1))
    }

    @Test
    fun `a genre selection and a single genre are different collections`() {
        store.rememberCollection(OfflineCollection(kind = "genre", id = 3, ids = listOf(3), trackIds = listOf(1)))
        store.rememberCollection(
            OfflineCollection(kind = "genre", id = 3, ids = listOf(3, 7), trackIds = listOf(2))
        )

        // Matched on the whole selection, or `/genres/3,7` would overwrite the
        // baseline of `/genres/3`.
        assertEquals(2, store.collections.size)
        assertEquals(listOf(1), store.collectionOf("genre", listOf(3))?.trackIds)
        assertEquals(listOf(2), store.collectionOf("genre", listOf(3, 7))?.trackIds)
    }

    @Test
    fun `a song deleted on purpose stays deleted until it is asked for again`() {
        store.exclude(listOf(3))
        assertEquals(listOf(3), store.snapshot.excluded)

        store.unexclude(listOf(3))
        assertTrue(store.snapshot.excluded.isEmpty())
    }

    @Test
    fun `a playlist made on this phone keeps its songs when it gets a real id`() {
        store.put(store(1))
        store.rememberCollection(OfflineCollection(kind = "playlist", id = -1, name = "Flug", trackIds = listOf(1)))

        store.remapCollection("playlist", local = -1, real = 42, name = "Flug")

        assertNull(store.collectionOf("playlist", listOf(-1)))
        assertEquals(listOf(1), store.collectionOf("playlist", listOf(42))?.trackIds)
        assertEquals("Flug", store.collectionOf("playlist", listOf(42))?.name)
    }

    @Test
    fun `a song can be put into a playlist and taken out again without a server`() {
        store.addToCollection(7, 1, name = "Abends")
        store.addToCollection(7, 2)
        assertEquals(listOf(1, 2), store.collectionOf("playlist", listOf(7))?.trackIds)
        assertEquals("Abends", store.collectionOf("playlist", listOf(7))?.name)

        store.removeFromCollection(7, 1)
        assertEquals(listOf(2), store.collectionOf("playlist", listOf(7))?.trackIds)

        // Twice is once: a song sits in a playlist or it does not.
        store.addToCollection(7, 2)
        assertEquals(listOf(2), store.collectionOf("playlist", listOf(7))?.trackIds)
    }

    @Test
    fun `a star given without a server is on the row after a restart`() {
        store.put(store(1))
        store.applyRating(1, 4)

        assertEquals(4, DownloadStore(root).entryOf(1)?.track?.stars)
    }

    @Test
    fun `a change is seen at once and written later, and a burst is written once`() {
        val later = ArrayDeque<Runnable>()
        val async = DownloadStore(root, writer = { later.addLast(it) })

        async.put(store(1))
        async.applyRating(1, 3)
        async.applyRating(1, 5)

        assertEquals(5, async.entryOf(1)?.track?.stars)
        assertEquals("nothing on disk until the writer runs", 0, DownloadStore(root).count)
        assertEquals("three changes, one write queued", 1, later.size)

        later.removeFirst().run()
        assertEquals(5, DownloadStore(root).entryOf(1)?.track?.stars)

        async.applyRating(1, 2)
        assertEquals("a new change after the write queues a new one", 1, later.size)
        later.removeFirst().run()
        assertEquals(2, DownloadStore(root).entryOf(1)?.track?.stars)
    }

    @Test
    fun `downloading a song again replaces the old file rather than leaving two`() {
        store.put(store(1, extension = "mp3"))
        store.put(store(1, extension = "flac", bytes = 64))

        assertFalse(store.targetOf(1, "mp3").exists())
        assertEquals("1.flac", store.fileOf(1)?.name)
        assertEquals(1, store.count)
        assertEquals(64L, store.bytes)
    }

    @Test
    fun `clearing takes every file, and leaves the login alone`() {
        store.put(store(1))
        store.rememberAccount(Bootstrap(user = User(id = 1, username = "alex")))

        store.clear()

        assertEquals(0, store.count)
        assertTrue(store.audioDir.listFiles().orEmpty().isEmpty())
        assertTrue(DownloadStore(root).snapshot.tracks.isEmpty())
        // The part that is not obvious and is the whole reason clear() is not a
        // wipe: throwing away the songs on this phone says nothing about who is
        // logged in. It used to take the account too, and a cold start with no
        // network then offered the login screen - for a server that was not
        // there, to somebody who had never been logged out.
        assertEquals("alex", store.snapshot.account?.user?.username)
        assertEquals("alex", DownloadStore(root).snapshot.account?.user?.username)
    }

    @Test
    fun `logging out is the one thing that takes the account away`() {
        store.rememberAccount(Bootstrap(user = User(id = 1, username = "alex")))

        store.forgetAccount()

        assertNull(store.snapshot.account)
        assertNull(DownloadStore(root).snapshot.account)
    }

    @Test
    fun `the last look at the account survives, or nothing could be drawn offline`() {
        store.rememberAccount(
            Bootstrap(user = User(id = 1, username = "alex", displayName = "Alex"), siteName = "Sonorus")
        )

        assertEquals("Alex", DownloadStore(root).snapshot.account?.user?.displayName)
    }

    @Test
    fun `an unreadable index costs the downloads and not the login`() {
        store.put(store(1))
        store.rememberAccount(Bootstrap(user = User(id = 1, username = "alex")))
        File(root, "library.json").writeText("{ half a file")

        val again = DownloadStore(root)

        assertEquals(0, again.count)
        assertEquals("alex", again.snapshot.account?.user?.username)
    }

    @Test
    fun `an index from an older version costs the downloads and not the login`() {
        store.put(store(1))
        store.rememberAccount(Bootstrap(user = User(id = 1, username = "alex")))
        // What an app update that bumped the snapshot version leaves behind.
        File(root, "library.json").writeText("""{"version":0,"tracks":[]}""")

        val again = DownloadStore(root)

        assertEquals(0, again.count)
        assertEquals("alex", again.snapshot.account?.user?.username)
    }

    @Test
    fun `an account written into the old index is taken over rather than dropped`() {
        // Exactly the file an app installed before the account moved out has.
        File(root, "library.json").writeText(
            """{"version":1,"tracks":[],"covers":[],"playlists":[],"genres":[],""" +
                """"account":{"user":{"id":1,"username":"alex","displayName":"Alex"}}}"""
        )

        val again = DownloadStore(root)

        assertEquals("Alex", again.snapshot.account?.user?.displayName)
        // And it is moved into its own file, so the next version bump cannot
        // take it either.
        assertTrue(File(root, "account.json").isFile)
    }

    @Test
    fun `an index that cannot be read starts empty instead of throwing`() {
        store.put(store(1))
        File(root, "library.json").writeText("{ this is not json")

        val again = DownloadStore(root)

        assertEquals(0, again.count)
        assertFalse(again.isDownloaded(1))
    }

    @Test
    fun `an index that does not name its version is not taken for the current one`() {
        // What a future migration depends on: a file written before the format
        // changed has to read as older, not as whatever the default now is.
        File(root, "library.json").writeText("""{"tracks":[{"track":{"id":1},"file":"1.mp3"}]}""")

        assertEquals(0, DownloadStore(root).count)
    }

    @Test
    fun `a cover path can never write outside the covers folder`() {
        assertEquals("covers_album-7.jpg", DownloadStore.coverName("/covers/album-7.jpg"))
        assertEquals(".._.._etc_passwd", DownloadStore.coverName("/../../etc/passwd"))
        assertFalse(DownloadStore.coverName("/covers/a b.jpg").contains('/'))
    }

    @Test
    fun `the place in a book is written onto the download and survives a restart`() {
        val part = Track(id = 1, title = "Teil 1", audiobookId = 100, bookKind = "book", duration = 600.0)
        store.put(DownloadedTrack(track = part, file = "1.mp3", bytes = 32))

        store.applyProgress(1, position = 120.0, completed = false)

        assertEquals(120.0, store.entryOf(1)?.track?.position ?: 0.0, 0.001)
        assertEquals(120.0, store.entryOf(1)?.track?.resumeAt ?: 0.0, 0.001)
        assertEquals(120.0, DownloadStore(root).entryOf(1)?.track?.position ?: 0.0, 0.001)

        // Once it is done with, playback picks up at the front of it again -
        // the same rule the server's `partsOf` applies.
        store.applyProgress(1, position = 599.0, completed = true)
        assertEquals(0.0, store.entryOf(1)?.track?.resumeAt ?: -1.0, 0.001)
        assertTrue(store.entryOf(1)?.track?.completed == true)
    }

    @Test
    fun `a song has no place to remember, so none is written`() {
        store.put(store(1))

        store.applyProgress(1, position = 45.0, completed = false)

        assertEquals(0.0, store.entryOf(1)?.track?.position ?: -1.0, 0.001)
    }

    @Test
    fun `a name stored with a look-alike is read back the way it was meant`() {
        val file = store.targetOf(1, "flac").apply { writeBytes(ByteArray(32)) }
        val old = Track(id = 1, title = "40\uff1a1", artist = "AC\u2215DC", album = "All Fine \u2215 eniF llA")
        store.put(DownloadedTrack(track = old, file = file.name, bytes = file.length()))
        store.rememberCollection(OfflineCollection(kind = "drama", id = 47, name = "125\u2215Feuermond", trackIds = listOf(1)))
        store.rememberCollection(OfflineCollection(kind = "playlist", id = 5, name = "Rock\uff1f", trackIds = listOf(1)))

        val reloaded = DownloadStore(root)

        assertEquals("40:1", reloaded.entryOf(1)?.track?.title)
        assertEquals("AC/DC", reloaded.entryOf(1)?.track?.artist)
        assertEquals("All Fine / eniF llA", reloaded.entryOf(1)?.track?.album)
        assertEquals(listOf("125/Feuermond", "Rock\uff1f"), reloaded.collections.map { it.name })
    }

    @Test
    fun `the file extension comes from the server, then from the codec, then a default`() {
        assertEquals("flac", DownloadStore.extensionFor(track(1, codec = "mp3"), "audio/flac"))
        // The header may carry parameters; they are not part of the type.
        assertEquals("flac", DownloadStore.extensionFor(track(1), "audio/flac; charset=binary"))
        assertEquals("mp3", DownloadStore.extensionFor(track(1, codec = "MP3"), null))
        assertEquals("audio", DownloadStore.extensionFor(track(1), null))
        assertEquals("audio", DownloadStore.extensionFor(track(1), "application/octet-stream"))
    }

    @Test
    fun `the loudness measured after the download arrives with the next answer`() {
        store.put(store(1))
        store.put(store(2))
        val measured = track(1).copy(loudness = -9.5, peak = 0.3, albumLoudness = -10.0, albumPeak = 0.5, title = "Umbenannt")

        store.applyLoudness(listOf(measured, track(2), track(3).copy(loudness = -8.0)))

        val row = DownloadStore(root).entryOf(1)!!.track
        assertEquals(listOf(-9.5, 0.3, -10.0, 0.5), listOf(row.loudness, row.peak, row.albumLoudness, row.albumPeak))
        assertEquals("only the loudness", "Song 1", row.title)
        assertNull(store.entryOf(2)?.track?.loudness)
        assertFalse(store.isDownloaded(3))

        val before = store.snapshot
        store.applyLoudness(listOf(measured, track(2)))
        assertTrue("nothing new, nothing written", before === store.snapshot)
    }

    @Test
    fun `the places of a whole book are written at once`() {
        store.put(store(1).let { it.copy(track = it.track.copy(audiobookId = 7, position = 12.0, resumeAt = 12.0)) })
        store.put(store(2).let { it.copy(track = it.track.copy(audiobookId = 7)) })
        val before = store.snapshot.tracks.map { it.track }

        store.applyPlaces(before.map { it.copy(position = 0.0, completed = true, resumeAt = 0.0) })
        assertTrue(DownloadStore(root).snapshot.tracks.all { it.track.completed && it.track.resumeAt == 0.0 })

        store.applyPlaces(before)
        assertEquals(before, DownloadStore(root).snapshot.tracks.map { it.track })
    }

    @Test
    fun `an intro found after the download is kept with the episode`() {
        store.putVideo(DownloadedVideo(info = PlayerInfo(id = 5, kind = "show"), file = "5.mkv"))
        store.applyVideoMarks(5, VideoSpan(75.5, 95.4), 2_869.6)

        val stored = DownloadStore(root).videoOf(5)!!.info
        assertEquals(VideoSpan(75.5, 95.4), stored.intro)
        assertEquals(2_869.6, stored.credits!!, 1e-9)

        val before = store.snapshot
        store.applyVideoMarks(5, VideoSpan(75.5, 95.4), 2_869.6)
        store.applyVideoMarks(6, null, 10.0)
        assertTrue("nothing new, nothing written", before === store.snapshot)
    }
}
