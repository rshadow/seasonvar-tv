package ru.seasonvar.mobile

import androidx.compose.foundation.clickable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import ru.seasonvar.tv.ui.account.accountProgressText
import androidx.compose.ui.res.stringResource
import ru.seasonvar.core.R
import androidx.compose.ui.unit.dp
import ru.seasonvar.tv.data.comments.CommentPart
import ru.seasonvar.tv.data.comments.SeasonComment
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MobileSeries(state: ru.seasonvar.tv.ui.details.DetailsUiState, model: MobileBrowseModel, play: (String?) -> Unit, showActors: Boolean, showComments: Boolean, onEpisodeMarks: ((String) -> Unit)? = null) {
    var choice by rememberSaveable { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val entry = state.entry ?: return
    val detail = state.details
    val failure = state.failure
    val progress = accountProgressText(LocalContext.current, entry, compact = true)
    val commentFeed = remember(entry.id, state.contentRevision) { ru.seasonvar.tv.ui.details.SeasonCommentFeed() }
    val comments by commentFeed.entriesFlow.collectAsStateWithLifecycle()
    val commentsFailed by commentFeed.failedFlow.collectAsStateWithLifecycle()
    val nextPage by commentFeed.nextFlow.collectAsStateWithLifecycle()
    val commentLoader = model.details.loadComments
    val scope = rememberCoroutineScope()
    val selectedTranslation = state.translation
    val episodes = selectedTranslation?.episodes.orEmpty()
    val canPlay = detail != null && detail.playbackUnavailableReason == null
    // Keep the five visible rows anchored when a refresh appends episodes after the selection.
    val active = remember(episodes, state.episodeId) { episodes.indexOfFirst { it.id == state.episodeId } }
    val lastStart = (episodes.size - 5).coerceAtLeast(0)
    val windowStart = remember(state.translationId, state.episodeId, active) {
        (active - 2).coerceIn(0, lastStart)
    }

    val list = rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize().neonListBackdrop(entry.id, list), state = list, contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "header") {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Poster(entry.largePosterUrl ?: entry.posterUrl, Modifier.width(108.dp).height(156.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    detail?.facts?.filter { it.second.isNotBlank() }?.take(4)?.forEach { (name, value) ->
                        Text("$name · $value", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        when {
            state.loading -> item { Loading() }
            failure != null -> item { Failure(failure.message(), model.details::retry) }
            detail != null -> {
                if (canPlay) state.playButtonLabel()?.let { action ->
                    item(key = "play") { Button(onClick = { play(null) }, modifier = Modifier.fillMaxWidth()) { Text(action) } }
                }
                item(key = "selection") {
                    val number = detail.seasons.firstOrNull { it.id == detail.entry.id }?.number ?: entry.season
                    val season = number?.let { "Сезон $it" } ?: "Сезон"
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { choice = "season" }, enabled = detail.seasons.size > 1,
                            modifier = Modifier.weight(1f)) { Text(season, maxLines = 2) }
                        OutlinedButton(onClick = { choice = "voice" }, enabled = detail.translations.isNotEmpty(),
                            modifier = Modifier.weight(1f)) { Text(selectedTranslation?.label ?: "Озвучка", maxLines = 2) }
                    }
                }
                if (state.selectionFailure != null) item(key = "selection-error") { Text("Озвучка или серия из списка недоступна. Выберите другую.") }
                progress?.let { item(key = "progress") { Text(it) } }
                item(key = "reviews") { TextButton(onClick = model::openReviews) { Text(stringResource(R.string.reviews_read)) } }
                if (canPlay) {
                    val initial = if (expanded) episodes else episodes.drop(windowStart.coerceAtMost(lastStart)).take(5)
                    items(initial, key = { "episode-" + it.id }) { episode ->
                        val position = state.seasonResume?.takeIf { it.translationId == state.translationId && it.episodeId == episode.id }?.positionMillis?.takeIf { it > 0 }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                ListLink(stringResource(R.string.episode_number, episode.label), position?.let(::time) ?: "▶") { play(episode.id) }
                            }
                            if (onEpisodeMarks != null) MoreActionsButton(stringResource(R.string.mark_episode_menu, episode.label)) {
                                onEpisodeMarks(episode.id)
                            }
                        }
                    }
                    if (episodes.size > 5 && !expanded) item(key = "all-episodes") {
                        ListLink("Все серии (" + episodes.size + ")") { expanded = true }
                    }
                    if (episodes.isEmpty()) item(key = "empty-episodes") { Text("У выбранной озвучки нет доступных серий.") }
                } else item(key = "no-video") { Text("Видео этого сезона недоступно.") }

                if (detail.paragraphs.isNotEmpty()) {
                    item(key = "description") { Text("Описание сезона", style = MaterialTheme.typography.titleLarge) }
                    itemsIndexed(detail.paragraphs, key = { index, _ -> "paragraph-$index" }) { _, text -> Text(text) }
                }
                if (showActors && detail.actors.isNotEmpty()) {
                    item(key = "actors-title") { Text("Актёры", style = MaterialTheme.typography.titleLarge) }
                    item(key = "actors") {
                        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(detail.actors, key = { it.name }) { actor ->
                                val url = actor.url
                                val action = if (url == null) Modifier else Modifier.clickable { model.openActor(actor.name, url) }
                                Column(Modifier.width(96.dp).then(action)) {
                                    Poster(actor.photoUrl, Modifier.fillMaxWidth().height(120.dp))
                                    Text(actor.name)
                                }
                            }
                        }
                    }
                }
                if (showComments && commentLoader != null) {
                    if (comments.isNotEmpty()) {
                        item(key = "comments-title") { Text("Комментарии", style = MaterialTheme.typography.titleLarge) }
                        items(comments, key = { "comment-" + it.id }) { MobileComment(it) }
                    }
                    if (commentsFailed) item(key = "comments-error") { Failure("Не удалось загрузить комментарии.") {
                        commentFeed.retry()
                        nextPage?.let { scope.launch { commentFeed.append(it, entry, commentLoader) } }
                    } }
                    else if (nextPage != null) item(key = "comments-$nextPage") {
                        LaunchedEffect(commentFeed, nextPage) { nextPage?.let { commentFeed.append(it, entry, commentLoader) } }
                        Loading()
                    }
                }
            }
        }
    }
    if (state.openSeasonPicker) LaunchedEffect(entry.id) {
        choice = "season"
        model.details.consumeSeasonPicker()
    }
    if (choice != null && detail != null) ModalBottomSheet(onDismissRequest = { choice = null }) {
        val pickingSeason = choice == "season"
        Text(if (pickingSeason) "Выберите сезон" else "Выберите озвучку",
            Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp), contentPadding = PaddingValues(12.dp)) {
            if (pickingSeason) items(detail.seasons, key = { it.id }) { option ->
                ListLink(option.number?.let { "Сезон $it" } ?: option.label, if (option.id == detail.entry.id) "✓" else "›") {
                    choice = null
                    expanded = false
                    model.season(option)
                }
            } else items(detail.translations, key = { it.id }) { voice ->
                ListLink(voice.label, if (voice.id == state.translationId) "✓" else "›") {
                    choice = null
                    expanded = false
                    model.translation(voice.id)
                }
            }
        }
    }
}

@Composable
private fun MobileComment(comment: SeasonComment) {
    Column(Modifier.padding(start = if (comment.reply) 20.dp else 0.dp).padding(vertical = 6.dp)) {
        val label = listOfNotNull(comment.author, comment.date).joinToString(" · ")
        if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        CommentParts(comment.parts)
    }
    HorizontalDivider()
}

@Composable
private fun CommentParts(parts: List<CommentPart>) {
    for (part in parts) when (part) {
        is CommentPart.Text -> Text(part.value)
        is CommentPart.Spoiler -> {
            var shown by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { shown = !shown }) { Text(if (shown) "Скрыть спойлер" else "Показать спойлер") }
            if (shown) CommentParts(part.parts)
        }
    }
}

internal fun time(position: Long): String {
    val seconds = position / 1000
    return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
