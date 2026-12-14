package org.sonorus.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.launch
import org.sonorus.data.download.EbookDownloadStatus
import org.sonorus.data.model.Ebook
import org.sonorus.ui.AppViewModel
import org.sonorus.ui.Fmt
import org.sonorus.ui.LoadBox
import org.sonorus.ui.LocalOffline
import org.sonorus.ui.Routes
import org.sonorus.ui.components.CardGridSkeleton
import org.sonorus.ui.components.ConfirmDialog
import org.sonorus.ui.components.DetailSkeleton
import org.sonorus.ui.components.EmptyNote
import org.sonorus.ui.components.MediaCard
import org.sonorus.ui.components.RackLabelText
import org.sonorus.ui.components.SonorusButton
import org.sonorus.ui.rememberLoad
import org.sonorus.ui.theme.SonorusTheme

/**
 * The eBook shelf: authors, their books, and one book.
 *
 * Shaped like the spoken-word pages on purpose - the two clients are one
 * product and a shelf is a shelf. What is missing here is everything to do with
 * playing: no queue, no stars, no playlist, no download. A book is opened and
 * read, and the only state it carries is how far through it the reader got.
 *
 * A book that was taken along is answered out of the downloads, so all three
 * pages work with no server at all - see [org.sonorus.data.download.EbookDownloads].
 * One that was not says so rather than showing an empty shelf.
 */

/**
 * Width over height of a book cover.
 *
 * A record's sleeve is square and a book's cover is not: it is a page, and a
 * square tile crops the top off it - which is exactly where a cover puts its
 * title. 2:3 is the proportion nearly every one of them is drawn to, and it is
 * used wherever a book is shown, so the shelf, the rows and the page all give it
 * the same shape. The web app has the same number in `.card.portrait`.
 */
const val EBOOK_COVER_RATIO = 2f / 3f

@UnstableApi
@Composable
fun EbooksScreen(vm: AppViewModel, onGo: (String) -> Unit) {
    val load = rememberLoad("ebooks") { vm.lib.ebooks() }
    val offline = LocalOffline.current

    LoadBox(load, skeleton = { CardGridSkeleton() }) { data ->
        if (data.authors.isEmpty()) {
            return@LoadBox EmptyNote(
                if (offline) "Offline stehen hier nur heruntergeladene E-Books, noch ist keins da."
                else "Auf dem Server liegen noch keine E-Books."
            )
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (data.carryOn.isNotEmpty()) {
                item { EbookCarryOnRow(vm, data.carryOn, onGo) }
            }
            item { EbookSectionLabel("Autoren") }
            items(data.authors, key = { it.id }) { author ->
                SpokenRow(
                    title = author.name,
                    subtitle = Fmt.plural(author.bookCount, "Buch", "Bücher"),
                    meta = "",
                    coverUrl = vm.coverUrl(author.cover),
                    round = true,
                ) { onGo(Routes.ebookAuthor(author.id)) }
            }
        }
    }
}

@UnstableApi
@Composable
fun EbookAuthorScreen(vm: AppViewModel, id: Int, onGo: (String) -> Unit) {
    val load = rememberLoad("ebookAuthor", id) { vm.lib.ebookAuthor(id) }

    LoadBox(load, skeleton = { DetailSkeleton() }) { data ->
        val author = data.author
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                DetailHead(
                    title = author.name,
                    meta = Fmt.plural(author.books.size, "Buch", "Bücher"),
                    coverUrls = listOfNotNull(vm.coverUrl(author.cover)),
                    round = true,
                )
            }
            item { EbookSectionLabel("Bücher") }
            items(author.books, key = { it.id }) { book ->
                SpokenRow(
                    title = book.title,
                    subtitle = ebookSub(book),
                    meta = "",
                    coverUrl = vm.coverUrl(book.cover),
                    ratio = EBOOK_COVER_RATIO,
                ) { onGo(Routes.ebook(book.id)) }
            }
        }
    }
}

/**
 * One book: what it is, how far through it the reader is, and the one button
 * that matters.
 */
@UnstableApi
@Composable
fun EbookScreen(vm: AppViewModel, id: Int, onGo: (String) -> Unit) {
    val load = rememberLoad("ebook", id) { vm.lib.ebook(id) }
    val colors = SonorusTheme.colors
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }

    LoadBox(load, skeleton = { DetailSkeleton() }) { data ->
        val book = data.book
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                DetailHead(
                    title = book.title,
                    artist = book.author,
                    meta = listOfNotNull(
                        book.year?.takeIf { it > 0 }?.toString(),
                        book.publisher.takeIf { it.isNotEmpty() },
                        Fmt.plural(book.documents, "Kapitel", "Kapitel"),
                    ).joinToString(" · "),
                    coverUrls = listOfNotNull(vm.coverUrl(book.cover)),
                    ratio = EBOOK_COVER_RATIO,
                    // The play button reads the book. There is nothing else it
                    // could sensibly do, and a reader expects the cover to open
                    // the book rather than a second control below it.
                    onPlay = { onGo(Routes.reader(book.id)) },
                    playIcon = Icons.AutoMirrored.Filled.MenuBook,
                    playLabel = if (book.progress.started && !book.progress.finished) "Weiterlesen"
                    else "Lesen",
                    download = { EbookDownload(vm, book) },
                )
            }
            if (book.progress.started) {
                item {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
                        Text(
                            "Gelesen: ${(book.progress.read * 100).toInt()} %",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textDim,
                        )
                    }
                }
            }
            // The same button the spoken word has, for the same reason: a book
            // finished on the last page still needs somebody to say so, and a
            // book started by accident needs taking back.
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SonorusButton(
                        text = if (book.progress.finished) "Als ungelesen markieren"
                        else "Als gelesen markieren",
                        enabled = !busy,
                        onClick = {
                            busy = true
                            scope.launch {
                                runCatching { vm.setEbookFinished(book, !book.progress.finished) }
                                    .onFailure { vm.say(vm.message(it), true) }
                                busy = false
                                load.reload()
                            }
                        },
                    )
                }
            }
            if (book.description.isNotEmpty()) {
                item { EbookSectionLabel("Klappentext") }
                item {
                    Text(
                        book.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textDim,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

/**
 * Taking the book along, or giving it back.
 *
 * The same control the albums and the spoken word have, in its simplest form:
 * a book is one file, so there is no "3 of 12" to report and no collection to
 * keep in step. What travels with the EPUB is the reading view itself - see
 * [org.sonorus.data.download.EbookDownloads].
 */
@Composable
private fun EbookDownload(vm: AppViewModel, book: Ebook) {
    val colors = SonorusTheme.colors
    val state by vm.ebookDownloads.state.collectAsState()
    var confirmingRemove by remember { mutableStateOf(false) }

    val progress = state.running[book.id]
    // Read on every pass, not kept per state: a removal changes the store, not the state.
    val status = vm.ebookDownloads.statusOf(book.id)
    val here = status == EbookDownloadStatus.DONE
    if (LocalOffline.current && !here) return

    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        if (progress != null) {
            val shown by animateFloatAsState(progress, label = "ebookRing")
            CircularProgressIndicator(
                progress = { shown },
                modifier = Modifier.size(44.dp),
                color = colors.accent,
                trackColor = colors.surface2,
                strokeWidth = 3.dp,
            )
        }
        IconButton(
            onClick = {
                when {
                    progress != null -> vm.ebookDownloads.cancel(book.id)
                    here -> confirmingRemove = true
                    else -> vm.downloadEbook(book)
                }
            },
            modifier = Modifier.size(44.dp),
        ) {
            when {
                progress != null -> Icon(
                    Icons.Filled.Stop,
                    "Download abbrechen",
                    tint = colors.accent,
                    modifier = Modifier.size(20.dp),
                )
                here -> Icon(
                    Icons.Filled.DownloadDone,
                    "Heruntergeladen - antippen zum Entfernen",
                    tint = colors.accent,
                    modifier = Modifier.size(24.dp),
                )
                status == EbookDownloadStatus.FAILED -> Icon(
                    Icons.Filled.ErrorOutline,
                    state.failed[book.id] ?: "Fehlgeschlagen - erneut versuchen",
                    tint = colors.danger,
                    modifier = Modifier.size(24.dp),
                )
                else -> Icon(
                    Icons.Filled.Download,
                    "Herunterladen",
                    tint = colors.textDim,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }

    if (confirmingRemove) {
        ConfirmDialog(
            title = "Download entfernen",
            message = "\"${book.title}\" wird vom Gerät gelöscht. Ohne Verbindung zum " +
                "Server lässt sich das Buch dann nicht mehr lesen.",
            confirmLabel = "Entfernen",
            onDismiss = { confirmingRemove = false },
            onConfirm = {
                confirmingRemove = false
                vm.removeEbookDownload(book)
            },
        )
    }
}

// --- Bits ---------------------------------------------------------------------

private fun ebookSub(b: Ebook): String = when {
    b.progress.finished -> "gelesen"
    // Rounded the way the page's "Gelesen" is, so the two add up to 100.
    b.progress.started -> "noch ${100 - (b.progress.read * 100).toInt()} %"
    else -> Fmt.plural(b.documents, "Kapitel", "Kapitel")
}

@Composable
private fun EbookSectionLabel(text: String) {
    RackLabelText(text, Modifier.padding(start = 20.dp, top = 18.dp, bottom = 6.dp))
}

@UnstableApi
@Composable
private fun EbookCarryOnRow(vm: AppViewModel, books: List<Ebook>, onGo: (String) -> Unit) {
    Column {
        EbookSectionLabel("Weiterlesen")
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(books, key = { it.id }) { book ->
                MediaCard(
                    title = book.title,
                    subtitle = ebookSub(book),
                    coverUrl = vm.coverUrl(book.cover),
                    modifier = Modifier.width(140.dp),
                    ratio = EBOOK_COVER_RATIO,
                ) { onGo(Routes.ebook(book.id)) }
            }
        }
    }
}
