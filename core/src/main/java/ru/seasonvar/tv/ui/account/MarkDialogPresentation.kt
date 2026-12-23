package ru.seasonvar.tv.ui.account

import android.content.Context
import ru.seasonvar.core.R
import ru.seasonvar.tv.data.EntrySelection
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.account.AccountListStatus
import ru.seasonvar.tv.ui.details.DetailsUiState

data class MarkDialogPresentation(
    val heading: Int,
    val season: String,
    val episodeAction: String?,
    val explanation: String?,
    val confirmAction: Int,
    val loadingAction: Int,
    val error: Int?,
    val pending: Boolean,
    val canRemove: Boolean,
)

fun MarkRemovalUiState.canClearCache(details: DetailsUiState?): Boolean =
    visible && stage == RemovalStage.ACTIONS && origin == MenuOrigin.SERIES && !busy &&
        entry != null && details != null && details.entry?.id == entry.id && !details.loading && !details.refreshing

fun MarkRemovalUiState.presentation(context: Context): MarkDialogPresentation? {
    val entry = entry ?: return null
    if (!visible) return null
    val episode = episodeMark?.episode
    val pending = loadingStatus || busy
    val explanation = when (stage) {
        RemovalStage.ACTIONS -> null
        RemovalStage.CONFIRM -> context.getString(R.string.mark_remove_explanation)
        RemovalStage.EPISODE_CONFIRM -> {
            val previous = episodeConflict ?: return null
            val label = previous.mark?.let { context.getString(R.string.episode_number, it.episode) }
                ?: AccountListStatus.from(previous)?.let { context.getString(listStatusLabel(it)) } ?: return null
            context.getString(R.string.mark_episode_replace_explanation, label, episode ?: return null)
        }
    }
    return MarkDialogPresentation(
        heading = when (stage) {
            RemovalStage.ACTIONS -> R.string.mark_actions_title
            RemovalStage.CONFIRM -> R.string.mark_remove_question
            RemovalStage.EPISODE_CONFIRM -> R.string.mark_episode_replace_question
        },
        season = listOfNotNull(entry.title, entry.season?.let { context.getString(R.string.season_number, it) }).joinToString(" · "),
        episodeAction = episode?.let { context.getString(R.string.mark_episode_action, it) },
        explanation = explanation,
        confirmAction = if (stage == RemovalStage.EPISODE_CONFIRM) R.string.mark_episode_confirm else R.string.mark_remove_action,
        loadingAction = when {
            stage == RemovalStage.CONFIRM -> R.string.mark_removing
            busy -> R.string.mark_list_saving
            else -> R.string.mark_list_loading
        },
        error = failure?.let { if (stage == RemovalStage.CONFIRM) R.string.mark_remove_error else R.string.mark_list_error },
        pending = pending,
        canRemove = accountActions && !pending && entry.accountListMark != null,
    )
}

fun DetailsUiState.entryForMark(episodeId: String? = this.episodeId, source: SeriesEntry? = entry): SeriesEntry? {
    val season = source ?: return null
    val episode = episodes?.firstOrNull { it.id == episodeId }
    return season.copy(initialSelection = EntrySelection(episodeId = episode?.id, episodeLabel = episode?.label,
        translationId = translationId, translationLabel = translation?.label))
}
