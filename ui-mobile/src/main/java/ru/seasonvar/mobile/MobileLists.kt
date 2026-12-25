package ru.seasonvar.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.seasonvar.core.R
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import ru.seasonvar.tv.ui.catalog.CatalogUiState
import ru.seasonvar.tv.ui.catalog.CatalogRows
import ru.seasonvar.tv.ui.catalog.window
import ru.seasonvar.tv.data.images.CardResourcePrefetcher
import ru.seasonvar.tv.data.images.SeriesImageRequests
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.images.prefetchPageSize
import ru.seasonvar.tv.ui.navigation.MenuGroup
import ru.seasonvar.tv.ui.navigation.Section

@Composable
internal fun MobileHome(model: MobileBrowseModel, groups: List<Pair<MenuGroup, List<Section>>>, signedIn: Boolean,
    onMarks: ((SeriesEntry) -> Unit)?) {
    val continuing by model.rows(MobilePage.Continue).collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        groups.forEach { (group, sections) ->
            if (group == MenuGroup.SMART) {
                item { ListLink("Продолжить", "Все →") { model.openPage(MobilePage.Continue) } }
                val first = continuing.entries.firstOrNull()?.takeIf { signedIn }
                if (first != null) item {
                    Card(onClick = { model.openSeries(first) }, modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand).padding(bottom = 12.dp)) {
                        SeriesRow(currentEntry(model, first), onMarks = onMarks?.let { open -> { open(first) } }, onClick = null)
                    }
                }
            } else {
                item { Text("Подборки", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 10.dp)) }
                items(sections, key = { it.storageId }) { section ->
                    val page = checkNotNull(section.mobilePage())
                    ListLink(page.title) { model.openPage(page) }
                }
            }
        }
    }
}

@Composable
internal fun ListLink(title: String, trailing: String = "›", open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).pointerHoverIcon(PointerIcon.Hand).clickable(onClick = open)
        .heightIn(min = 54.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Text(trailing, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun MobileList(model: MobileBrowseModel, page: MobilePage, state: CatalogUiState,
    modifier: Modifier = Modifier, prefetchImages: Boolean = true, onMarks: ((SeriesEntry) -> Unit)? = null,
    list: LazyListState = rememberLazyListState(), readOnly: Boolean = false, onOpen: (SeriesEntry) -> Unit = model::openSeries) {
    val window = state.window
    val parsed = window?.state?.collectAsStateWithLifecycle()?.value
    val rows = CatalogRows(state, parsed)
    var entries by remember(page) { mutableStateOf(rows.entries, referentialEqualityPolicy()) }
    LaunchedEffect(page, rows.updateKey) { entries = rows.reconcile(entries) }
    if (!readOnly) LaunchedEffect(page, window, rows.entries.size, rows.parsing, state.hasMore, rows.error) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }.collect { index ->
            rows.approachedEnd(index) { model.more(page) }
        }
    }
    if (!readOnly && prefetchImages) PrefetchCards(model, entries, list)
    LazyColumn(modifier.fillMaxSize().neonListBackdrop(page, list), state = list, contentPadding = PaddingValues(12.dp)) {
        val failure = rows.error
        when {
            entries.isEmpty() && state.loading -> item { Loading() }
            readOnly && !state.loaded -> item { Text("Нет сохранённых данных для этого списка.", Modifier.padding(16.dp)) }
            entries.isEmpty() && failure != null -> item { Failure(failure.message()) { model.reload(page) } }
            entries.isEmpty() && state.loaded -> item {
                Text(if (page == MobilePage.Search) "Ничего не найдено" else "В списке пока нет сериалов", Modifier.padding(16.dp))
            }
            else -> {
                seriesRows(entries, model, onMarks, onOpen.takeUnless { readOnly }, showSeason = page == MobilePage.Search)
                if (failure != null) item { Failure(failure.message()) { model.reload(page) } }
                if (state.loading || rows.loadingMore) item { Loading() }
            }
        }
    }
}

@Composable
internal fun MobileFeed(model: MobileBrowseModel, page: MobilePage, images: Boolean, onMarks: ((SeriesEntry) -> Unit)?,
    cachedOwner: String?) {
    val live by model.rows(page).collectAsStateWithLifecycle()
    // The parent keys the composition by owner. Keep its rows until the same account has loaded.
    var preview by remember(page) { mutableStateOf<CatalogUiState?>(null) }
    val readOnly = cachedOwner != null
    LaunchedEffect(page, cachedOwner, live.loaded) {
        if (cachedOwner != null) {
            val entries = model.cachedPage(cachedOwner, page)
            preview = CatalogUiState(entries = entries.orEmpty(), loading = false, loaded = entries != null, cached = true)
        } else if (live.loaded) preview = null
    }
    val state = when {
        readOnly -> preview ?: CatalogUiState()
        !live.loaded && preview?.loaded == true -> live.copy(entries = checkNotNull(preview).entries, loaded = true, cached = true)
        else -> live
    }
    val filters = model.filters(page)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
            if (readOnly) {
                Text(stringResource(R.string.account_recovering), Modifier.fillMaxWidth().padding(12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (filters != null) {
                val filterState by filters.state.collectAsStateWithLifecycle()
                TextButton(onClick = filters::open) {
                    Text(if (filterState.activeCount == 0) "Фильтры" else "Фильтры (${filterState.activeCount})")
                }
                MobileListFilters(filters, filterState)
            }
            if (!readOnly && page == MobilePage.Personal(ru.seasonvar.tv.data.account.PersonalFeed.HISTORY)) {
                val clearing by model.historyClear.state.collectAsStateWithLifecycle()
                TextButton(onClick = model.historyClear::ask, enabled = state.entries.isNotEmpty() && !state.loading && !clearing.busy) {
                    Text(stringResource(R.string.history_clear_action))
                }
            }
        }
        MobileList(model, page, state, Modifier.weight(1f), images, onMarks, readOnly = readOnly)
    }
}

@Composable
private fun PrefetchCards(model: MobileBrowseModel, entries: List<SeriesEntry>, list: LazyListState) {
    val density = LocalDensity.current
    val posterWidth = with(density) { 64.dp.roundToPx() }
    val posterHeight = with(density) { 94.dp.roundToPx() }
    val currentEntries by rememberUpdatedState(entries)
    LaunchedEffect(model, list, posterWidth, posterHeight) {
        val prefetch = CardResourcePrefetcher(this, model::prepareDescription, model::preparePoster, model.listResourcePermits)
        try {
            snapshotFlow {
                val layout = list.layoutInfo
                val current = currentEntries
                val visible = layout.visibleItemsInfo.filter { it.index in current.indices }
                val first = visible.firstOrNull()
                val last = visible.lastOrNull()
                val range = if (first != null && last != null) first.index..last.index else IntRange.EMPTY
                val pageSize = prefetchPageSize(1, layout.viewportEndOffset - layout.viewportStartOffset, first?.size ?: 0)
                Triple(current, range, pageSize)
            }.collect { (current, visible, pageSize) ->
                prefetch.update(current, visible, pageSize, posterWidth, posterHeight)
            }
        } finally { prefetch.clear() }
    }
}

private fun LazyListScope.seriesRows(entries: List<SeriesEntry>, model: MobileBrowseModel,
    onMarks: ((SeriesEntry) -> Unit)?, onOpen: ((SeriesEntry) -> Unit)?, showSeason: Boolean) {
    val occurrences = mutableMapOf<String, Int>()
    val keys = entries.map { entry ->
        val count = occurrences.getOrDefault(entry.key, 0)
        occurrences[entry.key] = count + 1
        entry.key + "/" + count
    }
    items(entries.size, key = keys::get) { index ->
        if (onOpen == null) {
            SeriesRow(entries[index], cacheOnly = true, showSeason = showSeason, onClick = null)
        } else {
            val entry = currentEntry(model, entries[index])
            SeriesRow(entry, onMarks = onMarks?.let { show -> { show(entry) } }, showSeason = showSeason) { onOpen(entry) }
        }
        HorizontalDivider(Modifier.padding(start = 92.dp))
    }
}

@Composable
private fun currentEntry(model: MobileBrowseModel, entry: SeriesEntry): SeriesEntry {
    val changes = remember(model, entry.id) { model.cardMarks(entry.id) }
    val mark by changes.collectAsStateWithLifecycle(initialValue = model.cardMark(entry.id))
    return mark?.apply(entry) ?: entry
}

@Composable
internal fun SeriesRow(entry: SeriesEntry, onMarks: (() -> Unit)? = null, cacheOnly: Boolean = false,
    showSeason: Boolean = false, onClick: (() -> Unit)?) {
    val modifier = when {
        cacheOnly -> {
            var focused by remember { mutableStateOf(false) }
            Modifier.onFocusChanged { focused = it.isFocused }.focusable()
                .then(if (focused) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier)
        }
        onClick != null -> Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick)
        else -> Modifier
    }
    Row(modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Poster(entry.posterUrl, Modifier.width(64.dp).height(94.dp), cacheOnly)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (showSeason) entry.season?.let { season ->
                Text(stringResource(R.string.season_number, season), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (entry.isWatching) Text(stringResource(R.string.series_watching_badge),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            val subtitle = entry.subtitle.ifBlank { entry.initialSelection.episodeLabel?.let { "Серия $it" }.orEmpty() }
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (onMarks != null) MoreActionsButton(stringResource(R.string.series_actions_menu), onClick = onMarks)
        else if (onClick != null) Text("›", color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun Poster(url: String, modifier: Modifier, cacheOnly: Boolean = false) {
    val revisions by SeriesImageRequests.revisions.collectAsStateWithLifecycle()
    key(url, revisions[url]) {
        var previous by remember { mutableStateOf<Painter?>(null) }
        val data = url.takeIf { it.isNotBlank() }
        val model = if (cacheOnly) {
            val context = LocalContext.current
            remember(context, data) { ImageRequest.Builder(context).data(data).networkCachePolicy(CachePolicy.DISABLED).build() }
        } else data
        AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Crop,
            placeholder = previous, error = previous, onSuccess = { previous = it.painter },
            modifier = modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

internal class SearchResultsScroll {
    private data class Position(val query: String, val index: Int, val offset: Int, val viewport: IntSize)
    private var pending: Position? = null

    fun save(query: String, list: LazyListState) {
        pending = Position(query, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, list.layoutInfo.viewportSize)
    }

    suspend fun restore(query: String, list: LazyListState) {
        val position = pending ?: return
        if (position.query != query) {
            pending = null
            return
        }
        // The first layout can precede the bottom navigation. Allow a different viewport after rotation.
        withTimeoutOrNull(300) {
            snapshotFlow { list.layoutInfo.viewportSize }.first { it == position.viewport }
        }
        if (pending === position) {
            pending = null
            list.scrollToItem(position.index, position.offset)
        }
    }
}

@Composable
internal fun MobileSearch(model: MobileBrowseModel, prefetchImages: Boolean, onMarks: ((SeriesEntry) -> Unit)?) {
    val scroll = model.searchScroll
    val keyboard = LocalSoftwareKeyboardController.current
    val inputFocus = remember { FocusRequester() }
    val search = model.search
    val state by search.state.collectAsStateWithLifecycle()
    fun submit() { keyboard?.hide(); search.submit() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = state.query, onValueChange = search::queryChanged,
                label = { Text("Название сериала") }, singleLine = true,
                modifier = Modifier.weight(1f).focusRequester(inputFocus),
                trailingIcon = {
                    IconButton(enabled = state.query.isNotEmpty(), onClick = {
                        search.queryChanged("")
                        inputFocus.requestFocus()
                        keyboard?.show()
                    }) {
                        Icon(painterResource(R.drawable.ic_search_clear), stringResource(R.string.search_clear_query))
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }))
            Button(onClick = ::submit, enabled = state.query.isNotBlank()) { Text("Найти") }
        }
        if (state.showHistory) {
            LazyColumn(contentPadding = PaddingValues(16.dp)) {
                if (state.recentQueries.isNotEmpty()) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Недавние запросы", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = search::clearHistory, enabled = !state.historyClearing) { Text("Очистить") }
                        }
                    }
                    items(state.recentQueries, key = { it }) { recent -> ListLink(recent) { search.recall(recent) } }
                }
                if (state.historyLoading) item { Loading() }
                if (state.historyFailed) item { Text("Не удалось загрузить историю поиска.") }
            }
        } else key(state.query) {
            val list = rememberLazyListState()
            LaunchedEffect(list) { scroll.restore(state.query, list) }
            MobileList(model, MobilePage.Search, state.results, Modifier.weight(1f), prefetchImages, onMarks, list = list,
                onOpen = { entry -> scroll.save(state.query, list); model.openSeries(entry) })
        }
    }
}

@Composable
internal fun Loading() {
    Box(Modifier.fillMaxWidth().heightIn(min = 64.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp))
    }
}

@Composable
internal fun Failure(message: String, retry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(message)
        OutlinedButton(onClick = retry) { Text("Повторить") }
    }
}

@Composable
internal fun MobilePersonal(pages: List<MobilePage>, access: MobileAccountAccess, busy: Boolean,
    check: () -> Unit, open: (MobilePage) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        when {
            access.recovering -> item { RecoveryNotice(busy, check) }
            access.checking -> item { Loading() }
            pages.isEmpty() -> item {
                Text(if (access.signedIn) "Нет доступных личных списков" else "Личные списки появятся после входа в настройках аккаунта.")
            }
        }
        if (access.canBrowse) {
            items(pages, key = { it.title }) { page ->
                ListLink(page.title) { open(page) }
            }
        }
    }
}
