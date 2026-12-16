package com.streamtube.app.ui

import androidx.compose.ui.res.stringResource
import com.streamtube.app.R
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.streamtube.app.AppContainer
import com.streamtube.app.data.ResolvedLink
import com.streamtube.app.data.model.VideoItem
import com.streamtube.app.player.PlayerEvent
import com.streamtube.app.ui.components.DownloadDialog
import com.streamtube.app.ui.components.SaveToPlaylistSheet
import com.streamtube.app.ui.components.VideoMenuSheet
import com.streamtube.app.ui.icons.AppIcons
import com.streamtube.app.ui.screens.channel.ChannelScreen
import com.streamtube.app.ui.screens.downloads.DownloadsScreen
import com.streamtube.app.ui.screens.home.HomeScreen
import com.streamtube.app.ui.screens.library.ChannelsScreen
import com.streamtube.app.ui.screens.library.HistoryScreen
import com.streamtube.app.ui.screens.library.LibraryScreen
import com.streamtube.app.ui.screens.library.LocalPlaylistScreen
import com.streamtube.app.ui.screens.playlist.PlaylistScreen
import com.streamtube.app.ui.screens.search.SearchScreen
import com.streamtube.app.ui.screens.settings.SettingsScreen
import com.streamtube.app.ui.screens.shorts.ShortsScreen
import com.streamtube.app.ui.screens.subscriptions.SubscriptionsScreen
import com.streamtube.app.ui.screens.watch.PlayerSheet
import com.streamtube.app.ui.screens.watch.PlayerSheetState
import com.streamtube.app.ui.screens.watch.VideoSurface
import com.streamtube.app.ui.theme.StreamTubeTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** What the activity does for the UI: fullscreen, picture-in-picture, the media session. */
interface ActivityHooks {
    val isInPictureInPicture: Boolean
    fun setFullscreen(on: Boolean, portraitVideo: Boolean)
    fun ensureMediaSession()
    fun setPipSourceRect(rect: android.graphics.Rect?) {}
    /** Emits when the device is turned upright during landscape fullscreen (#488). */
    val exitFullscreen: kotlinx.coroutines.flow.Flow<Unit> get() = kotlinx.coroutines.flow.emptyFlow()
}

private data class MenuTarget(val video: VideoItem, val playlistId: Long?, val fromHistory: Boolean)

data class ShortsSession(val list: List<VideoItem>, val start: Int)

private data class Tab(val route: Any, val label: Int, val icon: ImageVector, val iconSelected: ImageVector)

@Composable
fun StreamTubeRoot(container: AppContainer, hooks: ActivityHooks, links: Flow<String>, openPlayer: Flow<Unit>, openDownloads: Flow<Unit>) {
    val settings by container.settings.settings.collectAsState()
    StreamTubeTheme(settings) {
        val context = LocalContext.current
        val nav = rememberNavController()
        val sheet = remember { PlayerSheetState() }
        val snackbar = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        var menuFor by remember { mutableStateOf<MenuTarget?>(null) }
        var saveFor by remember { mutableStateOf<VideoItem?>(null) }
        var downloadFor by remember { mutableStateOf<VideoItem?>(null) }
        var shortsSession by remember { mutableStateOf<ShortsSession?>(null) }
        val reselect = remember { kotlinx.coroutines.flow.MutableSharedFlow<Any>(extraBufferCapacity = 4) }
        var activeTab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
        val manager = container.player
        val playerState by manager.state.collectAsState()
        val updateState by container.updater.state.collectAsState()
        val showUpdateDialog by container.updater.showDialog.collectAsState()

        LaunchedEffect(Unit) {
            container.updater.cleanupDownloadedApks()
            if (settings.checkUpdates) {
                container.updater.checkForUpdate(manual = false)
            }
        }

        val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

        val actions = remember(nav) {
            object : AppActions {
                override fun playVideo(video: VideoItem, queue: List<VideoItem>?, queueTitle: String?, startMs: Long?) {
                    manager.play(video, queue, queueTitle, startMs)
                    sheet.panel = null
                    scope.launch { sheet.expand() }
                }
                override fun playOffline(video: VideoItem, uri: android.net.Uri) {
                    manager.playOffline(video, uri)
                    sheet.panel = null
                    scope.launch { sheet.expand() }
                }
                override fun openShort(video: VideoItem, list: List<VideoItem>) {
                    val shorts = list.filter { it.isShort }.ifEmpty { listOf(video) }
                    shortsSession = ShortsSession(shorts, shorts.indexOfFirst { it.id == video.id }.coerceAtLeast(0))
                    collapsePlayer()
                    nav.navigate(ShortsViewerRoute)
                }
                override fun openChannel(url: String, name: String?) { collapsePlayer(); nav.navigate(ChannelRoute(url, name)) }
                override fun openPlaylist(url: String) { collapsePlayer(); nav.navigate(PlaylistRoute(url)) }
                override fun openLocalPlaylist(id: Long) { collapsePlayer(); nav.navigate(LocalPlaylistRoute(id)) }
                override fun openSearch(query: String?) { collapsePlayer(); nav.navigate(SearchRoute(query)) }
                override fun openSettings(category: String?) { collapsePlayer(); nav.navigate(SettingsRoute(category)) }
                override fun openHistory() { nav.navigate(HistoryRoute) }
                override fun openAccount() { collapsePlayer(); nav.navigate(AccountRoute) { launchSingleTop = true } }
                override fun openDownloads() { collapsePlayer(); nav.navigate(DownloadsRoute) }
                override fun openSubscriptionsManager() { nav.navigate(ChannelsRoute) }
                override fun showVideoMenu(video: VideoItem, playlistId: Long?, fromHistory: Boolean) { menuFor = MenuTarget(video, playlistId, fromHistory) }
                override fun share(title: String, url: String) {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url).putExtra(Intent.EXTRA_SUBJECT, title)
                    context.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                override fun openUrl(url: String) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                override fun toast(message: String, actionLabel: String?, action: (() -> Unit)?) {
                    scope.launch {
                        snackbar.currentSnackbarData?.dismiss()
                        val r = snackbar.showSnackbar(message, actionLabel, duration = SnackbarDuration.Short)
                        if (r == SnackbarResult.ActionPerformed) action?.invoke()
                    }
                }
                override fun back() { nav.popBackStack() }
                override fun handleLink(url: String): Boolean {
                    if (!Regex("(youtube\\.com|youtu\\.be|youtube-nocookie\\.com)", RegexOption.IGNORE_CASE).containsMatchIn(url)) return false
                    scope.launch {
                        when (val r = container.youtube.resolveLink(url)) {
                            is ResolvedLink.Video -> playVideo(VideoItem(r.id, ""), startMs = r.startSec * 1000)
                            is ResolvedLink.Channel -> openChannel(r.url)
                            is ResolvedLink.Playlist -> openPlaylist(r.url)
                            null -> openUrl(url)
                        }
                    }
                    return true
                }
                private fun collapsePlayer() {
                    if (sheet.progress.value > 0.5f && manager.state.value.current != null) scope.launch { sheet.collapse() }
                }
            }
        }

        LaunchedEffect(Unit) { links.collect { if (!actions.handleLink(it)) actions.openSearch(it) } }
        LaunchedEffect(Unit) { openPlayer.collect { if (manager.state.value.current != null) sheet.expand() } }
        LaunchedEffect(Unit) { openDownloads.collect { actions.openDownloads() } }
        LaunchedEffect(Unit) { container.accountSync.results.collect { actions.toast(it.summary()) } }
        LaunchedEffect(Unit) {
            manager.events.collect { e ->
                when (e) {
                    is PlayerEvent.Skipped -> actions.toast("Skipped ${e.segment.category.label.lowercase()}", "Undo") { manager.undoSkip(e) }
                    is PlayerEvent.Message -> actions.toast(e.text)
                }
            }
        }
        val hasPlayer = playerState.current != null
        LaunchedEffect(hasPlayer) {
            if (hasPlayer) {
                hooks.ensureMediaSession()
                if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            } else {
                sheet.fullscreen = false
                sheet.progress.snapTo(1f)
            }
        }
        // Fullscreen follows the sheet; rotating to landscape opens it (Settings › Player).
        val portraitVideo = playerState.aspectRatio < 0.95f
        LaunchedEffect(sheet.fullscreen, portraitVideo) { hooks.setFullscreen(sheet.fullscreen, portraitVideo) }
        val orientation = LocalConfiguration.current.orientation
        var autoFullscreen by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { hooks.exitFullscreen.collect { if (sheet.fullscreen) { sheet.fullscreen = false; autoFullscreen = false } } }
        LaunchedEffect(orientation) {
            if (orientation == Configuration.ORIENTATION_LANDSCAPE && hasPlayer && sheet.progress.value > 0.5f && settings.rotateToFullscreen && !sheet.fullscreen) {
                sheet.fullscreen = true; autoFullscreen = true
            } else if (orientation == Configuration.ORIENTATION_PORTRAIT && sheet.fullscreen && autoFullscreen && !portraitVideo) {
                sheet.fullscreen = false; autoFullscreen = false
            }
        }

        CompositionLocalProvider(LocalContainer provides container, LocalSettings provides settings, LocalActions provides actions, LocalTabReselect provides reselect) {
            if (hooks.isInPictureInPicture && hasPlayer) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    VideoSurface(manager.player, Modifier.fillMaxSize(), captionScale = settings.captionScale * 0.8f, captionBackground = settings.captionBackground)
                }
                return@CompositionLocalProvider
            }
            val backStack by nav.currentBackStackEntryAsState()
            val dest = backStack?.destination
            val showBottomBar = dest != null && !(dest.hasRoute<SearchRoute>() || dest.hasRoute<SettingsRoute>() || dest.hasRoute<ShortsViewerRoute>() || (settings.shortsFullscreen && dest.hasRoute<ShortsRoute>()) || dest.hasRoute<WebSignInRoute>() || dest.hasRoute<AccountRoute>())
            val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val barHeight = if (showBottomBar) 56.dp + navInset else navInset
            val p = if (hasPlayer) sheet.progress.value else 0f
            // The floating mini player sits over the page, as on YouTube; the docked bar takes its own row.
            val miniSpace = if (hasPlayer && !sheet.fullscreen && settings.miniPlayerStyle != "youtube") 64.dp else 0.dp

            val tabs = buildList {
                add(Tab(HomeRoute, R.string.nav_home, AppIcons.HomeOutlined, AppIcons.Home))
                if (!settings.hideShortsNavButton) add(Tab(ShortsRoute, R.string.nav_shorts, AppIcons.ShortsOutlined, AppIcons.Shorts))
                add(Tab(SubscriptionsRoute, R.string.nav_subs, AppIcons.SubsOutlined, AppIcons.Subs))
                add(Tab(LibraryRoute, R.string.nav_you, AppIcons.LibraryOutlined, AppIcons.Library))
            }
            val start: Any = remember {
                when (settings.startPage) {
                    "shorts" -> ShortsRoute
                    "subscriptions" -> SubscriptionsRoute
                    "library" -> LibraryRoute
                    else -> HomeRoute
                }
            }

            // The tab whose pages are showing: the last tab root on the way to the current page.
            LaunchedEffect(dest) {
                val d = dest ?: return@LaunchedEffect
                tabs.firstOrNull { d.hasRoute(it.route::class) }?.let { activeTab = it.route::class.qualifiedName }
            }
            val currentTab = activeTab ?: start::class.qualifiedName

            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                NavHost(
                    navController = nav,
                    startDestination = start,
                    modifier = Modifier.fillMaxSize().padding(bottom = barHeight + miniSpace),
                    enterTransition = { pushEnter() },
                    exitTransition = { pushExit() },
                    popEnterTransition = { popEnter() },
                    popExitTransition = { popExit() },
                ) {
                    composable<HomeRoute>(enterTransition = { tabEnter() }, exitTransition = { tabExit() }, popEnterTransition = { tabEnter() }, popExitTransition = { tabExit() }) { HomeScreen() }
                    composable<ShortsRoute>(enterTransition = { tabEnter() }, exitTransition = { tabExit() }, popEnterTransition = { tabEnter() }, popExitTransition = { tabExit() }) { ShortsScreen(session = null) }
                    composable<SubscriptionsRoute>(enterTransition = { tabEnter() }, exitTransition = { tabExit() }, popEnterTransition = { tabEnter() }, popExitTransition = { tabExit() }) { SubscriptionsScreen() }
                    composable<LibraryRoute>(enterTransition = { tabEnter() }, exitTransition = { tabExit() }, popEnterTransition = { tabEnter() }, popExitTransition = { tabExit() }) { LibraryScreen() }
                    composable<SearchRoute> { SearchScreen(it.toRoute<SearchRoute>().query) }
                    composable<ChannelRoute> { val r = it.toRoute<ChannelRoute>(); ChannelScreen(r.url, r.name) }
                    composable<PlaylistRoute> { PlaylistScreen(it.toRoute<PlaylistRoute>().url) }
                    composable<LocalPlaylistRoute> { LocalPlaylistScreen(it.toRoute<LocalPlaylistRoute>().id) }
                    composable<HistoryRoute> { HistoryScreen() }
                    composable<DownloadsRoute> { DownloadsScreen() }
                    composable<ChannelsRoute> { ChannelsScreen() }
                    composable<SettingsRoute> { SettingsScreen(it.toRoute<SettingsRoute>().category) }
                    composable<ShortsViewerRoute> { ShortsScreen(session = shortsSession) }
                    composable<AccountRoute> { com.streamtube.app.ui.screens.account.AccountScreen(onWebSignIn = { nav.navigate(WebSignInRoute) }) }
                    composable<WebSignInRoute>(enterTransition = { slideInVertically(tween(DURATION)) { it / 6 } + fadeIn(tween(DURATION)) }, popExitTransition = { slideOutVertically(tween(DURATION)) { it / 6 } + fadeOut(tween(DURATION / 2)) }) {
                        com.streamtube.app.ui.screens.account.WebSignInScreen { message ->
                            nav.popBackStack()
                            message?.let { actions.toast(it) }
                        }
                    }
                }

                // Bottom navigation slides away as the player opens.
                if (showBottomBar && !sheet.fullscreen) {
                    Column(
                        Modifier.align(Alignment.BottomStart).fillMaxWidth().offset(y = barHeight * p)
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        Box(Modifier.fillMaxWidth().height(1.dp).background(StreamTubeTheme.extra.divider))
                        Row(Modifier.fillMaxWidth().height(56.dp)) {
                            tabs.forEach { t ->
                                val name = t.route::class.qualifiedName
                                val selected = currentTab == name
                                BottomItem(t, selected, settings.showNavLabels, Modifier.weight(1f)) {
                                    val onRoot = dest?.hasRoute(t.route::class) == true
                                    when {
                                        // Already on the tab's main page: scroll it to the top (or refresh), like YouTube.
                                        onRoot -> reselect.tryEmit(t.route)
                                        // Deeper inside the same tab: back to its main page.
                                        selected -> {
                                            if (!nav.popBackStack(t.route, inclusive = false)) {
                                                nav.navigate(t.route) {
                                                    popUpTo(nav.graph.findStartDestination().id)
                                                    launchSingleTop = true
                                                }
                                            }
                                        }
                                        else -> {
                                            activeTab = name
                                            nav.navigate(t.route) {
                                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(navInset))
                    }
                }

                if (hasPlayer) {
                    PlayerSheet(
                        manager, sheet, bottomBarHeight = barHeight,
                        onDownload = { playerState.current?.let { downloadFor = it } },
                        onSave = { playerState.current?.let { saveFor = it } },
                        onClosed = { hooks.setPipSourceRect(null) },
                        onPipRectChanged = { rect -> hooks.setPipSourceRect(rect) },
                    )
                }

                SnackbarHost(
                    snackbar,
                    Modifier.align(Alignment.BottomCenter).padding(bottom = if (p > 0.5f) navInset + 8.dp else barHeight + miniSpace + 8.dp),
                ) { data ->
                    Snackbar(
                        shape = RoundedCornerShape(10.dp),
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.padding(horizontal = 12.dp),
                        action = data.visuals.actionLabel?.let { label -> { TextButton(onClick = { data.performAction() }) { Text(label, color = MaterialTheme.colorScheme.secondary) } } },
                    ) { Text(data.visuals.message, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                }
            }

            menuFor?.let { (v, pid, fromHistory) ->
                VideoMenuSheet(v, pid, fromHistory = fromHistory, onDismiss = { menuFor = null }, onSave = { saveFor = v }, onDownload = { downloadFor = v })
            }
            saveFor?.let { v -> SaveToPlaylistSheet(v) { saveFor = null } }
            downloadFor?.let { v -> DownloadDialog(v) { downloadFor = null } }

            if (showUpdateDialog) {
                AppUpdateDialog(
                    state = updateState,
                    deleteAfterInstall = settings.deleteApkAfterInstall,
                    onToggleDeleteAfterInstall = { v ->
                        scope.launch { container.settings.set(com.streamtube.app.data.prefs.K.deleteApkAfterInstall, v) }
                    },
                    onUpdate = { rel -> container.updater.downloadAndInstall(rel) },
                    onInstall = { file -> container.updater.launchInstaller(file) },
                    onDismiss = { container.updater.dismissDialog() },
                )
            }
        }
    }
}

@Composable
private fun AppUpdateDialog(
    state: com.streamtube.app.data.update.UpdateState,
    deleteAfterInstall: Boolean,
    onToggleDeleteAfterInstall: (Boolean) -> Unit,
    onUpdate: (com.streamtube.app.data.update.AppRelease) -> Unit,
    onInstall: (java.io.File) -> Unit,
    onDismiss: () -> Unit,
) {
    val (title, release) = when (state) {
        is com.streamtube.app.data.update.UpdateState.Available -> "New update available" to state.release
        is com.streamtube.app.data.update.UpdateState.Downloading -> "Downloading update" to state.release
        is com.streamtube.app.data.update.UpdateState.ReadyToInstall -> "Ready to install" to state.release
        is com.streamtube.app.data.update.UpdateState.Error -> "Update failed" to state.release
        else -> return
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (state !is com.streamtube.app.data.update.UpdateState.Downloading) onDismiss() },
        title = { Text(title) },
        text = {
            Column {
                if (release != null) {
                    Text("Stream Tube ${release.version} is available.", style = MaterialTheme.typography.bodyMedium)
                    if (release.notes.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            release.notes.take(400),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 8,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (state is com.streamtube.app.data.update.UpdateState.Downloading) {
                    Spacer(Modifier.height(12.dp))
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { state.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                }
                if (state is com.streamtube.app.data.update.UpdateState.Error) {
                    Spacer(Modifier.height(8.dp))
                    Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().clickable { onToggleDeleteAfterInstall(!deleteAfterInstall) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.Checkbox(checked = deleteAfterInstall, onCheckedChange = onToggleDeleteAfterInstall)
                    Spacer(Modifier.size(6.dp))
                    Text("Delete APK after installation", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            when (state) {
                is com.streamtube.app.data.update.UpdateState.Available ->
                    TextButton(onClick = { onUpdate(state.release) }) { Text("Update") }
                is com.streamtube.app.data.update.UpdateState.ReadyToInstall ->
                    TextButton(onClick = { onInstall(state.file) }) { Text("Install") }
                is com.streamtube.app.data.update.UpdateState.Error ->
                    state.release?.let { rel -> TextButton(onClick = { onUpdate(rel) }) { Text("Retry") } }
                else -> {}
            }
        },
        dismissButton = {
            if (state !is com.streamtube.app.data.update.UpdateState.Downloading) {
                TextButton(onClick = onDismiss) { Text("Update later") }
            }
        },
    )
}

@Composable
private fun BottomItem(tab: Tab, selected: Boolean, showLabel: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = androidx.compose.material3.ripple(bounded = false, radius = 36.dp), onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        androidx.compose.animation.Crossfade(selected, label = "navIcon") { sel ->
            Icon(if (sel) tab.iconSelected else tab.icon, stringResource(tab.label), Modifier.size(if (showLabel) 24.dp else 26.dp))
        }
        if (showLabel) Text(stringResource(tab.label), fontSize = 10.sp, lineHeight = 14.sp, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

// Material motion: fade through between tabs, shared X axis for pushed pages.
private const val DURATION = 220
private fun AnimatedContentTransitionScope<NavBackStackEntry>.tabEnter(): EnterTransition =
    fadeIn(tween(DURATION - 70, delayMillis = 70)) + scaleIn(tween(DURATION - 70, delayMillis = 70), initialScale = 0.96f)
private fun AnimatedContentTransitionScope<NavBackStackEntry>.tabExit(): ExitTransition = fadeOut(tween(90))
private fun AnimatedContentTransitionScope<NavBackStackEntry>.pushEnter(): EnterTransition =
    slideInHorizontally(tween(DURATION, easing = FastOutSlowInEasing)) { it / 8 } + fadeIn(tween(DURATION))
private fun AnimatedContentTransitionScope<NavBackStackEntry>.pushExit(): ExitTransition =
    slideOutHorizontally(tween(DURATION, easing = FastOutSlowInEasing)) { -it / 8 } + fadeOut(tween(DURATION / 2))
private fun AnimatedContentTransitionScope<NavBackStackEntry>.popEnter(): EnterTransition =
    slideInHorizontally(tween(DURATION, easing = FastOutSlowInEasing)) { -it / 8 } + fadeIn(tween(DURATION))
private fun AnimatedContentTransitionScope<NavBackStackEntry>.popExit(): ExitTransition =
    slideOutHorizontally(tween(DURATION, easing = FastOutSlowInEasing)) { it / 8 } + fadeOut(tween(DURATION / 2))
