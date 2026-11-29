package ru.seasonvar.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.seasonvar.core.R
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import ru.seasonvar.tv.data.CatalogFilters
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.seriesListWindow
import ru.seasonvar.tv.data.images.PrefetchImage
import ru.seasonvar.tv.data.images.WindowPrefetcher
import ru.seasonvar.tv.data.images.imagePrefetchPlan
import ru.seasonvar.tv.data.images.prefetchPageSize
import ru.seasonvar.tv.ui.navigation.MenuGroup
import ru.seasonvar.tv.ui.navigation.Section

@Composable
internal fun MobileHome(model: MobileBrowseModel, groups: List<Pair<MenuGroup, List<Section>>>, onMarks: ((SeriesEntry) -> Unit)?) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        groups.forEach { (group, sections) ->
            if (group == MenuGroup.SMART) {
                item { ListLink("Продолжить", "Все →") { model.openPage(MobilePage.Continue) } }
                val first = model.rows(MobilePage.Continue).entries.firstOrNull()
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
internal fun MobileList(model: MobileBrowseModel, page: MobilePage, modifier: Modifier = Modifier, prefetchImages: Boolean = true, onMarks: ((SeriesEntry) -> Unit)? = null) {
    val state = model.rows(page)
    val list = rememberLazyListState()
    LaunchedEffect(page, state.entries.size, state.hasMore, state.error) {
        if (state.hasMore && state.entries.isNotEmpty() && state.error == null) {
            snapshotFlow { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= state.entries.lastIndex - 5 }
                .distinctUntilChanged().filter { it }.collect { model.more(page) }
        }
    }
    if (prefetchImages) PrefetchCards(model, state.entries, list)
    LazyColumn(modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(12.dp)) {
        when {
            state.entries.isEmpty() && state.loading -> item { Loading() }
            state.entries.isEmpty() && state.error != null -> item { Failure(state.error) { model.load(page, force = true) } }
            state.entries.isEmpty() && state.loaded -> item {
                Text(if (page == MobilePage.Search) "Ничего не найдено" else "В списке пока нет сериалов", Modifier.padding(16.dp))
            }
            else -> {
                seriesRows(state.entries, model, onMarks)
                if (state.error != null) item {
                    Failure(state.error) { if (state.hasMore) model.more(page) else model.load(page, force = true) }
                }
                if (state.loading) item { Loading() }
            }
        }
    }
}

private sealed interface CardResource {
    val key: String
    data class Description(val entry: SeriesEntry) : CardResource {
        override val key get() = "description:${entry.id}:${entry.url}"
    }
    data class Image(val image: PrefetchImage) : CardResource {
        override val key get() = "image:${image.key}"
    }
}

@Composable
private fun PrefetchCards(model: MobileBrowseModel, entries: List<SeriesEntry>, list: LazyListState) {
    val density = LocalDensity.current
    val posterWidth = with(density) { 64.dp.roundToPx() }
    val posterHeight = with(density) { 94.dp.roundToPx() }
    LaunchedEffect(model, entries, list, posterWidth, posterHeight) {
        val queue = WindowPrefetcher<CardResource>(this, CardResource::key, load = { resource ->
            when (resource) {
                is CardResource.Description -> model.prepareDescription(resource.entry)
                is CardResource.Image -> model.preparePoster(resource.image)
            }
        }, permits = model.listResourcePermits)
        try {
            snapshotFlow {
                val layout = list.layoutInfo
                val visible = layout.visibleItemsInfo.filter { it.index in entries.indices }
                val first = visible.firstOrNull()
                val last = visible.lastOrNull()
                if (first == null || last == null) null else {
                    val pageSize = prefetchPageSize(1, layout.viewportEndOffset - layout.viewportStartOffset, first.size)
                    seriesListWindow(entries.size, first.index, pageSize, first.index..last.index, prefetchEnabled = true)
                }
            }.collect { window ->
                if (window == null) queue.clear()
                else {
                    val first = window.visible.first
                    val images = imagePrefetchPlan(entries, first, window, posterWidth, posterHeight, selectedPosterVisible = false)
                        .filter { it.url.isNotBlank() }
                    val imagesByUrl = images.groupBy(PrefetchImage::url)
                    queue.update(buildList {
                        window.visible.forEach { add(CardResource.Description(entries[it])) }
                        for (index in window.preparationOrder(first)) {
                            val entry = entries[index]
                            if (index !in window.visible) add(CardResource.Description(entry))
                            listOfNotNull(entry.posterUrl, entry.largePosterUrl).forEach { url ->
                                imagesByUrl[url]?.forEach { add(CardResource.Image(it)) }
                            }
                        }
                    })
                }
            }
        } finally { queue.clear() }
    }
}

private fun LazyListScope.seriesRows(entries: List<SeriesEntry>, model: MobileBrowseModel, onMarks: ((SeriesEntry) -> Unit)?) {
    val occurrences = mutableMapOf<String, Int>()
    val keys = entries.map { entry ->
        val count = occurrences.getOrDefault(entry.key, 0)
        occurrences[entry.key] = count + 1
        entry.key + "/" + count
    }
    items(entries.size, key = keys::get) { index ->
        val entry = currentEntry(model, entries[index])
        SeriesRow(entry, onMarks = onMarks?.let { show -> { show(entry) } }) { model.openSeries(entry) }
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
internal fun SeriesRow(entry: SeriesEntry, onMarks: (() -> Unit)? = null, onClick: (() -> Unit)?) {
    val modifier = if (onClick == null) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick)
    Row(modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Poster(entry.posterUrl, Modifier.width(64.dp).height(94.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (entry.isWatching) Text(stringResource(R.string.series_watching_badge),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            val subtitle = entry.subtitle.ifBlank { entry.initialSelection.episodeLabel?.let { "Серия $it" }.orEmpty() }
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (onMarks != null) MarkActionsButton(stringResource(R.string.series_actions_menu), onMarks)
        else if (onClick != null) Text("›", color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun Poster(url: String, modifier: Modifier) {
    AsyncImage(model = url.takeIf { it.isNotBlank() }, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MobileCatalog(model: MobileBrowseModel, prefetchImages: Boolean, onMarks: ((SeriesEntry) -> Unit)?) {
    var panel by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(CatalogFilters()) }
    Column(Modifier.fillMaxSize()) {
        TextButton(onClick = { draft = model.filters; model.loadFilterOptions(); panel = true },
            modifier = Modifier.padding(start = 12.dp)) { Text("Фильтры и сортировка") }
        key(model.catalogRevision) { MobileList(model, MobilePage.Catalog, Modifier.weight(1f), prefetchImages, onMarks) }
    }
    if (panel) ModalBottomSheet(onDismissRequest = { panel = false }) {
        val fields = listOf("country" to "Страна", "genres" to "Жанр", "year" to "Год", "sort" to "Сортировка")
        val options = model.filterOptions
        Text("Фильтры каталога", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleLarge)
        when {
            options != null -> Column(Modifier.padding(horizontal = 20.dp)) {
                for ((field, label) in fields) FilterChoice(label, draft[field], options.choices[field].orEmpty()) {
                    draft = draft.with(field, it)
                }
            }
            model.filtersLoading -> Loading()
            model.filterError != null -> Failure(checkNotNull(model.filterError), model::loadFilterOptions)
        }
        Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { draft = CatalogFilters() }) { Text("Сбросить") }
            Button(onClick = { model.applyFilters(draft); panel = false }, enabled = options != null) { Text("Применить") }
        }
    }
}

@Composable
private fun FilterChoice(label: String, value: String, options: List<ru.seasonvar.tv.data.account.FilterOption>, change: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        val selected = options.firstOrNull { it.value == value }?.label ?: "Все"
        ListLink(label, "$selected ▾") { expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(option.label) }, onClick = { change(option.value); expanded = false })
            }
        }
    }
}

@Composable
internal fun MobileSearch(model: MobileBrowseModel, prefetchImages: Boolean, onMarks: ((SeriesEntry) -> Unit)?) {
    val keyboard = LocalSoftwareKeyboardController.current
    fun submit(query: String = model.query) { keyboard?.hide(); model.search(query) }
    val rows = model.rows(MobilePage.Search)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = model.query, onValueChange = model::editQuery,
                label = { Text("Название сериала") }, singleLine = true,
                modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }))
            Button(onClick = { submit() }, enabled = model.query.isNotBlank()) { Text("Найти") }
        }
        if (!rows.loaded && !rows.loading && rows.error == null) {
            LazyColumn(contentPadding = PaddingValues(16.dp)) {
                if (model.recentQueries.isNotEmpty()) item { Text("Недавние запросы", style = MaterialTheme.typography.titleMedium) }
                items(model.recentQueries, key = { it }) { recent -> ListLink(recent) { submit(recent) } }
            }
        } else key(model.searchRevision) {
            MobileList(model, MobilePage.Search, Modifier.weight(1f), prefetchImages, onMarks)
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
