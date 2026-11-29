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
import ru.seasonvar.core.R
import ru.seasonvar.tv.data.account.AccountListStatus
import ru.seasonvar.tv.ui.account.MarkRemovalUiState
import ru.seasonvar.tv.ui.account.MarkRemovalViewModel
import ru.seasonvar.tv.ui.account.RemovalStage
import ru.seasonvar.tv.ui.account.listStatusLabel

@Composable
internal fun MarkActionsButton(label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = label }) {
        Text("⋮", fontSize = 24.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MobileMarksDialog(state: MarkRemovalUiState, model: MarkRemovalViewModel) {
    val entry = state.entry ?: return
    if (!state.visible) return
    val episode = state.episodeMark?.episode
    val failure = if (state.failure == null) null else stringResource(
        if (state.stage == RemovalStage.CONFIRM) R.string.mark_remove_error else R.string.mark_list_error,
    )
    if (state.stage == RemovalStage.ACTIONS) {
        ModalBottomSheet(onDismissRequest = { if (!state.busy) model.dismiss() }) {
            Column(Modifier.fillMaxWidth().heightIn(max = 470.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                Text(stringResource(R.string.mark_actions_title), style = MaterialTheme.typography.titleLarge)
                Text(listOfNotNull(entry.title, entry.season?.let { stringResource(R.string.season_number, it) }).joinToString(" · "))
                if (state.loadingStatus || state.busy) {
                    Text(stringResource(if (state.busy) R.string.mark_list_saving else R.string.mark_list_loading),
                        Modifier.padding(vertical = 8.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp)) }
                val enabled = !state.busy && !state.loadingStatus && failure == null
                AccountListStatus.entries.forEach { status ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .selectable(selected = state.status == status, enabled = enabled, role = Role.RadioButton,
                            onClick = { model.selectStatus(status) }), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RadioButton(selected = state.status == status, onClick = null, enabled = enabled)
                        Text(stringResource(listStatusLabel(status)))
                    }
                }
                if (episode != null) TextButton(onClick = model::markEpisode, enabled = enabled) {
                    Text(stringResource(R.string.mark_episode_action, episode))
                }
                TextButton(onClick = model::ask, enabled = enabled && entry.accountListMark != null) {
                    Text(stringResource(R.string.mark_remove_from_list), color = if (enabled && entry.accountListMark != null)
                        MaterialTheme.colorScheme.error else LocalContentColor.current)
                }
                TextButton(onClick = model::refreshStatus, enabled = !state.loadingStatus && !state.busy) {
                    Text(stringResource(R.string.mark_list_refresh))
                }
            }
        }
        return
    }
    val episodeConfirmation = state.stage == RemovalStage.EPISODE_CONFIRM
    val explanation = if (episodeConfirmation) {
        val previous = state.episodeConflict ?: return
        val label = previous.mark?.let { stringResource(R.string.episode_number, it.episode) }
            ?: stringResource(listStatusLabel(checkNotNull(AccountListStatus.from(previous))))
        stringResource(R.string.mark_episode_replace_explanation, label, checkNotNull(episode))
    } else stringResource(R.string.mark_remove_explanation)
    AlertDialog(onDismissRequest = { if (!state.busy) model.dismiss() },
        title = { Text(stringResource(if (episodeConfirmation) R.string.mark_episode_replace_question else R.string.mark_remove_question)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(explanation)
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            TextButton(onClick = model::confirm, enabled = !state.busy) {
                Text(stringResource(if (episodeConfirmation) R.string.mark_episode_confirm else R.string.mark_remove_action))
            }
        }, dismissButton = { TextButton(onClick = model::dismiss, enabled = !state.busy) { Text(stringResource(R.string.mark_remove_cancel)) } })
}
