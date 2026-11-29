package ru.seasonvar.tv.ui.account

import ru.seasonvar.core.R as SharedR
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import ru.seasonvar.tv.R
import ru.seasonvar.tv.data.SeriesEntry

@Composable
internal fun accountProgressValue(source: SeriesEntry, compact: Boolean = false): String? {
    return accountProgressText(androidx.compose.ui.platform.LocalContext.current, currentCardEntry(source), compact)
}

@Composable
internal fun AccountEntryDetails(source: SeriesEntry, includeProgress: Boolean = true) {
    if (source.accountMark == null && source.accountProgress == null && source.historyVisitedAt == null) return
    val change = cardMarkState(source)
    val entry = change?.apply(source) ?: source
    val mark = entry.accountMark
    val history = if (entry.historyVisitedAt != null) listOfNotNull(
        entry.initialSelection.episodeLabel?.let { stringResource(SharedR.string.episode_number, it) },
        entry.historyVisitedAt?.takeIf { it.isNotBlank() },
    ).joinToString(" · ") else ""
    val progress = if (includeProgress) accountProgressValue(entry) else null
    val text = listOfNotNull(
        progress?.let { stringResource(R.string.account_mark_progress, it) },
        mark?.status?.takeIf { it.isNotBlank() },
        history.takeIf { it.isNotBlank() }?.let { stringResource(R.string.history_visited_at, it) },
    ).joinToString(" · ")
    if (text.isNotBlank() || source.accountMark?.status?.isNotBlank() == true) Text(text.ifBlank { " " },
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
