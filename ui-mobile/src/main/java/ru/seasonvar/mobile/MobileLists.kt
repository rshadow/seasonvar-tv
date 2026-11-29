package ru.seasonvar.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import ru.seasonvar.tv.data.CatalogFilters
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.ui.navigation.MenuGroup
import ru.seasonvar.tv.ui.navigation.Section

@Composable
internal fun MobileHome(model: MobileBrowseModel, groups: List<Pair<MenuGroup, List<Section>>>) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        groups.forEach { (group, sections) ->
            if (group == MenuGroup.SMART) {
                item { ListLink("Продолжить", "Все →") { model.openPage(MobilePage.Continue) } }
                val first = model.rows(MobilePage.Continue).entries.firstOrNull()
                if (first != null) item {
                    Card(onClick = { model.openSeries(first) }, modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand).padding(bottom = 12.dp)) {
                        SeriesRow(first, onClick = null)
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
internal fun MobileList(model: MobileBrowseModel, page: MobilePage, modifier: Modifier = Modifier, prefetchImages: Boolean = true) {
    val state = model.rows(page)
    val list = rememberLazyListState()
    LaunchedEffect(page, state.entries.size, state.hasMore, state.error) {
        if (state.hasMore && state.entries.isNotEmpty() && state.error == null) {
            snapshotFlow { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= state.entries.lastIndex - 5 }
                .distinctUntilChanged().filter { it }.collect { model.more(page) }
        }
    }
    if (prefetchImages) {
        val context = LocalContext.current
        val density = LocalDensity.current
        LaunchedEffect(state.entries) {
            var queued = emptyList<coil.request.Disposable>()
            try {
                snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index }.collect { last ->
                    queued.forEach { it.dispose() }
                    queued = state.entries.drop((last ?: -1) + 1).take(4).mapNotNull { entry ->
                        entry.posterUrl.takeIf(String::isNotBlank)?.let { url ->
                            val request = ImageRequest.Builder(context).data(url)
                                .size(with(density) { 64.dp.roundToPx() }, with(density) { 94.dp.roundToPx() }).build()
                            context.imageLoader.enqueue(request)
                        }
                    }
                }
            } finally { queued.forEach { it.dispose() } }
        }
    }
    LazyColumn(modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(12.dp)) {
        when {
            state.entries.isEmpty() && state.loading -> item { Loading() }
            state.entries.isEmpty() && state.error != null -> item { Failure(state.error) { model.load(page, force = true) } }
            state.entries.isEmpty() && state.loaded -> item {
                Text(if (page == MobilePage.Search) "Ничего не найдено" else "В списке пока нет сериалов", Modifier.padding(16.dp))
            }
            else -> {
                seriesRows(state.entries, model::openSeries)
                if (state.error != null) item {
                    Failure(state.error) { if (state.hasMore) model.more(page) else model.load(page, force = true) }
                }
                if (state.loading) item { Loading() }
            }
        }
    }
}

private fun LazyListScope.seriesRows(entries: List<SeriesEntry>, open: (SeriesEntry) -> Unit) {
    val occurrences = mutableMapOf<String, Int>()
    val keys = entries.map { entry ->
        val count = occurrences.getOrDefault(entry.key, 0)
        occurrences[entry.key] = count + 1
        entry.key + "/" + count
    }
    items(entries.size, key = keys::get) { index ->
        val entry = entries[index]
        SeriesRow(entry) { open(entry) }
        HorizontalDivider(Modifier.padding(start = 92.dp))
    }
}

@Composable
internal fun SeriesRow(entry: SeriesEntry, onClick: (() -> Unit)?) {
    val modifier = if (onClick == null) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick)
    Row(modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Poster(entry.posterUrl, Modifier.width(64.dp).height(94.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val subtitle = entry.subtitle.ifBlank { entry.initialSelection.episodeLabel?.let { "Серия $it" }.orEmpty() }
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (onClick != null) Text("›", color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun Poster(url: String, modifier: Modifier) {
    AsyncImage(model = url.takeIf { it.isNotBlank() }, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MobileCatalog(model: MobileBrowseModel, prefetchImages: Boolean) {
    var panel by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(CatalogFilters()) }
    Column(Modifier.fillMaxSize()) {
        TextButton(onClick = { draft = model.filters; model.loadFilterOptions(); panel = true },
            modifier = Modifier.padding(start = 12.dp)) { Text("Фильтры и сортировка") }
        key(model.catalogRevision) { MobileList(model, MobilePage.Catalog, Modifier.weight(1f), prefetchImages) }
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
internal fun MobileSearch(model: MobileBrowseModel, prefetchImages: Boolean) {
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
            MobileList(model, MobilePage.Search, Modifier.weight(1f), prefetchImages)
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
