package org.sonorus.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.TheaterComedy
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import org.sonorus.data.model.Bootstrap
import org.sonorus.data.model.Playlist
import org.sonorus.ui.components.ConfirmDialog
import org.sonorus.ui.components.SonorusMark
import org.sonorus.ui.components.PlaylistPickerDialog
import org.sonorus.ui.components.TextPromptDialog
import org.sonorus.ui.components.PlayerBar
import org.sonorus.ui.components.RackLabelText
import org.sonorus.ui.components.SonorusDialog
import org.sonorus.ui.screens.FullPlayer
import org.sonorus.ui.screens.MiniRing
import org.sonorus.ui.theme.SonorusTheme
import org.sonorus.ui.theme.num
import kotlinx.coroutines.launch

/**
 * The app around the pages: the library tree in a drawer, the tabs and the
 * transport across the bottom, and the full-screen player over all of it.
 *
 * The bottom row carries the five places that are reached most often plus the
 * ratings and playlists, which arrive as a sheet rather than a page because
 * they are a *choice of list*, not a list themselves. The drawer keeps the full
 * tree, so nothing that lived there has moved out of reach.
 *
 * The transport is one player, not two: the full screen is the same state shown
 * larger, exactly the decision the web app made ("there is no second player"),
 * which is why nothing here can drift out of step with the bar.
 */
/**
 * What the bar at the top should be calling this screen.
 *
 * A route names a *kind* of page - "ein Album" - and the bar was left saying
 * "Sonorus" on every one of them, which is the least useful thing it could say
 * about a page you are already looking at. A detail page writes its own title
 * in here as it draws its head, so the bar names the album, the interpret or
 * the book. A local rather than a parameter because every detail page already
 * draws that head: nothing at the call sites has to change.
 */
val LocalScreenTitle = staticCompositionLocalOf { mutableStateOf<String?>(null) }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@UnstableApi
@Composable
fun Shell(vm: AppViewModel, data: Bootstrap) {
    val colors = SonorusTheme.colors
    val nav = rememberNavController()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val playerState by vm.player.state.collectAsState()
    val toast by vm.toast.collectAsState()
    val offline by vm.offline.collectAsState()
    val loginRejected by vm.loginRejected.collectAsState()
    // Saveable, so the player is still open after Android rebuilt the activity in the
    // background, and after the split-screen strip took the shell's place for a while.
    var expanded by rememberSaveable { mutableStateOf(false) }
    var listsOpen by remember { mutableStateOf(false) }
    var spokenOpen by remember { mutableStateOf(false) }
    // What the bar keeps drawing while it folds away - see the bar itself.
    var lastTrack by remember { mutableStateOf(playerState.current) }
    playerState.current?.let { lastTrack = it }

    // Clearing the queue with the full player open would leave it standing there
    // with nothing in it, so it closes with the last song. Not before the stored
    // queue is back, though: after a cold start the player is empty for a moment.
    val queueRestored by vm.player.queueRestored.collectAsState()
    LaunchedEffect(playerState.current, queueRestored) {
        if (queueRestored && playerState.current == null) expanded = false
    }

    LaunchedEffect(toast) {
        toast?.let {
            val answer = snackbar.showSnackbar(ToastVisuals(it.text, it.isError, it.undo != null))
            vm.clearToast()
            if (answer == SnackbarResult.ActionPerformed) it.undo?.invoke()
        }
    }

    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route

    // Cleared on the way to the next page, or a list would wear the title of the
    // album it was opened from until something else set one. Kept per page, because
    // back onto a scrolled page does not draw its head and so does not set it again.
    val screenTitle = remember { mutableStateOf<String?>(null) }
    val titles = remember { mutableMapOf<String, String?>() }
    val entryId = entry?.id
    LaunchedEffect(entryId) { screenTitle.value = entryId?.let { titles[it] } }
    LaunchedEffect(screenTitle.value) { entryId?.let { titles[it] = screenTitle.value } }

    // A playlist deleted from the drawer or the sheet takes its open page with it.
    LaunchedEffect(vm.deletedPlaylists.size, entryId) {
        if (route == Routes.PLAYLIST && entry?.arguments?.getInt("id") in vm.deletedPlaylists) nav.popBackStack()
    }

    // A book gets the screen to itself. The furniture of a music app around a
    // page of prose is the one thing a reading view must not have, and the
    // reader draws its own bar over the text when it is asked for.
    val reading = route == Routes.READER
    // A film gets it even more so: no bars at all, landscape, and nothing of the
    // music player over the picture.
    val watching = route == Routes.WATCH
    if (watching) org.sonorus.ui.screens.FullscreenLandscape()
    DisposableEffect(watching) {
        vm.watching = watching
        onDispose { vm.watching = false }
    }

    // Everything the player touches lives in one of these, and that is the only
    // reason the artwork can travel between the bar and the full screen: a
    // shared element needs both ends in the same composition, which is exactly
    // what the old `Dialog` could not offer.
    CompositionLocalProvider(LocalScreenTitle provides screenTitle) {
    SharedTransitionLayout(Modifier.fillMaxSize()) {
    ModalNavigationDrawer(
        drawerState = drawer,
        // A book takes the horizontal swipe for its own page turns, so the
        // drawer must not listen for one while one is open: the gesture cannot
        // belong to both, and in a reading view it belongs to the page.
        gesturesEnabled = !reading && !watching,
        drawerContent = {
            // With the state, the sheet handles system back itself and closes.
            ModalDrawerSheet(
                drawerState = drawer,
                drawerContainerColor = colors.surface,
                drawerContentColor = colors.text,
            ) {
                Box(Modifier.fillMaxSize()) {
                    Sidebar(
                        vm = vm,
                        data = data,
                        onGo = { target ->
                            scope.launch { drawer.close() }
                            nav.navigate(target) {
                                launchSingleTop = true
                                if (target == Routes.HOME) popUpTo(Routes.HOME)
                            }
                        },
                    )
                    // The drawer covers the scaffold's host, and its playlist actions answer here.
                    SnackbarHost(
                        snackbar,
                        Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars),
                    ) { ToastSnackbar(it) }
                }
            }
        },
    ) {
        Scaffold(
            containerColor = colors.bg,
            // The default keeps the camera cutout free, which left a grey strip beside the film.
            contentWindowInsets = if (watching) WindowInsets(0) else ScaffoldDefaults.contentWindowInsets,
            snackbarHost = { SnackbarHost(snackbar) { ToastSnackbar(it) } },
            topBar = {
                if (!reading && !watching) TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            // The mark the web carries in its sidebar, at the one
                            // place on this screen that is the app rather than
                            // the page: beside its name.
                            SonorusMark(scale = 0.5f)
                            Text(
                                screenTitle.value ?: titleFor(route, entry?.arguments?.getString("base"), data),
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawer.open() } }) {
                            Icon(Icons.Filled.Menu, "Menü", tint = colors.text)
                        }
                    },
                    actions = {
                        IconButton(onClick = { nav.navigate(Routes.SEARCH) { launchSingleTop = true } }) {
                            Icon(Icons.Filled.Search, "Suche", tint = colors.text)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = colors.bg,
                        titleContentColor = colors.text,
                    ),
                )
            },
            bottomBar = {
                if (!reading && !watching) Column {
                    val current = playerState.current
                    // The bar arrives with the first song rather than the layout
                    // jumping up by its height.
                    AnimatedVisibility(
                        visible = current != null,
                        enter = expandVertically(Motion.travel()) + fadeIn(Motion.entering()),
                        exit = shrinkVertically(Motion.travel()) + fadeOut(Motion.quick()),
                    ) {
                        // Kept after the song is gone for the length of the exit,
                        // or the bar would empty out before it has finished
                        // folding away.
                        val shown = current ?: lastTrack
                        // Read, not merely collected: the index is what makes
                        // this recompose as the playhead crosses into the next
                        // chapter, which is the only thing that moves while a
                        // book plays - the file never changes.
                        val chapterIndex by vm.player.chapterAt.collectAsState()
                        // The list too: book B can start on the same index as book A.
                        val chapterList by vm.player.chapters.collectAsState()
                        val chapter = remember(chapterIndex, chapterList) { vm.player.currentChapter() }
                        if (shown != null) {
                            PlayerBar(
                                track = shown,
                                playing = playerState.playing,
                                positionMs = playerState.positionMs,
                                durationMs = playerState.durationMs,
                                coverUrl = vm.coverUrl(shown.cover),
                                coverVisible = !expanded,
                                chapter = chapter,
                                onToggle = { vm.player.toggle() },
                                onNext = { vm.player.next() },
                                onPrevious = { vm.player.previous(restartFirst = it) },
                                onSkip = { vm.player.skipBy(it) },
                                onExpand = { expanded = true },
                            )
                        }
                    }
                    BottomTabs(
                        route = route,
                        listsOpen = listsOpen,
                        spokenOpen = spokenOpen,
                        onGo = { target ->
                            // The tab we are already in goes back to its root: restoring its saved
                            // stack would bring back the page on top, so the tap changed nothing.
                            if (nav.currentBackStack.value.any { it.destination.route == target }) {
                                nav.popBackStack(target, inclusive = false)
                                return@BottomTabs
                            }
                            // A tab is a place, not a step: switching between
                            // them must not pile up a back stack.
                            nav.navigate(target) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        onLists = { listsOpen = true },
                        onSpoken = { spokenOpen = true },
                    )
                }
            },
        ) { padding ->
            Column(Modifier.padding(padding)) {
                // One line, always visible while it applies. A library that
                // silently shows a tenth of itself is the kind of thing that
                // reads as a bug rather than as a mode. It unrolls rather than
                // appearing, because the page under it has to move down for it
                // and a page that jumps is what reads as the bug.
                AnimatedVisibility(
                    visible = (offline || loginRejected) && !watching,
                    enter = expandVertically(Motion.travel()) + fadeIn(Motion.entering()),
                    exit = shrinkVertically(Motion.travel()) + fadeOut(Motion.quick()),
                ) {
                    OfflineBanner(loginRejected) {
                        if (loginRejected) vm.signIn()
                        else nav.navigate(Routes.DOWNLOADS) { launchSingleTop = true }
                    }
                }
                SonorusNavHost(vm, nav)
            }
        }
        // Registered when the drawer opens, so it is the newest and asked first: on a page with
        // something to pop, the NavHost's handler otherwise took the back and left the drawer open.
        if (drawer.isOpen) BackHandler { scope.launch { drawer.close() } }
    }

    // The two sheets stand in for tabs, so what they open replaces the stack the way a tab does.
    // Without restoreState: these routes carry an id, and a restore would bring back the last one.
    val goFromSheet: (String) -> Unit = { target ->
        nav.navigate(target) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
        }
    }

    if (listsOpen) {
        ModalBottomSheet(
            onDismissRequest = { listsOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface,
        ) {
            Box {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 24.dp)
                ) {
                    PlaylistLibrary(vm, data) { target ->
                        listsOpen = false
                        goFromSheet(target)
                    }
                }
                // The sheet is a window of its own over the scaffold's host.
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter)) { ToastSnackbar(it) }
            }
        }
    }

    // Three libraries behind one tab, the way the playlists sit behind theirs:
    // a sheet that asks which one rather than a fourth and fifth tab that would
    // not fit. Podcasts, Hörbücher, Hörspiele - each a page of its own.
    if (spokenOpen) {
        ModalBottomSheet(
            onDismissRequest = { spokenOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface,
        ) {
            val goSpoken: (String) -> Unit = { target ->
                spokenOpen = false
                goFromSheet(target)
            }
            Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                SidebarLabel("Gesprochenes")
                SidebarRow(Icons.Filled.Mic, "Podcasts") { goSpoken(Routes.PODCASTS) }
                SidebarRow(Icons.AutoMirrored.Filled.MenuBook, "Hörbücher") {
                    goSpoken(Routes.spoken("audiobooks"))
                }
                SidebarRow(Icons.Filled.TheaterComedy, "Hörspiele") {
                    goSpoken(Routes.spoken("audiodramas"))
                }
            }
        }
    }

    val pending by vm.pendingAdd.collectAsState()
    val canCreateList by vm.pendingAddCanCreate.collectAsState()
    var newListForTrack by remember { mutableStateOf(false) }

    pending?.let { track ->
        if (newListForTrack) {
            TextPromptDialog(
                title = "Neue Playlist",
                label = "Name",
                confirmLabel = "Anlegen",
                onDismiss = { newListForTrack = false },
                onConfirm = { name ->
                    newListForTrack = false
                    vm.createPlaylistWithTrack(name, track)
                },
            )
        } else {
            PlaylistPickerDialog(
                tree = data.playlists,
                allowCreate = canCreateList,
                onDismiss = { vm.cancelAdd() },
                onNew = { newListForTrack = true },
                onPick = { id, name ->
                    vm.cancelAdd()
                    vm.addToPlaylist(id, track.id, name)
                },
            )
        }
    }

    val duplicate by vm.duplicateAdd.collectAsState()
    duplicate?.let { d ->
        ConfirmDialog(
            title = "Schon in der Playlist",
            message = "Der Song ist schon in „${d.playlistName}“.",
            confirmLabel = "Nochmal hinzufügen",
            danger = false,
            onDismiss = { vm.cancelAddAgain() },
            onConfirm = { vm.addAgain() },
        )
    }

    val editingSingle by vm.editingSingle.collectAsState()
    editingSingle?.let { track ->
        org.sonorus.ui.screens.EditSingleDialog(
            vm = vm,
            track = track,
            onDismiss = { vm.closeSingleEditor() },
            onSaved = { vm.singleSaved(it) },
        )
    }

    // Over the shell rather than in a window of its own, so the artwork can
    // travel between the two. The container only fades and lifts a little; the
    // cover growing out of the bar is what carries the move, and a container
    // sliding the whole way as well would fight it.
    AnimatedVisibility(
        visible = expanded && playerState.current != null,
        enter = fadeIn(tween(Motion.Rise, easing = Motion.Decelerate)) +
            slideInVertically(tween(Motion.Rise, easing = Motion.Emphasized)) { it / 8 },
        exit = fadeOut(tween(Motion.Standard, easing = Motion.Emphasized)) +
            slideOutVertically(tween(Motion.Standard, easing = Motion.Emphasized)) { it / 8 },
    ) {
        // Held before the Box below, which brings a scope of its own that would
        // shadow it - and the shared element needs this one.
        val appearing = this
        Box(Modifier.fillMaxSize()) {
            FullPlayer(
                vm = vm,
                state = playerState,
                visibilityScope = appearing,
                onClose = { expanded = false },
                onGo = { target ->
                    expanded = false
                    nav.navigate(target) { launchSingleTop = true }
                },
            )
            // The scaffold's host, drawn a second time over the player.
            //
            // The same [SnackbarHostState], so this is one message and not two.
            // The player is drawn after the scaffold and covers it, so anything
            // said while it is open was being said to a wall - the confirmation
            // for the one-off quality is said from exactly here, and was only
            // ever seen by somebody who closed the player in the same second.
            SnackbarHost(
                snackbar,
                Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.navigationBars),
            ) { ToastSnackbar(it) }
        }
    }
    }
    }
}

private class ToastVisuals(override val message: String, val isError: Boolean, undo: Boolean) : SnackbarVisuals {
    override val actionLabel: String? = if (undo) "Rückgängig" else null
    override val withDismissAction = false
    // Longer with a button: it has to be read, decided on and reached.
    override val duration = if (undo) SnackbarDuration.Long else SnackbarDuration.Short
}

/** The web's toast: surface-3, and danger-soft with danger ink for an error. */
@Composable
private fun ToastSnackbar(data: SnackbarData) {
    val colors = SonorusTheme.colors
    val error = (data.visuals as? ToastVisuals)?.isError == true
    Snackbar(
        snackbarData = data,
        shape = RoundedCornerShape(12.dp),
        // Composited, because the soft tone is translucent and the page would show through.
        containerColor = if (error) colors.dangerSoft.compositeOver(colors.surface3) else colors.surface3,
        contentColor = if (error) colors.danger else colors.text,
        actionColor = colors.accent,
    )
}

private fun titleFor(route: String?, base: String?, data: Bootstrap): String = when (route) {
    Routes.TRACKS -> "Alle Songs"
    Routes.ARTISTS -> "Interpreten"
    Routes.ALBUMS -> "Alben"
    Routes.GENRES -> "Genres"
    Routes.PODCASTS -> "Podcasts"
    Routes.EBOOKS -> "E-Books"
    Routes.VIDEOS -> "Filme & Serien"
    Routes.SEARCH -> "Suche"
    Routes.DOWNLOADS -> "Downloads"
    Routes.SETTINGS -> "Einstellungen"
    Routes.STATS, Routes.STATS_ITEM -> "Statistik"
    Routes.PROFILE -> "Profil"
    Routes.NOTICES -> "Mitteilungen"
    Routes.ACCOUNTS -> "Konten"
    Routes.SPOKEN -> if (base == "audiodramas") "Hörspiele" else "Hörbücher"
    else -> data.siteName
}

/**
 * The row of places along the bottom edge.
 *
 * The last tab is not a destination: ratings and playlists are many lists, so
 * it opens the sheet that lets one be picked. It still lights up while such a
 * list is on screen, because that is where the user came from.
 */
@Composable
private fun BottomTabs(
    route: String?,
    listsOpen: Boolean,
    spokenOpen: Boolean,
    onGo: (String) -> Unit,
    onLists: () -> Unit,
    onSpoken: () -> Unit,
) {
    val colors = SonorusTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
        Row(Modifier.fillMaxWidth()) {
            Tab(Icons.Filled.Home, "Start", route == Routes.HOME) { onGo(Routes.HOME) }
            // eBooks rather than Alle Songs, on Florian's call: the song list is
            // one tap away in the drawer, and the shelf had no way in at all.
            // AutoStories and not MenuBook - the latter is Gesprochenes', and two
            // tabs wearing the same glyph is worse than either choice of glyph.
            Tab(
                icon = Icons.Filled.AutoStories,
                label = "E-Books",
                selected = route.inSection("ebooks"),
                onClick = { onGo(Routes.EBOOKS) },
            )
            // Videos where Interpreten stood, Alben to the drawer: Florian's order
            // of 2026-09-22.
            Tab(Icons.Filled.Movie, "Videos", route.inSection("videos")) { onGo(Routes.VIDEOS) }
            Tab(Icons.Filled.Person, "Interpreten", route.inSection("artists")) { onGo(Routes.ARTISTS) }
            // Genres moved to the drawer, where a list of 144 names belongs.
            // The bottom row is six places wide and this is worth one of them:
            // spoken word is three libraries and none of them had a way in.
            Tab(
                icon = Icons.AutoMirrored.Filled.MenuBook,
                label = "Gesprochenes",
                selected = spokenOpen || route.inSection("podcasts") || route.inSection("spoken"),
                onClick = onSpoken,
            )
            Tab(
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                label = "Playlists",
                selected = listsOpen || route.inSection("playlists") || route.inSection("stars"),
                onClick = onLists,
            )
        }
    }
}

/**
 * The strip that says the library on screen is the short one. Tapping it leads
 * to the downloads, which is both the explanation and the only thing that can
 * be done about it.
 */
@Composable
private fun OfflineBanner(loginRejected: Boolean, onClick: () -> Unit) {
    val colors = SonorusTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.accentSoft)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Filled.CloudOff, null, tint = colors.accent, modifier = Modifier.size(16.dp))
        Text(
            // A rejected password is the one cause the user has to act on, and the tap does it.
            if (loginRejected) "Anmeldung abgelehnt - tippe, um dich neu anzumelden"
            else "Offline - du hörst deine Downloads",
            style = MaterialTheme.typography.bodySmall,
            color = colors.accent,
        )
    }
}

/** True when the current route belongs to [prefix], including its detail pages. */
private fun String?.inSection(prefix: String) =
    this == prefix || this?.startsWith("$prefix/") == true

@Composable
private fun RowScope.Tab(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = SonorusTheme.colors
    val haptics = LocalHapticFeedback.current
    // A lamp goes *on*, it does not appear. All three parts of the tab travel
    // together, and the lamp widens as it lights so the eye follows the change
    // to the tab that took over rather than having to find it.
    val tint by animateColorAsState(
        if (selected) colors.accent else colors.textDim, Motion.standard(), label = "tabIcon",
    )
    val ink by animateColorAsState(
        if (selected) colors.text else colors.textFaint, Motion.standard(), label = "tabLabel",
    )
    val lamp by animateColorAsState(
        if (selected) colors.accent else colors.surface, Motion.standard(), label = "tabLamp",
    )
    val lampWidth by animateDpAsState(
        if (selected) 18.dp else 8.dp, Motion.travel(), label = "tabLampWidth",
    )
    Column(
        Modifier
            .weight(1f)
            .clickable {
                if (!selected) haptics.stepped()
                onClick()
            }
            .padding(start = 2.dp, end = 2.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The lamp over the selected tab, the one amber marker the rest of the
        // chassis uses too.
        Box(
            Modifier
                .padding(top = 4.dp)
                .width(lampWidth)
                .height(2.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(lamp)
        )
        Spacer(Modifier.height(6.dp))
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@UnstableApi
@Composable
private fun Sidebar(vm: AppViewModel, data: Bootstrap, onGo: (String) -> Unit) {
    val colors = SonorusTheme.colors
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SonorusMark(scale = 0.55f)
            Text(data.siteName, style = MaterialTheme.typography.headlineSmall, color = colors.text)
        }
        Spacer(Modifier.height(8.dp))

        SidebarLabel("Bibliothek")
        SidebarRow(Icons.Filled.Home, "Start") { onGo(Routes.HOME) }
        SidebarRow(Icons.Filled.MusicNote, "Alle Songs", data.stats.tracks) { onGo(Routes.TRACKS) }
        SidebarRow(Icons.Filled.Person, "Interpreten", data.stats.artists) { onGo(Routes.ARTISTS) }
        SidebarRow(Icons.Filled.Album, "Alben", data.stats.albums) { onGo(Routes.ALBUMS) }
        SidebarRow(Icons.Filled.Category, "Genres", data.stats.genres) { onGo(Routes.GENRES) }
        // The three spoken-word libraries. In the drawer as well as behind the
        // bottom tab, because the drawer is the one place that lists everything.
        SidebarRow(Icons.Filled.Mic, "Podcasts") { onGo(Routes.PODCASTS) }
        SidebarRow(Icons.AutoMirrored.Filled.MenuBook, "Hörbücher") { onGo(Routes.spoken("audiobooks")) }
        SidebarRow(Icons.Filled.TheaterComedy, "Hörspiele") { onGo(Routes.spoken("audiodramas")) }
        // Read rather than heard, and in the same list for the same reason: this
        // is the one place that names every library there is.
        SidebarRow(Icons.AutoMirrored.Filled.LibraryBooks, "E-Books") { onGo(Routes.EBOOKS) }
        SidebarRow(Icons.Filled.Movie, "Filme & Serien") { onGo(Routes.VIDEOS) }
        // Not a sixth kind of list but a place: what is on the phone rather than
        // on the server, and the one page that still works with nothing behind it.
        val downloads by vm.downloads.state.collectAsState()
        val videoDownloads by vm.videoDownloads.state.collectAsState()
        SidebarRow(
            icon = Icons.Filled.DownloadForOffline,
            label = "Downloads",
            count = downloads.done.size + videoDownloads.done.size,
        ) { onGo(Routes.DOWNLOADS) }

        PlaylistLibrary(vm, data, onGo)

        SidebarLabel("System")
        SidebarRow(Icons.Filled.BarChart, "Statistik") { onGo(Routes.STATS) }
        SidebarRow(
            icon = Icons.Filled.Notifications,
            label = "Mitteilungen",
            count = data.issues.takeIf { it > 0 },
        ) { onGo(Routes.NOTICES) }
        SidebarRow(Icons.Filled.Settings, "Einstellungen") { onGo(Routes.SETTINGS) }
        SidebarRow(Icons.Filled.Person, data.user.displayName.ifEmpty { data.user.username }) {
            onGo(Routes.PROFILE)
        }
    }
}

/**
 * The ratings first, the playlists under them - the same block the drawer has
 * always shown, now also what the "Playlists" tab opens. Both callers get their
 * own copy of the little dialogs, which is why the state lives here and not in
 * the shell.
 */
@OptIn(ExperimentalFoundationApi::class)
@UnstableApi
@Composable
private fun PlaylistLibrary(vm: AppViewModel, data: Bootstrap, onGo: (String) -> Unit) {
    val colors = SonorusTheme.colors
    // What the long press opened, if anything.
    var menuFor by remember { mutableStateOf<Playlist?>(null) }
    var renaming by remember { mutableStateOf<Playlist?>(null) }
    var deleting by remember { mutableStateOf<Playlist?>(null) }
    var newList by remember { mutableStateOf(false) }
    var choosingKind by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    var renamingFolder by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var deletingFolder by remember { mutableStateOf<Pair<Int, String>?>(null) }

    Column {
        SidebarLabel("Bewertungen")
        // 5 down to 1, then "Nicht bewertet" - the order the web sidebar uses.
        for (value in listOf(5, 4, 3, 2, 1, 0)) {
            SidebarRow(
                icon = Icons.Filled.Star,
                label = starLabel(value),
                count = data.stars[value.toString()] ?: 0,
            ) { onGo(Routes.stars(listOf(value))) }
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp, start = 20.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            RackLabelText("Playlists")
            Row {
                IconButton(
                    onClick = { if (vm.lib.offline.value) newList = true else choosingKind = true },
                    modifier = Modifier.minimumInteractiveComponentSize().size(32.dp),
                ) {
                    Icon(
                        Icons.Filled.PlaylistAdd, "Neue Playlist",
                        tint = colors.textDim, modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(
                    onClick = { newFolder = true },
                    modifier = Modifier.minimumInteractiveComponentSize().size(32.dp),
                ) {
                    Icon(
                        Icons.Filled.CreateNewFolder, "Neuer Ordner",
                        tint = colors.textDim, modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))

        for (folder in data.playlists.folders) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { renamingFolder = folder.id to folder.name },
                    )
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                RackLabelText(folder.name)
                IconButton(
                    onClick = { deletingFolder = folder.id to folder.name },
                    modifier = Modifier.minimumInteractiveComponentSize().size(26.dp),
                ) {
                    Icon(
                        Icons.Filled.Close, "Ordner löschen",
                        tint = colors.textFaint, modifier = Modifier.size(14.dp),
                    )
                }
            }
            for (p in folder.playlists) {
                PlaylistRow(p, onGo = onGo) { menuFor = p }
            }
        }
        for (p in data.playlists.loose) {
            PlaylistRow(p, onGo = onGo) { menuFor = p }
        }
        if (data.playlists.folders.isEmpty() && data.playlists.loose.isEmpty()) {
            Text(
                "Noch keine Playlist.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textFaint,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }
    }

    menuFor?.let { p ->
        PlaylistMenu(
            playlist = p,
            onDismiss = { menuFor = null },
            onOpen = { menuFor = null; onGo(Routes.playlist(p.id)) },
            onRename = { menuFor = null; renaming = p },
            onPin = { menuFor = null; vm.pinPlaylist(p.id, !p.pinned) },
            onDelete = { menuFor = null; deleting = p },
        )
    }
    renaming?.let { p ->
        TextPromptDialog(
            title = "Playlist umbenennen",
            label = "Name",
            initial = p.name,
            onDismiss = { renaming = null },
            onConfirm = { name -> renaming = null; vm.renamePlaylist(p.id, name) { vm.playlistsRenamed++ } },
        )
    }
    deleting?.let { p ->
        ConfirmDialog(
            title = "Playlist löschen",
            message = "„${p.name}“ wird endgültig gelöscht. Die Songs selbst bleiben erhalten.",
            onDismiss = { deleting = null },
            onConfirm = { deleting = null; vm.deletePlaylist(p.id) },
        )
    }
    if (choosingKind) {
        PlaylistKindDialog(
            onDismiss = { choosingKind = false },
            onPlain = { choosingKind = false; newList = true },
            onDynamic = {
                choosingKind = false
                vm.createDynamicPlaylist { id -> onGo(Routes.playlist(id)) }
            },
        )
    }
    if (newList) {
        TextPromptDialog(
            title = "Neue Playlist",
            label = "Name",
            confirmLabel = "Anlegen",
            onDismiss = { newList = false },
            onConfirm = { name -> newList = false; vm.createPlaylist(name) },
        )
    }
    if (newFolder) {
        TextPromptDialog(
            title = "Neuer Ordner",
            label = "Name",
            confirmLabel = "Anlegen",
            onDismiss = { newFolder = false },
            onConfirm = { name -> newFolder = false; vm.createFolder(name) },
        )
    }
    renamingFolder?.let { (id, name) ->
        TextPromptDialog(
            title = "Ordner umbenennen",
            label = "Name",
            initial = name,
            onDismiss = { renamingFolder = null },
            onConfirm = { next -> renamingFolder = null; vm.renameFolder(id, next) },
        )
    }
    deletingFolder?.let { (id, name) ->
        ConfirmDialog(
            title = "Ordner löschen",
            // Worth saying out loud, because it is not what "delete" usually means.
            message = "„$name“ wird gelöscht. Die Playlists darin bleiben erhalten und rücken nach oben.",
            onDismiss = { deletingFolder = null },
            onConfirm = { deletingFolder = null; vm.deleteFolder(id) },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlaylistRow(p: Playlist, onGo: (String) -> Unit, onMenu: () -> Unit) {
    val colors = SonorusTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(
                onClick = { onGo(Routes.playlist(p.id)) },
                onLongClick = onMenu,
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // A pinned list wears the pin instead of the list icon - the marker and
        // the position say the same thing twice, on purpose. A temporary dynamic
        // one wears the ring of its remaining day.
        if (p.expiresAt.isNotEmpty()) {
            MiniRing(p.expiresAt, Modifier.size(18.dp))
        } else {
            Icon(
                when {
                    p.pinned -> Icons.Filled.PushPin
                    p.dynamic -> Icons.Filled.FilterAlt
                    else -> Icons.AutoMirrored.Filled.List
                },
                null,
                tint = if (p.pinned) colors.accent else colors.textDim,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            p.name,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(Fmt.number(p.trackCount), style = num(11.sp), color = colors.textFaint)
    }
}

/** The plus asks first: an ordinary list gets a name, a dynamic one is made at once. */
@Composable
private fun PlaylistKindDialog(onDismiss: () -> Unit, onPlain: () -> Unit, onDynamic: () -> Unit) {
    SonorusDialog("Neue Playlist", onDismiss) {
        KindRow(Icons.AutoMirrored.Filled.List, "Normale Playlist", "Songs fügst du selbst hinzu.", onPlain)
        KindRow(Icons.Filled.FilterAlt, "Dynamische Playlist", "Füllt sich aus Filtern und hält einen Tag.", onDynamic)
    }
}

@Composable
private fun KindRow(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    val colors = SonorusTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, tint = colors.accent, modifier = Modifier.size(22.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.text)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = colors.textDim)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaylistMenu(
    playlist: Playlist,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onPin: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = SonorusTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
    ) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text(
                playlist.name,
                style = MaterialTheme.typography.titleMedium,
                color = colors.text,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
            SheetItem(Icons.AutoMirrored.Filled.List, "Öffnen", onOpen)
            SheetItem(
                Icons.Filled.PushPin,
                if (playlist.pinned) "Nicht mehr anheften" else "Anheften",
                onPin,
            )
            SheetItem(Icons.Filled.Edit, "Umbenennen", onRename)
            SheetItem(Icons.Filled.Delete, "Löschen", onDelete, danger = true)
        }
    }
}

@Composable
private fun SheetItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    danger: Boolean = false,
) {
    val colors = SonorusTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, null, tint = if (danger) colors.danger else colors.textDim)
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (danger) colors.danger else colors.text,
        )
    }
}

@Composable
private fun SidebarLabel(text: String, small: Boolean = false) {
    Spacer(Modifier.height(if (small) 8.dp else 16.dp))
    RackLabelText(text, Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun SidebarRow(
    icon: ImageVector,
    label: String,
    count: Int? = null,
    onClick: () -> Unit,
) {
    val colors = SonorusTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, tint = colors.textDim, modifier = Modifier.size(18.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (count != null) {
            Text(Fmt.number(count), style = num(11.sp), color = colors.textFaint)
        }
    }
}
