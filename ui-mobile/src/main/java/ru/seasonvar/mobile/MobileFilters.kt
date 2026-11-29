package ru.seasonvar.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.seasonvar.core.R
import ru.seasonvar.tv.data.CatalogFilters
import ru.seasonvar.tv.data.account.FilterOption
import ru.seasonvar.tv.ui.catalog.CatalogCondition
import ru.seasonvar.tv.ui.catalog.catalogConditions
import ru.seasonvar.tv.ui.catalog.chooseGenre
import ru.seasonvar.tv.ui.filters.ListFilterKind
import ru.seasonvar.tv.ui.filters.ListFiltersController
import ru.seasonvar.tv.ui.filters.ListFiltersState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MobileCatalog(model: MobileBrowseModel, images: Boolean, onMarks: ((ru.seasonvar.tv.data.SeriesEntry) -> Unit)?, signedIn: Boolean) {
    val controller = model.catalog
    val state by controller.state.collectAsStateWithLifecycle()
    var panel by remember { mutableStateOf(false) }
    var condition by remember { mutableStateOf<CatalogCondition?>(null) }
    var genre by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { panel = true }) { Text("Фильтры и сортировка") }
            TextButton(onClick = controller::refresh, enabled = !state.page.loading) { Text("Обновить") }
        }
        key(state.applied) { MobileList(model, MobilePage.Catalog, state.page, Modifier.weight(1f), images, onMarks) }
    }
    if (panel) ModalBottomSheet(onDismissRequest = { condition = null; genre = null; panel = false }) {
        val group = condition
        val options = state.options
        val currentGenre = genre
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (group != null) TextButton(onClick = {
                    if (currentGenre != null) genre = null else condition = null
                }) { Text("‹ Назад") }
                Text(group?.let { stringResource(it.title) } ?: "Фильтры каталога", style = MaterialTheme.typography.titleLarge)
            }
            if (options == null) {
                if (state.page.loading) Loading()
                else Failure(state.page.failure?.message() ?: "Не удалось загрузить фильтры.", controller::refresh)
            } else LazyColumn(Modifier.heightIn(max = 440.dp)) {
                when {
                    group == null -> items(catalogConditions.filter { it.id != "personal" || signedIn }, key = { it.id }) {
                        ListLink(stringResource(it.title)) { condition = it }
                    }
                    group.id == "genres" && currentGenre == null -> {
                        items(options.choices["genres"].orEmpty().filter { it.value != "all" }, key = { it.value }) { option ->
                            val active = when (option.value) {
                                in state.draft.genres("genres") -> "✓"
                                in state.draft.genres("excludedGenres") -> "−"
                                else -> "›"
                            }
                            ListLink(option.label, active) { genre = option.value }
                        }
                    }
                    currentGenre != null -> item {
                        val active = when (currentGenre) {
                            in state.draft.genres("genres") -> "include"
                            in state.draft.genres("excludedGenres") -> "exclude"
                            else -> "all"
                        }
                        listOf("include" to R.string.catalog_genre_include, "exclude" to R.string.catalog_genre_exclude,
                            "all" to R.string.catalog_genre_ignore).forEach { (mode, label) ->
                            ListLink(stringResource(label), if (mode == active) "✓" else "›") {
                                controller.chooseGenre(state.draft, currentGenre, mode)
                                genre = null
                            }
                        }
                    }
                    else -> {
                        if (group.id == "rating") item { Text(stringResource(R.string.catalog_rating_hint)) }
                        items(group.fields, key = { it.first }) { (field, label) ->
                            if (field in CatalogFilters.toggles) SettingToggle(stringResource(label), "", state.draft[field] == "true") {
                                controller.choose(field, it.toString())
                            } else MobileFilterChoice(stringResource(label), state.draft[field], options.choices[field].orEmpty()) {
                                controller.choose(field, it)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.End) {
                TextButton(enabled = options != null && !state.page.loading, onClick = {
                    controller.reset()
                    condition = null
                    genre = null
                }) { Text(stringResource(R.string.catalog_reset_filters)) }
                Button(enabled = options != null && !state.page.loading && state.changed, onClick = {
                    controller.apply()
                    panel = false
                    condition = null
                    genre = null
                }) { Text(stringResource(R.string.filters_apply)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MobileListFilters(controller: ListFiltersController, state: ListFiltersState) {
    if (!state.open) return
    ModalBottomSheet(onDismissRequest = controller::dismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text("Фильтры", style = MaterialTheme.typography.titleLarge)
            if (state.loading || state.applying) Loading()
            state.failure?.let { Failure(it.message(), controller::open) }
            state.applyFailure?.let { Failure(it.message(), controller::apply) }
            LazyColumn(Modifier.heightIn(max = 440.dp)) {
                items(state.fields, key = { it.id }) { field ->
                    val value = state.draft[field.id] ?: field.defaultValue
                    val label = stringResource(field.title)
                    if (field.kind == ListFilterKind.TOGGLE) SettingToggle(label, "", value == "true") {
                        controller.choose(field.id, it.toString())
                    } else MobileFilterChoice(label, value, field.options) { controller.choose(field.id, it) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.End) {
                val enabled = !state.applying && !state.loading && state.failure == null
                TextButton(onClick = controller::reset, enabled = enabled) { Text(stringResource(R.string.catalog_reset_filters)) }
                Button(onClick = controller::apply, enabled = enabled && state.draft != state.values) {
                    Text(stringResource(R.string.filters_apply))
                }
            }
        }
    }
}

@Composable
private fun MobileFilterChoice(label: String, value: String, options: List<FilterOption>, change: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        val selected = options.firstOrNull { it.value == value }?.label ?: "Все"
        ListLink(label, "$selected ▾") { if (options.isNotEmpty()) expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(option.label) }, onClick = { change(option.value); expanded = false })
            }
        }
    }
}
