package com.streamtube.app.ui.screens.shorts

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VideocamOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.AsyncImage
import com.streamtube.app.AppContainer
import com.streamtube.app.data.SearchFilter
import com.streamtube.app.data.model.Comment
import com.streamtube.app.data.model.VideoDetails
import com.streamtube.app.data.model.VideoItem
import com.streamtube.app.data.services.Votes
import com.streamtube.app.player.MediaSources
import com.streamtube.app.ui.LocalActions
import com.streamtube.app.ui.LocalContainer
import com.streamtube.app.ui.LocalSettings
import com.streamtube.app.ui.Pager
import com.streamtube.app.ui.ShortsSession
import com.streamtube.app.ui.components.Avatar
import com.streamtube.app.ui.components.ErrorState
import com.streamtube.app.ui.components.OnNearEnd
import com.streamtube.app.ui.components.StateMessage
import com.streamtube.app.ui.components.SubscribeButton
import com.streamtube.app.ui.screens.watch.VideoSurface
import com.streamtube.app.util.Format
import com.streamtube.app.util.speed
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ShortsViewModel(private val c: AppContainer, session: ShortsSession?) : ViewModel() {
    private val _items = MutableStateFlow(session?.list.orEmpty())
    val items: StateFlow<List<VideoItem>> = _items.asStateFlow()
    private val _loading = MutableStateFlow(session == null)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    val startIndex = session?.start ?: 0
    private var extending = false
    /** YouTube's own Shorts sequence: where it continues, and the Short it follows on from. */
    private var token: String? = null
    private var seed: String? = session?.list?.getOrNull(session.start)?.id

    init {
        if (session == null) loadInitial()
    }

    fun loadInitial() {
        _loading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                val list = fetch()
                if (list.isEmpty()) {
                    // The sequence is empty only when YouTube is having trouble; fall back to a search.
                    val searched = c.youtube.search("#shorts", SearchFilter.Videos).items.filterIsInstance<VideoItem>().filter { it.isShort }
                    _items.value = searched
                    if (searched.isEmpty()) _error.value = "Couldn't load Shorts right now."
                } else {
                    _items.value = list
                }
            } catch (e: Exception) {
                _error.value = com.streamtube.app.ui.describe(e)
            } finally {
                _loading.value = false
            }
        }
    }

    private suspend fun fetch(): List<VideoItem> {
        val web = com.streamtube.app.data.innertube.YouTubeWeb
        val seedNow = if (token == null) seed else null
        // Signed in with the Google session, the feed is the account's own; if that's refused, the public one.
        val (list, next) = c.account.webAuth()?.let { auth -> runCatching { web.shortsFeed(token, seedNow, auth) }.getOrNull() }
            ?: web.shortsFeed(token, seedNow, null)
        token = next
        val blocked = c.settings.current.let { s -> s.blockedKeywords }
        return list.filter { v -> blocked.none { k -> v.title.contains(k, ignoreCase = true) } }
    }

    /** Keeps the feed going from YouTube's Shorts sequence (related Shorts as a fallback). */
    fun extendFrom(index: Int) {
        val list = _items.value
        if (extending || index < list.size - 4) return
        extending = true
        viewModelScope.launch {
            try {
                var more = runCatching { fetch() }.getOrDefault(emptyList())
                if (more.isEmpty()) {
                    val anchor = list.getOrNull(index)
                    if (anchor != null) more = c.youtube.video(anchor.id).related.filterIsInstance<VideoItem>().filter { it.isShort }
                }
                _items.update { cur -> (cur + more).distinctBy { it.id } }
            } catch (_: Exception) {
            } finally { extending = false }
        }
    }

    fun prefetch(index: Int) {
        val v = _items.value.getOrNull(index) ?: return
        viewModelScope.launch { runCatching { c.youtube.video(v.id) } }
    }
}

/** Plays one Short at a time on its own player, so the main player keeps its queue. */
private class ShortsPlayer(private val c: AppContainer) {
    val player: ExoPlayer = ExoPlayer.Builder(c.context).build().apply { repeatMode = Player.REPEAT_MODE_ONE }
    var currentId: String? = null

    /** Its own report to the account's history, so the main player's goes on when it plays again. */
    private val reporter = com.streamtube.app.data.account.WatchReporter(c.account, c.settings, c.scope)
    private val position get() = player.currentPosition.coerceAtLeast(0) / 1000.0
    private val ticker = c.scope.launch {
        while (true) {
            delay(1000)
            if (player.isPlaying) reporter.progress(position, playing = true)
        }
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying && player.playbackState == Player.STATE_READY && !player.playWhenReady) reporter.progress(position, playing = false)
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) reporter.seeked(newPosition.positionMs / 1000.0)
            }
        })
    }

    suspend fun load(v: VideoItem): VideoDetails {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
            if (currentId != null && currentId != v.id) reporter.finish(position)
            currentId = v.id
            player.stop()
            player.clearMediaItems()
            player.setPlaybackSpeed(1f)
        }
        val d = c.youtube.video(v.id)
        if (currentId != v.id) return d
        // ExoPlayer may only be touched on the main thread, whatever thread the fetch resumed on.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
            if (currentId != v.id) return@withContext
            player.setMediaSource(MediaSources.build(d, audioOnly = false))
            player.prepare()
            player.playWhenReady = true
            reporter.begin(d.id, 0.0, d.durationSec.toDouble())
        }
        c.library.recordWatch(d.toVideoItem().copy(isShort = true))
        return d
    }

    fun release() {
        ticker.cancel()
        reporter.finish(position)
        reporter.close()
        player.release()
    }
}

@Composable
fun ShortsScreen(session: ShortsSession?) {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val settings = LocalSettings.current
    val vm: ShortsViewModel = viewModel(key = "shorts-${session?.hashCode() ?: 0}") { ShortsViewModel(c, session) }
    val items by vm.items.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    val shorts = remember(c) { ShortsPlayer(c) }
    var commentsFor by remember { mutableStateOf<VideoItem?>(null) }
    var descriptionFor by remember { mutableStateOf<VideoItem?>(null) }

    // Settings â€º Shorts â€º Full screen Shorts: hide the status and navigation bars while here.
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(settings.shortsFullscreen) {
        val window = (view.context as? android.app.Activity)?.window
        val ctl = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        if (settings.shortsFullscreen && ctl != null) {
            ctl.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctl.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (settings.shortsFullscreen) ctl?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }

    DisposableEffect(Unit) {
        if (c.player.player.isPlaying) c.player.player.pause()
        onDispose { shorts.release() }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            loading && items.isEmpty() -> ShortSkeleton()
            error != null && items.isEmpty() -> Box(Modifier.align(Alignment.Center)) { ErrorState(error!!, onRetry = { vm.loadInitial() }) }
            items.isEmpty() -> StateMessage(Icons.Outlined.VideocamOff, "No Shorts", modifier = Modifier.align(Alignment.Center))
            else -> {
                val pager = rememberPagerState(initialPage = vm.startIndex.coerceIn(0, items.lastIndex)) { items.size }
                val scope = rememberCoroutineScope()
                LaunchedEffect(pager) {
                    snapshotFlow { pager.settledPage }.collect { page ->
                        vm.extendFrom(page)
                        vm.prefetch(page + 1)
                    }
                }
                // Move on by itself when a Short ends (Settings › Shorts).
                DisposableEffect(settings.shortsAutoAdvance) {
                    shorts.player.repeatMode = if (settings.shortsAutoAdvance) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
                    val l = object : Player.Listener {
                        override fun onPlaybackStateChanged(state: Int) {
                            if (state == Player.STATE_ENDED && settings.shortsAutoAdvance && pager.currentPage < items.lastIndex) {
                                scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                            }
                        }
                    }
                    shorts.player.addListener(l)
                    onDispose { shorts.player.removeListener(l) }
                }
                VerticalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { items[it].id }) { page ->
                    ShortPage(items[page], active = pager.currentPage == page, shorts = shorts, onComments = { commentsFor = it }, onDescription = { descriptionFor = it })
                }
            }
        }
        Row(Modifier.statusBarsPadding().fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (session != null) IconButton(onClick = { actions.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
            else Text("Shorts", color = Color.White, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 12.dp))
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { actions.openSearch() }) { Icon(Icons.Outlined.Search, "Search", tint = Color.White) }
        }
        ShortsSheet(commentsFor, onDismiss = { commentsFor = null }) { v -> ShortsComments(c, v) { commentsFor = null } }
        ShortsSheet(descriptionFor, onDismiss = { descriptionFor = null }) { v -> ShortsDescription(c, v) { descriptionFor = null } }
    }
}

/**
 * A panel over the bottom of the Short (comments, description): a fixed height, so its list
 * scrolls on its own instead of fighting a resizing sheet. Swipe it down, tap above it or go back to close.
 */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.ShortsSheet(target: VideoItem?, onDismiss: () -> Unit, content: @Composable (VideoItem) -> Unit) {
    var last by remember { mutableStateOf(target) }
    if (target != null) last = target
    AnimatedVisibility(target != null, enter = fadeIn(), exit = fadeOut()) {
        // Touches above the panel close it and never reach the Shorts underneath.
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown()
                val up = waitForUpOrCancellation()
                if (up != null) onDismiss()
            }
        })
    }
    AnimatedVisibility(
        target != null, Modifier.align(Alignment.BottomCenter),
        enter = androidx.compose.animation.slideInVertically { it }, exit = androidx.compose.animation.slideOutVertically { it },
    ) {
        Box(
            Modifier.fillMaxWidth().fillMaxHeight(0.72f).then(Modifier.imePadding())
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                // Hit-testing stops here, so swipes on the panel can't page the Shorts behind it.
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
        ) { last?.let { content(it) } }
    }
}

@Composable
private fun ShortPage(video: VideoItem, active: Boolean, shorts: ShortsPlayer, onComments: (VideoItem) -> Unit, onDescription: (VideoItem) -> Unit) {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val settings = LocalSettings.current
    var details by remember { mutableStateOf<VideoDetails?>(c.youtube.cachedDetails(video.id)) }
    var failed by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf(true) }
    var holding by remember { mutableStateOf(false) }
    var tapIcon by remember { mutableStateOf<ImageVector?>(null) }
    var ready by remember(video.id) { mutableStateOf(false) }
    val votes by produceState<Votes?>(null, video.id, settings.rydEnabled, settings.rydShorts) {
        value = if (settings.rydEnabled && settings.rydShorts) runCatching { c.dislikes.votes(video.id) }.getOrNull() else null
    }
    val subscribed by remember(details?.channelUrl) { details?.channelUrl?.let { c.library.isSubscribed(it) } ?: kotlinx.coroutines.flow.flowOf(false) }.collectAsState(false)
    val rating by remember(video.id) { c.engagement.rating(video.id) }.collectAsState(com.streamtube.app.data.Rating.None)
    val scope = rememberCoroutineScope()
    // The sequence only carries ids; neighbours fill in their title and channel before they're shown.
    LaunchedEffect(video.id) { if (details == null) runCatching { c.youtube.video(video.id) }.getOrNull()?.let { if (details == null) details = it } }
    fun rate(to: com.streamtube.app.data.Rating) {
        val v = details?.toVideoItem()?.copy(isShort = true) ?: video
        scope.launch { c.engagement.rate(v, to)?.let { actions.toast(it) } }
    }

    LaunchedEffect(active) {
        if (active) {
            ready = false
            failed = null
            try {
                details = shorts.load(video)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // The page was scrolled away or recomposed; not a failure.
            } catch (e: Exception) {
                failed = com.streamtube.app.ui.describe(e)
            }
            playing = true
        }
    }
    DisposableEffect(active) {
        val l = object : Player.Listener {
            override fun onRenderedFirstFrame() { ready = true }
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
        }
        if (active) shorts.player.addListener(l)
        onDispose { shorts.player.removeListener(l) }
    }
    LaunchedEffect(tapIcon) { if (tapIcon != null) { delay(600); tapIcon = null } }

    Box(
        Modifier.fillMaxSize().pointerInput(active, settings.holdForSpeed, settings.holdSpeed) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                if (!active) return@awaitEachGesture
                val startTime = android.os.SystemClock.uptimeMillis()
                val upOrCancel = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    waitForUpOrCancellation()
                }
                if (upOrCancel != null) {
                    if (shorts.player.isPlaying) { shorts.player.pause(); tapIcon = Icons.Filled.Pause }
                    else { shorts.player.play(); tapIcon = Icons.Filled.PlayArrow }
                } else if (settings.holdForSpeed &&
                    android.os.SystemClock.uptimeMillis() - startTime >= viewConfiguration.longPressTimeoutMillis - 20L &&
                    currentEvent.changes.any { it.id == down.id && it.pressed && !it.isConsumed }
                ) {
                    holding = true
                    try {
                        if (!shorts.player.isPlaying) shorts.player.play()
                        shorts.player.setPlaybackSpeed(settings.holdSpeed)
                        waitForUpOrCancellation()
                    } finally {
                        shorts.player.setPlaybackSpeed(1f)
                        holding = false
                    }
                } else {
                    waitForUpOrCancellation()
                }
            }
        }
    ) {
        if (active) VideoSurface(shorts.player, Modifier.fillMaxSize())
        AnimatedVisibility(!active || !ready, enter = androidx.compose.animation.EnterTransition.None, exit = fadeOut()) {
            AsyncImage("https://i.ytimg.com/vi/${video.id}/oar2.jpg", null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        AnimatedVisibility(holding, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 52.dp), enter = fadeIn() + scaleIn(initialScale = 0.9f), exit = fadeOut()) {
            Row(
                Modifier.clip(RoundedCornerShape(20.dp)).background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(Format.speed(settings.holdSpeed), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Icon(Icons.Filled.FastForward, null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
        AnimatedVisibility(tapIcon != null, Modifier.align(Alignment.Center), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
            Box(Modifier.size(72.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.4f)), contentAlignment = Alignment.Center) {
                Icon(tapIcon ?: Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(44.dp))
            }
        }
        if (failed != null) Text(failed!!, color = Color.White, modifier = Modifier.align(Alignment.Center).padding(32.dp))
        Box(Modifier.fillMaxWidth().height(260.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))))

        // Right action rail.
        Column(Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val liked = rating == com.streamtube.app.data.Rating.Liked
            val disliked = rating == com.streamtube.app.data.Rating.Disliked
            RailButton(Icons.Filled.ThumbUp, (details?.likeCount?.takeIf { it >= 0 } ?: votes?.likes)?.takeIf { it >= 0 }?.let { Format.compact(it + if (liked) 1 else 0) } ?: "Like", active = liked) {
                rate(if (liked) com.streamtube.app.data.Rating.None else com.streamtube.app.data.Rating.Liked)
            }
            RailButton(Icons.Filled.ThumbDown, votes?.dislikes?.takeIf { it >= 0 }?.let { Format.compact(it + if (disliked) 1 else 0) } ?: "Dislike", active = disliked) {
                rate(if (disliked) com.streamtube.app.data.Rating.None else com.streamtube.app.data.Rating.Disliked)
            }
            if (!settings.hideComments) RailButton(Icons.AutoMirrored.Filled.Comment, "Comments") { onComments(video) }
            RailButton(Icons.Filled.Share, "Share") { actions.share(video.title, "https://youtube.com/shorts/${video.id}") }
            RailButton(Icons.Filled.MoreVert, "") { actions.showVideoMenu(details?.toVideoItem()?.copy(isShort = true) ?: video) }
        }

        // Channel and title.
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(0.8f).padding(start = 14.dp, bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val url = details?.channelUrl?.takeIf { it.isNotBlank() } ?: video.channelUrl
                val chName = details?.channelName ?: video.channelName
                Row(
                    Modifier.weight(1f, fill = false).clip(RoundedCornerShape(8.dp)).clickable(enabled = url.isNotBlank()) { actions.openChannel(url, chName) }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(details?.channelAvatar ?: video.channelAvatar, 34.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("@" + chName.replace(" ", ""), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(10.dp))
                details?.let { d ->
                    SubscribeButton(subscribed, {
                        scope.launch { c.engagement.subscribe(d.channelUrl, d.channelName, d.channelAvatar, !subscribed)?.let { actions.toast(it) } }
                    }, compact = true)
                }
            }
            Spacer(Modifier.height(10.dp))
            // Like YouTube's, the title opens the Short's description.
            Text(
                details?.title ?: video.title, color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { onDescription(details?.toVideoItem()?.copy(isShort = true) ?: video) }.padding(vertical = 2.dp),
            )
        }

        if (active) ShortProgress(shorts.player, Modifier.align(Alignment.BottomStart))
    }
}

/** The shape of a Short while the feed loads: rail buttons, channel and title placeholders. */
@Composable
private fun ShortSkeleton() {
    val shimmer = Color.White.copy(alpha = 0.12f)
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            repeat(5) { Box(Modifier.size(44.dp).clip(CircleShape).background(shimmer)) }
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = 28.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(shimmer))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.width(120.dp).height(14.dp).clip(RoundedCornerShape(4.dp)).background(shimmer))
            }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.width(240.dp).height(14.dp).clip(RoundedCornerShape(4.dp)).background(shimmer))
            Spacer(Modifier.height(6.dp))
            Box(Modifier.width(180.dp).height(14.dp).clip(RoundedCornerShape(4.dp)).background(shimmer))
        }
        CircularProgressIndicator(Modifier.align(Alignment.Center).size(36.dp), color = Color.White.copy(alpha = 0.8f), strokeWidth = 3.dp)
    }
}

@Composable
private fun ShortProgress(player: Player, modifier: Modifier) {
    var scrubFrac by remember { mutableStateOf<Float?>(null) }
    val frac by produceState(0f, player) {
        while (true) {
            val d = player.duration
            value = if (d != C.TIME_UNSET && d > 0) player.currentPosition.toFloat() / d else 0f
            delay(100)
        }
    }
    val shown = scrubFrac ?: frac
    val barH = if (scrubFrac != null) 5.dp else 2.5.dp
    Box(
        modifier
            .fillMaxWidth()
            .height(22.dp)
            .pointerInput(player) {
                detectTapGestures { offset ->
                    val d = player.duration
                    if (d != C.TIME_UNSET && d > 0 && size.width > 0) {
                        val f = (offset.x / size.width).coerceIn(0f, 1f)
                        player.seekTo((f * d).toLong())
                    }
                }
            }
            .pointerInput(player) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (size.width > 0) scrubFrac = (offset.x / size.width).coerceIn(0f, 1f)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        if (size.width > 0) scrubFrac = (change.position.x / size.width).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        val d = player.duration
                        val f = scrubFrac
                        if (f != null && d != C.TIME_UNSET && d > 0) player.seekTo((f * d).toLong())
                        scrubFrac = null
                    },
                    onDragCancel = { scrubFrac = null },
                )
            },
        contentAlignment = Alignment.BottomStart,
    ) {
        Box(Modifier.fillMaxWidth().height(barH).background(Color.White.copy(alpha = 0.25f))) {
            Box(Modifier.fillMaxWidth(shown.coerceIn(0f, 1f)).height(barH).background(MaterialTheme.colorScheme.primary))
        }
    }
}

@Composable
private fun RailButton(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    val pop = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(active) {
        if (active) { pop.animateTo(1.25f, androidx.compose.animation.core.tween(110)); pop.animateTo(1f, androidx.compose.animation.core.spring(androidx.compose.animation.core.Spring.DampingRatioMediumBouncy)) }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(3.dp)) {
        Surface(shape = CircleShape, color = if (active) Color.White else Color.Black.copy(alpha = 0.3f), modifier = Modifier.size(40.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, label, tint = if (active) Color.Black else Color.White, modifier = Modifier.size(22.dp)) }
        }
        if (label.isNotEmpty()) Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ShortsComments(c: AppContainer, video: VideoItem, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctrl = remember(video.id) { com.streamtube.app.ui.screens.comments.CommentsController(scope, c, video.id) }
    val state by ctrl.state.collectAsState()
    val actions = LocalActions.current
    val onLink: (String) -> Unit = { if (!actions.handleLink(it)) actions.openUrl(it) }
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    com.streamtube.app.ui.screens.watch.PanelScaffold("Comments", subtitle = state.countText, onClose = onDismiss) {
        com.streamtube.app.ui.screens.comments.CommentsSection(
            ctrl = ctrl,
            onLink = onLink,
            modifier = Modifier.fillMaxSize(),
            onSignIn = { onDismiss(); actions.openAccount() },
            creatorAvatar = c.youtube.cachedDetails(video.id)?.channelAvatar ?: video.channelAvatar,
        )
    }
}

@Composable
private fun ShortsDescription(c: AppContainer, video: VideoItem, onDismiss: () -> Unit) {
    val actions = LocalActions.current
    val details by produceState(c.youtube.cachedDetails(video.id), video.id) {
        if (value == null) value = runCatching { c.youtube.video(video.id) }.getOrNull()
    }
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    val d = details
    if (d == null) {
        com.streamtube.app.ui.screens.watch.PanelScaffold("Description", onClose = onDismiss) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { androidx.compose.material3.CircularProgressIndicator() }
        }
    } else {
        com.streamtube.app.ui.screens.watch.DescriptionPanel(
            d, d.likeCount, onLink = { if (!actions.handleLink(it)) actions.openUrl(it) }, onClose = onDismiss,
        )
    }
}
