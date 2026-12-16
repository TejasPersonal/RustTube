package com.streamtube.app.ui.screens.search

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.CallMade
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.streamtube.app.data.innertube.SearchFilters
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.streamtube.app.AppContainer
import com.streamtube.app.data.ContentFilter
import com.streamtube.app.data.SearchFilter
import com.streamtube.app.data.model.ChannelItem
import com.streamtube.app.data.model.ContentItem
import com.streamtube.app.data.model.PlaylistItem
import com.streamtube.app.data.model.VideoItem
import com.streamtube.app.ui.ListState
import com.streamtube.app.ui.LocalActions
import com.streamtube.app.ui.LocalContainer
import com.streamtube.app.ui.Pager
import com.streamtube.app.ui.components.ChannelRow
import com.streamtube.app.ui.components.ChipRow
import com.streamtube.app.ui.components.ErrorState
import com.streamtube.app.ui.components.OnNearEnd
import com.streamtube.app.ui.components.PlaylistRow
import com.streamtube.app.ui.components.StateMessage
import com.streamtube.app.ui.components.VideoCard
import com.streamtube.app.ui.components.VideoCardSkeleton
import com.streamtube.app.ui.theme.StreamTubeTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class SearchViewModel(private val c: AppContainer) : ViewModel() {
    val input = MutableStateFlow("")
    val suggestions: StateFlow<List<String>> = input.debounce(180).mapLatest { q ->
        runCatching { c.youtube.suggestions(q.trim()) }.getOrDefault(emptyList())
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val history = c.library.searches.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _submitted = MutableStateFlow<String?>(null)
    val submitted: StateFlow<String?> = _submitted.asStateFlow()
    private val _filter = MutableStateFlow(SearchFilter.All)
    val filter: StateFlow<SearchFilter> = _filter.asStateFlow()
    private val _filters = MutableStateFlow(SearchFilters())
    /** The "Search filters" sheet: sort, upload date, type, duration and features. */
    val filters: StateFlow<SearchFilters> = _filters.asStateFlow()
    private var pager: Pager<ContentItem>? = null
    private val _results = MutableStateFlow(ListState<ContentItem>())
    val results: StateFlow<ListState<ContentItem>> = _results.asStateFlow()
    private var collectJob: kotlinx.coroutines.Job? = null

    val contentFilter = combine(c.settings.settings, c.library.blocked) { s, b -> ContentFilter(s, b.map { it.url }.toSet(), emptySet()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val progress = c.library.progress.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    fun submit(query: String, filter: SearchFilter = _filter.value) {
        val q = query.trim()
        if (q.isEmpty()) return
        _submitted.value = q
        _filter.value = filter
        viewModelScope.launch { c.library.addSearch(q) }
        val adv = _filters.value
        val p = if (adv.isDefault) {
            Pager(viewModelScope, { c.youtube.search(q, filter) }, { page -> c.youtube.searchMore(q, filter, page) }, { it.key })
        } else {
            // Filters NewPipe doesn't offer go through youtube.com's own search, as the desktop app does.
            val web = com.streamtube.app.data.innertube.YouTubeWeb
            fun page(r: com.streamtube.app.data.innertube.ItemPage) =
                com.streamtube.app.data.model.PagedResult(r.items, r.continuation?.let { org.schabi.newpipe.extractor.Page(it) })
            Pager(viewModelScope, { page(web.search(q, adv)) }, { pg -> page(web.searchMore(pg.url)) }, { it.key })
        }
        pager = p
        collectJob?.cancel()
        collectJob = viewModelScope.launch { p.state.collect { _results.value = it } }
        p.load()
    }

    fun setFilter(f: SearchFilter) {
        // The quick chips and the sheet's "Type" are the same choice.
        val type = when (f) { SearchFilter.Videos -> 1; SearchFilter.Channels -> 2; SearchFilter.Playlists -> 3; else -> 0 }
        if (!_filters.value.isDefault) _filters.value = _filters.value.copy(type = type)
        _submitted.value?.let { submit(it, f) }
    }

    fun setFilters(f: SearchFilters) {
        _filters.value = f
        _filter.value = when (f.type) { 1 -> SearchFilter.Videos; 2 -> SearchFilter.Channels; 3 -> SearchFilter.Playlists; else -> if (_filter.value == SearchFilter.Music) SearchFilter.Music else SearchFilter.All }
        _submitted.value?.let { submit(it, _filter.value) }
    }
    fun loadMore() = pager?.loadMore()
    fun retryMore() = pager?.retryMore()
    fun retry() = pager?.load(refresh = true)
    fun deleteHistory(q: String) = viewModelScope.launch { c.library.deleteSearch(q) }
}

@Composable
fun SearchScreen(initial: String?) {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val vm: SearchViewModel = viewModel { SearchViewModel(c) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var field by remember { mutableStateOf(TextFieldValue(initial.orEmpty(), TextRange(initial.orEmpty().length))) }
    var editing by remember { mutableStateOf(initial.isNullOrBlank()) }
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    val submitted by vm.submitted.collectAsState()

    LaunchedEffect(Unit) {
        if (!initial.isNullOrBlank() && submitted == null) vm.submit(initial)
        if (editing) focus.requestFocus()
    }

    fun go(q: String) {
        if (q.isBlank()) return
        if (actions.handleLink(q.trim())) return
        // Losing focus may commit the keyboard's composing text, so clear focus
        // before applying the submitted query and switching to results.
        focusManager.clearFocus()
        field = TextFieldValue(q, TextRange(q.length))
        editing = false
        vm.submit(q)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { actions.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Row(
                Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(20.dp)).background(StreamTubeTheme.extra.chip).padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = field,
                    onValueChange = { field = it; vm.input.value = it.text; editing = true },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { go(field.text) }),
                    modifier = Modifier.weight(1f).focusRequester(focus).onFocusChanged { if (it.isFocused) editing = true },
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (field.text.isEmpty()) Text("Search or paste a YouTube link", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                            inner()
                        }
                    },
                )
                if (field.text.isNotEmpty()) IconButton(onClick = { field = TextFieldValue(""); vm.input.value = ""; editing = true; focus.requestFocus() }) {
                    Icon(Icons.Filled.Close, "Clear", Modifier.size(20.dp))
                }
            }
        }
        AnimatedContent(editing || submitted == null, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "search") { showSuggestions ->
            if (showSuggestions) {
                Suggestions(vm, field.text, onPick = { go(it) }, onFill = { field = TextFieldValue("$it ", TextRange(it.length + 1)); vm.input.value = it }, onDelete = { confirmDelete = it })
            } else {
                Results(vm)
            }
        }
    }

    confirmDelete?.let { q ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(q) },
            text = { Text("Remove from search history?") },
            confirmButton = { TextButton(onClick = { vm.deleteHistory(q); confirmDelete = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Suggestions(vm: SearchViewModel, text: String, onPick: (String) -> Unit, onFill: (String) -> Unit, onDelete: (String) -> Unit) {
    val suggestions by vm.suggestions.collectAsState()
    val history by vm.history.collectAsState()
    val matchingHistory = history.map { it.query }.filter { text.isBlank() || it.contains(text.trim(), ignoreCase = true) }.take(if (text.isBlank()) 20 else 4)
    val rest = suggestions.filter { s -> matchingHistory.none { it.equals(s, true) } }
    LazyColumn(Modifier.fillMaxSize()) {
        items(matchingHistory, key = { "h$it" }) { q -> SuggestionRow(Icons.Outlined.History, q, text, { onPick(q) }, { onFill(q) }, { onDelete(q) }) }
        if (text.isNotBlank()) items(rest, key = { "s$it" }) { q -> SuggestionRow(Icons.Outlined.Search, q, text, { onPick(q) }, { onFill(q) }, null) }
    }
}

@Composable
private fun SuggestionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, q: String, typed: String, onClick: () -> Unit, onFill: () -> Unit, onLongClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(20.dp))
        val label = buildAnnotatedString {
            val t = typed.trim()
            if (t.isNotEmpty() && q.startsWith(t, ignoreCase = true)) {
                append(q.substring(0, t.length))
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(q.substring(t.length)) }
            } else append(q)
        }
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 2)
        IconButton(onClick = onFill) { Icon(Icons.AutoMirrored.Outlined.CallMade, "Use", Modifier.size(20.dp).then(Modifier), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun Results(vm: SearchViewModel) {
    val state by vm.results.collectAsState()
    val filter by vm.filter.collectAsState()
    val filters by vm.filters.collectAsState()
    var sheet by remember { mutableStateOf(false) }
    val cf by vm.contentFilter.collectAsState()
    val progress by vm.progress.collectAsState()
    val listState = rememberLazyListState()
    listState.OnNearEnd { vm.loadMore() }
    val items = remember(state.items, cf) { cf?.apply(state.items, allowShorts = true) ?: state.items }
    if (sheet) FiltersSheet(filters, onDismiss = { sheet = false }) { vm.setFilters(it); sheet = false }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterButton(filters.activeCount) { sheet = true }
            ChipRow(SearchFilter.entries.map { it.label }, filter.ordinal, { vm.setFilter(SearchFilter.entries[it]) }, contentPadding = PaddingValues(start = 4.dp, end = 12.dp))
        }
        when {
            state.loading && state.items.isEmpty() -> Column { repeat(4) { VideoCardSkeleton() } }
            state.error != null && state.items.isEmpty() -> ErrorState(state.error!!, onRetry = { vm.retry() })
            state.loaded && items.isEmpty() -> StateMessage(Icons.Outlined.SearchOff, "No results", "Try different keywords or remove filters.")
            else -> LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
                items(items, key = { it.key }) { item ->
                    when (item) {
                        is VideoItem -> VideoCard(item, Modifier.animateItem(), progress = progress[item.id] ?: 0f, queue = null)
                        is ChannelItem -> ChannelRow(item)
                        is PlaylistItem -> PlaylistRow(item)
                    }
                }
                if (state.loadingMore) item { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) } }
                if (state.moreError != null) item { ErrorState(state.moreError!!, onRetry = { vm.retryMore() }) }
            }
        }
    }
}

@Composable
private fun FilterButton(active: Int, onClick: () -> Unit) {
    Box(
        Modifier.padding(start = 12.dp, end = 4.dp).height(32.dp).clip(RoundedCornerShape(8.dp))
            .background(if (active > 0) MaterialTheme.colorScheme.onSurface else StreamTubeTheme.extra.chip)
            .clickable(onClick = onClick).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val tint = if (active > 0) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface
            Icon(Icons.Outlined.Tune, "Search filters", Modifier.size(18.dp), tint = tint)
            if (active > 0) { Spacer(Modifier.width(4.dp)); Text("$active", style = MaterialTheme.typography.labelLarge, color = tint) }
        }
    }
}
