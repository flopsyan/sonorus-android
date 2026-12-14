package org.sonorus.data.download

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.sonorus.data.SonorusApi
import org.sonorus.data.errorMessage
import org.sonorus.data.model.Ebook
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.io.FileOutputStream

/** What one book's download is doing. */
enum class EbookDownloadStatus { NONE, RUNNING, DONE, FAILED }

/**
 * Taking a book along.
 *
 * Deliberately **not** part of [Downloads]. That queue is built around songs -
 * its state is keyed by track id, it picks a quality, it counts bitrates - and
 * a book is one file with none of those questions. Threading an EPUB through it
 * would mean pretending a book is a track everywhere the queue looks at one.
 *
 * What a book needs beyond its own bytes is the reading view: the stylesheet,
 * the script and the four faces live on the server, and a book downloaded
 * without them opens to an unstyled page the first time the server is out of
 * reach. They are fetched once and kept beside the books.
 */
class EbookDownloads(
    private val api: SonorusApi,
    private val store: DownloadStore,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    /** Which books are being fetched, and how far along each is. */
    data class State(
        val running: Map<Int, Float> = emptyMap(),
        val failed: Map<Int, String> = emptyMap(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val jobs = mutableMapOf<Int, Job>()

    fun statusOf(id: Int): EbookDownloadStatus = when {
        _state.value.running.containsKey(id) -> EbookDownloadStatus.RUNNING
        store.isEbookDownloaded(id) -> EbookDownloadStatus.DONE
        _state.value.failed.containsKey(id) -> EbookDownloadStatus.FAILED
        else -> EbookDownloadStatus.NONE
    }

    fun progressOf(id: Int): Float = _state.value.running[id] ?: 0f

    // The books behind `failed`, so a failure can be asked for again.
    private val failedBooks = ConcurrentHashMap<Int, Ebook>()

    fun download(book: Ebook) {
        synchronized(jobs) {
            if (jobs[book.id]?.isActive == true) return
            jobs[book.id] = scope.launch {
                _state.update { it.copy(running = it.running + (book.id to 0f), failed = it.failed - book.id) }
                failedBooks[book.id] = book
                val error = runCatching { fetch(book) }.exceptionOrNull()
                // A cancel is the user's, not a failure to show; two books at once must not overwrite each other.
                _state.update {
                    State(
                        running = it.running - book.id,
                        failed = if (error == null || error is CancellationException) it.failed - book.id
                        else it.failed + (book.id to errorMessage(error)),
                    )
                }
            }
        }
    }

    /** Every book that failed and is still listed, once more. */
    fun retryFailed() {
        _state.value.failed.keys.mapNotNull { failedBooks[it] }.forEach(::download)
    }

    /** Takes the failures off the screen without fetching them. */
    fun dismissFailed() {
        _state.update { it.copy(failed = emptyMap()) }
    }

    fun cancel(id: Int) {
        synchronized(jobs) { jobs.remove(id) }?.cancel()
        _state.update { it.copy(running = it.running - id) }
        store.ebookTarget(id).let { File(it.path + PART).delete() }
    }

    /** Gives a book back. The place it was read to goes with it. */
    fun remove(id: Int) {
        cancel(id)
        store.removeEbook(id)
    }

    private suspend fun fetch(book: Ebook) = withContext(Dispatchers.IO) {
        store.ebookDir.mkdirs()
        val target = store.ebookTarget(book.id)
        val part = File(target.path + PART)
        stream(book.id, part)

        if (!part.isFile || part.length() == 0L) throw DownloadCutShort("Die Datei kam leer an.")
        target.delete()
        if (!part.renameTo(target)) throw DownloadLocalFailure("Die Datei konnte nicht abgelegt werden.")

        cacheReader()
        // cacheReader swallows a cancel: a book cancelled meanwhile must not land in the index.
        try {
            currentCoroutineContext().ensureActive()
        } catch (cancel: CancellationException) {
            target.delete()
            throw cancel
        }
        // Last, and only now: an entry in the index is the promise that the
        // book behind it can be opened.
        store.putEbook(book)
    }

    /** A 401 logs in again once, a 416 is a part longer than the file and starts over - as for a song. */
    private suspend fun stream(id: Int, part: File, retry: Boolean = true) {
        // Resumed rather than restarted: the route sends the file, so the server
        // answers a range - the same deal a half-finished song gets.
        val have = if (part.isFile) part.length() else 0L
        val request = Request.Builder()
            .url(api.ebookFileUrl(id))
            .apply { if (have > 0) header("Range", "bytes=$have-") }
            .build()

        val sentCookie = api.sessionCookie
        api.client.newCall(request).execute().use { response ->
            if (response.code == 401 && retry) {
                api.relogin(sentCookie)
                return stream(id, part, retry = false)
            }
            if (response.code == 416) {
                part.delete()
                return stream(id, part, retry = false)
            }
            if (!response.isSuccessful) throw DownloadRetry.httpFailure(response.code)
            val fresh = response.code != 206
            if (fresh) part.delete()
            val total = (response.body.contentLength().takeIf { it > 0 } ?: 0L) +
                if (fresh) 0L else have
            var written = if (fresh) 0L else have
            FileOutputStream(part, !fresh).use { out ->
                response.body.byteStream().use { input ->
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        written += read
                        if (total > 0) {
                            val share = (written.toFloat() / total).coerceIn(0f, 1f)
                            _state.update { it.copy(running = it.running + (id to share)) }
                        }
                    }
                }
            }
        }
    }

    /**
     * The reading view's own files, fetched once and kept.
     *
     * A missing one is not a failed download - the book is readable without
     * Ubuntu, only plainer - so a face that does not come is passed over rather
     * than taking the whole thing down with it.
     */
    private suspend fun cacheReader() = withContext(Dispatchers.IO) {
        store.readerDir.mkdirs()
        READER_FILES.forEach { path ->
            val name = path.substringAfterLast('/')
            val into = File(store.readerDir, name)
            if (into.isFile && into.length() > 0) return@forEach
            runCatching {
                val request = Request.Builder().url(api.serverUrl + path).build()
                api.client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    into.writeBytes(response.body.bytes())
                }
            }
        }
    }

    private companion object {
        const val PART = ".part"
        const val BUFFER = 64 * 1024

        /** Everything the injected reader head asks for, by server path. */
        val READER_FILES = listOf(
            "/static/reader/reader.css",
            "/static/reader/reader.js",
            "/static/fonts/Ubuntu-Regular.ttf",
            "/static/fonts/Ubuntu-Italic.ttf",
            "/static/fonts/Ubuntu-Bold.ttf",
            "/static/fonts/Ubuntu-BoldItalic.ttf",
        )
    }
}
