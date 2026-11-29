package ru.seasonvar.tv.ui.account

import ru.seasonvar.core.R as SharedR
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import ru.seasonvar.tv.data.account.AccountListStatus
import ru.seasonvar.tv.R
import ru.seasonvar.tv.ui.ThemeButton
import ru.seasonvar.tv.ui.ShortMessageEffect
import ru.seasonvar.tv.ui.navigation.backNavigationKeys
import ru.seasonvar.tv.ui.theme.SeasonvarTheme

@Composable
internal fun MarkRemovalDialog(state: MarkRemovalUiState, onDismiss: () -> Unit, onAsk: () -> Unit,
    onConfirm: () -> Unit, onInteraction: () -> Unit, onRefresh: () -> Unit = {},
    onSelectStatus: (AccountListStatus) -> Unit = {}, onMarkEpisode: () -> Unit = {}) {
    val error = stringResource(if (state.stage != RemovalStage.CONFIRM) SharedR.string.mark_list_error else SharedR.string.mark_remove_error)
    ShortMessageEffect(if (state.failure != null) error else null)
    val entry = state.entry ?: return
    if (!state.visible) return
    val d = SeasonvarTheme.dimensions
    val c = MaterialTheme.colorScheme
    val first = remember { FocusRequester() }
    val second = remember { FocusRequester() }
    val refresh = remember { FocusRequester() }
    val delete = remember { FocusRequester() }
    val episodeFocus = remember { FocusRequester() }
    val choices = remember { AccountListStatus.entries.map { FocusRequester() } }
    var lastChoice by remember { mutableStateOf<FocusRequester?>(null) }
    var initialFocusPlaced by remember(entry.key) { mutableStateOf(false) }
    val openedAt = remember { android.os.SystemClock.uptimeMillis() }
    val confirm = state.stage != RemovalStage.ACTIONS
    val episodeConfirmation = state.stage == RemovalStage.EPISODE_CONFIRM
    val episode = state.episodeMark?.episode
    val pending = state.loadingStatus || state.busy
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler(onBack = onDismiss)
        Column(Modifier.width(d.dialogWidth)
            .then(if (!confirm) Modifier.heightIn(max = d.dialogHeight) else Modifier)
            .onPreviewKeyEvent { event ->
                val openingPress = event.nativeKeyEvent.keyCode in setOf(android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                    android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER) &&
                    event.nativeKeyEvent.downTime < openedAt
                if (!openingPress && !confirm && event.type == KeyEventType.KeyDown && event.key !in setOf(Key.Back, Key.Escape)) {
                    initialFocusPlaced = true
                }
                openingPress
            }
            .pointerInput(entry.key) {
                awaitPointerEventScope {
                    while (true) {
                        if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }) initialFocusPlaced = true
                    }
                }
            }
            .backNavigationKeys(onDismiss, onInteraction)
            .background(c.background, RoundedCornerShape(d.cardCornerRadius)).padding(d.spacingLarge),
            verticalArrangement = Arrangement.spacedBy(if (confirm) d.spacingMedium else d.spacingSmall)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(d.spacingSmall)) {
                Text(stringResource(when (state.stage) {
                    RemovalStage.ACTIONS -> SharedR.string.mark_actions_title
                    RemovalStage.CONFIRM -> SharedR.string.mark_remove_question
                    RemovalStage.EPISODE_CONFIRM -> SharedR.string.mark_episode_replace_question
                }),
                    modifier = Modifier.weight(1f), color = c.onBackground, style = MaterialTheme.typography.headlineSmall)
                if (!confirm) ThemeButton(stringResource(SharedR.string.mark_list_refresh), onRefresh,
                    Modifier.focusRequester(refresh).focusProperties {
                        val target = lastChoice ?: choices[state.status?.ordinal ?: 0]
                        left = target; down = target; up = FocusRequester.Cancel; right = FocusRequester.Cancel
                    }, icon = R.drawable.ic_reload, loading = pending, actionEnabled = !pending,
                    loadingLabel = stringResource(if (state.busy) SharedR.string.mark_list_saving else SharedR.string.mark_list_loading))
            }
            Text(listOfNotNull(entry.title, entry.season?.let { stringResource(SharedR.string.season_number, it) }).joinToString(" · "),
                color = c.onBackground, style = MaterialTheme.typography.titleMedium)
            if (confirm) {
                val explanation = if (episodeConfirmation) {
                    val previous = checkNotNull(state.episodeConflict)
                    val label = previous.mark?.let { stringResource(SharedR.string.episode_number, it.episode) }
                        ?: stringResource(listStatusLabel(checkNotNull(AccountListStatus.from(previous))))
                    stringResource(SharedR.string.mark_episode_replace_explanation, label, checkNotNull(episode))
                } else stringResource(SharedR.string.mark_remove_explanation)
                Text(explanation, color = c.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(d.spacingSmall)) {
                    ThemeButton(stringResource(SharedR.string.mark_remove_cancel), onDismiss,
                        Modifier.height(d.headerButtonSize).focusRequester(first).focusProperties { left = FocusRequester.Cancel; right = second })
                    ThemeButton(stringResource(if (episodeConfirmation) SharedR.string.mark_episode_confirm else SharedR.string.mark_remove_action), onConfirm,
                        Modifier.height(d.headerButtonSize).focusRequester(second).focusProperties { left = first; right = FocusRequester.Cancel },
                        loading = state.busy, actionEnabled = !state.busy,
                        loadingLabel = stringResource(if (episodeConfirmation) SharedR.string.mark_list_saving else SharedR.string.mark_removing))
                }
            } else {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(d.spacingSmall)) {
                    AccountListStatus.entries.forEachIndexed { index, option ->
                        ThemeButton(stringResource(listStatusLabel(option)), { onSelectStatus(option) },
                            Modifier.fillMaxWidth().height(d.headerButtonSize).focusRequester(choices[index])
                                .onFocusChanged { if (it.isFocused) { lastChoice = choices[index] } }
                                .focusProperties {
                                    up = choices.getOrNull(index - 1) ?: refresh
                                    down = choices.getOrNull(index + 1) ?: if (episode == null) delete else episodeFocus
                                    left = FocusRequester.Cancel; right = refresh
                                }, active = state.status == option, actionEnabled = !pending, checked = state.status == option)
                    }
                    if (episode != null) ThemeButton(stringResource(SharedR.string.mark_episode_action, episode), onMarkEpisode,
                        Modifier.fillMaxWidth().height(d.headerButtonSize).focusRequester(episodeFocus)
                            .onFocusChanged { if (it.isFocused) lastChoice = episodeFocus }
                            .focusProperties {
                                up = choices.last(); down = delete; left = FocusRequester.Cancel; right = refresh
                            }, actionEnabled = !pending, reserveCheckSpace = true)
                    ThemeButton(stringResource(SharedR.string.mark_remove_from_list), onAsk,
                        Modifier.fillMaxWidth().height(d.headerButtonSize).focusRequester(delete)
                            .onFocusChanged { if (it.isFocused) { lastChoice = delete } }
                            .focusProperties {
                                up = if (episode == null) choices.last() else episodeFocus
                                down = FocusRequester.Cancel; left = FocusRequester.Cancel; right = refresh
                            }, actionEnabled = !pending && entry.accountListMark != null, reserveCheckSpace = true)
                }
            }
        }
        LaunchedEffect(state.stage, state.loadingStatus, state.episodeConflict) {
            if (confirm) {
                repeat(2) { withFrameNanos { } }
                first.requestFocus()
            } else if (!initialFocusPlaced) {
                repeat(2) { withFrameNanos { } }
                if (!initialFocusPlaced) {
                    if (state.loadingStatus) refresh.requestFocus()
                    else {
                        initialFocusPlaced = true
                        choices[state.status?.ordinal ?: 0].requestFocus()
                    }
                }
            }
        }
    }
}
