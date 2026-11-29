package ru.seasonvar.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import ru.seasonvar.core.R
import androidx.compose.ui.unit.dp
import ru.seasonvar.tv.data.comments.CommentPart
import ru.seasonvar.tv.data.comments.SeasonComment
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MobileSeries(state: MobileSeriesState, model: MobileBrowseModel, play: (String?) -> Unit, showActors: Boolean, showComments: Boolean, onEpisodeMarks: ((String) -> Unit)? = null) {
    var choice by rememberSaveable { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val detail = state.details
    val selectedTranslation = state.translation
    val episodes = selectedTranslation?.episodes.orEmpty()
    val canPlay = detail != null && detail.playbackUnavailableReason == null

    LazyColumn(Modifier.fillMaxSize(), state = rememberLazyListState(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Poster(state.entry.largePosterUrl ?: state.entry.posterUrl, Modifier.width(108.dp).height(156.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    detail?.facts?.filter { it.second.isNotBlank() }?.take(4)?.forEach { (name, value) ->
                        Text("$name · $value", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        when {
            state.loading -> item { Loading() }
            state.error != null -> item { Failure(state.error) { model.openSeries(state.entry) } }
            detail != null -> {
                if (canPlay) state.playButtonLabel()?.let { action ->
                    item { Button(onClick = { play(null) }, modifier = Modifier.fillMaxWidth()) { Text(action) } }
                }
                item {
                    val number = detail.seasons.firstOrNull { it.id == detail.entry.id }?.number ?: state.entry.season
                    val season = number?.let { "Сезон $it" } ?: "Сезон"
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { choice = "season" }, enabled = detail.seasons.size > 1,
                            modifier = Modifier.weight(1f)) { Text(season, maxLines = 2) }
                        OutlinedButton(onClick = { choice = "voice" }, enabled = detail.translations.isNotEmpty(),
                            modifier = Modifier.weight(1f)) { Text(selectedTranslation?.label ?: "Озвучка", maxLines = 2) }
                    }
                }
                state.selectionHint?.let { item { Text(it) } }
                if (canPlay) {
                    val initial = if (expanded) episodes else {
                        val active = episodes.indexOfFirst { it.id == state.episodeId }
                        val start = (active - 2).coerceIn(0, (episodes.size - 5).coerceAtLeast(0))
                        episodes.drop(start).take(5)
                    }
                    items(initial, key = { "episode-" + it.id }) { episode ->
                        val position = state.resumeFor(episode.id)?.positionMillis?.takeIf { it > 0 }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                ListLink(stringResource(R.string.episode_number, episode.label), position?.let(::time) ?: "▶") { play(episode.id) }
                            }
                            if (onEpisodeMarks != null) MarkActionsButton(stringResource(R.string.mark_episode_menu, episode.label)) {
                                onEpisodeMarks(episode.id)
                            }
                        }
                    }
                    if (episodes.size > 5 && !expanded) item {
                        ListLink("Все серии (" + episodes.size + ")") { expanded = true }
                    }
                    if (episodes.isEmpty()) item { Text("У выбранной озвучки нет доступных серий.") }
                } else item { Text("Видео этого сезона недоступно.") }

                if (detail.paragraphs.isNotEmpty()) {
                    item { Text("Описание сезона", style = MaterialTheme.typography.titleLarge) }
                    items(detail.paragraphs) { Text(it) }
                }
                if (showActors && detail.actors.isNotEmpty()) {
                    item { Text("Актёры", style = MaterialTheme.typography.titleLarge) }
                    item {
                        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(detail.actors) { actor ->
                                Column(Modifier.width(96.dp)) {
                                    Poster(actor.photoUrl, Modifier.fillMaxWidth().height(120.dp))
                                    Text(actor.name)
                                }
                            }
                        }
                    }
                }
                if (showComments) {
                    if (state.comments.isNotEmpty()) {
                        item { Text("Комментарии", style = MaterialTheme.typography.titleLarge) }
                        items(state.comments, key = { "comment-" + it.id }) { MobileComment(it) }
                    }
                    if (state.commentsError != null) item { Failure(state.commentsError, model::loadComments) }
                    else if (state.commentPage != null) item(key = "comments-" + state.commentPage) {
                        LaunchedEffect(state.commentPage) { model.loadComments() }
                        Loading()
                    }
                }
            }
        }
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
