package org.sonorus

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.withStarted
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import org.sonorus.player.PlaybackService
import org.sonorus.ui.AppPhase
import org.sonorus.ui.AppViewModel
import org.sonorus.ui.LocalOffline
import org.sonorus.ui.Shell
import org.sonorus.ui.components.Loading
import org.sonorus.ui.screens.LoginScreen
import org.sonorus.ui.screens.OfflineScreen
import org.sonorus.ui.screens.MapsMode
import org.sonorus.ui.screens.isCompactWindow
import org.sonorus.ui.theme.SonorusTheme
import org.sonorus.ui.theme.isDark
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// The scrims `enableEdgeToEdge()` uses by default.
private val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)

@UnstableApi
class MainActivity : ComponentActivity() {

    private val askNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private var controller: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Without this the media notification simply does not appear on
        // Android 13 and up - the service still runs, but nothing is drawn.
        // Asked when there is something to show, not in front of the login form.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            val app = SonorusApp.instance
            lifecycleScope.launch {
                combine(app.player.state, app.downloads.state, app.videoDownloads.state) { player, songs, videos ->
                    player.playing || songs.busy || videos.busy
                }.first { it }
                withStarted { askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
            }
        }

        // Binding a controller is what starts the MediaSessionService, which is
        // what puts playback in the foreground so it survives leaving the app.
        val token = SessionToken(this, android.content.ComponentName(this, PlaybackService::class.java))
        controller = MediaController.Builder(this, token).buildAsync()
            .also { it.addListener({ }, MoreExecutors.directExecutor()) }

        setContent { SonorusRoot(onDark = ::styleBars) }
    }

    // The bars lie over the app's own background, so their icons follow the app's theme,
    // not the system's: dark icons on the dark theme are invisible.
    private fun styleBars(dark: Boolean) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
            navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
        )
    }

    /**
     * Leaving the app is the other moment the queue is worth writing down. While
     * something plays the ticker does it every few seconds, but a player that
     * was paused and then left would otherwise keep a position that is up to
     * that much too old.
     */
    override fun onStart() {
        super.onStart()
        // A user-initiated download job may only be scheduled while the app is visible.
        SonorusApp.instance.downloads.onAppVisible()
        SonorusApp.instance.videoDownloads.onAppVisible()
    }

    override fun onStop() {
        super.onStop()
        SonorusApp.instance.player.saveQueue()
    }

    // Left bound, Android unbinds it itself after a destroy and media3's own release then
    // crashed the app ("Service not registered") - on Back from the start page, or a
    // closed picture-in-picture window the system cleared for memory.
    override fun onDestroy() {
        controller?.let { MediaController.releaseFuture(it) }
        super.onDestroy()
    }
}

@UnstableApi
@Composable
private fun SonorusRoot(onDark: (Boolean) -> Unit) {
    val vm: AppViewModel = viewModel()
    val phase by vm.phase.collectAsState()
    val theme by vm.theme.collectAsState()
    val dark = theme.isDark()
    LaunchedEffect(dark) { onDark(dark) }
    val offline by vm.offline.collectAsState()

    // Kept across the swap below, so squeezing the window and pulling it open
    // again lands back on the page that was open. `rememberNavController` saves
    // its back stack, but only while something holds that state for it - and the
    // shell leaves the composition entirely when the strip takes over.
    val branches = rememberSaveableStateHolder()
    var loggingIn by remember { mutableStateOf(false) }

    // Which source answers is a fact about the whole tree, not about one screen.
    CompositionLocalProvider(LocalOffline provides offline) {
        SonorusTheme(mode = theme) {
            // The height the app really has, measured rather than read off the
            // Configuration - see [isCompactWindow]. It is taken here at the
            // root, because this is the one box that is the whole window.
            BoxWithConstraints(Modifier.fillMaxSize().background(SonorusTheme.colors.bg)) {
                // A picture-in-picture window is as small as the strip's, and the
                // swap would take the running film down with the shell.
                val compact = isCompactWindow(maxHeight) && !vm.watching
                when (val current = phase) {
                    is AppPhase.Starting -> Loading()
                    is AppPhase.NeedsLogin -> LoginScreen(
                        initialServer = vm.api.serverUrl,
                        initialUser = SonorusApp.instance.session.username,
                        error = current.message,
                        busy = loggingIn,
                        onLogin = { server, user, pass ->
                            loggingIn = true
                            vm.login(server, user, pass) { loggingIn = false }
                        },
                        onOpenDownloads = if (vm.hasDownloads) ({ vm.openDownloads() }) else null,
                    )
                    // Logged in, no server, nothing downloaded. Deliberately not
                    // the login form: nothing is wrong with the login, and asking
                    // for a password that was never rejected reads as having been
                    // thrown out. See [AppPhase.OfflineEmpty].
                    is AppPhase.OfflineEmpty -> OfflineScreen(
                        message = current.message,
                        onRetry = { vm.retryConnection() },
                        onSignOut = { vm.logout() },
                    )
                    // A window too short for the shell gets the transport and
                    // nothing else - see [MapsMode]. Deliberately only from
                    // Ready: there is nothing to play before that, and a server
                    // address cannot be typed into a strip.
                    is AppPhase.Ready ->
                        if (compact) {
                            branches.SaveableStateProvider("compact") { MapsMode(vm) }
                        } else {
                            branches.SaveableStateProvider("shell") { Shell(vm, current.bootstrap) }
                        }
                }
            }
        }
    }
}
