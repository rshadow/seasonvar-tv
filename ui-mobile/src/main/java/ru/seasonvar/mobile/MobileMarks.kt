package ru.seasonvar.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.seasonvar.core.R
import ru.seasonvar.tv.data.account.AccountListStatus
import ru.seasonvar.tv.ui.account.MarkRemovalUiState
import ru.seasonvar.tv.ui.account.MarkRemovalViewModel
import ru.seasonvar.tv.ui.account.MenuOrigin
import ru.seasonvar.tv.ui.account.RemovalStage
import ru.seasonvar.tv.ui.account.canClearCache
import ru.seasonvar.tv.ui.account.listStatusLabel
import ru.seasonvar.tv.ui.account.presentation
import ru.seasonvar.tv.ui.details.SeriesDetailsViewModel

@Composable
internal fun MoreActionsButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier.semantics { contentDescription = label }) {
        Text("⋮", fontSize = 24.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MobileMarksDialog(state: MarkRemovalUiState, model: MarkRemovalViewModel,
    detailsModel: SeriesDetailsViewModel) {
    val dialog = state.presentation(androidx.compose.ui.platform.LocalContext.current) ?: return
    val failure = dialog.error?.let { stringResource(it) }
    if (state.stage == RemovalStage.ACTIONS) {
        val series = detailsModel.takeIf { state.origin == MenuOrigin.SERIES }
        val details = series?.state?.collectAsStateWithLifecycle()?.value
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = series != null)
        ModalBottomSheet(onDismissRequest = { if (!state.busy) model.dismiss() }, sheetState = sheet) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                Text(stringResource(dialog.heading), style = MaterialTheme.typography.titleLarge)
                Text(dialog.season)
                if (state.accountActions) {
                    if (dialog.pending) {
                        Text(stringResource(dialog.loadingAction),
                            Modifier.padding(vertical = 8.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    failure?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp)) }
                    val enabled = !dialog.pending
                    AccountListStatus.entries.forEach { status ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = state.status == status, enabled = enabled, role = Role.RadioButton,
                                onClick = { model.selectStatus(status) }), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            RadioButton(selected = state.status == status, onClick = null, enabled = enabled)
                            Text(stringResource(listStatusLabel(status)))
                        }
                    }
                    dialog.episodeAction?.let { episodeAction ->
                        TextButton(onClick = model::markEpisode, enabled = enabled) { Text(episodeAction) }
                    }
                    TextButton(onClick = model::ask, enabled = dialog.canRemove) {
                        Text(stringResource(R.string.mark_remove_from_list), color = if (dialog.canRemove)
                            MaterialTheme.colorScheme.error else LocalContentColor.current)
                    }
                    TextButton(onClick = model::refreshStatus, enabled = !dialog.pending) {
                        Text(stringResource(R.string.mark_list_refresh))
                    }
                }
                if (series != null) {
                    if (state.accountActions) HorizontalDivider()
                    TextButton(onClick = {
                        model.dismiss()
                        series.clearCacheAndReload()
                    }, enabled = state.canClearCache(details), modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(if (details?.refreshing == true) R.string.series_refresh_busy else R.string.series_clear_cache))
                    }
                }
            }
        }
        return
    }
    AlertDialog(onDismissRequest = { if (!state.busy) model.dismiss() },
        title = { Text(stringResource(dialog.heading)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(dialog.explanation.orEmpty())
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            TextButton(onClick = model::confirm, enabled = !state.busy) {
                Text(stringResource(dialog.confirmAction))
            }
        }, dismissButton = { TextButton(onClick = model::dismiss, enabled = !state.busy) { Text(stringResource(R.string.mark_remove_cancel)) } })
}
