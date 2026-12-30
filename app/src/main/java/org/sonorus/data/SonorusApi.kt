package org.sonorus.data

import org.sonorus.data.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.put
import okhttp3.Cookie
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** An error the server itself produced, carrying its German message. */
class ApiException(val code: String, override val message: String) : IOException(message)

/**
 * The whole Sonorus REST API.
 *
 * Nothing on the server had to change for this: a native client sends neither
 * `Origin` nor `Sec-Fetch-Site`, and `rejectCrossSite` in `src/lib/security.js`
 * deliberately lets such requests through ("CSRF is strictly a browser
 * problem"). So the app speaks the same API the web client does.
 */
/**
 * How every answer from the server is read.
 *
 * Out here rather than inside [SonorusApi] so a test can decode a recorded body
 * with the *real* settings. A body that decodes here and not in a test with a
 * hand-written `Json { }` teaches nothing about the app.
 */
internal val ApiJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
}

/**
 * Whether a 401 calls for a login. Not when another call has logged in since this one was sent,
 * and not with a password the server has already refused: each try counts towards its lockout.
 */
internal fun reloginNeeded(sentCookie: String, currentCookie: String, password: String, refused: String?): Boolean =
    sentCookie == currentCookie && password.isNotEmpty() && password != refused

class SonorusApi(private val session: Session) {

    private val json = ApiJson

    val client: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(session.cookieJar)
        // Ten seconds, not the library's thirty: this is the *connect*, and the
        // only thing a longer one buys is a longer wait before the app decides
        // the server is gone and shows the downloads instead. A handshake that
        // has not happened in ten seconds is not going to.
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        // A streamed file must not be cut off mid-track on a slow connection.
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    /** Serialises re-logins so ten parallel 401s do not cause ten logins. */
    private val loginLock = Mutex()

    private class Answer(val text: String, val status: Int, val ok: Boolean)

    // --- URLs -----------------------------------------------------------------

    val serverUrl: String get() = session.serverUrl

    /** `/covers/album-3.jpg` -> an absolute URL the image loader can fetch. */
    fun coverUrl(path: String?): String? =
        if (path.isNullOrEmpty()) null else session.serverUrl + path

    /**
     * `res.sendFile(..., { acceptRanges: true })` on the server means Range
     * requests work, which is what gives ExoPlayer its seek bar for free.
     *
     * The original carries **no query at all** rather than `?q=original`, and
     * that is deliberate on both sides: the URL is what ExoPlayer keys its cache
     * and its `Range` requests on, and the plain stream has to keep the plain
     * URL. It is also what every queue saved before the quality setting existed
     * still asks for.
     */
    fun streamUrl(trackId: Int, quality: Quality = Quality.ORIGINAL): String {
        val base = "${session.serverUrl}/api/stream/$trackId"
        return if (quality == Quality.ORIGINAL) base else "$base?q=${quality.wire}"
    }

    /** What this server can serve, so a picker never offers what cannot work. */
    suspend fun quality(): QualityResponse = get("/api/quality")

    // --- Login ----------------------------------------------------------------

    /**
     * The same form POST the browser makes. A success is the 302 redirect the
     * route answers with; wrong credentials render the login page again with
     * 401, and the per-IP limiter answers 429.
     *
     * Redirects are deliberately not followed - the cookie arrives with the 302
     * itself, and following it would pull down the whole app shell for nothing.
     */
    suspend fun login(server: String, user: String, pass: String): Unit = withContext(Dispatchers.IO) {
        val base = server.trim().trimEnd('/')
        val url = (base + "/login").toHttpUrlOrNull()
            ?: throw ApiException("bad_url", "Die Server-Adresse ist keine gültige URL.")

        val body = FormBody.Builder()
            .add("username", user)
            .add("password", pass)
            .add("next", "/")
            .build()

        val noRedirects = client.newBuilder().followRedirects(false).build()
        val request = Request.Builder().url(url).post(body).build()

        noRedirects.newCall(request).execute().use { res ->
            when {
                // Only the redirect that carries the session: an http-to-https or proxy redirect is not a login.
                res.isRedirect && Cookie.parseAll(res.request.url, res.headers).any(session.cookieJar::isSession) -> Unit
                res.isRedirect -> throw ApiException(
                    "bad_url",
                    "Der Server hat auf eine andere Adresse umgeleitet - stimmt die Server-Adresse?",
                )
                res.code == 401 -> throw ApiException("bad_login", "Benutzername oder Passwort falsch.")
                res.code == 429 -> throw ApiException("blocked", "Zu viele Fehlversuche. Bitte kurz warten.")
                // The setup page redirects here when no account exists yet.
                res.code == 200 -> throw ApiException("bad_login", "Benutzername oder Passwort falsch.")
                else -> throw ApiException("http_${res.code}", statusMessage(res.code))
            }
        }
        session.store(base, user, pass)
        refusedPassword = null
    }

    /** The session a request is about to carry; hand it to [relogin] if that request comes back 401. */
    val sessionCookie: String get() = session.cookieJar.value

    /**
     * Logs in again with the credentials already stored, and lets ten callers
     * at once cause one login rather than ten.
     *
     * [call] does this by itself for the JSON API. A download speaks HTTP
     * directly - it streams a file rather than parsing a body - so it needs the
     * same recovery in a form it can use.
     */
    suspend fun relogin(sentCookie: String = session.cookieJar.value) {
        loginLock.withLock {
            if (!reloginNeeded(sentCookie, session.cookieJar.value, session.password, refusedPassword)) return
            try {
                login(session.serverUrl, session.username, session.password)
            } catch (error: ApiException) {
                if (error.code == "bad_login") refusedPassword = session.password
                throw error
            }
        }
    }

    /** The password the server last refused; not tried again until another one is stored. */
    @Volatile
    private var refusedPassword: String? = null

    suspend fun logout() = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(session.serverUrl + "/logout")
                .post(FormBody.Builder().build())
                .build()
            // The server only clears the cookie, so the button need not wait out a dead connection.
            client.newBuilder().followRedirects(false).callTimeout(2, TimeUnit.SECONDS).build()
                .newCall(request).execute().close()
        }
        session.clear()
    }

    // --- Plumbing -------------------------------------------------------------

    private fun url(path: String, query: Map<String, String?> = emptyMap()): HttpUrl {
        val base = (session.serverUrl + path).toHttpUrlOrNull()
            ?: throw ApiException("bad_url", "Die Server-Adresse ist keine gültige URL.")
        if (query.isEmpty()) return base
        return base.newBuilder().apply {
            for ((k, v) in query) if (!v.isNullOrEmpty()) addQueryParameter(k, v)
        }.build()
    }

    private fun jsonBody(build: JsonObject): RequestBody =
        build.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

    /**
     * Runs a call and hands back its body, once the server has answered with a success.
     *
     * A 401 means the session cookie is gone - expired after its 30 days, or
     * invalidated by a password change. The credentials are still here, so the
     * app logs in again and retries once instead of throwing the user out.
     */
    private suspend fun call(request: Request, retry: Boolean = true): Answer =
        withContext(Dispatchers.IO) {
            val sentCookie = session.cookieJar.value
            val answer = client.newCall(request).execute().use { res ->
                Answer(res.body?.string().orEmpty(), res.code, res.isSuccessful)
            }
            val status = answer.status

            if (status == 401 && retry && session.password.isNotEmpty() && session.password != refusedPassword) {
                relogin(sentCookie)
                return@withContext call(request.newBuilder().build(), retry = false)
            }

            if (!answer.ok) {
                val parsed = runCatching { json.parseToJsonElement(answer.text) }.getOrNull()
                    ?: throw notJson(status)
                val err = runCatching { json.decodeFromJsonElement(ApiError.serializer(), parsed) }.getOrNull()
                throw ApiException(err?.error ?: "http_$status", err?.message ?: statusMessage(status))
            }
            answer
        }

    // If the body is not JSON it did not come from Sonorus at all: a proxy answered
    // instead, and the status is the only clue.
    private fun notJson(status: Int) = ApiException("not_json", statusMessage(status))

    // Straight from the text, off the caller's thread. Through a JsonElement tree first, a list
    // of 12,000 songs cost about 60 MB of garbage on top of the decode itself.
    private suspend inline fun <reified T> answer(request: Request): T {
        val answer = call(request)
        return withContext(Dispatchers.Default) {
            try {
                json.decodeFromString<T>(answer.text)
            } catch (failure: IllegalArgumentException) {
                if (runCatching { json.parseToJsonElement(answer.text) }.isFailure) throw notJson(answer.status)
                throw failure
            }
        }
    }

    private suspend inline fun <reified T> get(path: String, query: Map<String, String?> = emptyMap()): T =
        answer(Request.Builder().url(url(path, query)).get().build())

    private suspend inline fun <reified T> post(path: String, body: JsonObject = JsonObject(emptyMap())): T =
        answer(Request.Builder().url(url(path)).post(jsonBody(body)).build())

    private suspend inline fun <reified T> put(path: String, body: JsonObject): T =
        answer(Request.Builder().url(url(path)).put(jsonBody(body)).build())

    private suspend inline fun <reified T> patch(path: String, body: JsonObject): T =
        answer(Request.Builder().url(url(path)).patch(jsonBody(body)).build())

    private suspend inline fun <reified T> delete(path: String): T =
        answer(Request.Builder().url(url(path)).delete().build())

    // --- Bootstrap and library ------------------------------------------------

    suspend fun bootstrap(): Bootstrap = get("/api/bootstrap")

    suspend fun tracks(
        q: String = "",
        sort: String = "title",
        dir: String = "asc",
        limit: Int = 0,
        offset: Int = 0,
    ): TracksResponse = get(
        "/api/tracks",
        mapOf(
            "q" to q,
            "sort" to sort,
            "dir" to dir,
            "limit" to limit.takeIf { it > 0 }?.toString(),
            "offset" to offset.takeIf { it > 0 }?.toString(),
        ),
    )

    suspend fun tracksByIds(ids: List<Int>): TracksResponse =
        post("/api/tracks/by-ids", buildJsonObject { put("ids", JsonArray(ids.map { JsonPrimitive(it) })) })

    suspend fun track(id: Int): TrackResponse = get("/api/tracks/$id")

    /**
     * The words of one song. Its own endpoint on purpose: a text block has no
     * business riding along in the track projection every list selects.
     */
    suspend fun lyrics(id: Int): LyricsResponse = get("/api/tracks/$id/lyrics")

    /**
     * Moves this song's text against the music, in seconds and positive for
     * later. Its own endpoint rather than part of the track PATCH, because it
     * is written from a control that moves while the song plays.
     *
     * The server clamps to +/-5 and rounds to a tenth and answers with what it
     * really stored. That answer is deliberately not read back: the control
     * clamps and rounds to the same numbers, and a late reply landing on a
     * value the finger has already moved past would drag the slider backwards.
     */
    suspend fun setLyricsOffset(id: Int, offset: Double) {
        put<JsonElement>("/api/tracks/$id/lyrics-offset", buildJsonObject { put("offset", offset) })
    }

    /** Whether the words of a `.lrc` fit. Answers with the lyrics the song has now. */
    suspend fun reviewLyrics(id: Int, fits: Boolean): LyricsResponse =
        post("/api/tracks/$id/lyrics-review", buildJsonObject { put("fits", fits) })

    suspend fun artists(q: String = ""): ArtistsResponse = get("/api/artists", mapOf("q" to q))

    suspend fun artist(id: Int): ArtistResponse = get("/api/artists/$id")

    suspend fun albums(q: String = "", sort: String = "title", dir: String = "asc"): AlbumsResponse =
        get("/api/albums", mapOf("q" to q, "sort" to sort, "dir" to dir))

    suspend fun album(id: Int): AlbumResponse = get("/api/albums/$id")

    suspend fun genres(): GenresResponse = get("/api/genres")

    /** Several at once: `/genres/1,4` is one combined list, not two. */
    suspend fun genre(ids: List<Int>): GenreResponse = get("/api/genres/${ids.joinToString(",")}")

    /** `0` is "Nicht bewertet"; several ratings at once give one list. */
    suspend fun stars(values: List<Int>): StarsResponse = get("/api/stars/${values.joinToString(",")}")

    suspend fun home(): HomeResponse = get("/api/home")

    /**
     * `unrated` narrows the random run to what has no star yet.
     *
     * 300 is the web app's number, and it used to be 60 here. Sixty is under
     * four hours of one run and then the queue wraps and deals the *same* sixty
     * again - which is most of why the random run on the phone kept turning up
     * the same names while the browser did not.
     */
    suspend fun shuffle(limit: Int = 300, unrated: Boolean = false): ShuffleResponse =
        get(
            "/api/shuffle",
            mapOf("limit" to limit.toString(), "unrated" to if (unrated) "1" else null),
        )

    suspend fun search(q: String): SearchResponse = get("/api/search", mapOf("q" to q))

    // --- Ratings and plays ----------------------------------------------------

    /** [kind] is the collection's path: artists, albums or genres. */
    suspend fun setFavorite(kind: String, id: Int, favorite: Boolean): FavoriteResponse =
        put("/api/$kind/$id/favorite", buildJsonObject { put("favorite", favorite) })

    suspend fun rate(trackId: Int, stars: Int): RatingResponse =
        put("/api/tracks/$trackId/rating", buildJsonObject { put("stars", stars) })

    /**
     * `playedAt` is sent only by [org.sonorus.data.PlayLog], for a play that was
     * heard offline and is going out late: without it the server stamps the play
     * on arrival, and a fortnight away would land on one day. An ordinary play
     * leaves it empty and is stamped when it happens, as it always was.
     *
     * **It has to carry its zone**, which `Instant.toString()` does. Measured
     * 2026-08-31: `recordPlay` parses the value with `new Date(...)`, and Node
     * reads a space-separated `2026-08-30 23:54:37` as the *server's* local
     * time - the same play came back two hours early on a CEST server, which is
     * enough to file a late evening under the day before. With the `Z` there is
     * nothing left to interpret.
     */
    suspend fun startPlay(trackId: Int, seconds: Double, playedAt: String = "", source: String = ""): PlayResponse =
        post("/api/plays", buildJsonObject {
            put("trackId", trackId)
            put("seconds", seconds)
            if (playedAt.isNotEmpty()) put("playedAt", playedAt)
            // The route the queue came from, for "Weiterhören"; the server keeps only real lists.
            if (source.isNotEmpty()) put("source", source)
        })

    suspend fun updatePlay(playId: Int, seconds: Double) {
        put<JsonElement>("/api/plays/$playId", buildJsonObject { put("seconds", seconds) })
    }

    suspend fun clearHistory() {
        delete<JsonElement>("/api/plays")
    }

    // --- Spoken word ----------------------------------------------------------
    // Three libraries, two shapes. Audiobooks and radio plays are the same
    // endpoints at two paths ("audiobooks" / "audiodramas"), which is what the
    // `base` argument is - see spokenRoutes in the server's src/routes/api.js.

    suspend fun podcasts(): PodcastsResponse = get("/api/podcasts")

    /** `sort` is "new" or "old"; the server remembers the choice per account. */
    suspend fun podcast(id: Int, sort: String? = null): PodcastResponse =
        get("/api/podcasts/$id", mapOf("sort" to sort))

    /**
     * Where the listener stopped in an episode or a book part. `completed` says
     * it is done with; the server takes both and the two clients agree on it.
     */
    suspend fun setProgress(trackId: Int, position: Double, completed: Boolean? = null) {
        put<JsonElement>("/api/progress/$trackId", buildJsonObject {
            put("position", position)
            if (completed != null) put("completed", completed)
        })
    }

    suspend fun spoken(base: String): SpokenResponse = get("/api/$base")

    suspend fun spokenAuthor(base: String, id: Int): SpokenAuthorResponse =
        get("/api/$base/authors/$id")

    suspend fun book(base: String, id: Int): BookResponse = get("/api/$base/books/$id")

    suspend fun setBookHeard(base: String, id: Int, heard: Boolean): BookResponse =
        put("/api/$base/books/$id/heard", buildJsonObject { put("heard", heard) })

    /** The narrator and the release date. A radio play sends only the date. */
    suspend fun editBook(base: String, id: Int, narrator: String?, date: String): BookResponse =
        patch("/api/$base/books/$id", buildJsonObject {
            if (narrator != null) put("narrator", narrator)
            put("date", date)
        })

    suspend fun editAuthorCover(base: String, id: Int, cover: JsonElement): SpokenAuthorResponse =
        patch("/api/$base/authors/$id", buildJsonObject { put("cover", cover) })

    // --- eBooks ---------------------------------------------------------------

    suspend fun ebooks(): EbooksResponse = get("/api/ebooks")

    suspend fun ebookAuthor(id: Int): EbookAuthorResponse = get("/api/ebooks/authors/$id")

    suspend fun ebook(id: Int): EbookResponse = get("/api/ebooks/books/$id")

    suspend fun setEbookProgress(
        id: Int,
        doc: Int,
        ratio: Double,
        finished: Boolean,
    ): EbookProgressResponse =
        put("/api/ebooks/books/$id/progress", buildJsonObject {
            put("doc", doc)
            put("ratio", ratio)
            put("finished", finished)
        })

    /**
     * Where one file of a book lives, under the path it has inside the zip.
     *
     * The path is mirrored rather than rewritten, so the relative links a
     * chapter was written with resolve by themselves. It is also why the
     * WebView has to fetch these through the app's own client - they need the
     * session cookie like every other request.
     */
    fun ebookReadUrl(id: Int, href: String): String =
        "${session.serverUrl}/api/ebooks/books/$id/read/$href"

    /** The EPUB itself, for taking the book along. */
    fun ebookFileUrl(id: Int): String = "${session.serverUrl}/api/ebooks/books/$id/file"

    // --- Playlists ------------------------------------------------------------

    suspend fun playlists(): PlaylistsResponse = get("/api/playlists")

    /** `sort` and `dir` only order a dynamic playlist; empty keeps interpret > album > track. */
    suspend fun playlist(id: Int, sort: String = "", dir: String = ""): PlaylistResponse =
        get("/api/playlists/$id", mapOf("sort" to sort, "dir" to dir))

    // --- Dynamic playlists ----------------------------------------------------

    suspend fun createDynamicPlaylist(): PlaylistTreeResponse =
        post("/api/playlists", buildJsonObject { put("dynamic", true) })

    suspend fun dynamicOptions(): DynamicOptions = get("/api/dynamic-options")

    suspend fun setPlaylistRules(id: Int, rules: JsonObject, sort: String = "", dir: String = ""): RulesResponse {
        val order = if (sort.isEmpty()) "" else "?sort=$sort&dir=$dir"
        return put("/api/playlists/$id/rules$order", buildJsonObject { put("rules", rules) })
    }

    suspend fun keepPlaylist(id: Int, name: String): PlaylistTreeResponse =
        post("/api/playlists/$id/keep", buildJsonObject { put("name", name) })

    suspend fun extendPlaylist(id: Int): PlaylistTreeResponse = post("/api/playlists/$id/extend")

    suspend fun createPlaylist(name: String, folderId: Int? = null): TreeResponse =
        post("/api/playlists", buildJsonObject {
            put("name", name)
            folderId?.let { put("folderId", it) }
        })

    suspend fun renamePlaylist(id: Int, name: String): TreeResponse =
        patch("/api/playlists/$id", buildJsonObject { put("name", name) })

    suspend fun pinPlaylist(id: Int, pinned: Boolean): TreeResponse =
        patch("/api/playlists/$id", buildJsonObject { put("pinned", pinned) })

    suspend fun movePlaylist(id: Int, folderId: Int?): TreeResponse =
        patch("/api/playlists/$id", buildJsonObject { put("folderId", folderId ?: 0) })

    suspend fun deletePlaylist(id: Int): TreeResponse = delete("/api/playlists/$id")

    suspend fun addToPlaylist(id: Int, trackIds: List<Int>): TreeResponse =
        post("/api/playlists/$id/tracks", buildJsonObject {
            put("trackIds", JsonArray(trackIds.map { JsonPrimitive(it) }))
        })

    /** Adds nothing while one of the songs is already in the list, and names those. */
    suspend fun addToPlaylistIfNew(id: Int, trackIds: List<Int>): AddTracksResponse =
        post("/api/playlists/$id/tracks", buildJsonObject {
            put("trackIds", JsonArray(trackIds.map { JsonPrimitive(it) }))
            put("checkDuplicates", true)
        })

    suspend fun removeFromPlaylist(playlistId: Int, itemId: Int): TreeResponse =
        delete("/api/playlists/$playlistId/items/$itemId")

    suspend fun reorderPlaylistItems(playlistId: Int, itemIds: List<Int>) {
        put<JsonElement>("/api/playlists/$playlistId/order", buildJsonObject {
            put("itemIds", JsonArray(itemIds.map { JsonPrimitive(it) }))
        })
    }

    /** One endpoint does reordering *and* moving between folders. */
    suspend fun reorderPlaylists(folderId: Int?, ids: List<Int>): TreeResponse =
        put("/api/playlists/order", buildJsonObject {
            put("folderId", folderId ?: 0)
            put("ids", JsonArray(ids.map { JsonPrimitive(it) }))
        })

    suspend fun createFolder(name: String): TreeResponse =
        post("/api/folders", buildJsonObject { put("name", name) })

    suspend fun renameFolder(id: Int, name: String): TreeResponse =
        patch("/api/folders/$id", buildJsonObject { put("name", name) })

    /** Deleting a folder keeps its playlists - they move to the top level. */
    suspend fun deleteFolder(id: Int): TreeResponse = delete("/api/folders/$id")

    // --- Edits ----------------------------------------------------------------
    // Editable is exactly what nobody else can answer. Title, artist and track
    // number come from the folder structure, so the next scan would read them
    // back and an edit there would silently revert.

    suspend fun editAlbum(
        id: Int,
        date: String? = null,
        genres: String? = null,
        cover: JsonElement? = null,
    ): AlbumResponse = patch("/api/albums/$id", buildJsonObject {
        date?.let { put("date", it) }
        genres?.let { put("genres", it) }
        cover?.let { put("cover", it) }
    })

    /** Refused for a track that has an album - it takes these from the album. */
    suspend fun editSingle(
        id: Int,
        date: String? = null,
        genres: String? = null,
        cover: JsonElement? = null,
    ): TrackResponse = patch("/api/tracks/$id", buildJsonObject {
        date?.let { put("date", it) }
        genres?.let { put("genres", it) }
        cover?.let { put("cover", it) }
    })

    suspend fun editArtistCover(id: Int, cover: JsonElement): ArtistResponse =
        patch("/api/artists/$id", buildJsonObject { put("cover", cover) })

    /**
     * The payload `writeCover` expects: the type and the raw bytes as base64,
     * *not* a data URL. `JsonNull` is how a picture is removed - the server
     * clears the column and sets the lock, so the next scan cannot put the
     * embedded artwork back.
     */
    fun coverPayload(mime: String, base64: String): JsonElement = buildJsonObject {
        put("type", mime)
        put("data", base64)
    }

    // --- Scan, import, notices ------------------------------------------------

    suspend fun scanState(): ScanResponse = get("/api/scan")

    suspend fun startScan(): ScanResponse = post("/api/scan")

    suspend fun importCsv(text: String, name: String, playlistId: Int? = null, folderId: Int? = null): JsonElement =
        answer(Request.Builder().url(url("/api/import/csv")).post(
            jsonBody(buildJsonObject {
                put("text", text)
                put("name", name)
                playlistId?.let { put("playlistId", it) }
                folderId?.let { put("folderId", it) }
            })
        ).build())

    suspend fun issues(): IssuesResponse = get("/api/import/issues")

    suspend fun recheckIssues(): IssuesResponse = post("/api/import/issues/recheck")

    suspend fun dismissIssue(id: Int) {
        delete<JsonElement>("/api/import/issues/$id")
    }

    suspend fun clearIssues() {
        delete<JsonElement>("/api/import/issues")
    }

    /** Songs whose file is gone and that a rating or a playlist still holds. */
    suspend fun missing(): MissingResponse = get("/api/library/missing")

    /**
     * Lets go of one of them. The answer is what is left, so the screen never
     * has to guess whether the row itself went with the rating - it does not,
     * when the song was ever played.
     */
    suspend fun dropMissing(id: Int): MissingResponse = delete("/api/library/missing/$id")

    // --- Preferences and accounts ---------------------------------------------

    /** The account remembers this, so it follows the user to another device. */
    suspend fun setPref(key: String, value: JsonElement) {
        put<JsonElement>("/api/prefs", buildJsonObject {
            put("key", key)
            put("value", value)
        })
    }

    suspend fun users(): UsersResponse = get("/api/users")

    suspend fun createUser(username: String, password: String, displayName: String, isAdmin: Boolean): UsersResponse =
        post("/api/users", buildJsonObject {
            put("username", username)
            put("password", password)
            put("displayName", displayName)
            put("isAdmin", isAdmin)
        })

    suspend fun deleteUser(id: Int): UsersResponse = delete("/api/users/$id")

    suspend fun updateProfile(
        displayName: String,
        avatar: String,
        currentPassword: String = "",
        newPassword: String = "",
    ): ProfileResponse = put<ProfileResponse>("/api/profile", buildJsonObject {
        put("displayName", displayName)
        put("avatar", avatar)
        if (newPassword.isNotEmpty()) {
            put("currentPassword", currentPassword)
            put("newPassword", newPassword)
        }
    }).also {
        // The old one would fail the next re-login, and ten of those lock the address out.
        if (newPassword.isNotEmpty()) session.store(session.serverUrl, session.username, newPassword)
    }

    // --- Statistics ---------------------------------------------------------------
    //
    // One period at a time, and no offset: which hour, day and year a play belongs
    // to is decided by the server's clock, so the history reads the same everywhere.

    suspend fun statsOverview(range: String, period: String?, media: String): StatsOverview =
        get("/api/stats/overview", mapOf("range" to range, "period" to period, "media" to media))

    suspend fun statsHabits(range: String, period: String?, media: String): StatsHabits =
        get("/api/stats/habits", mapOf("range" to range, "period" to period, "media" to media))

    suspend fun statsTop(list: String, range: String, period: String?, offset: Int, limit: Int): StatsPage =
        get(
            "/api/stats/top/$list",
            mapOf(
                "range" to range,
                "period" to period,
                "offset" to offset.toString(),
                "limit" to limit.toString(),
            ),
        )

    suspend fun statsItem(list: String, id: Int, range: String, period: String?): StatsItemResponse =
        get("/api/stats/item/$list/$id", mapOf("range" to range, "period" to period))

    suspend fun statsDecades(range: String, period: String?): StatsDecades =
        get("/api/stats/decades", mapOf("range" to range, "period" to period))

    suspend fun statsLibrary(range: String, period: String?): StatsLibrary =
        get("/api/stats/library", mapOf("range" to range, "period" to period))

    // --- Films and series -------------------------------------------------------

    /** A server path like `/api/videos/3/file` or `/video-art/x.jpg`, made absolute. */
    fun absolute(path: String): String = if (path.startsWith("http")) path else session.serverUrl + path

    suspend fun videoHome(): VideoHomeResponse = get("/api/video-home")

    suspend fun movies(): MoviesResponse = get("/api/movies")

    suspend fun shows(): ShowsResponse = get("/api/shows")

    suspend fun movie(id: Int): MovieResponse = get("/api/movies/$id")

    suspend fun show(id: Int): ShowResponse = get("/api/shows/$id")

    suspend fun videoCollections(): CollectionsResponse = get("/api/collections")

    suspend fun videoCollection(id: Int): CollectionResponse = get("/api/collections/$id")

    suspend fun videoPerson(id: Int): PersonResponse = get("/api/people/$id")

    /** [pictures] asks for the picture subtitles too. A download does not: only text is kept on the phone. */
    suspend fun playerInfo(id: Int, pictures: Boolean = false): PlayerInfoResponse =
        get("/api/videos/$id" + if (pictures) "?pictures=1" else "")

    suspend fun videoPlan(id: Int, start: Double, audio: Int?, caps: JsonObject, force: String?): PlanResponse =
        post("/api/videos/$id/plan", buildJsonObject {
            put("start", start)
            audio?.let { put("audio", it) }
            put("caps", caps)
            force?.let { put("force", it) }
        })

    suspend fun subtitleCues(id: Int, key: String): CuesResponse = get("/api/videos/$id/subtitles/$key")

    fun subtitlePicture(id: Int, key: String, number: Int): String = absolute("/api/videos/$id/subtitles/$key/$number.png")

    suspend fun setVideoProgress(id: Int, position: Double, completed: Boolean) {
        put<JsonElement>("/api/videos/$id/progress", buildJsonObject {
            put("position", position)
            put("completed", completed)
        })
    }

    suspend fun setVideoWatched(id: Int, watched: Boolean) {
        put<JsonElement>("/api/videos/$id/watched", buildJsonObject { put("watched", watched) })
    }

    /** A whole film or series, or one season of it. */
    suspend fun setTitleWatched(id: Int, watched: Boolean, season: Int? = null) {
        put<JsonElement>("/api/video-titles/$id/watched", buildJsonObject {
            put("watched", watched)
            season?.let { put("season", it) }
        })
    }

    suspend fun startVideoPlay(videoId: Int): PlayIdResponse =
        post("/api/video-plays", buildJsonObject { put("videoId", videoId) })

    suspend fun updateVideoPlay(playId: Int, seconds: Double) {
        put<JsonElement>("/api/video-plays/$playId", buildJsonObject { put("seconds", seconds) })
    }

    /** Asking is also what makes the server start preparing; see `DownloadTicket`. */
    suspend fun videoDownload(id: Int, quality: String, caps: JsonObject): DownloadTicket =
        post("/api/videos/$id/download", buildJsonObject {
            put("quality", quality)
            put("caps", caps)
        })

    suspend fun releaseVideoDownload(id: Int, key: String) {
        delete<JsonElement>("/api/videos/$id/download/$key")
    }
}
