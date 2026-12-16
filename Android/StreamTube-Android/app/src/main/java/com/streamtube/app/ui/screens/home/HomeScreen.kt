package com.streamtube.app.ui.screens.home

import androidx.compose.ui.res.stringResource
import com.streamtube.app.R
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.streamtube.app.AppContainer
import com.streamtube.app.data.ContentFilter
import com.streamtube.app.data.Kiosk
import com.streamtube.app.data.SearchFilter
import com.streamtube.app.data.model.ContentItem
import com.streamtube.app.data.model.PagedResult
import com.streamtube.app.data.model.VideoItem
import com.streamtube.app.ui.ListState
import com.streamtube.app.ui.LocalContainer
import com.streamtube.app.ui.LocalSettings
import com.streamtube.app.ui.Pager
import com.streamtube.app.ui.components.ChipRow
import com.streamtube.app.ui.components.ContentItemRow
import com.streamtube.app.ui.components.ErrorState
import com.streamtube.app.ui.components.HideOnScrollScaffold
import com.streamtube.app.ui.components.MainTopBar
import com.streamtube.app.ui.components.OnNearEnd
import com.streamtube.app.ui.components.ShortCard
import com.streamtube.app.ui.components.ShortsShelfHeader
import com.streamtube.app.ui.components.StateMessage
import com.streamtube.app.ui.components.VideoCard
import com.streamtube.app.ui.components.VideoCardSkeleton
import com.streamtube.app.ui.components.ThickDivider
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** One Home chip and where its videos come from. */
sealed class HomeTab(val label: Int) {
    data object ForYou : HomeTab(R.string.home_all)
    data object Recent : HomeTab(R.string.home_recent)
    data class Topic(val kiosk: Kiosk, val fallbackQuery: String, val labelRes: Int) : HomeTab(labelRes)
}

class HomeViewModel(private val c: AppContainer) : ViewModel() {
    val tabs: List<HomeTab> = listOf(
        HomeTab.ForYou, HomeTab.Recent,
        HomeTab.Topic(Kiosk.Gaming, "gaming", R.string.home_gaming),
        HomeTab.Topic(Kiosk.Music, "music", R.string.home_music),
        HomeTab.Topic(Kiosk.Podcasts, "podcast", R.string.home_podcasts),
        HomeTab.Topic(Kiosk.Live, "live now", R.string.home_live),
        HomeTab.Topic(Kiosk.Movies, "official trailer", R.string.home_movies),
    )

    private val pagers = HashMap<HomeTab, Pager<ContentItem>>()

    /** Kept here so each chip keeps its scroll position while other tabs are open. */
    val gridStates = HashMap<HomeTab, androidx.compose.foundation.lazy.grid.LazyGridState>()

    val filter = combine(c.settings.settings, c.library.blocked, c.library.history) { s, blocked, history ->
        ContentFilter(s, blocked.map { it.url }.toSet(), history.map { it.videoId }.toSet())
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val progress = c.library.progress.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    fun pager(tab: HomeTab): Pager<ContentItem> = pagers.getOrPut(tab) {
        when (tab) {
            HomeTab.ForYou -> Pager(
                viewModelScope,
                first = { forYou().let { PagedResult(it, morePage()) } },
                more = { personal.next().let { PagedResult(it, morePage()) } },
                dedupeKey = { it.key },
            )
            HomeTab.Recent -> Pager(viewModelScope, first = { PagedResult(recent(), null) }, more = { PagedResult(emptyList(), null) }, dedupeKey = { it.key })
            is HomeTab.Topic -> {
                var usingSearch = false
                Pager(
                    viewModelScope,
                    first = {
                        val r = runCatching { c.youtube.kiosk(tab.kiosk) }.getOrNull()
                        if (r != null && r.items.isNotEmpty()) r else {
                            usingSearch = true
                            c.youtube.search(tab.fallbackQuery, SearchFilter.Videos)
                        }
                    },
                    more = { page ->
                        if (usingSearch) c.youtube.searchMore(tab.fallbackQuery, SearchFilter.Videos, page)
                        else c.youtube.kioskMore(tab.kiosk, page)
                    },
                    dedupeKey = { it.key },
                )
            }
        }
    }

    private val personal = com.streamtube.app.data.PersonalFeed(
        c.db, c.account,
        search = { q -> c.youtube.search(q, SearchFilter.Videos).items },
    )

    /**
     * Rebuilds "All" when something new was watched since it was built (like YouTube's Home after
     * watching), unless the user is reading further down the feed.
     */
    fun refreshIfWatchedSince() {
        val pager = pagers[HomeTab.ForYou] ?: return
        val st = pager.state.value
        if (!st.loaded || st.loading || st.refreshing) return
        val g = gridStates[HomeTab.ForYou]
        if (g != null && g.firstVisibleItemIndex > 2) return
        viewModelScope.launch {
            val latest = c.db.history().recent(1).firstOrNull()?.videoId
            if (latest != null && latest != personal.builtFrom && c.settings.current.homeFeed != "subscriptions") pager.load(refresh = true)
        }
    }

    private fun morePage(): org.schabi.newpipe.extractor.Page? =
        if (personal.hasMore) org.schabi.newpipe.extractor.Page("streamtube:home") else null

    private suspend fun forYou(): List<ContentItem> {
        val s = c.settings.current
        if (s.homeFeed == "subscriptions") {
            val feed = c.db.feed().latest(200)
            if (feed.isNotEmpty()) {
                val avatars = c.db.subscriptions().list().associate { it.channelUrl to it.avatar }
                return feed.map { it.toVideo(avatars[it.channelUrl]) }
            }
        }
        // What the user watched and searched for leads, mixed with the account's recommendations.
        val mine = personal.first()
        if (mine.size >= 8) return mine
        // New install or little history: YouTube's popular feeds, interleaved.
        val mix = if (mine.isEmpty()) popularMix() else runCatching { popularMix() }.getOrDefault(emptyList())
        val popular = mix.filter { p -> mine.none { it.key == p.key } }.shuffled()
        personal.addShown(popular)
        return mine + popular
    }

    private suspend fun popularMix(): List<ContentItem> = coroutineScope {
        val lists = listOf(Kiosk.Gaming, Kiosk.Podcasts, Kiosk.Music, Kiosk.Live).map { k ->
            async { runCatching { c.youtube.kiosk(k).items }.getOrDefault(emptyList()) }
        }.awaitAll().map { it.toMutableList() }
        if (lists.all { it.isEmpty() }) {
            return@coroutineScope c.youtube.search("popular videos", SearchFilter.Videos).items
        }
        val out = mutableListOf<ContentItem>()
        while (lists.any { it.isNotEmpty() }) lists.forEach { l -> if (l.isNotEmpty()) out += l.removeAt(0) }
        out
    }

    private suspend fun recent(): List<ContentItem> {
        val cutoff = System.currentTimeMillis() - 14L * 86_400_000
        val avatars = c.db.subscriptions().list().associate { it.channelUrl to it.avatar }
        val fromFeed = c.db.feed().latest(300).filter { it.uploadedAt >= cutoff }.map { it.toVideo(avatars[it.channelUrl]) }
        val fromHome = pager(HomeTab.ForYou).state.value.items.filterIsInstance<VideoItem>().filter { (it.uploadedAt ?: 0) >= cutoff }
        return (fromFeed + fromHome).distinctBy { it.id }.sortedByDescending { it.uploadedAt ?: 0 }
    }
}

@Composable
fun HomeScreen() {
    val c = LocalContainer.current
    val vm: HomeViewModel = viewModel { HomeViewModel(c) }
    val settings = LocalSettings.current
    val tabs = if (settings.hideExplore) vm.tabs.take(2) else vm.tabs
    var selected by rememberSaveable { mutableIntStateOf(0) }
    if (selected > tabs.lastIndex) selected = 0
    val tab = tabs[selected]
    val gridStates = vm.gridStates
    // Back on Home (or back from the player) after watching something: follow it.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(lifecycle) {
        lifecycle.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) { vm.refreshIfWatchedSince() }
    }
    val playing by c.player.state.collectAsState()
    LaunchedEffect(playing.current?.id) { if (playing.current == null) vm.refreshIfWatchedSince() }
    com.streamtube.app.ui.OnTabReselect(com.streamtube.app.ui.HomeRoute) {
        val g = gridStates[tab]
        if (g == null || (g.firstVisibleItemIndex == 0 && g.firstVisibleItemScrollOffset == 0)) vm.pager(tab).load(refresh = true)
        else if (g.firstVisibleItemIndex > 12) g.scrollToItem(0) else g.animateScrollToItem(0)
    }

    HideOnScrollScaffold(header = {
        Column {
            MainTopBar()
            ChipRow(tabs.map { stringResource(it.label) }, selected, { selected = it }, Modifier.padding(bottom = 8.dp))
        }
    }) { padding ->
        AnimatedContent(
            targetState = tab,
            transitionSpec = { fadeIn(tween(220, delayMillis = 60)) togetherWith fadeOut(tween(100)) },
            label = "homeTab",
        ) { t ->
            val pager = vm.pager(t)
            LaunchedEffect(t) { pager.load() }
            val state by pager.state.collectAsState()
            val filter by vm.filter.collectAsState()
            val progress by vm.progress.collectAsState()
            FeedGrid(
                gridState = gridStates.getOrPut(t) { androidx.compose.foundation.lazy.grid.LazyGridState() },
                state = state,
                filter = filter,
                progress = progress,
                padding = padding,
                onRefresh = { pager.load(refresh = true) },
                onMore = { pager.loadMore() },
                onRetryMore = { pager.retryMore() },
                emptyTitle = if (t == HomeTab.Recent) stringResource(R.string.home_no_recent) else stringResource(R.string.home_empty),
                emptyMessage = if (t == HomeTab.Recent) stringResource(R.string.home_subscribe) else stringResource(R.string.home_refresh),
                shelfShorts = t == HomeTab.ForYou,
            )
        }
    }
}

/** The shared video grid of Home and its chips: pull to refresh, endless scroll, Shorts shelf. */
@Composable
fun FeedGrid(
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    state: ListState<ContentItem>,
    filter: ContentFilter?,
    progress: Map<String, Float>,
    padding: PaddingValues,
    onRefresh: () -> Unit,
    onMore: () -> Unit,
    onRetryMore: () -> Unit,
    emptyTitle: String,
    emptyMessage: String,
    shelfShorts: Boolean,
) {
    val settings = LocalSettings.current
    gridState.OnNearEnd { onMore() }
    // A refresh brings a new first page: start again from its top.
    val firstKey = state.items.firstOrNull()?.key?.toString()
    var seenFirst by rememberSaveable { androidx.compose.runtime.mutableStateOf(firstKey) }
    LaunchedEffect(firstKey) {
        if (firstKey != null && seenFirst != null && firstKey != seenFirst) gridState.scrollToItem(0)
        seenFirst = firstKey
    }
    val visible = remember(state.items, filter) { filter?.apply(state.items, allowShorts = true) ?: state.items }
    val shorts = remember(visible, settings.hideShorts) {
        if (settings.hideShorts) emptyList() else visible.filterIsInstance<VideoItem>().filter { it.isShort }
    }
    val regular = remember(visible) { visible.filter { !(it is VideoItem && it.isShort) } }
    val columns = if (settings.gridColumns > 0) GridCells.Fixed(settings.gridColumns) else GridCells.Adaptive(340.dp)

    com.streamtube.app.ui.components.RefreshBox(state.refreshing, onRefresh, padding.calculateTopPadding(), Modifier.fillMaxSize()) {
        when {
            state.loading && state.items.isEmpty() -> LazyVerticalGrid(columns, contentPadding = padding, userScrollEnabled = false) {
                items(6, span = { GridItemSpan(1) }) { VideoCardSkeleton() }
            }
            state.error != null && state.items.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                ErrorState(state.error, onRetry = onRefresh)
            }
            state.loaded && regular.isEmpty() && shorts.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                StateMessage(Icons.Outlined.Explore, emptyTitle, emptyMessage)
            }
            else -> LazyVerticalGrid(
                columns = columns,
                state = gridState,
                contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = 16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                val head = if (shelfShorts && shorts.isNotEmpty()) regular.take(2) else regular
                videoItems(head, progress)
                if (shorts.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "shorts-shelf") { ShortsShelf(shorts) }
                }
                if (shelfShorts && shorts.isNotEmpty()) videoItems(regular.drop(2), progress)
                if (state.loadingMore) item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.width(28.dp)) }
                }
                if (state.moreError != null) item(span = { GridItemSpan(maxLineSpan) }) { ErrorState(state.moreError, onRetry = onRetryMore) }
            }
        }
    }
}

private fun LazyGridScope.videoItems(items: List<ContentItem>, progress: Map<String, Float>) {
    items(items.size, key = { items[it].key }, contentType = { items[it]::class }) { i ->
        when (val item = items[i]) {
            is VideoItem -> VideoCard(item, Modifier.animateItem(), progress = progress[item.id] ?: 0f)
            else -> ContentItemRow(item, progress)
        }
    }
}

@Composable
fun ShortsShelf(shorts: List<VideoItem>) {
    Column(Modifier.padding(bottom = 16.dp)) {
        ThickDivider()
        ShortsShelfHeader()
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(shorts, key = { it.id }) { ShortCard(it, shorts, Modifier.width(168.dp)) }
        }
        androidx.compose.foundation.layout.Spacer(Modifier.height(16.dp))
        ThickDivider()
    }
}

